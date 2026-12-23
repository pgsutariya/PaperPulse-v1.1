package com.example.domain.strategy

import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.RiskMath
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.options.IndexLotSize
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure Kotlin Dynamic Micro SL + Stepped Trailing SL + Auto-Expanding Trailing Target engine.
 *
 * Runs strictly in parallel with existing Signal Tracker, BTST, and open Positions books.
 * Adapts SL, Trailing SL, and Trailing Targets to live volatility (5-min ATR / sigma_day),
 * 15-min momentum, breadth/OI flow, and structural OI walls (Support, Resistance, Max Pain).
 */
object MicroSlEngine {

    val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    val ENTRY_START: LocalTime = LocalTime.of(9, 45)
    val ENTRY_END: LocalTime = LocalTime.of(14, 45)
    val MAX_PAIN_START: LocalTime = LocalTime.of(13, 30)
    val EOD_SQUAREOFF: LocalTime = LocalTime.of(15, 15)

    const val VIX_MAX: Double = 18.0
    const val MAX_TRADES_PER_SYM_DAY: Int = 3
    const val MAX_LOSSES_PER_SYM_DAY: Int = 2
    const val TIME_STOP_MINUTES: Long = 20L

    const val VOL_UNIT_SIGMA_FALLBACK: Double = 0.15
    const val BASE_SL_MULT: Double = 0.45
    const val SL_CLAMP_MIN_SIGMA: Double = 0.04
    const val SL_CLAMP_MAX_SIGMA: Double = 0.09
    const val WALL_SL_PAD_MULT: Double = 0.25
    const val WALL_SL_MAX_RISK_MULT: Double = 1.20

    const val T1_R: Double = 2.0
    const val INITIAL_T2_MAX_R: Double = 4.5
    const val MIN_STRUCTURAL_ROOM_R: Double = 3.0
    const val MAX_TARGET_R: Double = 12.0

    const val STAGE1_BE_R: Double = 1.2
    const val STAGE2_T1_LOCK_R: Double = 1.0
    const val STAGE3_START_R: Double = 3.0
    const val STAGE3_TRAIL_R: Double = 1.0
    const val T2_PROXIMITY_R: Double = 0.3
    const val T2_EXPAND_STEP_R: Double = 2.0
    const val T2_EXPAND_TRAIL_R: Double = 0.75

    const val DEFAULT_SKEW_LOCK: Double = 0.008 // +0.8% vol skew locked at entry for modelled legs
    const val DEFAULT_RISK_FREE_RATE: Double = 0.065

    private val ISO_FMT: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val ID_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)

    fun stageLabel(stage: Int): String = when (stage) {
        0 -> "S0_INIT"
        1 -> "S1_BE_1.2R"
        2 -> "S2_LOCK_1R"
        3 -> "S3_TRAIL_3R+"
        4 -> "S4_T2_EXPAND"
        else -> "S$stage"
    }

    fun strikeStepFor(symbol: String): Int = when (symbol.uppercase(Locale.US)) {
        "SENSEX", "BANKNIFTY", "BANKEX" -> 100
        else -> 50
    }

    fun segmentFor(symbol: String): MarketSegment = when (symbol.uppercase(Locale.US)) {
        "SENSEX", "BANKEX" -> MarketSegment.BSE
        else -> MarketSegment.NSE
    }

    fun roundToTick(value: Double, tick: Double = 0.05): Double {
        if (tick <= 0.0) return round(value * 100.0) / 100.0
        val rounded = round(value / tick) * tick
        return BigDecimal.valueOf(rounded).setScale(2, RoundingMode.HALF_UP).toDouble()
    }

    fun itmStrike(spot: Double, direction: Int, step: Int): Int {
        return if (direction > 0) {
            (floor(spot / step) * step).toInt()
        } else {
            (ceil(spot / step) * step).toInt()
        }
    }

    /**
     * Resolves volatility unit: 5-min ATR when available (> 0), else 0.15 * sigmaDay.
     */
    fun resolveVolUnit(atr5m: Double?, sigmaDay: Double): Pair<Double, String> {
        if (atr5m != null && atr5m.isFinite() && atr5m > 0.0) {
            return atr5m to "ATR5"
        }
        if (sigmaDay.isFinite() && sigmaDay > 0.0) {
            return (VOL_UNIT_SIGMA_FALLBACK * sigmaDay) to "SIGMA_FALLBACK"
        }
        return 0.0 to "NONE"
    }

    /**
     * Evaluates a live market snapshot against all 4 setups and manages any open trade
     * for [input.symbol]. Returns updated book + optional event notification.
     */
    fun sync(
        trades: List<MicroSlTrade>,
        input: MicroSlMarketInput,
        now: ZonedDateTime = ZonedDateTime.now(IST_ZONE),
        ignoreWindowFilter: Boolean = false
    ): MicroSlSyncResult {
        val sym = input.symbol.trim().uppercase(Locale.US)
        val nowIst = now.withZoneSameInstant(IST_ZONE)
        val today = nowIst.format(DATE_FMT)
        if (input.spot <= 0.0 || !input.spot.isFinite()) {
            return MicroSlSyncResult(trades = trades, event = null, skippedReason = "Invalid spot price")
        }

        val mutable = trades.toMutableList()
        val openIdx = mutable.indexOfFirst { it.symbol == sym && it.status == MicroSlTradeStatus.OPEN }
        if (openIdx >= 0) {
            val prev = mutable[openIdx]
            val updated = manageOpenTrade(prev, input, nowIst)
            mutable[openIdx] = updated
            val event = when {
                updated.status == MicroSlTradeStatus.CLOSED -> MicroSlEvent(
                    kind = MicroSlEventKind.EXIT,
                    symbol = sym,
                    setup = updated.setup,
                    summary = "${updated.exitReason} • Net ${signedR(updated.netR)} (₹${fmt0(updated.netInr)})"
                )
                updated.targetExpansions > prev.targetExpansions -> MicroSlEvent(
                    kind = MicroSlEventKind.TARGET_EXPANDED,
                    symbol = sym,
                    setup = updated.setup,
                    summary = "T2 expanded #${updated.targetExpansions} → ${fmt2(updated.activeT2)} | SL ${fmt2(updated.activeSl)}"
                )
                updated.stage > prev.stage -> MicroSlEvent(
                    kind = MicroSlEventKind.TRAIL_STAGE,
                    symbol = sym,
                    setup = updated.setup,
                    summary = "${stageLabel(updated.stage)} • SL ${fmt2(updated.activeSl)}${if (updated.halfBooked && !prev.halfBooked) " (50% booked)" else ""}"
                )
                else -> null
            }
            return MicroSlSyncResult(trades = mutable, event = event)
        }

        // Global entry gates
        val localTime = nowIst.toLocalTime()
        if (!ignoreWindowFilter && (localTime.isBefore(ENTRY_START) || localTime.isAfter(ENTRY_END))) {
            return MicroSlSyncResult(mutable, null, "Outside active window (09:45–14:45 IST)")
        }
        if (input.vix > VIX_MAX) {
            return MicroSlSyncResult(mutable, null, "Skipped: VIX ${fmt2(input.vix)} > ${fmt0(VIX_MAX)}")
        }
        val (volUnit, volSrc) = resolveVolUnit(input.atr5m, input.sigmaDay)
        if (volUnit <= 0.0) {
            return MicroSlSyncResult(mutable, null, "Skipped: volatility unit unavailable")
        }

        val todayTrades = mutable.filter { it.symbol == sym && it.date == today }
        if (todayTrades.size >= MAX_TRADES_PER_SYM_DAY) {
            return MicroSlSyncResult(mutable, null, "Max $MAX_TRADES_PER_SYM_DAY trades/day reached for $sym")
        }
        val todayLosses = todayTrades.count { it.status == MicroSlTradeStatus.CLOSED && it.netR < 0.0 }
        if (todayLosses >= MAX_LOSSES_PER_SYM_DAY) {
            return MicroSlSyncResult(mutable, null, "Stopped for day ($todayLosses/$MAX_LOSSES_PER_SYM_DAY losses for $sym)")
        }

        // Detect one of the 4 setups
        val detection = detectSetup(localTime, sym, input, volUnit, ignoreWindowFilter)
            ?: return MicroSlSyncResult(mutable, null, "No setup triggered on $sym")

        val sizing = computeRiskAndTargets(
            setup = detection.setup,
            direction = detection.direction,
            spot = input.spot,
            volUnit = volUnit,
            sigmaDay = input.sigmaDay,
            support = input.support,
            resistance = input.resistance,
            maxPain = input.maxPain,
            wallLevel = detection.wallLevel
        ) ?: return MicroSlSyncResult(
            mutable,
            null,
            "Skipped ${detection.setup.label}: structural room < 3R or wall risk > 1.2× SL"
        )

        val step = strikeStepFor(sym)
        val optType = if (detection.direction > 0) "CE" else "PE"
        val strike = itmStrike(input.spot, detection.direction, step)
        val lotSize = input.lotSize.takeIf { it > 0 } ?: IndexLotSize.forSymbolOrDefault(sym, 50)
        val skewLock = if (sym == "NIFTY") 0.0 else DEFAULT_SKEW_LOCK
        val (entryOptPx, pxSrc) = priceOption(
            symbol = sym,
            spot = input.spot,
            strike = strike,
            optType = optType,
            dte = input.dte,
            ivDecimal = input.ivDecimal,
            skewLocked = skewLock,
            chain = input.chain
        )
        if (entryOptPx <= 0.0) {
            return MicroSlSyncResult(mutable, null, "Option price unavailable for $sym $strike$optType")
        }

        val ts = nowIst.format(ISO_FMT)
        val trade = MicroSlTrade(
            tradeId = "MSL-$sym-${nowIst.format(ID_FMT)}",
            date = today,
            symbol = sym,
            setup = detection.setup,
            direction = detection.direction,
            status = MicroSlTradeStatus.OPEN,
            entryTime = ts,
            lastCheckTime = ts,
            entrySpot = roundToTick(input.spot),
            volUnit = roundToTick(volUnit),
            volSource = volSrc,
            sigmaDay = roundToTick(input.sigmaDay),
            slPts = sizing.slPts,
            t1Pts = sizing.t1Pts,
            initT2Pts = sizing.t2Pts,
            peakSpot = roundToTick(input.spot),
            activeSl = roundToTick(input.spot - detection.direction * sizing.slPts),
            activeT2 = roundToTick(input.spot + detection.direction * sizing.t2Pts),
            stage = 0,
            highestStage = 0,
            halfBooked = false,
            targetExpansions = 0,
            optType = optType,
            strike = strike,
            lotSize = lotSize,
            dteEntry = roundToTick(input.dte, 0.001),
            ivEntry = roundToTick(input.ivDecimal, 0.0001),
            skewLocked = skewLock,
            priceSource = pxSrc,
            entryOptPx = entryOptPx,
            lastMarkSpot = roundToTick(input.spot),
            lastMarkOptPx = entryOptPx,
            unrealizedInr = 0.0,
            unrealizedR = 0.0
        )
        mutable.add(trade)
        return MicroSlSyncResult(
            trades = mutable,
            event = MicroSlEvent(
                kind = MicroSlEventKind.ENTRY,
                symbol = sym,
                setup = detection.setup,
                summary = "$sym $strike$optType @ ₹${fmt2(entryOptPx)} | SL ${fmt2(sizing.slPts)}pt • T1 ${fmt2(sizing.t1Pts)}pt • T2 ${fmt2(sizing.t2Pts)}pt"
            )
        )
    }

    /**
     * Manually closes an open trade at the latest spot/option price.
     */
    fun forceClose(
        trades: List<MicroSlTrade>,
        tradeId: String,
        exitSpot: Double,
        exitOptPx: Double?,
        now: ZonedDateTime = ZonedDateTime.now(IST_ZONE),
        reason: String = "MANUAL_EXIT"
    ): List<MicroSlTrade> {
        val nowIst = now.withZoneSameInstant(IST_ZONE)
        return trades.map { tr ->
            if (tr.tradeId != tradeId || tr.status != MicroSlTradeStatus.OPEN) return@map tr
            val px = exitOptPx?.takeIf { it > 0.0 } ?: tr.lastMarkOptPx.takeIf { it > 0.0 } ?: tr.entryOptPx
            closeTrade(tr, nowIst, exitSpot.takeIf { it > 0.0 } ?: tr.lastMarkSpot, px, reason)
        }
    }

    /**
     * Dynamic Volatility & Structural Sizing:
     * - Base SL = 0.45 * volUnit, clamped [0.04, 0.09] * sigmaDay
     * - Wall Rejection SL placed at Wall ± 0.25 * volUnit, skipped if risk > 1.2 * base SL
     * - T1 = 2.0 * SL
     * - T2 = min(4.5 * SL, structuralRoom), skipped if structuralRoom < 3.0 * SL
     */
    fun computeRiskAndTargets(
        setup: MicroSlSetup,
        direction: Int,
        spot: Double,
        volUnit: Double,
        sigmaDay: Double,
        support: Double,
        resistance: Double,
        maxPain: Double,
        wallLevel: Double? = null
    ): MicroSlSizing? {
        if (volUnit <= 0.0 || spot <= 0.0) return null
        val baseSlRaw = roundToTick(BASE_SL_MULT * volUnit)
        val minSl = if (sigmaDay > 0.0) SL_CLAMP_MIN_SIGMA * sigmaDay else baseSlRaw
        val maxSl = if (sigmaDay > 0.0) SL_CLAMP_MAX_SIGMA * sigmaDay else baseSlRaw
        var slPts = roundToTick(baseSlRaw.coerceIn(minSl, maxSl))
        if (slPts <= 0.0) return null

        if (setup == MicroSlSetup.WALL_REJECTION && wallLevel != null && wallLevel > 0.0) {
            val pad = WALL_SL_PAD_MULT * volUnit
            val wallSlPrice = if (direction < 0) wallLevel + pad else wallLevel - pad
            val wallRisk = (spot - wallSlPrice) * direction
            if (wallRisk <= 0.0 || wallRisk > WALL_SL_MAX_RISK_MULT * slPts) return null
            slPts = roundToTick(max(minSl, wallRisk))
        }

        val t1Pts = roundToTick(T1_R * slPts)
        val room = if (setup == MicroSlSetup.MAX_PAIN_REVERSAL && maxPain > 0.0) {
            abs(maxPain - spot)
        } else {
            val oppWall = if (direction > 0) resistance else support
            if (oppWall > 0.0) (oppWall - spot) * direction else INITIAL_T2_MAX_R * slPts
        }
        if (room < MIN_STRUCTURAL_ROOM_R * slPts) return null
        val t2Pts = roundToTick(min(INITIAL_T2_MAX_R * slPts, room))
        return MicroSlSizing(slPts = slPts, t1Pts = t1Pts, t2Pts = t2Pts, structuralRoom = roundToTick(room))
    }

    /**
     * Setup A: Wall Rejection
     * Setup B: Cheap IV Breakout
     * Setup C: Max Pain Reversal
     * Setup D: Heatmap Divergence (NIFTY only)
     */
    fun detectSetup(
        localTime: LocalTime,
        symbol: String,
        input: MicroSlMarketInput,
        volUnit: Double,
        ignoreWindowFilter: Boolean = false
    ): SetupDetection? {
        val spot = input.spot
        val score = input.score

        // Setup A: Wall Rejection
        if (abs(score) < 45.0) {
            if (input.resistance > 0.0 && abs(spot - input.resistance) <= 0.5 * volUnit) {
                if (input.oiFlow < 0.0 || input.buildupVote < 0.0) {
                    return SetupDetection(MicroSlSetup.WALL_REJECTION, -1, input.resistance)
                }
            }
            if (input.support > 0.0 && abs(spot - input.support) <= 0.5 * volUnit) {
                if (input.oiFlow > 0.0 || input.buildupVote > 0.0) {
                    return SetupDetection(MicroSlSetup.WALL_REJECTION, 1, input.support)
                }
            }
        }

        // Setup B: Cheap IV Breakout
        val isCheapIv = input.ivRvVerdict.equals("CHEAP", ignoreCase = true) || input.ivRvRatio < 0.95
        if (isCheapIv && abs(score) >= 40.0) {
            val dir = if (score > 0.0) 1 else -1
            if (input.weightedBreadth * dir >= 0.5 && input.move15m * dir > 0.0) {
                return SetupDetection(MicroSlSetup.CHEAP_IV_BREAKOUT, dir, null)
            }
        }

        // Setup C: Max Pain Reversal
        val inMaxPainWindow = ignoreWindowFilter || (!localTime.isBefore(MAX_PAIN_START) && !localTime.isAfter(ENTRY_END))
        if (
            inMaxPainWindow &&
            input.dte <= 1.0 &&
            input.maxPain > 0.0 &&
            abs(spot - input.maxPain) >= 2.5 * volUnit &&
            (input.pcr > 1.25 || input.pcr < 0.75)
        ) {
            val dir = if (spot > input.maxPain) -1 else 1
            if (input.move15m * dir > 0.0) {
                return SetupDetection(MicroSlSetup.MAX_PAIN_REVERSAL, dir, null)
            }
        }

        // Setup D: Heatmap Divergence (NIFTY only)
        if (symbol.equals("NIFTY", ignoreCase = true) && input.heatmapOk) {
            if (abs(input.heatmapModelMove) >= 1.2 * volUnit) {
                val dir = if (input.heatmapModelMove > 0.0) 1 else -1
                val lag = dir * (input.heatmapModelMove - input.move15m)
                if (lag >= 0.8 * volUnit) {
                    return SetupDetection(MicroSlSetup.HEATMAP_DIVERGENCE, dir, null)
                }
            }
        }

        return null
    }

    private fun manageOpenTrade(
        tr: MicroSlTrade,
        input: MicroSlMarketInput,
        nowIst: ZonedDateTime
    ): MicroSlTrade {
        val d = tr.direction
        val barHigh = max(input.spot, input.barHigh ?: input.spot)
        val barLow = min(input.spot, input.barLow ?: input.spot)
        val favPx = if (d > 0) barHigh else barLow
        val advPx = if (d > 0) barLow else barHigh

        var peakSpot = tr.peakSpot
        if ((favPx - peakSpot) * d > 0.0) {
            peakSpot = roundToTick(favPx)
        }
        val favMove = (peakSpot - tr.entrySpot) * d

        var activeSl = tr.activeSl
        var activeT2 = tr.activeT2
        var stage = tr.stage
        var highestStage = tr.highestStage
        var halfBooked = tr.halfBooked
        var t1ExitOptPx = tr.t1ExitOptPx
        var t1ExitSpot = tr.t1ExitSpot
        var t1ExitTime = tr.t1ExitTime
        var targetExpansions = tr.targetExpansions

        fun pxAt(spotVal: Double): Double = priceOption(
            symbol = tr.symbol,
            spot = spotVal,
            strike = tr.strike,
            optType = tr.optType,
            dte = input.dte.takeIf { it > 0.0 } ?: tr.dteEntry,
            ivDecimal = input.ivDecimal.takeIf { it > 0.0 } ?: tr.ivEntry,
            skewLocked = tr.skewLocked,
            chain = input.chain
        ).first

        val baseState = tr.copy(
            lastCheckTime = nowIst.format(ISO_FMT),
            peakSpot = peakSpot
        )

        // 1) Hard EOD square-off at 15:15 IST
        if (!nowIst.toLocalTime().isBefore(EOD_SQUAREOFF)) {
            return closeTrade(baseState, nowIst, input.spot, pxAt(input.spot), "EOD_SQUAREOFF_1515")
        }

        // 2) Conservative intrabar SL check first
        if ((advPx - activeSl) * d <= 0.0) {
            val reason = if (stage == 0) "SL_HIT" else "TRAIL_SL_${stageLabel(stage)}"
            return closeTrade(baseState, nowIst, activeSl, pxAt(activeSl), reason)
        }

        // 3) Stage 1: Breakeven at +1.2R
        if (stage < 1 && favMove >= STAGE1_BE_R * tr.slPts) {
            val beSl = roundToTick(tr.entrySpot)
            if ((beSl - activeSl) * d > 0.0) activeSl = beSl
            stage = 1
            highestStage = max(highestStage, 1)
        }

        // 4) Stage 2: Book 50% at T1 (+2.0R) & lock +1.0R
        if (!halfBooked && favMove >= tr.t1Pts) {
            val t1SpotVal = roundToTick(tr.entrySpot + d * tr.t1Pts)
            halfBooked = true
            t1ExitSpot = t1SpotVal
            t1ExitOptPx = pxAt(t1SpotVal)
            t1ExitTime = nowIst.format(ISO_FMT)
            val lockSl = roundToTick(tr.entrySpot + d * (STAGE2_T1_LOCK_R * tr.slPts))
            if ((lockSl - activeSl) * d > 0.0) activeSl = lockSl
            stage = 2
            highestStage = max(highestStage, 2)
        }

        // 5) Stage 3: Continuous trailing SL above +3.0R
        if (favMove > STAGE3_START_R * tr.slPts) {
            val trailSl = roundToTick(peakSpot - d * (STAGE3_TRAIL_R * tr.slPts))
            if ((trailSl - activeSl) * d > 0.0) activeSl = trailSl
            if (stage < 3) stage = 3
            highestStage = max(highestStage, 3)
        }

        // 6) Auto-Expanding Trailing Target at T2
        val distToT2 = (activeT2 - favPx) * d
        if (distToT2 <= T2_PROXIMITY_R * tr.slPts) {
            val curT2R = ((activeT2 - tr.entrySpot) * d) / tr.slPts
            val oppWall = if (d > 0) input.resistance else input.support
            val wallClear = oppWall <= 0.0 || ((oppWall - activeT2) * d > T2_EXPAND_STEP_R * tr.slPts)
            val momStrong = (input.move15m * d) > (0.5 * tr.slPts)
            val breadthNotOpposing = (input.weightedBreadth * d >= 0.0) && (input.oiFlow * d >= 0.0)
            val canExpand = curT2R < MAX_TARGET_R && momStrong && breadthNotOpposing && wallClear

            if (canExpand) {
                val nextT2Pts = min((curT2R + T2_EXPAND_STEP_R) * tr.slPts, MAX_TARGET_R * tr.slPts)
                activeT2 = roundToTick(tr.entrySpot + d * nextT2Pts)
                targetExpansions += 1
                val tightSl = roundToTick(peakSpot - d * (T2_EXPAND_TRAIL_R * tr.slPts))
                if ((tightSl - activeSl) * d > 0.0) activeSl = tightSl
                stage = 4
                highestStage = max(highestStage, 4)
            } else if ((favPx - activeT2) * d >= 0.0 || distToT2 <= 0.0) {
                val updated = baseState.copy(
                    activeSl = activeSl,
                    activeT2 = activeT2,
                    stage = stage,
                    highestStage = highestStage,
                    halfBooked = halfBooked,
                    t1ExitOptPx = t1ExitOptPx,
                    t1ExitSpot = t1ExitSpot,
                    t1ExitTime = t1ExitTime,
                    targetExpansions = targetExpansions
                )
                return closeTrade(updated, nowIst, activeT2, pxAt(activeT2), "TARGET_T2_HIT")
            }
        }

        // 7) 20-minute time stop if Stage 1 (+1.2R) not reached
        val entryInstant = runCatching { ZonedDateTime.parse(tr.entryTime, ISO_FMT) }.getOrNull()
        val elapsedMin = entryInstant?.let { Duration.between(it, nowIst).toMinutes() } ?: 0L
        if (highestStage < 1 && elapsedMin >= TIME_STOP_MINUTES) {
            val updated = baseState.copy(
                activeSl = activeSl,
                activeT2 = activeT2,
                stage = stage,
                highestStage = highestStage,
                halfBooked = halfBooked,
                t1ExitOptPx = t1ExitOptPx,
                t1ExitSpot = t1ExitSpot,
                t1ExitTime = t1ExitTime,
                targetExpansions = targetExpansions
            )
            return closeTrade(updated, nowIst, input.spot, pxAt(input.spot), "TIME_EXIT_20M")
        }

        val markOptPx = pxAt(input.spot)
        val riskInr = entryRiskInr(tr)
        val unrealGross = if (halfBooked) {
            val q1 = tr.lotSize / 2
            val q2 = tr.lotSize - q1
            (t1ExitOptPx - tr.entryOptPx) * q1 + (markOptPx - tr.entryOptPx) * q2
        } else {
            (markOptPx - tr.entryOptPx) * tr.lotSize
        }

        return baseState.copy(
            activeSl = activeSl,
            activeT2 = activeT2,
            stage = stage,
            highestStage = highestStage,
            halfBooked = halfBooked,
            t1ExitOptPx = t1ExitOptPx,
            t1ExitSpot = t1ExitSpot,
            t1ExitTime = t1ExitTime,
            targetExpansions = targetExpansions,
            lastMarkSpot = roundToTick(input.spot),
            lastMarkOptPx = roundToTick(markOptPx),
            unrealizedInr = roundToTick(unrealGross),
            unrealizedR = roundToTick(unrealGross / riskInr, 0.01)
        )
    }

    private fun closeTrade(
        tr: MicroSlTrade,
        nowIst: ZonedDateTime,
        exitSpot: Double,
        exitOptPx: Double,
        reason: String
    ): MicroSlTrade {
        val seg = segmentFor(tr.symbol)
        val grossInr: Double
        val costsInr: Double
        val ordersCount: Int
        if (tr.halfBooked) {
            val q1 = tr.lotSize / 2
            val q2 = tr.lotSize - q1
            grossInr = (tr.t1ExitOptPx - tr.entryOptPx) * q1 + (exitOptPx - tr.entryOptPx) * q2
            // 3 orders: 1 full entry + 1 partial T1 exit + 1 final exit
            val buyCost = RiskMath.calculateOrderCharges(
                segment = seg,
                instrumentType = InstrumentType.OPTIONS,
                productType = ProductType.INTRADAY,
                side = OrderSide.BUY,
                turnover = BigDecimal.valueOf(tr.entryOptPx * tr.lotSize)
            ).total.toDouble()
            val sellT1Cost = RiskMath.calculateOrderCharges(
                segment = seg,
                instrumentType = InstrumentType.OPTIONS,
                productType = ProductType.INTRADAY,
                side = OrderSide.SELL,
                turnover = BigDecimal.valueOf(tr.t1ExitOptPx * q1)
            ).total.toDouble()
            val sellT2Cost = RiskMath.calculateOrderCharges(
                segment = seg,
                instrumentType = InstrumentType.OPTIONS,
                productType = ProductType.INTRADAY,
                side = OrderSide.SELL,
                turnover = BigDecimal.valueOf(exitOptPx * q2)
            ).total.toDouble()
            costsInr = buyCost + sellT1Cost + sellT2Cost
            ordersCount = 3
        } else {
            grossInr = (exitOptPx - tr.entryOptPx) * tr.lotSize
            val buyCost = RiskMath.calculateOrderCharges(
                segment = seg,
                instrumentType = InstrumentType.OPTIONS,
                productType = ProductType.INTRADAY,
                side = OrderSide.BUY,
                turnover = BigDecimal.valueOf(tr.entryOptPx * tr.lotSize)
            ).total.toDouble()
            val sellCost = RiskMath.calculateOrderCharges(
                segment = seg,
                instrumentType = InstrumentType.OPTIONS,
                productType = ProductType.INTRADAY,
                side = OrderSide.SELL,
                turnover = BigDecimal.valueOf(exitOptPx * tr.lotSize)
            ).total.toDouble()
            costsInr = buyCost + sellCost
            ordersCount = 2
        }
        val netInr = grossInr - costsInr
        val denom = entryRiskInr(tr)
        return tr.copy(
            status = MicroSlTradeStatus.CLOSED,
            exitTime = nowIst.format(ISO_FMT),
            exitSpot = roundToTick(exitSpot),
            exitOptPx = roundToTick(exitOptPx),
            exitReason = reason,
            orders = ordersCount,
            grossInr = roundToTick(grossInr),
            costsInr = roundToTick(costsInr),
            netInr = roundToTick(netInr),
            grossR = roundToTick(grossInr / denom, 0.001),
            netR = roundToTick(netInr / denom, 0.001),
            unrealizedInr = 0.0,
            unrealizedR = 0.0
        )
    }

    /** 1R in INR using approximate 0.55 ITM delta so Net R scales cleanly across NIFTY & SENSEX. */
    private fun entryRiskInr(tr: MicroSlTrade): Double = max(tr.slPts * 0.55 * tr.lotSize, 1.0)

    /**
     * Uses live chain LTP for NIFTY current expiry when available; otherwise Black-Scholes
     * with entry skew locked (matching SENSEX / modelled legs rule).
     */
    fun priceOption(
        symbol: String,
        spot: Double,
        strike: Int,
        optType: String,
        dte: Double,
        ivDecimal: Double,
        skewLocked: Double,
        chain: OptionChainSnapshot?
    ): Pair<Double, String> {
        if (symbol.equals("NIFTY", ignoreCase = true) && chain != null) {
            val row = chain.rows.firstOrNull { abs(it.strikePrice.toDouble() - strike.toDouble()) < 0.5 }
            val quote = if (optType == "CE") row?.call else row?.put
            val ltp = quote?.ltp?.toDouble() ?: 0.0
            if (ltp > 0.0) {
                return roundToTick(ltp) to "LIVE_CHAIN"
            }
        }
        val tYears = max(dte, 1.0 / 24.0) / 365.0
        val sigma = (ivDecimal + skewLocked).coerceIn(0.05, 2.5)
        val px = OptionGreeksCalculator.blackScholesPrice(
            spot = spot,
            strike = strike.toDouble(),
            t = tYears,
            r = DEFAULT_RISK_FREE_RATE,
            sigma = sigma,
            isCall = optType == "CE"
        )
        return max(0.05, roundToTick(px)) to "BS_MODEL"
    }

    /**
     * Computes Edge Check stats (90% CI, Kelly %, Monte Carlo bootstrap) for all Micro SL
     * trades plus each of the 4 setups — Android equivalent of quant.py _buckets().
     */
    fun computeEdgeCheckRows(
        trades: List<MicroSlTrade>,
        replays: Int = 1_000,
        seed: Int = 42
    ): List<MicroSlEdgeRow> {
        val rows = mutableListOf<MicroSlEdgeRow>()
        rows += summarizeBucket("ALL MICRO SL", trades, replays, seed)
        MicroSlSetup.entries.forEachIndexed { idx, setup ->
            rows += summarizeBucket(setup.label, trades.filter { it.setup == setup }, replays, seed + idx + 1)
        }
        return rows
    }

    private fun summarizeBucket(
        label: String,
        subset: List<MicroSlTrade>,
        replays: Int,
        seed: Int
    ): MicroSlEdgeRow {
        val closed = subset.filter { it.status == MicroSlTradeStatus.CLOSED }
        val openCount = subset.count { it.status == MicroSlTradeStatus.OPEN }
        val n = closed.size
        if (n == 0) {
            return MicroSlEdgeRow(
                label = label,
                closedCount = 0,
                openCount = openCount,
                winRatePct = 0.0,
                avgNetR = 0.0,
                totalNetR = 0.0,
                avgNetInr = 0.0,
                totalNetInr = 0.0,
                profitFactor = 0.0,
                ci90LowR = 0.0,
                ci90HighR = 0.0,
                kellyPct = 0.0,
                mcProbProfitPct = 0.0,
                mcMedianR = 0.0,
                mcP95MaxDdR = 0.0,
                maxStageLabel = subset.maxOfOrNull { it.highestStage }?.let(::stageLabel) ?: "—",
                totalExpansions = subset.sumOf { it.targetExpansions }
            )
        }
        val rs = closed.map { it.netR }
        val wins = closed.filter { it.netR > 0.0 }
        val losses = closed.filter { it.netR <= 0.0 }
        val winRate = wins.size.toDouble() / n.toDouble()
        val totalR = rs.sum()
        val avgR = totalR / n
        val totalInr = closed.sumOf { it.netInr }
        val avgInr = totalInr / n
        val grossWin = wins.sumOf { it.netInr }
        val grossLoss = abs(losses.sumOf { it.netInr })
        val pf = when {
            grossLoss > 0.0 -> grossWin / grossLoss
            grossWin > 0.0 -> 99.9
            else -> 0.0
        }

        // 90% confidence interval (z = 1.645)
        val variance = if (n > 1) rs.sumOf { (it - avgR) * (it - avgR) } / (n - 1) else 0.0
        val se = sqrt(variance / n)
        val ciLo = avgR - 1.645 * se
        val ciHi = avgR + 1.645 * se

        // Kelly % (capped 0..50% for prudence)
        val avgWinR = if (wins.isNotEmpty()) wins.map { it.netR }.average() else 0.0
        val avgLossAbsR = if (losses.isNotEmpty()) abs(losses.map { it.netR }.average()) else 1.0
        val payoff = if (avgLossAbsR > 0.0) avgWinR / avgLossAbsR else 0.0
        val kellyRaw = if (payoff > 0.0) winRate - (1.0 - winRate) / payoff else 0.0
        val kellyPct = (kellyRaw * 100.0).coerceIn(0.0, 50.0)

        // Bootstrap Monte Carlo over a 20-trade horizon (or n when larger)
        val horizon = max(n, 20)
        val rng = Random(seed)
        val totals = DoubleArray(replays)
        val maxDds = DoubleArray(replays)
        var profitable = 0
        for (i in 0 until replays) {
            var eq = 0.0
            var peak = 0.0
            var dd = 0.0
            repeat(horizon) {
                eq += rs[rng.nextInt(n)]
                if (eq > peak) peak = eq
                val curDd = peak - eq
                if (curDd > dd) dd = curDd
            }
            totals[i] = eq
            maxDds[i] = dd
            if (eq > 0.0) profitable++
        }
        totals.sort()
        maxDds.sort()

        return MicroSlEdgeRow(
            label = label,
            closedCount = n,
            openCount = openCount,
            winRatePct = winRate * 100.0,
            avgNetR = avgR,
            totalNetR = totalR,
            avgNetInr = avgInr,
            totalNetInr = totalInr,
            profitFactor = pf,
            ci90LowR = ciLo,
            ci90HighR = ciHi,
            kellyPct = kellyPct,
            mcProbProfitPct = profitable * 100.0 / replays,
            mcMedianR = totals[replays / 2],
            mcP95MaxDdR = maxDds[((replays - 1) * 0.95).toInt()],
            maxStageLabel = stageLabel(subset.maxOfOrNull { it.highestStage } ?: 0),
            totalExpansions = subset.sumOf { it.targetExpansions }
        )
    }

    /** Generates CSV export matching MicroSL_Log + MicroSL_Stats schema for Sheets. */
    fun toLogCsv(trades: List<MicroSlTrade>): String {
        val sb = StringBuilder()
        sb.appendLine(
            "TradeID,Date,Symbol,Setup,Dir,Status,EntryTime,ExitTime,EntrySpot,ExitSpot," +
                "VolUnit,VolSrc,SL_Pts,T1_Pts,Init_T2_Pts,PeakSpot,ActiveSL,ActiveT2," +
                "HighestStage,TargetExpansions,HalfBooked,Contract,PxSrc,EntryOpt,T1Opt,ExitOpt," +
                "Orders,GrossINR,CostsINR,NetINR,NetR,ExitReason"
        )
        trades.asReversed().forEach { t ->
            sb.appendLine(
                listOf(
                    t.tradeId, t.date, t.symbol, t.setup.label,
                    if (t.direction > 0) "LONG" else "SHORT", t.status.name,
                    t.entryTime, t.exitTime, t.entrySpot, t.exitSpot,
                    t.volUnit, t.volSource, t.slPts, t.t1Pts, t.initT2Pts,
                    t.peakSpot, t.activeSl, t.activeT2,
                    stageLabel(t.highestStage), t.targetExpansions, if (t.halfBooked) "YES" else "NO",
                    "${t.symbol} ${t.strike}${t.optType}", t.priceSource,
                    t.entryOptPx, t.t1ExitOptPx, t.exitOptPx,
                    t.orders, t.grossInr, t.costsInr, t.netInr, t.netR, t.exitReason
                ).joinToString(",")
            )
        }
        return sb.toString()
    }

    private fun signedR(v: Double): String =
        (if (v >= 0.0) "+" else "") + String.format(Locale.US, "%.2fR", v)

    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun fmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
}

@Serializable
enum class MicroSlSetup(val label: String, val code: String) {
    WALL_REJECTION("Wall Rejection", "A"),
    CHEAP_IV_BREAKOUT("Cheap IV Breakout", "B"),
    MAX_PAIN_REVERSAL("Max Pain Reversal", "C"),
    HEATMAP_DIVERGENCE("Heatmap Divergence", "D")
}

@Serializable
enum class MicroSlTradeStatus { OPEN, CLOSED }

@Serializable
data class MicroSlTrade(
    val tradeId: String,
    val date: String,
    val symbol: String,
    val setup: MicroSlSetup,
    val direction: Int,
    val status: MicroSlTradeStatus = MicroSlTradeStatus.OPEN,
    val entryTime: String,
    val lastCheckTime: String,
    val entrySpot: Double,
    val volUnit: Double,
    val volSource: String,
    val sigmaDay: Double,
    val slPts: Double,
    val t1Pts: Double,
    val initT2Pts: Double,
    val peakSpot: Double,
    val activeSl: Double,
    val activeT2: Double,
    val stage: Int = 0,
    val highestStage: Int = 0,
    val halfBooked: Boolean = false,
    val targetExpansions: Int = 0,
    val optType: String,
    val strike: Int,
    val lotSize: Int,
    val dteEntry: Double,
    val ivEntry: Double,
    val skewLocked: Double,
    val priceSource: String,
    val entryOptPx: Double,
    val t1ExitOptPx: Double = 0.0,
    val t1ExitSpot: Double = 0.0,
    val t1ExitTime: String = "",
    val exitTime: String = "",
    val exitSpot: Double = 0.0,
    val exitOptPx: Double = 0.0,
    val exitReason: String = "",
    val orders: Int = 2,
    val grossInr: Double = 0.0,
    val costsInr: Double = 0.0,
    val netInr: Double = 0.0,
    val grossR: Double = 0.0,
    val netR: Double = 0.0,
    val lastMarkSpot: Double = 0.0,
    val lastMarkOptPx: Double = 0.0,
    val unrealizedInr: Double = 0.0,
    val unrealizedR: Double = 0.0
)

data class MicroSlMarketInput(
    val symbol: String,
    val spot: Double,
    val vix: Double = 14.0,
    val atr5m: Double? = null,
    val sigmaDay: Double = 0.0,
    val barHigh: Double? = null,
    val barLow: Double? = null,
    val support: Double = 0.0,
    val resistance: Double = 0.0,
    val maxPain: Double = 0.0,
    val pcr: Double = 1.0,
    val dte: Double = 1.0,
    val ivDecimal: Double = 0.14,
    val ivRvRatio: Double = 1.0,
    val ivRvVerdict: String = "FAIR",
    val score: Double = 0.0,
    val weightedBreadth: Double = 0.0,
    val oiFlow: Double = 0.0,
    val buildupVote: Double = 0.0,
    val move15m: Double = 0.0,
    val heatmapOk: Boolean = false,
    val heatmapModelMove: Double = 0.0,
    val lotSize: Int = 0,
    val chain: OptionChainSnapshot? = null
)

data class SetupDetection(
    val setup: MicroSlSetup,
    val direction: Int,
    val wallLevel: Double?
)

data class MicroSlSizing(
    val slPts: Double,
    val t1Pts: Double,
    val t2Pts: Double,
    val structuralRoom: Double
)

enum class MicroSlEventKind { ENTRY, TRAIL_STAGE, TARGET_EXPANDED, EXIT }

data class MicroSlEvent(
    val kind: MicroSlEventKind,
    val symbol: String,
    val setup: MicroSlSetup,
    val summary: String
)

data class MicroSlSyncResult(
    val trades: List<MicroSlTrade>,
    val event: MicroSlEvent?,
    val skippedReason: String? = null
)

data class MicroSlEdgeRow(
    val label: String,
    val closedCount: Int,
    val openCount: Int,
    val winRatePct: Double,
    val avgNetR: Double,
    val totalNetR: Double,
    val avgNetInr: Double,
    val totalNetInr: Double,
    val profitFactor: Double,
    val ci90LowR: Double,
    val ci90HighR: Double,
    val kellyPct: Double,
    val mcProbProfitPct: Double,
    val mcMedianR: Double,
    val mcP95MaxDdR: Double,
    val maxStageLabel: String,
    val totalExpansions: Int
)

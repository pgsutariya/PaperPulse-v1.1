package com.example.domain.scalp

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.options.FootprintOptionPlan
import com.example.domain.options.FootprintOptionStrikeMapper
import com.example.domain.options.FootprintOptionStyle
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Strategy model inside PaperPulse's dedicated Option Scalper suite. */
enum class OptionScalpStrategyKind(val label: String, val shortBadge: String) {
    /** 1m/3m VWAP + 9/21 EMA Momentum Pullback + RSI(5) Curl + Engulfing/Wick confirmation. */
    VWAP_EMA9_21_RSI5("VWAP + 9/21 EMA + RSI(5)", "VWAP·9/21·RSI5"),

    /** 3m/5m Sloped 11 EMA + VWAP + Camarilla/Traditional Pivot Reaction Zone ("Current Lagne Wala"). */
    EMA11_PIVOT_REACTION("11 EMA + Pivot Reaction", "11 EMA·PIVOT")
}

/** Daily Traditional + Camarilla Pivot structure & Opening Range levels for room-to-move filtering. */
data class ScalpPivotLevels(
    val pivot: Double,
    val r1: Double,
    val r2: Double,
    val s1: Double,
    val s2: Double,
    val camR3: Double,
    val camR4: Double,
    val camS3: Double,
    val camS4: Double,
    val pdh: Double,
    val pdl: Double,
    val orHigh: Double? = null,
    val orLow: Double? = null,
    val isPriorSession: Boolean = true
) {
    fun nearestResistanceAbove(price: Double): Pair<String, Double>? {
        val candidates = buildList {
            add("Cam R3" to camR3)
            add("Cam R4" to camR4)
            add("Pivot R1" to r1)
            add("Pivot R2" to r2)
            add("PDH" to pdh)
            orHigh?.let { add("ORH" to it) }
        }.filter { it.second > price + 1e-6 }
        return candidates.minByOrNull { it.second - price }
    }

    fun nearestSupportBelow(price: Double): Pair<String, Double>? {
        val candidates = buildList {
            add("Cam S3" to camS3)
            add("Cam S4" to camS4)
            add("Pivot S1" to s1)
            add("Pivot S2" to s2)
            add("PDL" to pdl)
            orLow?.let { add("ORL" to it) }
        }.filter { it.second < price - 1e-6 }
        return candidates.maxByOrNull { it.second }
    }

    fun allKeyLevels(): List<Pair<String, Double>> = buildList {
        add("Pivot P" to pivot)
        add("R1" to r1)
        add("R2" to r2)
        add("S1" to s1)
        add("S2" to s2)
        add("Cam R3" to camR3)
        add("Cam R4" to camR4)
        add("Cam S3" to camS3)
        add("Cam S4" to camS4)
        add("PDH" to pdh)
        add("PDL" to pdl)
        orHigh?.let { add("ORH" to it) }
        orLow?.let { add("ORL" to it) }
    }
}

/**
 * December 2026 contract-accurate Option Scalping execution & risk plan
 * (Nifty lot 65 Tue expiry, BankNifty lot 30 Monthly, Sensex lot 20 Thu expiry LIMIT ONLY,
 * MCX Gold/GoldM 100g 5m evening session, plus universal fallback via [FootprintOptionStrikeMapper]).
 */
data class OptionScalpContractPlan(
    val underlying: String,
    val contractLabel: String,
    val secondaryContractLabel: String?,
    val strikeDistanceLabel: String,
    val estimatedDelta: Double,
    val lotSize: Int,
    val expiryRule: String,
    val recommendedTimeframe: String,
    val spotStopPoints: Double,
    val optionStopPoints: Double,
    val optionTarget1Points: Double,
    val optionTarget2Points: Double,
    val estimatedRiskPerLotInr: Double?,
    val limitOrderOnly: Boolean,
    val expiryRolloverWarning: String?,
    val dualChartCheck: String,
    val trailAndTimeStopRule: String,
    val unitLabel: String = "pts"
)

/** Single closed-candle option scalp signal produced by [OptionScalpEngine]. */
data class OptionScalpSignal(
    val kind: OptionScalpStrategyKind,
    val barIndex: Int,
    val timestampMillis: Long,
    /** `+1` for CALL BUY (LONG), `-1` for PUT BUY (SHORT). */
    val direction: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val ema9: Double,
    val ema11: Double,
    val ema21: Double,
    val vwap: Double,
    val rsi5: Double,
    val prevRsi5: Double,
    val relativeVolume: Double,
    val reactionZoneLabel: String?,
    val nextPivotWallLabel: String?,
    val roomToPivotPoints: Double?,
    val mcxEveningVwapBypassed: Boolean,
    val exhaustionWarning: String?,
    val barsSinceSignal: Int,
    val threeCandleBreakoutConfirmed: Boolean,
    val threeCandleTimeStopTriggered: Boolean,
    val confidenceScore: Int,
    val headline: String,
    val reasons: List<String>
) {
    val isLong: Boolean get() = direction > 0
}

/** Complete evaluation snapshot for a symbol/timeframe. */
data class OptionScalpAnalysis(
    val signals: List<OptionScalpSignal> = emptyList(),
    val pivots: ScalpPivotLevels? = null,
    val latestEma9: Double? = null,
    val latestEma11: Double? = null,
    val latestEma21: Double? = null,
    val latestVwap: Double? = null,
    val latestRsi5: Double? = null
) {
    companion object {
        val EMPTY = OptionScalpAnalysis()
    }
}

/**
 * Pure-Kotlin Option Scalping engine implementing both user-specified intraday setups:
 *
 * 1. **VWAP + 9/21 EMA + RSI(5) Option Scalper (`1m` / `3m` / `5m`):**
 *    - Session VWAP trend bias + VWAP chop filter (rejects choppy whipsaws around VWAP).
 *    - 9 EMA & 21 EMA alignment + active slope.
 *    - Pullback near 9 EMA, 21 EMA, or VWAP without closing on the wrong side of VWAP.
 *    - Short-term RSI(5) dip `<= 40` (bonus `< 30`) curling up for Calls, or `>= 60` (`> 70`) curling down for Puts.
 *    - Price-action confirmation (engulfing, hammer/pin rejection, or strong trend-direction close).
 *
 * 2. **11 EMA + VWAP + Camarilla/Traditional Pivot Reaction ("Current Lagne Wala") Scalper (`3m` / `1m` / `5m`):**
 *    - Macro filter: Spot & sloped 11 EMA above VWAP for Calls / below VWAP for Puts
 *      (with automatic MCX Gold/Silver US-session VWAP relaxation after 17:30 IST).
 *    - Sideways chop filter: skips flat 11 EMA or repeated whipsaws across the 11 EMA.
 *    - Room-to-Move filter: blocks entries directly into an opposing Pivot/PDH/PDL wall
 *      (< 12 pts Nifty, < 35 pts BankNifty/Sensex, or < 0.75 ATR).
 *    - Pullback to 11 EMA (or 11 EMA–VWAP pocket) + decisive rejection candle close.
 *    - Partial book (50–70%) at next Pivot / 1:1.5R + 11 EMA trail + 3-Candle Momentum time-stop check.
 */
object OptionScalpEngine {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private const val MIN_BARS = 24

    fun evaluate(
        candles: List<Candle>,
        symbol: String,
        segment: MarketSegment,
        timeframe: Timeframe = Timeframe.M3
    ): OptionScalpAnalysis {
        if (candles.size < MIN_BARS) return OptionScalpAnalysis.EMPTY

        val n = candles.size
        val closes = DoubleArray(n) { candles[it].close }
        val ema9 = computeEma(closes, 9)
        val ema11 = computeEma(closes, 11)
        val ema21 = computeEma(closes, 21)
        val rsi5 = computeRsi(closes, 5)
        val vwap = computeSessionVwap(candles, segment)
        val atr14 = computeAtr(candles, 14)
        val volSma20 = computeVolumeSma(candles, 20)
        val pivots = computeDailyPivots(candles, segment)

        val norm = normalizeSymbol(symbol)
        val isMcxBullion = segment == MarketSegment.MCX && ("GOLD" in norm || "SILVER" in norm)
        val minRoomPoints = minRoomToPivotWall(norm, atr14.lastOrNull() ?: 1.0)

        val signals = mutableListOf<OptionScalpSignal>()
        var lastVwapRsiSignalIdx = -10
        var lastEma11SignalIdx = -10

        val startIdx = max(21, n - 40)
        for (i in startIdx until n) {
            val c = candles[i]
            val prev = candles[i - 1]
            val range = (c.high - c.low).coerceAtLeast(1e-6)
            val body = abs(c.close - c.open)
            val lowerWick = min(c.open, c.close) - c.low
            val upperWick = c.high - max(c.open, c.close)
            val atr = atr14[i].coerceAtLeast(range * 0.6).coerceAtLeast(c.close * 0.0005)
            val relVol = if (volSma20[i] > 0.0) c.volume / volSma20[i] else 1.0

            val bullishCandle = c.close > c.open
            val bearishCandle = c.close < c.open
            val closePos = (c.close - c.low) / range
            val isBullEngulfing = bullishCandle && prev.close < prev.open &&
                c.close >= prev.open && c.open <= prev.close * 1.001
            val isBearEngulfing = bearishCandle && prev.close > prev.open &&
                c.close <= prev.open && c.open >= prev.close * 0.999
            val isBullRejection = bullishCandle && (
                isBullEngulfing ||
                    (lowerWick >= body * 0.9 && closePos >= 0.62) ||
                    (body >= range * 0.45 && closePos >= 0.70)
                )
            val isBearRejection = bearishCandle && (
                isBearEngulfing ||
                    (upperWick >= body * 0.9 && closePos <= 0.38) ||
                    (body >= range * 0.45 && closePos <= 0.30)
                )

            val localTime = Instant.ofEpochMilli(c.timestamp.toEpochMilli()).atZone(IST).toLocalTime()
            val mcxEveningBypass = isMcxBullion && !localTime.isBefore(LocalTime.of(17, 30))

            // ── MODEL 1: VWAP + 9/21 EMA + RSI(5) Option Scalper ──────────────────────────────
            if (i - lastVwapRsiSignalIdx >= 3) {
                val vwapChoppy = countCrosses(candles, vwap, i, lookback = 6) >= 3
                if (!vwapChoppy) {
                    val ema9Slope = ema9[i] - ema9[i - 1]
                    val ema21Slope = ema21[i] - ema21[i - 2]
                    val recentMinRsi = min(rsi5[i - 1], min(rsi5[max(0, i - 2)], rsi5[i]))
                    val recentMaxRsi = max(rsi5[i - 1], max(rsi5[max(0, i - 2)], rsi5[i]))
                    val touchTol = max(atr * 0.35, c.close * 0.0008)

                    // Bullish Call Scalp
                    val bullTrend = c.close > vwap[i] && ema9[i] > ema21[i] && ema9Slope > 0.0 && ema21Slope >= 0.0
                    val bullPullback = min(c.low, prev.low) <= max(ema9[i], ema21[i]) + touchTol &&
                        c.close >= ema9[i] - touchTol * 0.35 &&
                        c.close > vwap[i]
                    val bullRsiCurl = recentMinRsi <= 42.0 && rsi5[i] > rsi5[i - 1] + 1.2

                    // Bearish Put Scalp
                    val bearTrend = c.close < vwap[i] && ema9[i] < ema21[i] && ema9Slope < 0.0 && ema21Slope <= 0.0
                    val bearPullback = max(c.high, prev.high) >= min(ema9[i], ema21[i]) - touchTol &&
                        c.close <= ema9[i] + touchTol * 0.35 &&
                        c.close < vwap[i]
                    val bearRsiCurl = recentMaxRsi >= 58.0 && rsi5[i] < rsi5[i - 1] - 1.2

                    val dir = when {
                        bullTrend && bullPullback && bullRsiCurl && isBullRejection -> +1
                        bearTrend && bearPullback && bearRsiCurl && isBearRejection -> -1
                        else -> 0
                    }

                    if (dir != 0) {
                        val isLong = dir > 0
                        val rawSl = if (isLong) {
                            min(min(c.low, prev.low), min(ema21[i], vwap[i])) - atr * 0.15
                        } else {
                            max(max(c.high, prev.high), max(ema21[i], vwap[i])) + atr * 0.15
                        }
                        val (sl, risk) = clampScalpStop(c.close, rawSl, dir, atr, tightMultiplier = 1.65)
                        val wall = if (isLong) pivots?.nearestResistanceAbove(c.close) else pivots?.nearestSupportBelow(c.close)
                        val room = wall?.let { abs(it.second - c.close) }
                        val t1 = if (isLong) c.close + risk * 1.5 else max(0.05, c.close - risk * 1.5)
                        val t2 = if (isLong) c.close + risk * 2.2 else max(0.05, c.close - risk * 2.2)
                        val t3 = if (isLong) c.close + risk * 3.0 else max(0.05, c.close - risk * 3.0)

                        val (barsSince, brokeOut, timeStopHit) = evaluateThreeCandleRule(candles, i, dir)
                        val exhaustion = detectExhaustionWarning(candles, rsi5, i, dir, pivots)

                        var conf = 70
                        if ((isLong && recentMinRsi <= 30.0) || (!isLong && recentMaxRsi >= 70.0)) conf += 7
                        if ((isLong && isBullEngulfing) || (!isLong && isBearEngulfing)) conf += 6
                        if (relVol >= 1.35) conf += 5
                        if (min(c.low, prev.low) <= vwap[i] + touchTol && isLong) conf += 4
                        if (max(c.high, prev.high) >= vwap[i] - touchTol && !isLong) conf += 4
                        if (exhaustion != null) conf -= 6

                        val sideWord = if (isLong) "CALL BUY" else "PUT BUY"
                        val rsiDipLabel = if (isLong) {
                            "RSI(5) dipped ${String.format(Locale.US, "%.0f", recentMinRsi)}→${String.format(Locale.US, "%.0f", rsi5[i])}"
                        } else {
                            "RSI(5) peaked ${String.format(Locale.US, "%.0f", recentMaxRsi)}→${String.format(Locale.US, "%.0f", rsi5[i])}"
                        }
                        val reasons = buildList {
                            add("VWAP + 9/21 EMA aligned ${if (isLong) "bullish" else "bearish"} (non-choppy tape)")
                            add("$rsiDipLabel curling ${if (isLong) "up" else "down"} off 9/21 EMA pullback")
                            add(
                                when {
                                    isLong && isBullEngulfing -> "Bullish engulfing confirmation (Vol ${String.format(Locale.US, "%.1fx", relVol)})"
                                    !isLong && isBearEngulfing -> "Bearish engulfing confirmation (Vol ${String.format(Locale.US, "%.1fx", relVol)})"
                                    else -> "Strong ${if (isLong) "bullish" else "bearish"} rejection candle close (Vol ${String.format(Locale.US, "%.1fx", relVol)})"
                                }
                            )
                            wall?.let { (lbl, lvl) ->
                                add("Next wall: $lbl @ ${formatPrice(lvl)} (${formatPrice(abs(lvl - c.close))} pts room)")
                            }
                            if (timeStopHit) add("⏱ 3-Candle Momentum Rule: no follow-through in 3 bars — exit early before Theta decay")
                            exhaustion?.let { add("⚠ Exhaustion watch: $it") }
                        }

                        signals += OptionScalpSignal(
                            kind = OptionScalpStrategyKind.VWAP_EMA9_21_RSI5,
                            barIndex = i,
                            timestampMillis = c.timestamp.toEpochMilli(),
                            direction = dir,
                            entryPrice = c.close,
                            stopLoss = sl,
                            target1 = t1,
                            target2 = t2,
                            target3 = t3,
                            ema9 = ema9[i],
                            ema11 = ema11[i],
                            ema21 = ema21[i],
                            vwap = vwap[i],
                            rsi5 = rsi5[i],
                            prevRsi5 = rsi5[i - 1],
                            relativeVolume = relVol,
                            reactionZoneLabel = if (abs(c.low - vwap[i]) <= touchTol || abs(c.high - vwap[i]) <= touchTol) "VWAP Bounce" else "9/21 EMA Pocket",
                            nextPivotWallLabel = wall?.first,
                            roomToPivotPoints = room,
                            mcxEveningVwapBypassed = false,
                            exhaustionWarning = exhaustion,
                            barsSinceSignal = barsSince,
                            threeCandleBreakoutConfirmed = brokeOut,
                            threeCandleTimeStopTriggered = timeStopHit,
                            confidenceScore = conf.coerceIn(60, 94),
                            headline = "$sideWord · VWAP + 9/21 EMA + RSI(5) (${timeframe.label})",
                            reasons = reasons
                        )
                        lastVwapRsiSignalIdx = i
                    }
                }
            }

            // ── MODEL 2: 11 EMA + VWAP + Camarilla/Traditional Pivot Reaction Scalper ─────────
            if (i - lastEma11SignalIdx >= 3) {
                val ema11Slope = ema11[i] - ema11[i - 2]
                val ema11SlopedEnough = abs(ema11Slope) >= atr * 0.045
                val ema11Choppy = countCrosses(candles, ema11, i, lookback = 6) >= 3

                if (ema11SlopedEnough && !ema11Choppy) {
                    val touchTol = max(atr * 0.35, c.close * 0.0008)

                    // Rule 1: Macro Filter (VWAP + Sloped 11 EMA; MCX Gold evening relies primarily on 11 EMA + Pivots)
                    val bullMacro = ema11Slope > 0.0 && c.close > ema11[i] &&
                        (mcxEveningBypass || (c.close > vwap[i] && ema11[i] >= vwap[i] - touchTol * 0.25))
                    val bearMacro = ema11Slope < 0.0 && c.close < ema11[i] &&
                        (mcxEveningBypass || (c.close < vwap[i] && ema11[i] <= vwap[i] + touchTol * 0.25))

                    // Rule 3: Pullback to 11 EMA (or pocket between 11 EMA & VWAP) + Rejection close
                    val bullPullback11 = (min(c.low, prev.low) <= ema11[i] + touchTol) &&
                        (mcxEveningBypass || c.close > vwap[i]) &&
                        isBullRejection
                    val bearPullback11 = (max(c.high, prev.high) >= ema11[i] - touchTol) &&
                        (mcxEveningBypass || c.close < vwap[i]) &&
                        isBearRejection

                    val dir = when {
                        bullMacro && bullPullback11 -> +1
                        bearMacro && bearPullback11 -> -1
                        else -> 0
                    }

                    if (dir != 0) {
                        val isLong = dir > 0
                        // Rule 2: Room-to-Move Pivot Filter (skip buying right into an opposing Pivot wall!)
                        val opposingWall = if (isLong) {
                            pivots?.nearestResistanceAbove(c.close)
                        } else {
                            pivots?.nearestSupportBelow(c.close)
                        }
                        val roomPts = opposingWall?.let { abs(it.second - c.close) }
                        val blockedByWall = roomPts != null && roomPts < minRoomPoints

                        if (!blockedByWall) {
                            // Check if wick snapped off a "Current Lagne Wala" key reaction level
                            val reactionZone = findReactionZone(
                                anchorLow = min(c.low, prev.low),
                                anchorHigh = max(c.high, prev.high),
                                isLong = isLong,
                                pivots = pivots,
                                tol = max(atr * 0.55, c.close * 0.0012)
                            )

                            val rawSl = if (isLong) {
                                min(c.low, prev.low) - atr * 0.15
                            } else {
                                max(c.high, prev.high) + atr * 0.15
                            }
                            val (sl, risk) = clampScalpStop(c.close, rawSl, dir, atr, tightMultiplier = 1.90)

                            // Book 50–70% at next Pivot level (if >= 1.2R) or 1:1.5R; trail rest with 11 EMA
                            val defaultT1Dist = risk * 1.5
                            val pivotT1Dist = if (roomPts != null && roomPts in (risk * 1.20)..(risk * 2.15)) {
                                roomPts * 0.96
                            } else {
                                defaultT1Dist
                            }
                            val t1 = if (isLong) c.close + pivotT1Dist else max(0.05, c.close - pivotT1Dist)
                            val t2 = if (isLong) c.close + max(pivotT1Dist + risk * 0.6, risk * 2.0) else max(0.05, c.close - max(pivotT1Dist + risk * 0.6, risk * 2.0))
                            val t3 = if (isLong) c.close + risk * 3.0 else max(0.05, c.close - risk * 3.0)

                            val (barsSince, brokeOut, timeStopHit) = evaluateThreeCandleRule(candles, i, dir)
                            val exhaustion = detectExhaustionWarning(candles, rsi5, i, dir, pivots)

                            var conf = 72
                            if (reactionZone != null) conf += 8
                            if (relVol >= 1.35) conf += 5
                            if ((isLong && isBullEngulfing) || (!isLong && isBearEngulfing)) conf += 5
                            if (roomPts != null && roomPts >= minRoomPoints * 2.0) conf += 4
                            if (exhaustion != null) conf -= 5

                            val sideWord = if (isLong) "CALL BUY" else "PUT BUY"
                            val macroText = if (mcxEveningBypass) {
                                "MCX evening session (>5:30 PM IST): sloped 11 EMA + Pivots active (morning VWAP bypassed)"
                            } else {
                                "Macro aligned: Spot & rising/falling 11 EMA ${if (isLong) "above" else "below"} Session VWAP"
                            }
                            val reasons = buildList {
                                add(macroText)
                                if (reactionZone != null) {
                                    add("⚡ Reaction Zone snap off $reactionZone + 11 EMA rejection close")
                                } else {
                                    add("Clean pullback into sloped 11 EMA with rejection candle close")
                                }
                                if (opposingWall != null && roomPts != null) {
                                    add("Clear room to ${opposingWall.first} (${formatPrice(roomPts)} pts ahead — book 50–70% into pivot)")
                                }
                                add("Trail remaining lots until full ${timeframe.label} candle closes beyond 11 EMA")
                                if (timeStopHit) add("⏱ 3-Candle Momentum Rule: flat for 3 bars — exit at cost before Theta decay")
                                exhaustion?.let { add("⚠ Exhaustion watch: $it") }
                            }

                            signals += OptionScalpSignal(
                                kind = OptionScalpStrategyKind.EMA11_PIVOT_REACTION,
                                barIndex = i,
                                timestampMillis = c.timestamp.toEpochMilli(),
                                direction = dir,
                                entryPrice = c.close,
                                stopLoss = sl,
                                target1 = t1,
                                target2 = t2,
                                target3 = t3,
                                ema9 = ema9[i],
                                ema11 = ema11[i],
                                ema21 = ema21[i],
                                vwap = vwap[i],
                                rsi5 = rsi5[i],
                                prevRsi5 = rsi5[i - 1],
                                relativeVolume = relVol,
                                reactionZoneLabel = reactionZone ?: "11 EMA Pullback",
                                nextPivotWallLabel = opposingWall?.first,
                                roomToPivotPoints = roomPts,
                                mcxEveningVwapBypassed = mcxEveningBypass,
                                exhaustionWarning = exhaustion,
                                barsSinceSignal = barsSince,
                                threeCandleBreakoutConfirmed = brokeOut,
                                threeCandleTimeStopTriggered = timeStopHit,
                                confidenceScore = conf.coerceIn(62, 95),
                                headline = "$sideWord · 11 EMA + Pivot Reaction (${timeframe.label})",
                                reasons = reasons
                            )
                            lastEma11SignalIdx = i
                        }
                    }
                }
            }
        }

        return OptionScalpAnalysis(
            signals = signals,
            pivots = pivots,
            latestEma9 = ema9.lastOrNull(),
            latestEma11 = ema11.lastOrNull(),
            latestEma21 = ema21.lastOrNull(),
            latestVwap = vwap.lastOrNull(),
            latestRsi5 = rsi5.lastOrNull()
        )
    }

    /**
     * Builds the December 2026 contract-accurate Option Scalping execution & risk plan for [symbol].
     * Enforces current Nifty (Lot 65, Tuesday expiry + 1:30 PM rollover rule), Bank Nifty (Lot 30, Monthly),
     * Sensex (Lot 20, Thursday expiry, 1-ITM LIMIT ONLY), and MCX Gold/GoldM (5m evening US session),
     * while seamlessly falling back to [FootprintOptionStrikeMapper] for all other indices, stocks, crypto & FX.
     */
    fun buildContractPlan(
        symbol: String,
        segment: MarketSegment,
        spotPrice: Double,
        spotStopLoss: Double,
        isLong: Boolean,
        strategyKind: OptionScalpStrategyKind,
        nowMillis: Long = System.currentTimeMillis()
    ): OptionScalpContractPlan? {
        if (!spotPrice.isFinite() || spotPrice <= 0.0) return null
        val norm = normalizeSymbol(symbol)
        val zoned = Instant.ofEpochMilli(nowMillis).atZone(IST)
        val localTime = zoned.toLocalTime()
        val dow = zoned.dayOfWeek
        val optionType = if (isLong) "CE" else "PE"
        val spotSl = abs(spotPrice - spotStopLoss).coerceAtLeast(1.0)

        return when {
            "BANKNIFTY" in norm || "NIFTYBANK" in norm -> {
                val step = 100.0
                val atm = nearestStrike(spotPrice, step)
                val itm = firstItmStrike(spotPrice, step, isLong)
                val isScalpAtm = strategyKind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5
                val primary = if (isScalpAtm) atm else itm
                val secondary = if (isScalpAtm) itm else atm
                val delta = if (isScalpAtm) 0.50 else 0.60
                val optSl = (spotSl * delta).coerceIn(18.0, 35.0)
                val optT1 = (optSl * 1.5).coerceAtLeast(25.0)
                val optT2 = (optSl * 2.0).coerceAtLeast(38.0)
                val lotSize = 30
                OptionScalpContractPlan(
                    underlying = "BANKNIFTY",
                    contractLabel = "${FootprintOptionPlan.formatStrike(primary)} $optionType",
                    secondaryContractLabel = "${FootprintOptionPlan.formatStrike(secondary)} $optionType",
                    strikeDistanceLabel = if (isScalpAtm) "ATM / 1 ITM" else "1 ITM / ATM",
                    estimatedDelta = delta,
                    lotSize = lotSize,
                    expiryRule = "Monthly Expiry (Lot 30)",
                    recommendedTimeframe = "3m (avoid 1m wick hunts)",
                    spotStopPoints = spotSl,
                    optionStopPoints = optSl,
                    optionTarget1Points = optT1,
                    optionTarget2Points = optT2,
                    estimatedRiskPerLotInr = optSl * lotSize,
                    limitOrderOnly = false,
                    expiryRolloverWarning = null,
                    dualChartCheck = "Confirm Option Premium Chart holds above its own 11 EMA & VWAP before buying.",
                    trailAndTimeStopRule = "Book 50–70% at +${optT1.roundToInt()} pts · trail rest on 3m 11 EMA close · 3-candle time-stop."
                )
            }

            "NIFTY" in norm && "FINNIFTY" !in norm && "MIDCP" !in norm && "NXT" !in norm -> {
                val step = 50.0
                val atm = nearestStrike(spotPrice, step)
                val itm = firstItmStrike(spotPrice, step, isLong)
                val isScalpAtm = strategyKind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5
                val primary = if (isScalpAtm) atm else atm
                val secondary = itm
                val delta = if (isScalpAtm) 0.50 else 0.55
                val optSl = if (isScalpAtm) (spotSl * delta).coerceIn(5.0, 10.0) else (spotSl * delta).coerceIn(8.0, 14.0)
                val optT1 = if (isScalpAtm) (optSl * 1.6).coerceIn(8.0, 14.0) else (optSl * 1.5).coerceAtLeast(12.0)
                val optT2 = (optSl * 2.2).coerceAtLeast(18.0)
                val lotSize = 65
                val tuesdayAfternoon = dow == DayOfWeek.TUESDAY && !localTime.isBefore(LocalTime.of(13, 30))
                OptionScalpContractPlan(
                    underlying = "NIFTY",
                    contractLabel = "${FootprintOptionPlan.formatStrike(primary)} $optionType",
                    secondaryContractLabel = "${FootprintOptionPlan.formatStrike(secondary)} $optionType",
                    strikeDistanceLabel = "ATM / 1 ITM",
                    estimatedDelta = delta,
                    lotSize = lotSize,
                    expiryRule = "Tuesday Weekly Expiry (Lot 65)",
                    recommendedTimeframe = if (isScalpAtm) "1m / 3m" else "3m (5m S/R structure)",
                    spotStopPoints = spotSl,
                    optionStopPoints = optSl,
                    optionTarget1Points = optT1,
                    optionTarget2Points = optT2,
                    estimatedRiskPerLotInr = optSl * lotSize,
                    limitOrderOnly = false,
                    expiryRolloverWarning = if (tuesdayAfternoon) {
                        "Tuesday expiry after 1:30 PM IST — switch to NEXT WEEK's expiry to avoid gamma crush & rapid decay"
                    } else null,
                    dualChartCheck = "Confirm Nifty Option Chart holds above its own 11 EMA & VWAP + check OI/PCR.",
                    trailAndTimeStopRule = "Target +${optT1.roundToInt()}–${optT2.roundToInt()} pts · SL ~${optSl.roundToInt()} pts (₹${(optSl * lotSize).roundToInt()}/lot) · exit if flat 3 bars."
                )
            }

            "SENSEX" in norm && "SENSEX50" !in norm -> {
                val step = 100.0
                val atm = nearestStrike(spotPrice, step)
                val itm = firstItmStrike(spotPrice, step, isLong)
                val delta = 0.60
                val optSl = (spotSl * delta).coerceIn(18.0, 32.0)
                val optT1 = (optSl * 1.5).coerceAtLeast(25.0)
                val optT2 = (optSl * 2.0).coerceAtLeast(36.0)
                val lotSize = 20
                val thursdayAfternoon = dow == DayOfWeek.THURSDAY && !localTime.isBefore(LocalTime.of(13, 30))
                OptionScalpContractPlan(
                    underlying = "SENSEX",
                    contractLabel = "${FootprintOptionPlan.formatStrike(itm)} $optionType",
                    secondaryContractLabel = "${FootprintOptionPlan.formatStrike(atm)} $optionType",
                    strikeDistanceLabel = "1 ITM (Limit Only)",
                    estimatedDelta = delta,
                    lotSize = lotSize,
                    expiryRule = "Thursday Weekly Expiry (Lot 20)",
                    recommendedTimeframe = "3m (avoid 1m wick hunts)",
                    spotStopPoints = spotSl,
                    optionStopPoints = optSl,
                    optionTarget1Points = optT1,
                    optionTarget2Points = optT2,
                    estimatedRiskPerLotInr = optSl * lotSize,
                    limitOrderOnly = true,
                    expiryRolloverWarning = if (thursdayAfternoon) {
                        "Thursday Sensex expiry PM — avoid holding naked option buys through sideways consolidation"
                    } else {
                        "LIMIT ORDERS ONLY near bid/ask midpoint — Sensex carries wider spreads"
                    },
                    dualChartCheck = "Confirm Sensex Option Chart holds above its 11 EMA & VWAP + OI/PCR check.",
                    trailAndTimeStopRule = "Book 50–70% into next Pivot (+${optT1.roundToInt()} pts) · trail rest on 3m 11 EMA close."
                )
            }

            segment == MarketSegment.MCX && "GOLD" in norm -> {
                val step = 100.0
                val atm = nearestStrike(spotPrice, step)
                val delta = 0.50
                val optSl = (spotSl * delta).coerceAtLeast(15.0)
                val optT1 = optSl * 1.5
                val optT2 = optSl * 2.2
                val inUsSession = !localTime.isBefore(LocalTime.of(17, 30)) && !localTime.isAfter(LocalTime.of(21, 30))
                OptionScalpContractPlan(
                    underlying = "GOLDM",
                    contractLabel = "${FootprintOptionPlan.formatStrike(atm)} $optionType (Gold Mini)",
                    secondaryContractLabel = "GOLDM FUT (100g)",
                    strikeDistanceLabel = "ATM Gold Mini",
                    estimatedDelta = delta,
                    lotSize = 10, // ₹10 per ₹1 move on 100g Gold Mini contract
                    expiryRule = "Monthly Expiry (Gold 1kg / GoldM 100g)",
                    recommendedTimeframe = "5m (US Session 17:30–21:30 IST)",
                    spotStopPoints = spotSl,
                    optionStopPoints = optSl,
                    optionTarget1Points = optT1,
                    optionTarget2Points = optT2,
                    estimatedRiskPerLotInr = optSl * 10.0,
                    limitOrderOnly = true,
                    expiryRolloverWarning = if (!inUsSession) {
                        "Outside peak US COMEX session (5:30–9:30 PM IST) — spreads widen; prefer GoldM Futures"
                    } else {
                        "Evening US session: rely on 5m 11 EMA + Camarilla/Traditional Pivots instead of morning VWAP"
                    },
                    dualChartCheck = "Verify GoldM Option bid-ask spread before entry; use GoldM Futures if spread is wide.",
                    trailAndTimeStopRule = "Book 50–70% at next Pivot · trail remaining lots on 5m 11 EMA close."
                )
            }

            else -> {
                // Delegate cleanly to universal FootprintOptionStrikeMapper for FINNIFTY, MIDCPNIFTY,
                // BANKEX, MCX Crude/NatGas, F&O stocks, Cash equities, Crypto & Forex!
                val fp = FootprintOptionStrikeMapper.mapSignalToOption(
                    symbol = symbol,
                    segment = segment,
                    spotOrFuturesPrice = spotPrice,
                    futuresStopLoss = spotStopLoss,
                    isLong = isLong,
                    style = if (strategyKind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5) {
                        FootprintOptionStyle.SCALP
                    } else {
                        FootprintOptionStyle.SNIPER
                    },
                    nowMillis = nowMillis
                ) ?: return null
                OptionScalpContractPlan(
                    underlying = fp.underlying,
                    contractLabel = fp.primaryContractLabel,
                    secondaryContractLabel = fp.secondaryContractLabel,
                    strikeDistanceLabel = fp.strikeDistanceLabel,
                    estimatedDelta = fp.estimatedDelta,
                    lotSize = 1,
                    expiryRule = fp.regime.label,
                    recommendedTimeframe = if (strategyKind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5) "1m / 3m" else "3m / 5m",
                    spotStopPoints = fp.futuresStopPoints,
                    optionStopPoints = fp.expectedOptionLossPoints,
                    optionTarget1Points = fp.expectedOptionLossPoints * 1.5,
                    optionTarget2Points = fp.expectedOptionLossPoints * 2.2,
                    estimatedRiskPerLotInr = null,
                    limitOrderOnly = fp.limitOrderOnly,
                    expiryRolloverWarning = fp.liquidityWarning,
                    dualChartCheck = fp.alternateInstrumentNote ?: "Confirm execution chart holds above its 11 EMA before entry.",
                    trailAndTimeStopRule = "Book 50–70% at 1:1.5R · trail rest on 11 EMA close · exit if flat 3 candles.",
                    unitLabel = fp.unitLabel
                )
            }
        }
    }

    internal fun computeDailyPivots(candles: List<Candle>, segment: MarketSegment): ScalpPivotLevels? {
        if (candles.size < 6) return null
        val zone = SessionCalendar.zoneFor(segment)
        val latestDate = candles.last().timestamp.atZone(zone).toLocalDate()
        val priorDayBars = candles.filter { it.timestamp.atZone(zone).toLocalDate().isBefore(latestDate) }
            .let { before ->
                val lastPriorDate = before.lastOrNull()?.timestamp?.atZone(zone)?.toLocalDate() ?: return@let emptyList()
                before.filter { it.timestamp.atZone(zone).toLocalDate() == lastPriorDate }
            }
        val todayBars = candles.filter { it.timestamp.atZone(zone).toLocalDate() == latestDate }

        val (refHigh, refLow, refClose, isPrior) = if (priorDayBars.size >= 2) {
            Quad(
                priorDayBars.maxOf { it.high },
                priorDayBars.minOf { it.low },
                priorDayBars.last().close,
                true
            )
        } else {
            val split = (candles.size / 2).coerceAtLeast(3)
            val prefix = candles.subList(0, split)
            Quad(
                prefix.maxOf { it.high },
                prefix.minOf { it.low },
                prefix.last().close,
                false
            )
        }

        val range = (refHigh - refLow).coerceAtLeast(1e-6)
        val pivot = (refHigh + refLow + refClose) / 3.0
        val r1 = 2.0 * pivot - refLow
        val s1 = 2.0 * pivot - refHigh
        val r2 = pivot + range
        val s2 = pivot - range

        val camR3 = refClose + range * (1.1 / 4.0)
        val camR4 = refClose + range * (1.1 / 2.0)
        val camS3 = refClose - range * (1.1 / 4.0)
        val camS4 = refClose - range * (1.1 / 2.0)

        // Opening range = first 15 minutes of today's session.
        val orBars = if (todayBars.isNotEmpty()) {
            val openMs = todayBars.first().timestamp.toEpochMilli()
            todayBars.filter { it.timestamp.toEpochMilli() - openMs < 15L * 60_000L }
        } else emptyList()

        return ScalpPivotLevels(
            pivot = pivot,
            r1 = r1,
            r2 = r2,
            s1 = s1,
            s2 = s2,
            camR3 = camR3,
            camR4 = camR4,
            camS3 = camS3,
            camS4 = camS4,
            pdh = refHigh,
            pdl = refLow,
            orHigh = orBars.maxOfOrNull { it.high },
            orLow = orBars.minOfOrNull { it.low },
            isPriorSession = isPrior
        )
    }

    private fun minRoomToPivotWall(normSymbol: String, atr: Double): Double = when {
        "BANKNIFTY" in normSymbol || "NIFTYBANK" in normSymbol ||
            ("SENSEX" in normSymbol && "SENSEX50" !in normSymbol) || "BANKEX" in normSymbol ->
            max(30.0, atr * 0.70)
        "NIFTY" in normSymbol && "MIDCP" !in normSymbol ->
            max(12.0, atr * 0.70)
        else -> atr * 0.75
    }

    private fun findReactionZone(
        anchorLow: Double,
        anchorHigh: Double,
        isLong: Boolean,
        pivots: ScalpPivotLevels?,
        tol: Double
    ): String? {
        if (pivots == null) return null
        val anchor = if (isLong) anchorLow else anchorHigh
        return pivots.allKeyLevels()
            .filter { abs(it.second - anchor) <= tol }
            .minByOrNull { abs(it.second - anchor) }
            ?.first
    }

    private fun evaluateThreeCandleRule(
        candles: List<Candle>,
        signalIdx: Int,
        direction: Int
    ): Triple<Int, Boolean, Boolean> {
        val barsSince = (candles.lastIndex - signalIdx).coerceAtLeast(0)
        if (barsSince == 0) return Triple(0, false, false)
        val sig = candles[signalIdx]
        val endIdx = min(candles.lastIndex, signalIdx + 3)
        var brokeOut = false
        for (j in (signalIdx + 1)..endIdx) {
            if (direction > 0 && candles[j].high > sig.high) {
                brokeOut = true
                break
            }
            if (direction < 0 && candles[j].low < sig.low) {
                brokeOut = true
                break
            }
        }
        val timeStopTriggered = barsSince >= 3 && !brokeOut
        return Triple(barsSince, brokeOut, timeStopTriggered)
    }

    private fun detectExhaustionWarning(
        candles: List<Candle>,
        rsi5: DoubleArray,
        idx: Int,
        direction: Int,
        pivots: ScalpPivotLevels?
    ): String? {
        val c = candles[idx]
        val range = (c.high - c.low).coerceAtLeast(1e-6)
        val bodyRatio = abs(c.close - c.open) / range
        if (bodyRatio < 0.14) {
            return "Indecision Doji near key level — tighten stop"
        }
        if (idx >= 4) {
            if (direction > 0 && c.high > candles[idx - 3].high && rsi5[idx] < rsi5[idx - 3] - 8.0 && rsi5[idx] > 72.0) {
                return "Short-term RSI(5) bearish divergence near high"
            }
            if (direction < 0 && c.low < candles[idx - 3].low && rsi5[idx] > rsi5[idx - 3] + 8.0 && rsi5[idx] < 28.0) {
                return "Short-term RSI(5) bullish divergence near low"
            }
        }
        if (pivots != null) {
            val nearExtreme = if (direction > 0) abs(pivots.pdh - c.close) / c.close < 0.0005
            else abs(c.close - pivots.pdl) / c.close < 0.0005
            if (nearExtreme) return "At prior day extreme — book partials quickly"
        }
        return null
    }

    private fun countCrosses(candles: List<Candle>, line: DoubleArray, endIdx: Int, lookback: Int): Int {
        val start = max(1, endIdx - lookback + 1)
        var crosses = 0
        for (k in start..endIdx) {
            val prevDiff = candles[k - 1].close - line[k - 1]
            val currDiff = candles[k].close - line[k]
            if ((prevDiff > 0.0 && currDiff < 0.0) || (prevDiff < 0.0 && currDiff > 0.0)) {
                crosses++
            }
        }
        return crosses
    }

    private fun clampScalpStop(
        entry: Double,
        rawStop: Double,
        direction: Int,
        atr: Double,
        tightMultiplier: Double
    ): Pair<Double, Double> {
        val minRisk = max(atr * 0.45, entry * 0.0008)
        val maxRisk = max(atr * tightMultiplier, minRisk * 1.4)
        val rawDist = if (direction > 0) entry - rawStop else rawStop - entry
        val risk = rawDist.coerceIn(minRisk, maxRisk)
        val sl = if (direction > 0) entry - risk else entry + risk
        return sl to risk
    }

    internal fun computeEma(values: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(values.size)
        if (values.isEmpty()) return out
        val k = 2.0 / (period + 1).toDouble()
        out[0] = values[0]
        for (i in 1 until values.size) {
            out[i] = values[i] * k + out[i - 1] * (1.0 - k)
        }
        return out
    }

    internal fun computeRsi(closes: DoubleArray, period: Int): DoubleArray {
        val out = DoubleArray(closes.size) { 50.0 }
        if (closes.size <= period) return out
        var avgGain = 0.0
        var avgLoss = 0.0
        for (i in 1..period) {
            val diff = closes[i] - closes[i - 1]
            if (diff > 0.0) avgGain += diff else avgLoss -= diff
        }
        avgGain /= period.toDouble()
        avgLoss /= period.toDouble()
        out[period] = rsiFromAvg(avgGain, avgLoss)
        for (i in (period + 1) until closes.size) {
            val diff = closes[i] - closes[i - 1]
            val gain = if (diff > 0.0) diff else 0.0
            val loss = if (diff < 0.0) -diff else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period.toDouble()
            avgLoss = (avgLoss * (period - 1) + loss) / period.toDouble()
            out[i] = rsiFromAvg(avgGain, avgLoss)
        }
        return out
    }

    private fun rsiFromAvg(avgGain: Double, avgLoss: Double): Double {
        if (avgLoss <= 1e-9) return if (avgGain <= 1e-9) 50.0 else 100.0
        val rs = avgGain / avgLoss
        return 100.0 - (100.0 / (1.0 + rs))
    }

    private fun computeSessionVwap(candles: List<Candle>, segment: MarketSegment): DoubleArray {
        val out = DoubleArray(candles.size)
        val zone = SessionCalendar.zoneFor(segment)
        var currentDay = candles.first().timestamp.atZone(zone).toLocalDate()
        var cumPv = 0.0
        var cumVol = 0.0
        for (i in candles.indices) {
            val c = candles[i]
            val day = c.timestamp.atZone(zone).toLocalDate()
            if (day != currentDay) {
                currentDay = day
                cumPv = 0.0
                cumVol = 0.0
            }
            val typical = (c.high + c.low + c.close) / 3.0
            val vol = c.volume.coerceAtLeast(1.0)
            cumPv += typical * vol
            cumVol += vol
            out[i] = if (cumVol > 0.0) cumPv / cumVol else c.close
        }
        return out
    }

    private fun computeAtr(candles: List<Candle>, period: Int): DoubleArray {
        val out = DoubleArray(candles.size)
        var prev = 0.0
        for (i in candles.indices) {
            val c = candles[i]
            val tr = if (i == 0) {
                c.high - c.low
            } else {
                val pc = candles[i - 1].close
                max(c.high - c.low, max(abs(c.high - pc), abs(c.low - pc)))
            }
            prev = when {
                i == 0 -> tr
                i < period -> (prev * i + tr) / (i + 1)
                else -> (prev * (period - 1) + tr) / period.toDouble()
            }
            out[i] = prev
        }
        return out
    }

    private fun computeVolumeSma(candles: List<Candle>, period: Int): DoubleArray {
        val out = DoubleArray(candles.size)
        var sum = 0.0
        for (i in candles.indices) {
            sum += candles[i].volume.coerceAtLeast(0.0)
            if (i >= period) sum -= candles[i - period].volume.coerceAtLeast(0.0)
            out[i] = sum / min(i + 1, period).toDouble()
        }
        return out
    }

    private fun nearestStrike(price: Double, step: Double): Double =
        (price / step).roundToInt().toDouble() * step

    private fun firstItmStrike(price: Double, step: Double, isLong: Boolean): Double {
        val floorStrike = floor(price / step) * step
        val ceilStrike = if (abs(price - floorStrike) < 1e-6) floorStrike else floorStrike + step
        return if (isLong) {
            if (price - floorStrike >= step * 0.60) floorStrike else floorStrike - step
        } else {
            if (ceilStrike - price >= step * 0.40) ceilStrike else ceilStrike + step
        }
    }

    private fun normalizeSymbol(symbol: String): String =
        symbol.trim().uppercase(Locale.US)
            .removePrefix("NSE:").removePrefix("BSE:").removePrefix("MCX:")
            .removePrefix("NFO:").removePrefix("BFO:")
            .replace(" ", "")

    private fun formatPrice(v: Double): String = when {
        abs(v) >= 100.0 -> String.format(Locale.US, "%,.1f", v)
        abs(v) >= 1.0 -> String.format(Locale.US, "%.2f", v)
        else -> String.format(Locale.US, "%.4f", v)
    }

    private data class Quad(val h: Double, val l: Double, val c: Double, val isPrior: Boolean)
}

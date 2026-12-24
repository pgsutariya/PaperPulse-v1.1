package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/** Price source for VWAP calculation. OHLC4 matches the video's default for smoother gap response. */
enum class VwapPriceSource(val label: String) {
    OHLC4("OHLC4"),
    HLC3("HLC3");

    fun priceOf(c: Candle): Double = when (this) {
        OHLC4 -> (c.open + c.high + c.low + c.close) / 4.0
        HLC3 -> (c.high + c.low + c.close) / 3.0
    }
}

/**
 * Anchor reset mode for VWAP bands across all 9 asset categories:
 * NSE, BSE, Indices, Stocks, Options, Futures, MCX, Crypto, Forex.
 */
enum class VwapAnchorMode(val label: String) {
    SESSION("Session"),
    WEEKLY("Weekly"),
    EVENT_MCX_US_1700("MCX US 17:00"),
    CRYPTO_UTC_0000("UTC 00:00"),
    FX_LONDON_NY("FX Session")
}

/** User-configurable settings for the Multi-Asset VWAP Bands Pro indicator. */
data class VwapBandsConfig(
    val showBand1: Boolean = true,
    val showBand2: Boolean = true,
    val showBand3: Boolean = true,
    val showWeekly: Boolean = false,
    val showSignals: Boolean = true,
    val showMcxUsAnchor: Boolean = true,
    val priceSource: VwapPriceSource = VwapPriceSource.OHLC4,
    val mult1: Double = 1.0,
    val mult2: Double = 2.0,
    val mult3: Double = 3.0,
    val minBreakoutRvol: Double = 1.5,
    val maxPullbackRvol: Double = 1.15,
    val minBreakoutBodyRatio: Double = 0.55,
    val pullbackTouchToleranceSd: Double = 0.15,
    val maxPullbackBars: Int = 6,
    val minRewardToRisk: Double = 1.15,
    val skipOpeningMinutes: Int = 30
)

/** Intraday regime classification derived from ATR-normalized VWAP slope and band expansion. */
enum class VwapMarketRegime(val label: String, val shortLabel: String) {
    OPENING_NOISE("Opening Settlement", "OPEN"),
    BALANCED_RANGE("Balanced Range", "RANGE"),
    TREND_UP("Trend Up", "TREND ↑"),
    TREND_DOWN("Trend Down", "TREND ↓"),
    COMPRESSION("Band Squeeze", "SQUEEZE")
}

/** Actionable signal kinds plotted directly on the chart. */
enum class VwapSignalKind(
    val label: String,
    val chartTag: String,
    val isLong: Boolean
) {
    PULLBACK_BUY("±1 SD Pullback Long", "+1SD", true),
    PULLBACK_SELL("±1 SD Pullback Short", "-1SD", false),
    FADE_LONG("±2 SD Rejection Long", "REJ↑", true),
    FADE_SHORT("±2 SD Rejection Short", "REJ↓", false),
    SQUEEZE_LONG("OI Unwind Squeeze Long", "SQZ↑", true),
    SQUEEZE_SHORT("OI Unwind Squeeze Short", "SQZ↓", false)
}

/** Automated alert conditions matching the Pine Script v6 indicator alertcondition() set. */
enum class VwapAlertKind(val shortLabel: String, val isBullish: Boolean) {
    TOUCH_UPPER_2SD("+2SD TOUCH", false),
    TOUCH_LOWER_2SD("-2SD TOUCH", true),
    BREAKOUT_UPPER_1SD("+1SD BO", true),
    BREAKDOWN_LOWER_1SD("-1SD BD", false),
    REJECT_UPPER_2SD("+2SD REJ", false),
    REJECT_LOWER_2SD("-2SD REJ", true)
}

/** A single VWAP band alert event emitted on a closed candle. */
data class VwapAlertEvent(
    val index: Int,
    val timestampMillis: Long,
    val kind: VwapAlertKind,
    val price: Double,
    val bandLevel: Double,
    val message: String
)

/** A single verified, non-lookahead VWAP signal marker with full risk framing. */
data class VwapSignalMarker(
    val index: Int,
    val timestampMillis: Long,
    val kind: VwapSignalKind,
    val price: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val rrToT1: Double,
    val confidenceScore: Int,
    val rvol: Double,
    val regime: VwapMarketRegime,
    val reason: String
) {
    val riskPoints: Double get() = abs(price - stopLoss)
}

/** Complete output produced by [MultiAssetVwapBandsEngine.compute]. */
data class MultiAssetVwapSnapshot(
    val sessionBands: List<VwapPoint?> = emptyList(),
    val weeklyBands: List<Double?> = emptyList(),
    val eventAnchorBands: List<VwapPoint?> = emptyList(),
    val signals: List<VwapSignalMarker> = emptyList(),
    val isPercentageFallback: Boolean = false,
    val currentRegime: VwapMarketRegime = VwapMarketRegime.OPENING_NOISE,
    val currentRvol: Double = 0.0,
    val vwapSlopeAtrNormalized: Double = 0.0,
    val openingRangeHigh: Double? = null,
    val openingRangeLow: Double? = null,
    val anchorLabel: String = "Session",
    val primeWindowLabel: String = "",
    val latestSignal: VwapSignalMarker? = null,
    val alertEvents: List<VwapAlertEvent> = emptyList(),
    val latestAlert: VwapAlertEvent? = null,
    val tickSize: Double = 0.05,
    val currencySymbol: String = "₹",
    val activeAnchorMode: VwapAnchorMode = VwapAnchorMode.SESSION
) {
    val lastVwap: VwapPoint? get() = sessionBands.lastOrNull()
    val hasData: Boolean get() = sessionBands.any { it != null }
}

/**
 * Numerically stable online Weighted Welford VWAP accumulator for live WebSocket ticks and
 * deterministic batch replays.
 *
 * Fixes two critical bugs present in naive implementations:
 * 1. **Mid-day cumulative volume dump:** First tick with an exchange cumulative volume (`cumVol`)
 *    when the accumulator has zero prior ticks seeds `lastExchangeCumVolume` and produces `ΔV = 0`
 *    (unless explicitly flagged `isFirstTickOfSession = true`), preventing a giant bogus spike.
 * 2. **Epoch/window-based resets:** Compares explicit session window keys instead of
 *    `tickDate.isAfter(currentSessionDate)`, so same-day **MCX 17:00 IST US-session anchors**,
 *    **Crypto 00:00 UTC**, **US 09:30 ET**, and **FX London/NY opens** reset cleanly without drift.
 */
class WelfordVwapAccumulator {
    private var currentWindowKey: Long = Long.MIN_VALUE
    private var lastExchangeCumVolume: Long? = null
    private var cumVolume: Double = 0.0
    private var mean: Double = 0.0
    private var m2: Double = 0.0
    private var sampleCount: Int = 0
    private var eqMean: Double = 0.0
    private var eqM2: Double = 0.0

    val totalVolume: Double get() = cumVolume
    val hasVolume: Boolean get() = cumVolume > 0.0

    fun reset(windowKey: Long = Long.MIN_VALUE) {
        currentWindowKey = windowKey
        lastExchangeCumVolume = null
        cumVolume = 0.0
        mean = 0.0
        m2 = 0.0
        sampleCount = 0
        eqMean = 0.0
        eqM2 = 0.0
    }

    /**
     * Ingests a trade/quote tick using exchange-reported cumulative session volume.
     *
     * On a mid-day cold start (`lastExchangeCumVolume == null` and `!isFirstTickOfSession`),
     * records the baseline cumulative volume and returns `ΔV = 0` to avoid injecting the entire
     * prior session volume onto a single price tick.
     */
    fun addCumulativeTick(
        windowKey: Long,
        price: Double,
        exchangeCumVolume: Long,
        isFirstTickOfSession: Boolean = false
    ): VwapPoint? {
        if (windowKey != currentWindowKey) {
            reset(windowKey)
        }
        val prevCum = lastExchangeCumVolume
        val deltaVol: Long = when {
            prevCum == null -> {
                lastExchangeCumVolume = exchangeCumVolume
                if (isFirstTickOfSession) exchangeCumVolume.coerceAtLeast(0L) else 0L
            }
            exchangeCumVolume < prevCum -> {
                // Exchange reset its counter mid-stream (e.g., new session boundary).
                lastExchangeCumVolume = exchangeCumVolume
                exchangeCumVolume.coerceAtLeast(0L)
            }
            else -> {
                lastExchangeCumVolume = exchangeCumVolume
                exchangeCumVolume - prevCum
            }
        }
        return addDelta(windowKey, price, deltaVol.toDouble())
    }

    /** Ingests a bar or incremental trade volume (`ΔV >= 0`). */
    fun addDelta(windowKey: Long, price: Double, deltaVolume: Double): VwapPoint? {
        if (!price.isFinite() || price <= 0.0) return snapshot()
        if (windowKey != currentWindowKey) {
            reset(windowKey)
        }
        val v = deltaVolume.coerceAtLeast(0.0)
        if (v > 0.0) {
            cumVolume += v
            val delta = price - mean
            mean += (v / cumVolume) * delta
            val delta2 = price - mean
            m2 += v * delta * delta2
        }
        sampleCount++
        val eqDelta = price - eqMean
        eqMean += eqDelta / sampleCount
        eqM2 += eqDelta * (price - eqMean)
        return snapshot()
    }

    fun snapshot(): VwapPoint? {
        if (sampleCount == 0 && cumVolume <= 0.0) return null
        return if (cumVolume > 0.0) {
            VwapPoint(mean, sqrt((m2 / cumVolume).coerceAtLeast(0.0)))
        } else {
            VwapPoint(eqMean, sqrt((eqM2 / sampleCount).coerceAtLeast(0.0)))
        }
    }
}

/**
 * Multi-Asset VWAP Bands Pro Engine (±1 SD, ±2 SD, ±3 SD + Weekly + MCX 17:00 US Anchor + Signals).
 *
 * Covers all 9 asset categories: NSE, BSE, Indices, Stocks, Options, Futures, MCX, Crypto, Forex.
 *
 * Design highlights:
 * - Weighted Welford online variance eliminates catastrophic cancellation on high-price instruments.
 * - Zero-volume instruments (spot NSE/BSE indices, decentralized FX) automatically switch to
 *   fixed percentage bands (±0.25%, ±0.50%, ±0.75%, or ATR-scaled) flagged via `isPercentageFallback`.
 * - Epoch/window-based anchor keys accurately reset NSE/BSE (09:15 IST), MCX (09:00 IST + optional
 *   17:00 IST US-session anchor), US Stocks (09:30 ET), Crypto (00:00 UTC), and FX London/NY opens.
 * - Zero bar-close lookahead: signals evaluate strictly on closed candle properties and historical
 *   rolling baselines (`RVOL`, `ATR`, `ORH/ORL`).
 */
object MultiAssetVwapBandsEngine {

    private const val PERCENT_FALLBACK_STEP = 0.0025 // 0.25% -> ±1σ=0.25%, ±2σ=0.50%, ±3σ=0.75%
    private const val MIN_SLOPE_ATR_TREND = 0.045
    private const val MAX_SLOPE_ATR_RANGE = 0.032
    private const val MAX_SLOPE_LOOKBACK_BARS = 5

    private data class PullbackState(
        var direction: Int = 0, // +1 long, -1 short, 0 idle
        var breakoutBar: Int = -1,
        var breakoutExtreme: Double = 0.0,
        var breakoutStopRef: Double = 0.0,
        var touchedBand1: Boolean = false,
        var pullbackExtreme: Double = 0.0,
        var fired: Boolean = false
    ) {
        fun reset() {
            direction = 0
            breakoutBar = -1
            breakoutExtreme = 0.0
            breakoutStopRef = 0.0
            touchedBand1 = false
            pullbackExtreme = 0.0
            fired = false
        }
    }

    fun compute(
        candles: List<Candle>,
        timeframe: Timeframe,
        segment: MarketSegment?,
        config: VwapBandsConfig = VwapBandsConfig(),
        symbol: String = ""
    ): MultiAssetVwapSnapshot {
        val tick = tickSizeFor(segment, symbol)
        val currency = segment?.currencySymbol ?: "₹"
        val anchorMode = defaultAnchorMode(segment)
        val anchorLabel = anchorLabelFor(segment, timeframe)
        val primeWindowLabel = primeWindowLabelFor(segment)

        if (candles.isEmpty()) {
            return MultiAssetVwapSnapshot(
                anchorLabel = anchorLabel,
                primeWindowLabel = primeWindowLabel,
                tickSize = tick,
                currencySymbol = currency,
                activeAnchorMode = anchorMode
            )
        }

        val resetEachSession = timeframe.isIntraday
        val atr14 = TechnicalIndicators.atr(candles, 14)
        val volSma20 = AdvancedIndicators.volumeSma(candles, 20)
        val sessionAcc = WelfordVwapAccumulator()
        val weeklyAcc = WelfordVwapAccumulator()
        val eventAcc = WelfordVwapAccumulator()

        val rawSessionPoints = ArrayList<VwapPoint?>(candles.size)
        val sessionKeys = LongArray(candles.size)
        val eventKeys = LongArray(candles.size)
        val weeklyPoints = ArrayList<Double?>(candles.size)
        val eventPoints = ArrayList<VwapPoint?>(candles.size)

        var totalSessionVolume = 0.0
        var lastSessionKey = Long.MIN_VALUE
        var lastEventKey = Long.MIN_VALUE

        for (i in candles.indices) {
            val c = candles[i]
            val ts = c.timestamp.toEpochMilli()
            val price = config.priceSource.priceOf(c)
            val vol = c.volume.coerceAtLeast(0.0)
            totalSessionVolume += vol

            val sKey = if (resetEachSession) sessionWindowKey(ts, segment) else 0L
            sessionKeys[i] = sKey
            if (sKey != lastSessionKey) {
                lastSessionKey = sKey
                sessionAcc.reset(sKey)
            }
            rawSessionPoints.add(sessionAcc.addDelta(sKey, price, vol))

            val wKey = weekWindowKey(ts, segment)
            weeklyPoints.add(weeklyAcc.addDelta(wKey, price, vol)?.vwap)

            if (segment == MarketSegment.MCX && config.showMcxUsAnchor && timeframe.isIntraday) {
                val eKey = mcxEventWindowKey(ts)
                eventKeys[i] = eKey
                if (eKey != lastEventKey) {
                    lastEventKey = eKey
                    eventAcc.reset(eKey)
                }
                eventPoints.add(if (eKey > 0L) eventAcc.addDelta(eKey, price, vol) else null)
            } else {
                eventKeys[i] = 0L
                eventPoints.add(null)
            }
        }

        val isPercentageFallback = totalSessionVolume <= 0.0
        val sessionBands: List<VwapPoint?> = if (isPercentageFallback) {
            rawSessionPoints.mapIndexed { idx, pt ->
                if (pt == null) return@mapIndexed null
                val atr = atr14.getOrNull(idx)
                val fallbackSd = if (atr != null && atr.isFinite() && atr > 0.0) {
                    // Use ATR-scaled dispersion for zero-volume spot indices & decentralized FX.
                    max(pt.vwap * PERCENT_FALLBACK_STEP, atr * 0.85)
                } else {
                    pt.vwap * PERCENT_FALLBACK_STEP
                }
                VwapPoint(pt.vwap, fallbackSd)
            }
        } else {
            // Ensure minimum non-degenerate SD on the opening bars so bands stay legible.
            rawSessionPoints.mapIndexed { idx, pt ->
                if (pt == null) return@mapIndexed null
                if (pt.stdDev > 0.0) pt else {
                    val atr = atr14.getOrNull(idx)
                    val seedSd = if (atr != null && atr.isFinite() && atr > 0.0) {
                        atr * 0.35
                    } else {
                        pt.vwap * 0.0005
                    }
                    VwapPoint(pt.vwap, seedSd)
                }
            }
        }

        val eventBands: List<VwapPoint?> = if (isPercentageFallback) {
            eventPoints.mapIndexed { idx, pt ->
                if (pt == null) return@mapIndexed null
                val atr = atr14.getOrNull(idx)
                val sd = if (atr != null && atr.isFinite() && atr > 0.0) {
                    max(pt.vwap * PERCENT_FALLBACK_STEP, atr * 0.85)
                } else {
                    pt.vwap * PERCENT_FALLBACK_STEP
                }
                VwapPoint(pt.vwap, sd)
            }
        } else {
            eventPoints
        }

        val signals = ArrayList<VwapSignalMarker>()
        val alertEvents = ArrayList<VwapAlertEvent>()
        var currentRegime = VwapMarketRegime.OPENING_NOISE
        var currentSlopeAtr = 0.0
        var currentRvol = 1.0
        var orh: Double? = null
        var orl: Double? = null

        val pbState = PullbackState()
        var lastFadeBar = -100
        var sessionStartIdx = 0
        var activeSessionKey = Long.MIN_VALUE
        var activeMcxPhase = 0L // 0 = morning, 1 = US 17:00 IST
        var openingHigh = Double.NEGATIVE_INFINITY
        var openingLow = Double.POSITIVE_INFINITY

        val skipBars = openingSkipBars(timeframe, config.skipOpeningMinutes)

        for (i in candles.indices) {
            val c = candles[i]
            val ts = c.timestamp.toEpochMilli()
            val sKey = sessionKeys[i]
            val mcxPhase = if (segment == MarketSegment.MCX) eventKeys[i] else 0L

            if (sKey != activeSessionKey) {
                activeSessionKey = sKey
                activeMcxPhase = mcxPhase
                sessionStartIdx = i
                openingHigh = c.high
                openingLow = c.low
                pbState.reset()
                lastFadeBar = -100
            } else if (segment == MarketSegment.MCX && mcxPhase != activeMcxPhase) {
                // Re-anchor Opening Range and pullback state at MCX 17:00 IST US-session open.
                activeMcxPhase = mcxPhase
                pbState.reset()
                if (mcxPhase > 0L) {
                    sessionStartIdx = i
                    openingHigh = c.high
                    openingLow = c.low
                }
            }

            val barsSinceAnchor = i - sessionStartIdx
            if (barsSinceAnchor < skipBars) {
                openingHigh = max(openingHigh, c.high)
                openingLow = min(openingLow, c.low)
            }

            val band = sessionBands[i] ?: continue
            val atr = atr14.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 }
                ?: max(band.stdDev * 0.5, c.close * 0.001)
            val prevVolMa = if (i > 0) volSma20.getOrNull(i - 1) else null
            val rvol = when {
                isPercentageFallback -> 1.0
                prevVolMa != null && prevVolMa > 0.0 -> (c.volume / prevVolMa).coerceIn(0.0, 20.0)
                else -> 1.0
            }

            val slopeLookbackIdx = max(sessionStartIdx, i - MAX_SLOPE_LOOKBACK_BARS)
            val slopeBaseVwap = sessionBands[slopeLookbackIdx]?.vwap ?: band.vwap
            val barsDelta = max(1, i - slopeLookbackIdx)
            val slopeAtrNorm = (band.vwap - slopeBaseVwap) / (atr * barsDelta)

            val bandWidthPct = if (band.vwap > 0.0) (band.stdDev * 2.0 / band.vwap) * 100.0 else 0.0
            val avgPrevBandWidthPct = if (barsSinceAnchor >= skipBars + 4) {
                var sum = 0.0
                var n = 0
                val startK = max(sessionStartIdx + skipBars, i - 15)
                for (k in startK until i) {
                    val bp = sessionBands[k] ?: continue
                    if (bp.vwap > 0.0) {
                        sum += (bp.stdDev * 2.0 / bp.vwap) * 100.0
                        n++
                    }
                }
                if (n > 0) sum / n else bandWidthPct
            } else {
                bandWidthPct
            }

            val regime = classifyRegime(
                barsSinceAnchor = barsSinceAnchor,
                skipBars = skipBars,
                slopeAtrNorm = slopeAtrNorm,
                bandWidthPct = bandWidthPct,
                avgBandWidthPct = avgPrevBandWidthPct,
                isIntraday = timeframe.isIntraday
            )

            currentRegime = regime
            currentSlopeAtr = slopeAtrNorm
            currentRvol = rvol
            orh = if (openingHigh.isFinite()) openingHigh else null
            orl = if (openingLow.isFinite()) openingLow else null

            if (!config.showSignals || i < 2 || barsSinceAnchor < skipBars) continue

            val upper1 = band.upper(config.mult1)
            val lower1 = band.lower(config.mult1)
            val upper2 = band.upper(config.mult2)
            val lower2 = band.lower(config.mult2)
            val upper3 = band.upper(config.mult3)
            val lower3 = band.lower(config.mult3)

            // Emit alert events for fresh ±1 SD breakouts/breakdowns and ±2 SD band touches.
            var emittedBoUpThisBar = false
            var emittedBdDownThisBar = false
            run {
                val prevC = candles[i - 1]
                val prevB = sessionBands[i - 1]
                if (prevB != null) {
                    val prevU1 = prevB.upper(config.mult1)
                    val prevL1 = prevB.lower(config.mult1)
                    val prevU2 = prevB.upper(config.mult2)
                    val prevL2 = prevB.lower(config.mult2)
                    if (c.close > upper1 && prevC.close <= prevU1) {
                        alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.BREAKOUT_UPPER_1SD, c.close, upper1, "Close broke above +1 SD"))
                        emittedBoUpThisBar = true
                    }
                    if (c.close < lower1 && prevC.close >= prevL1) {
                        alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.BREAKDOWN_LOWER_1SD, c.close, lower1, "Close broke below -1 SD"))
                        emittedBdDownThisBar = true
                    }
                    if (c.high >= upper2 && prevC.high < prevU2) {
                        alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.TOUCH_UPPER_2SD, c.high, upper2, "Price touched +2 SD band"))
                    }
                    if (c.low <= lower2 && prevC.low > prevL2) {
                        alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.TOUCH_LOWER_2SD, c.low, lower2, "Price touched -2 SD band"))
                    }
                }
            }

            // Reset duplicate-signal lock once price mean-reverts back across central VWAP.
            if (pbState.fired) {
                val crossedVwap = (pbState.direction > 0 && c.close < band.vwap) ||
                    (pbState.direction < 0 && c.close > band.vwap)
                if (crossedVwap) pbState.reset()
            }

            val range = max(c.high - c.low, tick)
            val bodyRatio = abs(c.close - c.open) / range
            val inPrimeWindow = !timeframe.isIntraday || isInPrimeBreakoutWindow(ts, segment)

            // ------------------------------------------------------------------
            // Signal 1: 3-Stage ±1 SD Breakout + Quiet First Pullback
            // ------------------------------------------------------------------
            if (!pbState.fired) {
                val prevBand = sessionBands[i - 1]
                val prevClose = candles[i - 1].close
                val prevUpper1 = prevBand?.upper(config.mult1) ?: upper1
                val prevLower1 = prevBand?.lower(config.mult1) ?: lower1

                val volOkForBreakout = isPercentageFallback || rvol >= config.minBreakoutRvol
                val slopeUp = slopeAtrNorm >= MIN_SLOPE_ATR_TREND
                val slopeDown = slopeAtrNorm <= -MIN_SLOPE_ATR_TREND

                val clearsOrh = orh == null || c.close > orh
                val clearsOrl = orl == null || c.close < orl

                // Stage 1: Loud breakout outside ±1 SD with body conviction & angled VWAP
                if (pbState.direction == 0 && inPrimeWindow && volOkForBreakout && bodyRatio >= config.minBreakoutBodyRatio) {
                    val freshBreakUp = c.close > upper1 && prevClose <= prevUpper1 * 1.0005 && slopeUp && clearsOrh
                    val freshBreakDown = c.close < lower1 && prevClose >= prevLower1 * 0.9995 && slopeDown && clearsOrl
                    if (freshBreakUp) {
                        pbState.direction = 1
                        pbState.breakoutBar = i
                        pbState.breakoutExtreme = c.high
                        pbState.breakoutStopRef = min(c.low, upper1 - 0.35 * band.stdDev)
                        pbState.touchedBand1 = false
                        pbState.pullbackExtreme = c.low
                        if (!emittedBoUpThisBar) {
                            alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.BREAKOUT_UPPER_1SD, c.close, upper1, "Loud breakout above +1 SD"))
                        }
                    } else if (freshBreakDown) {
                        pbState.direction = -1
                        pbState.breakoutBar = i
                        pbState.breakoutExtreme = c.low
                        pbState.breakoutStopRef = max(c.high, lower1 + 0.35 * band.stdDev)
                        pbState.touchedBand1 = false
                        pbState.pullbackExtreme = c.high
                        if (!emittedBdDownThisBar) {
                            alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.BREAKDOWN_LOWER_1SD, c.close, lower1, "Loud breakdown below -1 SD"))
                        }
                    }
                } else if (pbState.direction != 0) {
                    val age = i - pbState.breakoutBar
                    val invalidated = age > config.maxPullbackBars ||
                        (pbState.direction > 0 && c.close < band.vwap) ||
                        (pbState.direction < 0 && c.close > band.vwap)

                    if (invalidated) {
                        pbState.reset()
                    } else if (age >= 1) {
                        val tol = config.pullbackTouchToleranceSd * band.stdDev
                        val quietPullback = isPercentageFallback || rvol <= config.maxPullbackRvol

                        if (pbState.direction > 0) {
                            val touchesU1 = c.low <= upper1 + tol && c.low >= band.vwap
                            if (touchesU1 && quietPullback) {
                                pbState.pullbackExtreme = if (!pbState.touchedBand1) c.low else min(pbState.pullbackExtreme, c.low)
                                pbState.touchedBand1 = true
                            } else if (pbState.touchedBand1) {
                                pbState.pullbackExtreme = min(pbState.pullbackExtreme, c.low)
                            }

                            // Stage 3: Rejection close back outside +1 SD (bullish candle)
                            if (pbState.touchedBand1 && c.close > upper1 && c.close >= c.open) {
                                val entry = roundToTick(c.close, tick)
                                val rawSl = min(pbState.pullbackExtreme, upper1 - 0.15 * band.stdDev) - tick
                                val sl = roundToTick(rawSl, tick)
                                val t2 = roundToTick(max(upper3, upper2 + band.stdDev), tick)
                                val risk = entry - sl
                                val rr = if (risk > 0.0) (upper2 - entry) / risk else 0.0

                                if (entry > sl && rr >= config.minRewardToRisk * 0.75) {
                                    val confidence = scorePullback(rvol, slopeAtrNorm, bodyRatio, isPercentageFallback)
                                    signals.add(
                                        VwapSignalMarker(
                                            index = i,
                                            timestampMillis = ts,
                                            kind = VwapSignalKind.PULLBACK_BUY,
                                            price = entry,
                                            stopLoss = sl,
                                            target1 = roundToTick(upper2, tick),
                                            target2 = t2,
                                            rrToT1 = rr,
                                            confidenceScore = confidence,
                                            rvol = rvol,
                                            regime = regime,
                                            reason = "Loud +1 SD breakout + quiet first pullback bounce"
                                        )
                                    )
                                    pbState.fired = true
                                } else {
                                    pbState.reset()
                                }
                            }
                        } else {
                            val touchesL1 = c.high >= lower1 - tol && c.high <= band.vwap
                            if (touchesL1 && quietPullback) {
                                pbState.pullbackExtreme = if (!pbState.touchedBand1) c.high else max(pbState.pullbackExtreme, c.high)
                                pbState.touchedBand1 = true
                            } else if (pbState.touchedBand1) {
                                pbState.pullbackExtreme = max(pbState.pullbackExtreme, c.high)
                            }

                            // Stage 3: Rejection close back outside -1 SD (bearish candle)
                            if (pbState.touchedBand1 && c.close < lower1 && c.close <= c.open) {
                                val entry = roundToTick(c.close, tick)
                                val rawSl = max(pbState.pullbackExtreme, lower1 + 0.15 * band.stdDev) + tick
                                val sl = roundToTick(rawSl, tick)
                                val t2 = roundToTick(min(lower3, lower2 - band.stdDev), tick)
                                val risk = sl - entry
                                val rr = if (risk > 0.0) (entry - lower2) / risk else 0.0

                                if (entry < sl && rr >= config.minRewardToRisk * 0.75) {
                                    val confidence = scorePullback(rvol, abs(slopeAtrNorm), bodyRatio, isPercentageFallback)
                                    signals.add(
                                        VwapSignalMarker(
                                            index = i,
                                            timestampMillis = ts,
                                            kind = VwapSignalKind.PULLBACK_SELL,
                                            price = entry,
                                            stopLoss = sl,
                                            target1 = roundToTick(lower2, tick),
                                            target2 = t2,
                                            rrToT1 = rr,
                                            confidenceScore = confidence,
                                            rvol = rvol,
                                            regime = regime,
                                            reason = "Loud -1 SD breakout + quiet first pullback rejection"
                                        )
                                    )
                                    pbState.fired = true
                                } else {
                                    pbState.reset()
                                }
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------------------------
            // Signal 2: ±2 SD / ±3 SD Mean-Reversion Fade (BALANCED_RANGE only!)
            // Never fades strong trend days / steep bandwalks.
            // ------------------------------------------------------------------
            val canFade = regime == VwapMarketRegime.BALANCED_RANGE &&
                (i - lastFadeBar) >= 5 &&
                (isPercentageFallback || rvol <= 1.35)

            if (canFade) {
                val touchedUpperOuter = c.high >= upper2 || candles[i - 1].high >= upper2
                val touchedLowerOuter = c.low <= lower2 || candles[i - 1].low <= lower2
                val closeInsideUpper = c.close < upper2 && c.close < c.open &&
                    (candles[i - 1].high >= upper2 || c.high >= upper2)
                val closeInsideLower = c.close > lower2 && c.close > c.open &&
                    (candles[i - 1].low <= lower2 || c.low <= lower2)

                if (touchedUpperOuter && closeInsideUpper && c.close > band.vwap) {
                    val isExtreme3 = c.high >= upper3 || candles[i - 1].high >= upper3
                    val entry = roundToTick(c.close, tick)
                    val slRef = max(c.high, candles[i - 1].high)
                    val slBand = if (isExtreme3) band.upper(config.mult3 + 0.25) else band.upper(config.mult2 + 0.25)
                    val sl = roundToTick(max(slRef, slBand), tick)
                    val risk = sl - entry
                    val t1 = roundToTick(band.vwap, tick)
                    val t2 = roundToTick(lower1, tick)
                    val rr = if (risk > 0.0) (entry - t1) / risk else 0.0
                    if (entry < sl && rr >= config.minRewardToRisk) {
                        val tag = if (isExtreme3) "±3 SD" else "±2 SD"
                        signals.add(
                            VwapSignalMarker(
                                index = i,
                                timestampMillis = ts,
                                kind = VwapSignalKind.FADE_SHORT,
                                price = entry,
                                stopLoss = sl,
                                target1 = t1,
                                target2 = t2,
                                rrToT1 = rr,
                                confidenceScore = (64 + (if (isExtreme3) 14 else 0) + (rr * 8).toInt()).coerceIn(55, 92),
                                rvol = rvol,
                                regime = regime,
                                reason = "$tag range fade back toward VWAP"
                            )
                        )
                        alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.REJECT_UPPER_2SD, entry, upper2, "$tag bearish rejection close inside upper band"))
                        lastFadeBar = i
                    }
                } else if (touchedLowerOuter && closeInsideLower && c.close < band.vwap) {
                    val isExtreme3 = c.low <= lower3 || candles[i - 1].low <= lower3
                    val entry = roundToTick(c.close, tick)
                    val slRef = min(c.low, candles[i - 1].low)
                    val slBand = if (isExtreme3) band.lower(config.mult3 + 0.25) else band.lower(config.mult2 + 0.25)
                    val sl = roundToTick(min(slRef, slBand), tick)
                    val risk = entry - sl
                    val t1 = roundToTick(band.vwap, tick)
                    val t2 = roundToTick(upper1, tick)
                    val rr = if (risk > 0.0) (t1 - entry) / risk else 0.0
                    if (entry > sl && rr >= config.minRewardToRisk) {
                        val tag = if (isExtreme3) "±3 SD" else "±2 SD"
                        signals.add(
                            VwapSignalMarker(
                                index = i,
                                timestampMillis = ts,
                                kind = VwapSignalKind.FADE_LONG,
                                price = entry,
                                stopLoss = sl,
                                target1 = t1,
                                target2 = t2,
                                rrToT1 = rr,
                                confidenceScore = (64 + (if (isExtreme3) 14 else 0) + (rr * 8).toInt()).coerceIn(55, 92),
                                rvol = rvol,
                                regime = regime,
                                reason = "$tag range fade back toward VWAP"
                            )
                        )
                        alertEvents.add(VwapAlertEvent(i, ts, VwapAlertKind.REJECT_LOWER_2SD, entry, lower2, "$tag bullish rejection close inside lower band"))
                        lastFadeBar = i
                    }
                }
            }
        }

        return MultiAssetVwapSnapshot(
            sessionBands = sessionBands,
            weeklyBands = weeklyPoints,
            eventAnchorBands = eventBands,
            signals = signals,
            isPercentageFallback = isPercentageFallback,
            currentRegime = currentRegime,
            currentRvol = currentRvol,
            vwapSlopeAtrNormalized = currentSlopeAtr,
            openingRangeHigh = orh,
            openingRangeLow = orl,
            anchorLabel = anchorLabel,
            primeWindowLabel = primeWindowLabel,
            latestSignal = signals.lastOrNull(),
            alertEvents = alertEvents,
            latestAlert = alertEvents.lastOrNull(),
            tickSize = tick,
            currencySymbol = currency,
            activeAnchorMode = anchorMode
        )
    }

    /** Epoch-day session key in the segment's native exchange zone. */
    fun sessionWindowKey(timestampMillis: Long, segment: MarketSegment?): Long =
        SessionCalendar.sessionDayKey(timestampMillis, segment)

    /** Monday epoch-day key in the segment's native exchange zone for Weekly VWAP. */
    fun weekWindowKey(timestampMillis: Long, segment: MarketSegment?): Long {
        val zone = SessionCalendar.zoneFor(segment)
        return Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .toEpochDay()
    }

    /**
     * Same-day window key for MCX:
     * - Before 17:00 IST -> `epochDay * 2` (returns `0L` if disabled)
     * - At/after 17:00 IST -> `epochDay * 2 + 1` (fresh US-session anchor!)
     *
     * Fixes the `tickDate.isAfter(currentSessionDate)` bug where same-day 17:00 IST never reset.
     */
    fun mcxEventWindowKey(timestampMillis: Long): Long {
        val zdt = Instant.ofEpochMilli(timestampMillis).atZone(SessionCalendar.IST)
        val usOpen = LocalTime.of(17, 0)
        return if (!zdt.toLocalTime().isBefore(usOpen)) {
            zdt.toLocalDate().toEpochDay() * 2L + 1L
        } else {
            0L
        }
    }

    /**
     * Asset-specific Prime Breakout Windows (avoids mid-day / lunch chop):
     * - NSE / BSE: `09:45–11:30` & `13:30–14:45` IST
     * - MCX: `09:30–11:00` & `17:30–21:00` IST (skips 11:30–16:30 lull!)
     * - US Stocks: `10:00–12:00` & `14:00–15:30` ET
     * - Forex: London (`03:00–06:00` ET) & NY Overlap (`08:00–12:00` ET)
     * - Crypto: 24/7 continuous institutional liquidity
     */
    fun isInPrimeBreakoutWindow(timestampMillis: Long, segment: MarketSegment?): Boolean {
        return when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> {
                val t = Instant.ofEpochMilli(timestampMillis).atZone(SessionCalendar.IST).toLocalTime()
                (!t.isBefore(LocalTime.of(9, 45)) && !t.isAfter(LocalTime.of(11, 30))) ||
                    (!t.isBefore(LocalTime.of(13, 30)) && !t.isAfter(LocalTime.of(14, 45)))
            }
            MarketSegment.MCX -> {
                val t = Instant.ofEpochMilli(timestampMillis).atZone(SessionCalendar.IST).toLocalTime()
                (!t.isBefore(LocalTime.of(9, 30)) && !t.isAfter(LocalTime.of(11, 0))) ||
                    (!t.isBefore(LocalTime.of(17, 30)) && !t.isAfter(LocalTime.of(21, 0)))
            }
            MarketSegment.US_STOCK -> {
                val t = Instant.ofEpochMilli(timestampMillis).atZone(SessionCalendar.NEW_YORK).toLocalTime()
                (!t.isBefore(LocalTime.of(10, 0)) && !t.isAfter(LocalTime.of(12, 0))) ||
                    (!t.isBefore(LocalTime.of(14, 0)) && !t.isAfter(LocalTime.of(15, 30)))
            }
            MarketSegment.FOREX -> {
                val t = Instant.ofEpochMilli(timestampMillis).atZone(SessionCalendar.NEW_YORK).toLocalTime()
                (!t.isBefore(LocalTime.of(3, 0)) && !t.isAfter(LocalTime.of(6, 0))) ||
                    (!t.isBefore(LocalTime.of(8, 0)) && !t.isAfter(LocalTime.of(12, 0)))
            }
            MarketSegment.CRYPTO, null -> true
        }
    }

    fun classifyRegime(
        barsSinceAnchor: Int,
        skipBars: Int,
        slopeAtrNorm: Double,
        bandWidthPct: Double,
        avgBandWidthPct: Double,
        isIntraday: Boolean
    ): VwapMarketRegime {
        if (isIntraday && barsSinceAnchor < skipBars) return VwapMarketRegime.OPENING_NOISE
        if (avgBandWidthPct > 0.0 && bandWidthPct < avgBandWidthPct * 0.65 && abs(slopeAtrNorm) < MIN_SLOPE_ATR_TREND) {
            return VwapMarketRegime.COMPRESSION
        }
        return when {
            slopeAtrNorm >= MIN_SLOPE_ATR_TREND -> VwapMarketRegime.TREND_UP
            slopeAtrNorm <= -MIN_SLOPE_ATR_TREND -> VwapMarketRegime.TREND_DOWN
            else -> VwapMarketRegime.BALANCED_RANGE
        }
    }

    fun tickSizeFor(segment: MarketSegment?, symbol: String = ""): Double {
        val upper = symbol.uppercase(Locale.ROOT)
        return when (segment) {
            MarketSegment.FOREX -> if ("JPY" in upper) 0.01 else 0.0001
            MarketSegment.CRYPTO, MarketSegment.US_STOCK -> 0.01
            MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX, null -> 0.05
        }
    }

    fun roundToTick(price: Double, tick: Double): Double {
        if (!price.isFinite() || tick <= 0.0) return price
        return round(price / tick) * tick
    }

    fun defaultAnchorMode(segment: MarketSegment?): VwapAnchorMode = when (segment) {
        MarketSegment.MCX -> VwapAnchorMode.EVENT_MCX_US_1700
        MarketSegment.CRYPTO -> VwapAnchorMode.CRYPTO_UTC_0000
        MarketSegment.FOREX -> VwapAnchorMode.FX_LONDON_NY
        else -> VwapAnchorMode.SESSION
    }

    private fun openingSkipBars(timeframe: Timeframe, skipMinutes: Int): Int {
        if (!timeframe.isIntraday || skipMinutes <= 0) return 0
        val tfMins = (timeframe.durationMillis / 60_000L).toInt().coerceAtLeast(1)
        return ((skipMinutes + tfMins - 1) / tfMins).coerceIn(1, 12)
    }

    private fun scorePullback(
        rvol: Double,
        absSlopeAtr: Double,
        bodyRatio: Double,
        isFallback: Boolean
    ): Int {
        var score = 58
        if (!isFallback) score += ((rvol - 0.8) * 10.0).toInt().coerceIn(0, 14)
        score += (absSlopeAtr * 180.0).toInt().coerceIn(4, 16)
        score += ((bodyRatio - 0.4) * 20.0).toInt().coerceIn(0, 10)
        return score.coerceIn(55, 95)
    }

    private fun anchorLabelFor(segment: MarketSegment?, timeframe: Timeframe): String {
        if (!timeframe.isIntraday) return "Multi-Day"
        return when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> "09:15 IST"
            MarketSegment.MCX -> "09:00 / 17:00 IST"
            MarketSegment.US_STOCK -> "09:30 ET"
            MarketSegment.FOREX -> "LDN/NY ET"
            MarketSegment.CRYPTO, null -> "00:00 UTC"
        }
    }

    private fun primeWindowLabelFor(segment: MarketSegment?): String = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> "09:45–11:30 & 13:30–14:45 IST"
        MarketSegment.MCX -> "09:30–11:00 & 17:30–21:00 IST"
        MarketSegment.US_STOCK -> "10:00–12:00 & 14:00–15:30 ET"
        MarketSegment.FOREX -> "03:00–06:00 & 08:00–12:00 ET"
        MarketSegment.CRYPTO, null -> "24/7 Continuous"
    }
}

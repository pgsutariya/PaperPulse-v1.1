package com.example.domain.analysis

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class VolatilityRegime(val label: String) {
    EXPANSION("Expansion (High Vol)"),
    NORMAL("Normal Regime"),
    COMPRESSION("Compression (Low Vol)")
}

enum class RenkoConviction(val label: String) {
    HIGH("High (ADX + EMA Confirmed)"),
    MEDIUM("Moderate"),
    CHOP_FILTERED("Filtered (Low ADX Chop)")
}

enum class RenkoPriceSource(val label: String) {
    CLOSE("Close"),
    HLC3("HLC/3 (Wick)")
}

data class RenkoBrick(
    val index: Int,
    val open: Double,
    val close: Double,
    val isUp: Boolean,
    val brickSize: Double,
    val timestampMillis: Long
)

data class RenkoSupertrendSignal(
    val index: Int,
    val isBullish: Boolean,
    val price: Double,
    val trailLevel: Double,
    val adx: Double?,
    val emaAligned: Boolean,
    val brickSize: Double,
    val adaptiveFactor: Double,
    val conviction: RenkoConviction,
    val supertrendConfluent: Boolean = true,
    val supertrendLevel: Double? = null
)

data class AiRenkoConfig(
    val brickSizeMultiplier: Double = 0.50, // ATR(14) * mult (default 0.50, range 0.20..2.50)
    val atrSensitivity: Double = 3.0,       // Supertrend ATR multiplier (default 3.0, range 1.2..4.5)
    val atrPeriod: Int = 14,                // ATR period (default 14)
    val adaptiveMode: Boolean = true,
    val fixedBrickSize: Double? = null,     // Optional fixed-point brick size override / fallback
    val priceSource: RenkoPriceSource = RenkoPriceSource.CLOSE,
    val ignoreFormingLastBar: Boolean = false
)

data class AiRenkoSupertrendSnapshot(
    val bullLine: List<Double?> = emptyList(),
    val bearLine: List<Double?> = emptyList(),
    val renkoCloses: List<Double> = emptyList(),
    val adx14: List<Double?> = emptyList(),
    val signals: List<RenkoSupertrendSignal> = emptyList(),
    val currentBullish: Boolean = true,
    val currentTrail: Double? = null,
    val currentBrickSize: Double = 0.0,
    val currentFactor: Double = 3.0,
    val currentAdx: Double? = null,
    val volatilityRatio: Double = 1.0,
    val volatilityRegime: VolatilityRegime = VolatilityRegime.NORMAL,
    val isChoppyMarket: Boolean = false,
    val emaAligned: Boolean = false,
    val totalBricksFormed: Int = 0,
    val appliedConfig: AiRenkoConfig = AiRenkoConfig(),
    val bricks: List<RenkoBrick> = emptyList(),
    val supertrendLine: List<Double?> = emptyList(),
    val supertrendBullish: Boolean = true,
    val supertrendConfluent: Boolean = true
)

/**
 * AI Renko Supertrend Indicator (Institutional Renko Engine).
 *
 * Implements:
 * 1. ATR(14) * mult (default 0.50) brick sizing with fixed-point brick fallback (`fixedBrickSize`).
 * 2. Strict 2-brick reversal rule (1-brick continuation, >= 2-brick adverse move required to flip).
 * 3. No-repaint forming-bar protection (`ignoreFormingLastBar` / `hasFormingLastBar`).
 * 4. Standard Supertrend(ATR 14, mult 3.0) confluence gating and reporting.
 * 5. Selectable wick/price source mode: `CLOSE` vs `HLC3` (`(H + L + C) / 3`).
 */
object AiRenkoSupertrendEngine {

    private const val ADX_TREND_THRESHOLD = 18.0
    private const val ADX_STRONG_THRESHOLD = 23.0
    private const val EPS_FACTOR = 1e-9

    fun compute(
        candles: List<Candle>,
        ema21: List<Double?> = emptyList(),
        ema50: List<Double?> = emptyList(),
        config: AiRenkoConfig = AiRenkoConfig(),
        hasFormingLastBar: Boolean = config.ignoreFormingLastBar
    ): AiRenkoSupertrendSnapshot {
        val n = candles.size
        val safeBrickMult = config.brickSizeMultiplier.coerceIn(0.20, 2.50)
        val safeSensitivity = config.atrSensitivity.coerceIn(1.2, 4.5)
        val safeAtrPeriod = config.atrPeriod.coerceIn(5, 30)
        val safeFixedBrick = config.fixedBrickSize?.takeIf { it.isFinite() && it > 0.0 }
        val effectiveConfig = config.copy(
            brickSizeMultiplier = safeBrickMult,
            atrSensitivity = safeSensitivity,
            atrPeriod = safeAtrPeriod,
            fixedBrickSize = safeFixedBrick
        )
        if (n == 0) return AiRenkoSupertrendSnapshot(appliedConfig = effectiveConfig)

        val closedCount = if (hasFormingLastBar) (n - 1).coerceAtLeast(0) else n
        if (closedCount == 0) return AiRenkoSupertrendSnapshot(appliedConfig = effectiveConfig)

        // Compute indicators strictly over closed candles so a ticking forming bar cannot repaint
        // ATR, ADX, Renko bricks, or Supertrend bands.
        val closedCandles = if (closedCount == n) candles else candles.subList(0, closedCount)
        val atrFast = TechnicalIndicators.atr(closedCandles, 7)
        val atrMain = TechnicalIndicators.atr(closedCandles, safeAtrPeriod)
        val atrSlow = TechnicalIndicators.atr(closedCandles, 21)
        val adxClosed = computeAdx(closedCandles, 14)

        val bullLine = MutableList<Double?>(n) { null }
        val bearLine = MutableList<Double?>(n) { null }
        val supertrendLine = MutableList<Double?>(n) { null }
        val renkoCloses = MutableList(n) { sourcePrice(closedCandles[0], effectiveConfig.priceSource) }
        val adxSeries = MutableList<Double?>(n) { idx ->
            if (idx < closedCount) adxClosed.getOrNull(idx) else adxClosed.lastOrNull()
        }
        val bricks = mutableListOf<RenkoBrick>()
        val signals = mutableListOf<RenkoSupertrendSignal>()

        // Seed Renko anchor from first closed bar using the configured price source (CLOSE or HLC3)
        var renkoAnchor = sourcePrice(closedCandles[0], effectiveConfig.priceSource)
        var renkoDir = 0 // 0 = undecided until first brick, +1 = UP, -1 = DOWN

        // Blended AI Renko trail state
        var finalUpper = Double.NaN
        var finalLower = Double.NaN
        var isBullish = true

        // Standard Supertrend(ATR 14, mult 3.0) state for confluence
        var stUpper = Double.NaN
        var stLower = Double.NaN
        var stBullish = true

        var runningTrSum = 0.0
        var latestBrickSize = safeFixedBrick
            ?: ((closedCandles[0].high - closedCandles[0].low) * safeBrickMult)
                .coerceAtLeast(abs(closedCandles[0].close) * 0.0005)
        var latestFactor = safeSensitivity
        var latestVolRatio = 1.0

        for (i in 0 until closedCount) {
            val c = closedCandles[i]
            val prev = if (i > 0) closedCandles[i - 1] else c
            val trueRange = max(
                c.high - c.low,
                max(abs(c.high - prev.close), abs(c.low - prev.close))
            ).coerceAtLeast(abs(c.close) * 0.001)
            runningTrSum += trueRange
            val fallbackAtr = runningTrSum / (i + 1)

            val fast = atrFast.getOrNull(i)
            val mainAtrRaw = atrMain.getOrNull(i)
            val midAtr = mainAtrRaw ?: fallbackAtr
            val slow = atrSlow.getOrNull(i) ?: midAtr

            val volRatio = if (fast != null && slow > 1e-9) {
                (fast / slow).coerceIn(0.6, 1.8)
            } else {
                1.0
            }
            latestVolRatio = volRatio

            // Brick sizing: fixed-point override/fallback, else ATR(14) * mult (optionally volatility-scaled)
            val volScale = if (effectiveConfig.adaptiveMode) volRatio.coerceIn(0.70, 1.45) else 1.0
            val brickSize = resolveBrickSize(
                candle = c,
                atrMainValue = mainAtrRaw,
                fallbackAtr = fallbackAtr,
                volScale = volScale,
                config = effectiveConfig
            )
            latestBrickSize = brickSize

            // Adaptive factor around configured atrSensitivity (default 3.0)
            val adaptiveFactor = if (effectiveConfig.adaptiveMode) {
                (safeSensitivity * (0.85 + 0.30 * volRatio)).coerceIn(1.0, 5.5)
            } else {
                safeSensitivity
            }
            latestFactor = adaptiveFactor

            // Renko brick update with strict 2-brick reversal rule
            val price = sourcePrice(c, effectiveConfig.priceSource)
            val diff = price - renkoAnchor
            val eps = brickSize * EPS_FACTOR
            val tsMillis = c.timestamp.toEpochMilli()

            when (renkoDir) {
                0 -> {
                    if (diff + eps >= brickSize) {
                        val steps = ((diff + eps) / brickSize).toInt().coerceAtLeast(1)
                        repeat(steps) {
                            val nextClose = renkoAnchor + brickSize
                            bricks += RenkoBrick(
                                index = i,
                                open = renkoAnchor,
                                close = nextClose,
                                isUp = true,
                                brickSize = brickSize,
                                timestampMillis = tsMillis
                            )
                            renkoAnchor = nextClose
                        }
                        renkoDir = 1
                    } else if (-diff + eps >= brickSize) {
                        val steps = ((-diff + eps) / brickSize).toInt().coerceAtLeast(1)
                        repeat(steps) {
                            val nextClose = renkoAnchor - brickSize
                            bricks += RenkoBrick(
                                index = i,
                                open = renkoAnchor,
                                close = nextClose,
                                isUp = false,
                                brickSize = brickSize,
                                timestampMillis = tsMillis
                            )
                            renkoAnchor = nextClose
                        }
                        renkoDir = -1
                    }
                }
                1 -> {
                    if (diff + eps >= brickSize) {
                        // 1-brick continuation upward
                        val steps = ((diff + eps) / brickSize).toInt().coerceAtLeast(1)
                        repeat(steps) {
                            val nextClose = renkoAnchor + brickSize
                            bricks += RenkoBrick(
                                index = i,
                                open = renkoAnchor,
                                close = nextClose,
                                isUp = true,
                                brickSize = brickSize,
                                timestampMillis = tsMillis
                            )
                            renkoAnchor = nextClose
                        }
                    } else if (-diff + eps >= 2.0 * brickSize) {
                        // Strict 2-brick reversal downward: first brick retraces prior UP body,
                        // subsequent bricks open from the prior brick's bottom edge.
                        val totalUnits = ((-diff + eps) / brickSize).toInt()
                        val reversalSteps = (totalUnits - 1).coerceAtLeast(1)
                        var edge = renkoAnchor - brickSize
                        repeat(reversalSteps) {
                            val nextClose = edge - brickSize
                            bricks += RenkoBrick(
                                index = i,
                                open = edge,
                                close = nextClose,
                                isUp = false,
                                brickSize = brickSize,
                                timestampMillis = tsMillis
                            )
                            edge = nextClose
                        }
                        renkoAnchor = edge
                        renkoDir = -1
                    }
                }
                else -> {
                    if (-diff + eps >= brickSize) {
                        // 1-brick continuation downward
                        val steps = ((-diff + eps) / brickSize).toInt().coerceAtLeast(1)
                        repeat(steps) {
                            val nextClose = renkoAnchor - brickSize
                            bricks += RenkoBrick(
                                index = i,
                                open = renkoAnchor,
                                close = nextClose,
                                isUp = false,
                                brickSize = brickSize,
                                timestampMillis = tsMillis
                            )
                            renkoAnchor = nextClose
                        }
                    } else if (diff + eps >= 2.0 * brickSize) {
                        // Strict 2-brick reversal upward: first brick retraces prior DOWN body,
                        // subsequent bricks open from the prior brick's top edge.
                        val totalUnits = ((diff + eps) / brickSize).toInt()
                        val reversalSteps = (totalUnits - 1).coerceAtLeast(1)
                        var edge = renkoAnchor + brickSize
                        repeat(reversalSteps) {
                            val nextClose = edge + brickSize
                            bricks += RenkoBrick(
                                index = i,
                                open = edge,
                                close = nextClose,
                                isUp = true,
                                brickSize = brickSize,
                                timestampMillis = tsMillis
                            )
                            edge = nextClose
                        }
                        renkoAnchor = edge
                        renkoDir = 1
                    }
                }
            }
            renkoCloses[i] = renkoAnchor

            // Skip Supertrend band emission until main ATR(14) is warmed up
            if (i < safeAtrPeriod || mainAtrRaw == null) continue

            val hl2 = (c.high + c.low) / 2.0
            val prevClose = closedCandles[i - 1].close

            // 1. Standard Supertrend(ATR 14, mult 3.0 default)
            val stBasicUpper = hl2 + safeSensitivity * mainAtrRaw
            val stBasicLower = hl2 - safeSensitivity * mainAtrRaw
            val prevStUpper = stUpper
            val prevStLower = stLower

            stUpper = if (prevStUpper.isNaN() || stBasicUpper < prevStUpper || prevClose > prevStUpper) {
                stBasicUpper
            } else {
                prevStUpper
            }
            stLower = if (prevStLower.isNaN() || stBasicLower > prevStLower || prevClose < prevStLower) {
                stBasicLower
            } else {
                prevStLower
            }

            if (prevStUpper.isNaN()) {
                stBullish = c.close >= closedCandles[0].close
            } else {
                if (!stBullish && c.close > stUpper) {
                    stBullish = true
                } else if (stBullish && c.close < stLower) {
                    stBullish = false
                }
            }
            val stLevel = if (stBullish) stLower else stUpper
            supertrendLine[i] = stLevel

            // 2. Blended Renko-Supertrend trailing stop
            val basis = 0.55 * renkoAnchor + 0.45 * hl2
            val basicUpper = basis + adaptiveFactor * mainAtrRaw
            val basicLower = basis - adaptiveFactor * mainAtrRaw

            val prevUpper = finalUpper
            val prevLower = finalLower

            finalUpper = if (prevUpper.isNaN() || basicUpper < prevUpper || prevClose > prevUpper) {
                basicUpper
            } else {
                prevUpper
            }
            finalLower = if (prevLower.isNaN() || basicLower > prevLower || prevClose < prevLower) {
                basicLower
            } else {
                prevLower
            }

            if (prevUpper.isNaN()) {
                isBullish = stBullish
            }

            val prevBullish = isBullish
            val adxNow = adxClosed.getOrNull(i)
            val choppy = adxNow != null && adxNow < ADX_TREND_THRESHOLD
            val effectiveRenkoDir = if (renkoDir != 0) renkoDir else if (stBullish) 1 else -1

            // Confluence gate: trend flips require BOTH Renko brick direction AND Supertrend(14, 3.0) agreement
            val flipUp = !isBullish && stBullish && effectiveRenkoDir > 0
            val flipDown = isBullish && !stBullish && effectiveRenkoDir < 0

            if (flipUp) {
                isBullish = true
                if (finalLower >= c.close) finalLower = min(basicLower, stLower)
            } else if (flipDown) {
                isBullish = false
                if (finalUpper <= c.close) finalUpper = max(basicUpper, stUpper)
            }

            val trail = if (isBullish) finalLower else finalUpper
            if (isBullish) {
                bullLine[i] = trail
            } else {
                bearLine[i] = trail
            }

            if (i > safeAtrPeriod && isBullish != prevBullish) {
                val e21 = ema21.getOrNull(i)
                val e50 = ema50.getOrNull(i)
                val emaOk = when {
                    e21 != null && e50 != null -> if (isBullish) c.close >= e21 && e21 >= e50 else c.close <= e21 && e21 <= e50
                    e21 != null -> if (isBullish) c.close >= e21 else c.close <= e21
                    else -> effectiveRenkoDir == (if (isBullish) 1 else -1)
                }
                val conviction = when {
                    choppy -> RenkoConviction.CHOP_FILTERED
                    (adxNow ?: 20.0) >= ADX_STRONG_THRESHOLD && emaOk -> RenkoConviction.HIGH
                    else -> RenkoConviction.MEDIUM
                }
                signals += RenkoSupertrendSignal(
                    index = i,
                    isBullish = isBullish,
                    price = c.close,
                    trailLevel = trail,
                    adx = adxNow,
                    emaAligned = emaOk,
                    brickSize = brickSize,
                    adaptiveFactor = adaptiveFactor,
                    conviction = conviction,
                    supertrendConfluent = (effectiveRenkoDir > 0) == stBullish,
                    supertrendLevel = stLevel
                )
            }
        }

        val lastClosedIdx = closedCount - 1
        // Carry forward last closed values to forming bar slot without reading forming bar OHLCV
        if (closedCount < n) {
            renkoCloses[n - 1] = renkoCloses[lastClosedIdx]
            bullLine[n - 1] = bullLine[lastClosedIdx]
            bearLine[n - 1] = bearLine[lastClosedIdx]
            supertrendLine[n - 1] = supertrendLine[lastClosedIdx]
        }

        val lastAdx = adxClosed.getOrNull(lastClosedIdx)
        val lastClose = closedCandles[lastClosedIdx].close
        val e21 = ema21.getOrNull(lastClosedIdx)
        val e50 = ema50.getOrNull(lastClosedIdx)
        val lastEmaAligned = when {
            e21 != null && e50 != null -> if (isBullish) lastClose >= e21 && e21 >= e50 else lastClose <= e21 && e21 <= e50
            e21 != null -> if (isBullish) lastClose >= e21 else lastClose <= e21
            else -> false
        }

        val regime = when {
            latestVolRatio >= 1.22 -> VolatilityRegime.EXPANSION
            latestVolRatio <= 0.80 -> VolatilityRegime.COMPRESSION
            else -> VolatilityRegime.NORMAL
        }

        val finalRenkoDir = if (renkoDir != 0) renkoDir else if (stBullish) 1 else -1
        val finalConfluent = (finalRenkoDir > 0) == stBullish

        return AiRenkoSupertrendSnapshot(
            bullLine = bullLine,
            bearLine = bearLine,
            renkoCloses = renkoCloses,
            adx14 = adxSeries,
            signals = signals,
            currentBullish = isBullish,
            currentTrail = if (isBullish) bullLine[lastClosedIdx] else bearLine[lastClosedIdx],
            currentBrickSize = latestBrickSize,
            currentFactor = latestFactor,
            currentAdx = lastAdx,
            volatilityRatio = latestVolRatio,
            volatilityRegime = regime,
            isChoppyMarket = lastAdx != null && lastAdx < ADX_TREND_THRESHOLD,
            emaAligned = lastEmaAligned,
            totalBricksFormed = bricks.size,
            appliedConfig = effectiveConfig,
            bricks = bricks,
            supertrendLine = supertrendLine,
            supertrendBullish = stBullish,
            supertrendConfluent = finalConfluent
        )
    }

    internal fun sourcePrice(candle: Candle, source: RenkoPriceSource): Double = when (source) {
        RenkoPriceSource.CLOSE -> candle.close
        RenkoPriceSource.HLC3 -> (candle.high + candle.low + candle.close) / 3.0
    }

    private fun resolveBrickSize(
        candle: Candle,
        atrMainValue: Double?,
        fallbackAtr: Double,
        volScale: Double,
        config: AiRenkoConfig
    ): Double {
        val fixed = config.fixedBrickSize
        if (fixed != null && fixed > 0.0) return fixed
        val baseAtr = atrMainValue?.takeIf { it.isFinite() && it > 1e-9 } ?: fallbackAtr
        val minBrick = (abs(candle.close) * 0.0005).coerceAtLeast(1e-6)
        return (baseAtr * volScale * config.brickSizeMultiplier).coerceAtLeast(minBrick)
    }

    /** Wilder's ADX(period) to measure trend strength and filter choppy/sideways markets. */
    internal fun computeAdx(candles: List<Candle>, period: Int = 14): List<Double?> {
        val n = candles.size
        val result = MutableList<Double?>(n) { null }
        if (n < period * 2 + 1) return result

        val tr = DoubleArray(n)
        val plusDm = DoubleArray(n)
        val minusDm = DoubleArray(n)

        for (i in 1 until n) {
            val c = candles[i]
            val p = candles[i - 1]
            tr[i] = max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
            val upMove = c.high - p.high
            val downMove = p.low - c.low
            plusDm[i] = if (upMove > downMove && upMove > 0.0) upMove else 0.0
            minusDm[i] = if (downMove > upMove && downMove > 0.0) downMove else 0.0
        }

        var smTr = 0.0
        var smPlus = 0.0
        var smMinus = 0.0
        for (i in 1..period) {
            smTr += tr[i]
            smPlus += plusDm[i]
            smMinus += minusDm[i]
        }

        val dx = DoubleArray(n)
        fun calcDx(sTr: Double, sP: Double, sM: Double): Double {
            if (sTr <= 1e-12) return 0.0
            val pDi = 100.0 * sP / sTr
            val mDi = 100.0 * sM / sTr
            val sum = pDi + mDi
            return if (sum <= 1e-12) 0.0 else 100.0 * abs(pDi - mDi) / sum
        }

        dx[period] = calcDx(smTr, smPlus, smMinus)
        for (i in (period + 1) until n) {
            smTr = smTr - (smTr / period) + tr[i]
            smPlus = smPlus - (smPlus / period) + plusDm[i]
            smMinus = smMinus - (smMinus / period) + minusDm[i]
            dx[i] = calcDx(smTr, smPlus, smMinus)
        }

        var adxSum = 0.0
        for (i in period until (period * 2)) {
            adxSum += dx[i]
        }
        var adx = adxSum / period
        result[period * 2 - 1] = adx
        for (i in (period * 2) until n) {
            adx = ((adx * (period - 1)) + dx[i]) / period
            result[i] = adx
        }
        return result
    }
}

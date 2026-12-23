package com.example.domain.iceberg

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

enum class ReplaySpeed(val label: String, val stepDelayMs: Long) {
    X1("1×", 600L),
    X5("5×", 160L),
    X20("20×", 45L),
    INSTANT("Instant", 0L)
}

enum class CvdDivergenceKind(val label: String) {
    NONE(""),
    BULLISH_ABSORPTION("CVD Bull Abs"),
    BEARISH_ABSORPTION("CVD Bear Abs")
}

data class CvdCandlePoint(
    val timestampMillis: Long,
    val openCvd: Double,
    val highCvd: Double,
    val lowCvd: Double,
    val closeCvd: Double,
    val barDelta: Long,
    val divergence: CvdDivergenceKind
)

data class TierAnalyticsSummary(
    val label: String,
    val tradeCount: Int,
    val winRatePct: Double,
    val netR: Double,
    val avgMaeR: Double,
    val avgMfeR: Double
)

data class TierComparisonReport(
    val allTrades: TierAnalyticsSummary,
    val icebergConfirmed: TierAnalyticsSummary
)

/**
 * Layer 4: Deterministic Synthetic 1-Minute Footprint & CVD Replay Simulator.
 *
 * All synthetic absorption prints generated from OHLCV wicks are explicitly tagged
 * with [IcebergDataSource.SYNTHETIC_PROXY] so replay/demo visuals are never confused
 * with real live L2 exchange tape.
 */
object FootprintReplaySimulator {

    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val UTC_ZONE: ZoneId = ZoneId.of("UTC")

    /**
     * Converts OHLCV candles into intra-minute 12-step tick profiles sorted descending by price,
     * injecting synthetic absorption strictly flagged [IcebergDataSource.SYNTHETIC_PROXY] on
     * high-volume `>= 45%` wick-rejection bars.
     */
    fun buildFootprintCandles(
        candles: List<Candle>,
        symbol: String,
        segment: MarketSegment,
        tier: SignalTier = SignalTier.SNIPER
    ): Pair<List<FootprintCandle>, List<ActiveIceberg>> {
        if (candles.isEmpty()) return emptyList<FootprintCandle>() to emptyList()

        val refPx = candles.last().close
        val spec = MultiTierIcebergEngine.instrumentSpecFor(symbol, segment, refPx)
        val tick = spec.tickStep.coerceAtLeast(0.01)

        val avgVols = DoubleArray(candles.size)
        var rollingSum = 0.0
        for (i in candles.indices) {
            val v = candles[i].volume.coerceAtLeast(1.0)
            rollingSum += v
            if (i >= 20) rollingSum -= candles[i - 20].volume.coerceAtLeast(1.0)
            val count = min(i + 1, 20)
            avgVols[i] = (rollingSum / count.toDouble()).coerceAtLeast(1.0)
        }

        val footprintBars = mutableListOf<FootprintCandle>()
        val detected = mutableListOf<ActiveIceberg>()

        candles.forEachIndexed { idx, c ->
            val range = (c.high - c.low).coerceAtLeast(tick)
            val isBull = c.close >= c.open
            val bodyLow = min(c.open, c.close)
            val bodyHigh = max(c.open, c.close)
            val lowerWickPct = (bodyLow - c.low) / range
            val upperWickPct = (c.high - bodyHigh) / range
            val avgBarVol = avgVols[idx]
            val volRatio = c.volume.coerceAtLeast(1.0) / avgBarVol

            // Discrete price ladder (cap at 8 rows per candle so Canvas footprint cells stay readable)
            val rowCount = 7
            val step = (range / (rowCount - 1).coerceAtLeast(1)).coerceAtLeast(tick)
            val avgPerTickVol = (avgBarVol / rowCount.toDouble()).coerceAtLeast(1.0)
            val baseVol = (c.volume.coerceAtLeast(rowCount.toDouble()) / rowCount.toDouble())

            val rawLevels = mutableListOf<TickLevelData>()
            for (r in 0 until rowCount) {
                val px = roundToTick(c.low + r * step, tick)
                val posFrac = r.toDouble() / (rowCount - 1).toDouble() // 0=low, 1=high
                val isBottom = r == 0
                val isTop = r == rowCount - 1

                val injectBullAbs = isBottom && lowerWickPct >= 0.45 && volRatio >= 1.25
                val injectBearAbs = isTop && upperWickPct >= 0.45 && volRatio >= 1.25

                val levelTotal = when {
                    injectBullAbs || injectBearAbs -> max(
                        (baseVol * 3.8).roundToLong(),
                        (spec.minLots.toLong() * spec.lotSize.toLong() * 2L)
                    )
                    else -> {
                        val bell = 1.0 - abs(posFrac - 0.5) * 0.7
                        max(1L, (baseVol * bell).roundToLong())
                    }
                }

                val bidShare = when {
                    injectBullAbs -> 0.80
                    injectBearAbs -> 0.20
                    isBull -> (0.45 - posFrac * 0.20).coerceIn(0.18, 0.75)
                    else -> (0.55 + (1.0 - posFrac) * 0.20).coerceIn(0.25, 0.82)
                }

                val bidV = (levelTotal * bidShare).roundToLong().coerceAtLeast(0L)
                val askV = (levelTotal - bidV).coerceAtLeast(0L)
                val visibleTip = if (injectBullAbs || injectBearAbs) {
                    max(1L, (levelTotal / 4.5).roundToLong())
                } else {
                    max(1L, (levelTotal / 1.4).roundToLong())
                }
                val breachPts = if (injectBullAbs || injectBearAbs) spec.maxStallPts * 0.5 else spec.maxStallPts * 1.6

                val level = TickLevelData(
                    price = px,
                    bidVol = bidV,
                    askVol = askV,
                    maxVisibleTip = visibleTip,
                    rolling20BarAvgVol = avgPerTickVol,
                    priceBreachPts = breachPts
                )
                rawLevels.add(level)

                MultiTierIcebergEngine.detectIcebergAtLevel(
                    symbol = symbol,
                    segment = segment,
                    level = level,
                    tier = tier,
                    timestampMillis = c.timestamp.toEpochMilli(),
                    referencePrice = c.close,
                    source = IcebergDataSource.SYNTHETIC_PROXY
                )?.let { detected.add(it) }
            }

            val sortedDesc = rawLevels.sortedByDescending { it.price }
            val poc = sortedDesc.maxByOrNull { it.totalVol }?.price ?: c.close
            val delta = sortedDesc.sumOf { it.delta }

            footprintBars.add(
                FootprintCandle(
                    timestampMillis = c.timestamp.toEpochMilli(),
                    open = c.open,
                    high = c.high,
                    low = c.low,
                    close = c.close,
                    volume = sortedDesc.sumOf { it.totalVol },
                    levels = sortedDesc,
                    pocPrice = poc,
                    barDelta = delta,
                    source = IcebergDataSource.SYNTHETIC_PROXY
                )
            )
        }

        return footprintBars to detected
    }

    /**
     * Synchronized CVD Candlestick Series resetting daily by exchange session:
     * - NSE/BSE/MCX: resets at `09:15 IST` (when [resetDaily0915Ist] is enabled).
     * - Crypto: resets at `00:00 UTC`.
     */
    fun buildCvdSeries(
        bars: List<FootprintCandle>,
        segment: MarketSegment,
        resetDaily0915Ist: Boolean = true,
        lotSize: Int = 1
    ): List<CvdCandlePoint> {
        if (bars.isEmpty()) return emptyList()
        val safeLot = lotSize.coerceAtLeast(1).toDouble()
        var runningCvd = 0.0
        var prevSessionKey: LocalDate? = null
        val out = mutableListOf<CvdCandlePoint>()

        bars.forEachIndexed { idx, bar ->
            if (resetDaily0915Ist) {
                val sessionDate = sessionDateFor(bar.timestampMillis, segment)
                if (prevSessionKey != null && sessionDate != prevSessionKey) {
                    runningCvd = 0.0
                }
                prevSessionKey = sessionDate
            }

            val deltaScaled = bar.barDelta.toDouble() / safeLot
            val openC = runningCvd
            val closeC = runningCvd + deltaScaled
            val wickPad = abs(deltaScaled) * 0.25
            val highC = max(openC, closeC) + wickPad
            val lowC = min(openC, closeC) - wickPad
            runningCvd = closeC

            // 5-bar absorption divergence detection
            val div = if (idx >= 5) {
                val prior5 = bars.subList(idx - 5, idx)
                val minPriorLow = prior5.minOf { it.low }
                val maxPriorHigh = prior5.maxOf { it.high }
                when {
                    bar.low < minPriorLow && bar.barDelta > 0L -> CvdDivergenceKind.BULLISH_ABSORPTION
                    bar.high > maxPriorHigh && bar.barDelta < 0L -> CvdDivergenceKind.BEARISH_ABSORPTION
                    else -> CvdDivergenceKind.NONE
                }
            } else CvdDivergenceKind.NONE

            out.add(
                CvdCandlePoint(
                    timestampMillis = bar.timestampMillis,
                    openCvd = openC,
                    highCvd = highC,
                    lowCvd = lowC,
                    closeCvd = closeC,
                    barDelta = bar.barDelta,
                    divergence = div
                )
            )
        }
        return out
    }

    /** Returns CVD absorption divergence on [index] or 1 bar prior for Signal confluence tagging. */
    fun findRecentDivergence(series: List<CvdCandlePoint>, index: Int): CvdDivergenceKind {
        val cur = series.getOrNull(index)?.divergence ?: CvdDivergenceKind.NONE
        if (cur != CvdDivergenceKind.NONE) return cur
        return series.getOrNull(index - 1)?.divergence ?: CvdDivergenceKind.NONE
    }

    /** Computes comparative analytics between All Trades vs Iceberg-Confirmed Trades. */
    fun summarizeComparison(
        trades: List<TierTradeRecord>,
        tierFilter: SignalTier? = null
    ): TierComparisonReport {
        val scoped = if (tierFilter == null) trades else trades.filter { it.tier == tierFilter }
        val confirmed = scoped.filter { it.icebergConfirmed }
        return TierComparisonReport(
            allTrades = summarizeGroup("All ${tierFilter?.label ?: "Trades"}", scoped),
            icebergConfirmed = summarizeGroup("Iceberg Confirmed", confirmed)
        )
    }

    private fun summarizeGroup(label: String, list: List<TierTradeRecord>): TierAnalyticsSummary {
        if (list.isEmpty()) return TierAnalyticsSummary(label, 0, 0.0, 0.0, 0.0, 0.0)
        val wins = list.count { it.closedR > 0.0 }
        return TierAnalyticsSummary(
            label = label,
            tradeCount = list.size,
            winRatePct = (wins.toDouble() / list.size.toDouble()) * 100.0,
            netR = list.sumOf { it.closedR },
            avgMaeR = list.map { it.clampedMaeR }.average(),
            avgMfeR = list.map { it.mfeR }.average()
        )
    }

    private fun sessionDateFor(timestampMillis: Long, segment: MarketSegment): LocalDate {
        val inst = Instant.ofEpochMilli(timestampMillis)
        return if (segment == MarketSegment.CRYPTO) {
            inst.atZone(UTC_ZONE).toLocalDate()
        } else {
            val zdt = inst.atZone(IST_ZONE)
            if (zdt.hour < 9 || (zdt.hour == 9 && zdt.minute < 15)) {
                zdt.toLocalDate().minusDays(1)
            } else {
                zdt.toLocalDate()
            }
        }
    }

    private fun roundToTick(price: Double, tick: Double): Double =
        ((price / tick).roundToLong() * tick)
}

package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Session Volume Profile (SVP) — TradingView Style
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class SessionVpRow(
    val priceLow: Double,
    val priceHigh: Double,
    val priceMid: Double,
    val upVolume: Double,
    val downVolume: Double,
    val isPoc: Boolean,
    val inValueArea: Boolean,
    val isHvn: Boolean,
    val isLvn: Boolean
) {
    val totalVolume: Double get() = upVolume + downVolume
}

data class SessionVolumeProfileBlock(
    val sessionKey: String,
    val sessionLabel: String,
    val startIndex: Int,
    val endIndex: Int, // inclusive
    val sessionLow: Double,
    val sessionHigh: Double,
    val pocPrice: Double,
    val vahPrice: Double,
    val valPrice: Double,
    val maxRowVolume: Double,
    val totalVolume: Double,
    val totalUpVolume: Double,
    val totalDownVolume: Double,
    val rows: List<SessionVpRow>,
    val hasVolumeFeed: Boolean
) {
    val delta: Double get() = totalUpVolume - totalDownVolume
}

data class SessionVolumeProfileSnapshot(
    val sessions: List<SessionVolumeProfileBlock> = emptyList(),
    val developingPocLine: List<Double?> = emptyList(),
    val hasVolumeFeed: Boolean = false
) {
    val hasData: Boolean get() = sessions.isNotEmpty()
    val latestSession: SessionVolumeProfileBlock? get() = sessions.lastOrNull()
}

object SessionVolumeProfileEngine {
    private val IST = ZoneId.of("Asia/Kolkata")
    private val UTC = ZoneId.of("UTC")
    private val NY = ZoneId.of("America/New_York")
    private val DATE_FMT = DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale.ENGLISH)

    fun compute(
        candles: List<Candle>,
        timeframe: Timeframe,
        segment: MarketSegment?,
        rowCount: Int = 24,
        valueAreaPct: Double = 0.70,
        maxSessions: Int = 6
    ): SessionVolumeProfileSnapshot {
        if (candles.isEmpty()) return SessionVolumeProfileSnapshot()
        val hasVol = candles.any { it.volume > 0.0 }
        val safeRows = rowCount.coerceIn(10, 48)
        val zone = when (segment) {
            MarketSegment.CRYPTO -> UTC
            MarketSegment.FOREX, MarketSegment.US_STOCK -> NY
            MarketSegment.MCX, MarketSegment.NSE, MarketSegment.BSE, null -> IST
        }

        // Group consecutive candles by exchange session key
        val groups = mutableListOf<Pair<String, IntRange>>()
        var curKey = sessionKeyFor(candles[0].timestamp.toEpochMilli(), segment, zone, timeframe)
        var startIdx = 0
        for (i in 1 until candles.size) {
            val k = sessionKeyFor(candles[i].timestamp.toEpochMilli(), segment, zone, timeframe)
            if (k != curKey) {
                groups += curKey to (startIdx..(i - 1))
                curKey = k
                startIdx = i
            }
        }
        groups += curKey to (startIdx..candles.lastIndex)

        val recentGroups = groups.takeLast(maxSessions)
        val devPoc = arrayOfNulls<Double>(candles.size)
        val blocks = mutableListOf<SessionVolumeProfileBlock>()

        for ((key, range) in recentGroups) {
            val sCandles = candles.subList(range.first, range.last + 1)
            val sLow = sCandles.minOf { it.low }
            val sHigh = sCandles.maxOf { it.high }
            val span = sHigh - sLow
            if (span <= 1e-9) continue

            val rowH = span / safeRows
            val upArr = DoubleArray(safeRows)
            val downArr = DoubleArray(safeRows)

            // Developing POC across the session
            val runTot = DoubleArray(safeRows)

            for (offset in sCandles.indices) {
                val c = sCandles[offset]
                val rawVol = if (hasVol) c.volume.coerceAtLeast(0.0) else 1.0 // fallback to TPO count when zero volume
                val cRange = max(c.high - c.low, 1e-9)
                val upFrac = if (c.close >= c.open) {
                    (0.5 + 0.45 * ((c.close - c.low) / cRange - 0.5).coerceAtLeast(0.0)).coerceIn(0.5, 0.92)
                } else {
                    (0.5 - 0.45 * ((c.high - c.close) / cRange - 0.5).coerceAtLeast(0.0)).coerceIn(0.08, 0.5)
                }
                val loIdx = ((c.low - sLow) / rowH).toInt().coerceIn(0, safeRows - 1)
                val hiIdx = ((c.high - sLow) / rowH).toInt().coerceIn(loIdx, safeRows - 1)
                val touched = (hiIdx - loIdx + 1).coerceAtLeast(1)
                val share = rawVol / touched
                val upShare = share * upFrac
                val downShare = share * (1.0 - upFrac)

                for (r in loIdx..hiIdx) {
                    upArr[r] += upShare
                    downArr[r] += downShare
                    runTot[r] += share
                }
                val dPocIdx = runTot.indices.maxByOrNull { runTot[it] } ?: 0
                devPoc[range.first + offset] = sLow + (dPocIdx + 0.5) * rowH
            }

            val totals = DoubleArray(safeRows) { upArr[it] + downArr[it] }
            val totalVol = totals.sum()
            if (totalVol <= 0.0) continue
            val maxRow = totals.maxOrNull() ?: 0.0
            val pocIdx = totals.indices.maxByOrNull { totals[it] } ?: 0

            // Expand Value Area symmetrically from POC until target volume reached
            val targetVol = totalVol * valueAreaPct.coerceIn(0.5, 0.9)
            val vaSet = mutableSetOf(pocIdx)
            var acc = totals[pocIdx]
            var lo = pocIdx - 1
            var hi = pocIdx + 1
            while (acc < targetVol && (lo >= 0 || hi < safeRows)) {
                val upV = if (hi < safeRows) totals[hi] else -1.0
                val dnV = if (lo >= 0) totals[lo] else -1.0
                if (upV >= dnV) {
                    vaSet += hi
                    acc += upV.coerceAtLeast(0.0)
                    hi++
                } else {
                    vaSet += lo
                    acc += dnV.coerceAtLeast(0.0)
                    lo--
                }
            }

            val rows = (0 until safeRows).map { r ->
                val v = totals[r]
                SessionVpRow(
                    priceLow = sLow + r * rowH,
                    priceHigh = sLow + (r + 1) * rowH,
                    priceMid = sLow + (r + 0.5) * rowH,
                    upVolume = upArr[r],
                    downVolume = downArr[r],
                    isPoc = r == pocIdx,
                    inValueArea = r in vaSet,
                    isHvn = maxRow > 0.0 && v >= maxRow * 0.75 && r != pocIdx,
                    isLvn = maxRow > 0.0 && v > 0.0 && v <= maxRow * 0.20
                )
            }

            val vahIdx = vaSet.maxOrNull() ?: pocIdx
            val valIdx = vaSet.minOrNull() ?: pocIdx
            val lbl = Instant.ofEpochMilli(sCandles.first().timestamp.toEpochMilli())
                .atZone(zone)
                .toLocalDate()
                .format(DATE_FMT)

            blocks += SessionVolumeProfileBlock(
                sessionKey = key,
                sessionLabel = if (hasVol) lbl else "$lbl TPO",
                startIndex = range.first,
                endIndex = range.last,
                sessionLow = sLow,
                sessionHigh = sHigh,
                pocPrice = sLow + (pocIdx + 0.5) * rowH,
                vahPrice = sLow + (vahIdx + 1.0) * rowH,
                valPrice = sLow + valIdx * rowH,
                maxRowVolume = maxRow,
                totalVolume = totalVol,
                totalUpVolume = upArr.sum(),
                totalDownVolume = downArr.sum(),
                rows = rows,
                hasVolumeFeed = hasVol
            )
        }

        return SessionVolumeProfileSnapshot(
            sessions = blocks,
            developingPocLine = devPoc.toList(),
            hasVolumeFeed = hasVol
        )
    }

    private fun sessionKeyFor(
        epochMs: Long,
        segment: MarketSegment?,
        zone: ZoneId,
        timeframe: Timeframe
    ): String {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
        if (!timeframe.isIntraday) {
            return "${zdt.year}-${zdt.monthValue}"
        }
        return when (segment) {
            MarketSegment.FOREX -> {
                // Forex rollover starts at 17:00 America/New_York
                val shifted = if (zdt.hour >= 17) zdt.toLocalDate().plusDays(1) else zdt.toLocalDate()
                shifted.toString()
            }
            else -> zdt.toLocalDate().toString()
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Volume Footprint & Delta — TradingView Style (Bid × Ask Ladder + 300% Imbalances + CVD)
// ──────────────────────────────────────────────────────────────────────────────────────────────

enum class FootprintDisplayMode(val label: String, val shortLabel: String) {
    BID_ASK("Bid × Ask", "Bid×Ask"),
    DELTA("Delta Ladder", "Delta"),
    TOTAL("Total Profile", "Total")
}

data class FootprintConfig(
    val displayMode: FootprintDisplayMode = FootprintDisplayMode.BID_ASK,
    val rowsPerBar: Int = 8,
    val imbalanceRatio: Double = 3.0, // 3.0 = 300%
    val stackedCount: Int = 3,
    val showValueArea: Boolean = true,
    val showUnfinishedAuction: Boolean = true,
    val showStackedRays: Boolean = true,
    val showSummaryTable: Boolean = true,
    val maxBars: Int = 60
)

data class StackedImbalanceZone(
    val startIndex: Int,
    val mitigatedIndex: Int?, // null while unmitigated / active
    val priceLow: Double,
    val priceHigh: Double,
    val isBuy: Boolean,
    val levelCount: Int
)

data class FootprintLadderRow(
    val priceLow: Double,
    val priceHigh: Double,
    val priceMid: Double,
    val bidVolume: Double, // Aggressive sell volume hitting bid
    val askVolume: Double, // Aggressive buy volume lifting ask
    val isPoc: Boolean,
    val inValueArea: Boolean = false,
    val isBuyImbalance: Boolean, // ask[r] >= ratio * bid[r - 1]
    val isSellImbalance: Boolean // bid[r] >= ratio * ask[r + 1]
) {
    val totalVolume: Double get() = bidVolume + askVolume
    val delta: Double get() = askVolume - bidVolume
}

data class FootprintCandleSummary(
    val index: Int,
    val timestampMillis: Long,
    val rows: List<FootprintLadderRow>, // sorted high → low
    val totalBidVolume: Double,
    val totalAskVolume: Double,
    val delta: Double,
    val cumulativeDelta: Double,
    val maxDelta: Double,
    val minDelta: Double,
    val pocPrice: Double,
    val vahPrice: Double = pocPrice,
    val valPrice: Double = pocPrice,
    val buyImbalanceCount: Int,
    val sellImbalanceCount: Int,
    val hasStackedBuyImbalance: Boolean,
    val hasStackedSellImbalance: Boolean,
    val unfinishedHigh: Boolean = false,
    val unfinishedLow: Boolean = false,
    val isEstimated: Boolean,
    val open: Double = 0.0,
    val high: Double = 0.0,
    val low: Double = 0.0,
    val close: Double = 0.0
) {
    val totalVolume: Double get() = totalBidVolume + totalAskVolume
    val buyPercent: Double get() = if (totalVolume > 0.0) (totalAskVolume / totalVolume) * 100.0 else 50.0
    val deltaPercent: Double get() = if (totalVolume > 0.0) (delta / totalVolume) * 100.0 else 0.0
    val maxRowVolume: Double get() = rows.maxOfOrNull { it.totalVolume } ?: 0.0
    val maxAbsRowDelta: Double get() = rows.maxOfOrNull { abs(it.delta) } ?: 0.0
}

data class TradingViewFootprintSnapshot(
    val bars: List<FootprintCandleSummary> = emptyList(),
    val stackedZones: List<StackedImbalanceZone> = emptyList(),
    val hasVolumeFeed: Boolean = false,
    val imbalanceRatio: Double = 3.0,
    val config: FootprintConfig = FootprintConfig()
) {
    val hasData: Boolean get() = bars.isNotEmpty()
    val latestBar: FootprintCandleSummary? get() = bars.lastOrNull()
    val activeStackedZones: List<StackedImbalanceZone> get() = stackedZones.filter { it.mitigatedIndex == null }
}

object TradingViewFootprintEngine {
    private val IST = ZoneId.of("Asia/Kolkata")
    private val UTC = ZoneId.of("UTC")
    private val NY = ZoneId.of("America/New_York")

    fun compute(
        candles: List<Candle>,
        segment: MarketSegment?,
        symbol: String = "",
        rowsPerBar: Int = 8,
        imbalanceRatio: Double = 3.0,
        maxBars: Int = 60,
        config: FootprintConfig? = null
    ): TradingViewFootprintSnapshot {
        val cfg = config ?: FootprintConfig(
            rowsPerBar = rowsPerBar,
            imbalanceRatio = imbalanceRatio,
            maxBars = maxBars
        )
        if (candles.isEmpty()) return TradingViewFootprintSnapshot(config = cfg)
        val hasVol = candles.any { it.volume > 0.0 }
        if (!hasVol) return TradingViewFootprintSnapshot(
            hasVolumeFeed = false,
            imbalanceRatio = cfg.imbalanceRatio,
            config = cfg
        )

        val safeRows = cfg.rowsPerBar.coerceIn(4, 14)
        val ratio = cfg.imbalanceRatio.coerceIn(1.5, 10.0)
        val stackedNeed = cfg.stackedCount.coerceIn(2, 6)
        val startIdx = (candles.size - cfg.maxBars.coerceIn(10, 120)).coerceAtLeast(0)
        val zone = when (segment) {
            MarketSegment.CRYPTO -> UTC
            MarketSegment.FOREX, MarketSegment.US_STOCK -> NY
            else -> IST
        }
        val tick = MultiAssetVwapBandsEngine.tickSizeFor(segment, symbol)

        var cvd = 0.0
        var prevDay = ""
        val out = ArrayList<FootprintCandleSummary>(candles.size - startIdx)
        val rawStacked = mutableListOf<StackedImbalanceZone>()

        for (i in startIdx until candles.size) {
            val c = candles[i]
            val dayKey = Instant.ofEpochMilli(c.timestamp.toEpochMilli()).atZone(zone).toLocalDate().toString()
            if (dayKey != prevDay) {
                cvd = 0.0 // TradingView-style session-resetting CVD
                prevDay = dayKey
            }

            val totalVol = c.volume.coerceAtLeast(0.0)
            val span = max(c.high - c.low, tick)
            val rowH = span / safeRows
            val bidArr = DoubleArray(safeRows)
            val askArr = DoubleArray(safeRows)

            // Distribute volume across rows using body/wick weighting and close-position aggressor split
            val bodyLow = min(c.open, c.close)
            val bodyHigh = max(c.open, c.close)
            val weights = DoubleArray(safeRows)
            var wSum = 0.0
            for (r in 0 until safeRows) {
                val rLow = c.low + r * rowH
                val rMid = rLow + rowH * 0.5
                val inBody = rMid in bodyLow..bodyHigh
                val distClose = 1.0 - (abs(rMid - c.close) / span).coerceIn(0.0, 1.0)
                val w = (if (inBody) 1.65 else 0.75) + distClose * 0.55
                weights[r] = w
                wSum += w
            }

            // Use real candle delta when provided by a live feed; otherwise estimate honestly
            val realDelta = c.delta
            val isEst = realDelta == null
            val targetBuyRatio = if (realDelta != null && totalVol > 0.0) {
                ((totalVol + realDelta) / (2.0 * totalVol)).coerceIn(0.05, 0.95)
            } else {
                val closePos = ((c.close - c.low) / span).coerceIn(0.0, 1.0)
                val bodyRatio = (abs(c.close - c.open) / span).coerceIn(0.0, 1.0)
                val bias = (closePos - 0.5) * (0.55 + 0.35 * bodyRatio)
                (0.5 + bias).coerceIn(0.12, 0.88)
            }

            for (r in 0 until safeRows) {
                val rowVol = if (wSum > 0.0) totalVol * (weights[r] / wSum) else 0.0
                val rMid = c.low + (r + 0.5) * rowH
                // Upper rows lean slightly ask-heavy on rallies; lower rows bid-heavy on dips
                val posAdj = ((rMid - c.low) / span - 0.5) * 0.38
                val rowBuyFrac = (targetBuyRatio + posAdj).coerceIn(0.05, 0.95)
                askArr[r] = rowVol * rowBuyFrac
                bidArr[r] = rowVol * (1.0 - rowBuyFrac)
            }

            if (realDelta != null && totalVol > 0.0) {
                val clampedDelta = realDelta.coerceIn(-totalVol, totalVol)
                val targetAsk = (totalVol + clampedDelta) * 0.5
                val targetBid = (totalVol - clampedDelta) * 0.5
                val curAsk = askArr.sum()
                val curBid = bidArr.sum()
                val askScale = if (curAsk > 1e-12) targetAsk / curAsk else 0.0
                val bidScale = if (curBid > 1e-12) targetBid / curBid else 0.0
                for (r in 0 until safeRows) {
                    askArr[r] *= askScale
                    bidArr[r] *= bidScale
                }
            }

            var runMinD = 0.0
            var runMaxD = 0.0
            var runD = 0.0
            for (r in 0 until safeRows) {
                runD += (askArr[r] - bidArr[r])
                runMinD = min(runMinD, runD)
                runMaxD = max(runMaxD, runD)
            }

            // POC row = max(bid + ask)
            var pocIdx = 0
            var maxRowVol = -1.0
            val rowTotals = DoubleArray(safeRows)
            for (r in 0 until safeRows) {
                val rv = bidArr[r] + askArr[r]
                rowTotals[r] = rv
                if (rv > maxRowVol) {
                    maxRowVol = rv
                    pocIdx = r
                }
            }

            // Per-bar 70% Value Area expanding outward from POC
            val inVa = BooleanArray(safeRows)
            inVa[pocIdx] = true
            var vaVol = rowTotals[pocIdx]
            val targetVaVol = totalVol * 0.70
            var lo = pocIdx
            var hi = pocIdx
            while (vaVol < targetVaVol && (lo > 0 || hi < safeRows - 1)) {
                val nextDown = if (lo > 0) rowTotals[lo - 1] else -1.0
                val nextUp = if (hi < safeRows - 1) rowTotals[hi + 1] else -1.0
                if (nextUp >= nextDown) {
                    hi++
                    inVa[hi] = true
                    vaVol += rowTotals[hi]
                } else {
                    lo--
                    inVa[lo] = true
                    vaVol += rowTotals[lo]
                }
            }
            val valPrice = round((c.low + lo * rowH) / tick) * tick
            val vahPrice = round((c.low + (hi + 1) * rowH) / tick) * tick

            // Diagonal imbalances (bottom→top indexing: r = 0 is lowest price)
            val buyImb = BooleanArray(safeRows)
            val sellImb = BooleanArray(safeRows)
            var buyImbCnt = 0
            var sellImbCnt = 0
            for (r in 0 until safeRows) {
                if (r > 0 && askArr[r] > 0.0 && askArr[r] >= ratio * max(bidArr[r - 1], 1e-6)) {
                    buyImb[r] = true
                    buyImbCnt++
                }
                if (r < safeRows - 1 && bidArr[r] > 0.0 && bidArr[r] >= ratio * max(askArr[r + 1], 1e-6)) {
                    sellImb[r] = true
                    sellImbCnt++
                }
            }

            val buyZones = extractStackedRuns(buyImb, stackedNeed, i, c.low, rowH, isBuy = true)
            val sellZones = extractStackedRuns(sellImb, stackedNeed, i, c.low, rowH, isBuy = false)
            rawStacked += buyZones
            rawStacked += sellZones
            val stackedBuy = buyZones.isNotEmpty()
            val stackedSell = sellZones.isNotEmpty()

            // Unfinished auctions: both Bid & Ask actively traded at bar extreme (no zero exhaustion)
            val topBid = bidArr[safeRows - 1]
            val topAsk = askArr[safeRows - 1]
            val botBid = bidArr[0]
            val botAsk = askArr[0]
            val minAuctionSide = max(totalVol / (safeRows * 12.0), 1e-6)
            val unfinishedHigh = topBid >= minAuctionSide && topAsk >= minAuctionSide &&
                (min(topBid, topAsk) / max(topBid, topAsk)) >= 0.40 && abs(c.high - c.close) <= rowH * 1.1
            val unfinishedLow = botBid >= minAuctionSide && botAsk >= minAuctionSide &&
                (min(botBid, botAsk) / max(botBid, botAsk)) >= 0.40 && abs(c.close - c.low) <= rowH * 1.1

            val rowsDesc = (safeRows - 1 downTo 0).map { r ->
                FootprintLadderRow(
                    priceLow = c.low + r * rowH,
                    priceHigh = c.low + (r + 1) * rowH,
                    priceMid = c.low + (r + 0.5) * rowH,
                    bidVolume = bidArr[r],
                    askVolume = askArr[r],
                    isPoc = r == pocIdx,
                    inValueArea = inVa[r],
                    isBuyImbalance = buyImb[r],
                    isSellImbalance = sellImb[r]
                )
            }

            val totalBid = bidArr.sum()
            val totalAsk = askArr.sum()
            val barDelta = totalAsk - totalBid
            cvd += barDelta

            val pocPrice = round((c.low + (pocIdx + 0.5) * rowH) / tick) * tick
            out += FootprintCandleSummary(
                index = i,
                timestampMillis = c.timestamp.toEpochMilli(),
                rows = rowsDesc,
                totalBidVolume = totalBid,
                totalAskVolume = totalAsk,
                delta = barDelta,
                cumulativeDelta = cvd,
                maxDelta = runMaxD,
                minDelta = runMinD,
                pocPrice = pocPrice,
                vahPrice = vahPrice,
                valPrice = valPrice,
                buyImbalanceCount = buyImbCnt,
                sellImbalanceCount = sellImbCnt,
                hasStackedBuyImbalance = stackedBuy,
                hasStackedSellImbalance = stackedSell,
                unfinishedHigh = unfinishedHigh,
                unfinishedLow = unfinishedLow,
                isEstimated = isEst,
                open = c.open,
                high = c.high,
                low = c.low,
                close = c.close
            )
        }

        // Resolve mitigation bar for each stacked imbalance ray (close through far edge)
        val resolvedZones = rawStacked.map { z ->
            var mitIdx: Int? = null
            for (j in (z.startIndex + 1) until candles.size) {
                val cj = candles[j]
                if (z.isBuy && cj.close < z.priceLow) {
                    mitIdx = j
                    break
                } else if (!z.isBuy && cj.close > z.priceHigh) {
                    mitIdx = j
                    break
                }
            }
            z.copy(mitigatedIndex = mitIdx)
        }.takeLast(24)

        return TradingViewFootprintSnapshot(
            bars = out,
            stackedZones = resolvedZones,
            hasVolumeFeed = true,
            imbalanceRatio = ratio,
            config = cfg
        )
    }

    private fun extractStackedRuns(
        flags: BooleanArray,
        needed: Int,
        barIndex: Int,
        barLow: Double,
        rowH: Double,
        isBuy: Boolean
    ): List<StackedImbalanceZone> {
        val zones = mutableListOf<StackedImbalanceZone>()
        var runStart = -1
        var runLen = 0
        for (r in flags.indices) {
            if (flags[r]) {
                if (runStart == -1) runStart = r
                runLen++
            } else {
                if (runLen >= needed) {
                    zones += StackedImbalanceZone(
                        startIndex = barIndex,
                        mitigatedIndex = null,
                        priceLow = barLow + runStart * rowH,
                        priceHigh = barLow + (runStart + runLen) * rowH,
                        isBuy = isBuy,
                        levelCount = runLen
                    )
                }
                runStart = -1
                runLen = 0
            }
        }
        if (runLen >= needed) {
            zones += StackedImbalanceZone(
                startIndex = barIndex,
                mitigatedIndex = null,
                priceLow = barLow + runStart * rowH,
                priceHigh = barLow + (runStart + runLen) * rowH,
                isBuy = isBuy,
                levelCount = runLen
            )
        }
        return zones
    }
}

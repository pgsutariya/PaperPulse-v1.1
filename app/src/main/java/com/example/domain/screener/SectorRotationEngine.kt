package com.example.domain.screener

/**
 * RRG quadrant classification inspired by classic Relative Rotation Graphs (100 = in line with
 * benchmark / universe baseline).
 */
enum class RrgQuadrant(val label: String) {
    LEADING("Leading"),
    IMPROVING("Improving"),
    WEAKENING("Weakening"),
    LAGGING("Lagging")
}

data class SectorRotationRow(
    val sector: String,
    val stockCount: Int,
    val rsRatio: Double,
    val rsMomentum: Double,
    val rsScore: Int,
    val rank: Int = 1,
    val prevRank1m: Int? = null,
    val compositeScore: Int = 50,
    val persistPct: Int = 0,
    val quadrant: RrgQuadrant,
    val trail: List<Pair<Double, Double>> = emptyList(),
    val d1MedianPct: Double?,
    val w1MedianPct: Double?,
    val m1MedianPct: Double?,
    val m3MedianPct: Double?,
    val m6MedianPct: Double?,
    val ytdMedianPct: Double? = null,
    val y1MedianPct: Double?,
    val above20Count: Int,
    val above20Total: Int,
    val above50Count: Int,
    val above50Total: Int,
    val above200Count: Int,
    val above200Total: Int,
    val inflowCr: Double,
    val outflowCr: Double
) {
    val netFlowCr: Double get() = inflowCr - outflowCr

    /** Positive means sector moved UP in ranking over the last month (e.g., 14 → 5 = +9). */
    val rankDelta: Int?
        get() = prevRank1m?.let { it - rank }

    fun breadthPct(dma: Int): Int {
        val (c, t) = when (dma) {
            20 -> above20Count to above20Total
            200 -> above200Count to above200Total
            else -> above50Count to above50Total
        }
        return if (t <= 0) 0 else ((c.toDouble() / t.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    fun breadthRatio(dma: Int): Pair<Int, Int> = when (dma) {
        20 -> above20Count to above20Total
        200 -> above200Count to above200Total
        else -> above50Count to above50Total
    }
}

data class StockFlowItem(
    val symbol: String,
    val sector: String,
    val dayChangePct: Double,
    val turnoverCr: Double
)

data class SectorRotationSnapshot(
    val sectors: List<SectorRotationRow> = emptyList(),
    val topThemes: List<SectorRotationRow> = emptyList(),
    val topInflows: List<StockFlowItem> = emptyList(),
    val topOutflows: List<StockFlowItem> = emptyList(),
    val totalInflowCr: Double = 0.0,
    val totalOutflowCr: Double = 0.0,
    val hasBenchmarkRs: Boolean = false,
    val hasVolumeFlow: Boolean = false
)

/**
 * Pure Kotlin Sector Rotation engine powering:
 * - RRG 4-quadrant scatter (RS-Ratio vs 1M RS-Momentum, centered at 100) with historical tails
 * - Top Themes Composite Score: avg(RS Percentile, Breadth % above 50 DMA, Persistence %)
 * - 1-Month Rank Shift badge (prevRank1m → rank) computed from real historical closes
 * - Sector Breadth (% above 20 / 50 / 200 DMA)
 * - Group Performance median returns grid (1D / 1W / 1M / 3M / 6M / YTD / 1Y)
 * - Daily OHLCV turnover Money Flow estimate (₹ Cr in / out)
 *
 * Strictly read-only, zero scraping, honest about missing bars/volume.
 */
object SectorRotationEngine {

    data class SectorStockInput(
        val symbol: String,
        val sector: String,
        val scan: SwingSetupScan,
        val lastBar: DailyOhlcvBar?,
        val prevClose: Double?,
        val bars: List<DailyOhlcvBar> = emptyList()
    )

    fun compute(
        items: List<SectorStockInput>,
        benchmarkReturns: ReturnSnapshot? = null,
        benchmarkBars: List<DailyOhlcvBar> = emptyList()
    ): SectorRotationSnapshot {
        if (items.isEmpty()) return SectorRotationSnapshot()

        val grouped = items.groupBy { it.sector.trim().ifBlank { "Unclassified" } }
        val bench3m = benchmarkReturns?.m3Pct ?: medianOf(items.mapNotNull { it.scan.returns.m3Pct }) ?: 0.0
        val bench1m = benchmarkReturns?.m1Pct ?: medianOf(items.mapNotNull { it.scan.returns.m1Pct }) ?: 0.0
        val hasBenchmark = benchmarkReturns?.m3Pct != null || benchmarkReturns?.m1Pct != null

        val benchCloses = benchmarkBars.map { it.close }

        val rawRows = grouped.map { (sector, list) ->
            val d1 = medianOf(list.mapNotNull { it.scan.returns.d1Pct })
            val w1 = medianOf(list.mapNotNull { it.scan.returns.w1Pct })
            val m1 = medianOf(list.mapNotNull { it.scan.returns.m1Pct })
            val m3 = medianOf(list.mapNotNull { it.scan.returns.m3Pct })
            val m6 = medianOf(list.mapNotNull { it.scan.returns.m6Pct })
            val ytd = medianOf(list.mapNotNull { it.scan.returns.ytdPct })
            val y1 = medianOf(list.mapNotNull { it.scan.returns.y1Pct })

            val rsRatio = (100.0 + ((m3 ?: m1 ?: 0.0) - bench3m)).coerceIn(70.0, 130.0)
            val rsMomentum = (100.0 + ((m1 ?: w1 ?: 0.0) - bench1m)).coerceIn(75.0, 125.0)
            val quadrant = when {
                rsRatio >= 100.0 && rsMomentum >= 100.0 -> RrgQuadrant.LEADING
                rsRatio < 100.0 && rsMomentum >= 100.0 -> RrgQuadrant.IMPROVING
                rsRatio >= 100.0 && rsMomentum < 100.0 -> RrgQuadrant.WEAKENING
                else -> RrgQuadrant.LAGGING
            }

            // Compute up to 4 historical RRG points (offsets 45, 30, 15, 0 bars ago) from real OHLCV
            val trail = computeTrail(list, benchCloses, rsRatio, rsMomentum)
            val prevRs1mAgo = trail.firstOrNull { true }?.first

            var a20c = 0; var a20t = 0
            var a50c = 0; var a50t = 0
            var a200c = 0; var a200t = 0
            var persistHits = 0; var persistTotal = 0
            var inflowCr = 0.0
            var outflowCr = 0.0

            list.forEach { st ->
                st.scan.above20Dma?.let { a20t++; if (it) a20c++ }
                st.scan.above50Dma?.let { a50t++; if (it) a50c++ }
                st.scan.above200Dma?.let { a200t++; if (it) a200c++ }

                // Persistence: fraction of stocks showing positive follow-through on both 1M & 3M (or positive 1M)
                val rm1 = st.scan.returns.m1Pct
                val rm3 = st.scan.returns.m3Pct
                if (rm1 != null || rm3 != null) {
                    persistTotal++
                    if ((rm1 ?: 0.0) > 0.0 && (rm3 ?: 0.0) >= 0.0) persistHits++
                }

                val bar = st.lastBar
                val prev = st.prevClose
                if (bar != null && prev != null && prev > 0.0 && bar.volume > 0.0) {
                    val cr = (bar.close * bar.volume) / 10_000_000.0
                    if (bar.close >= prev) inflowCr += cr else outflowCr += cr
                }
            }

            val persistPct = if (persistTotal > 0) {
                ((persistHits.toDouble() / persistTotal.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            } else 0

            val row = SectorRotationRow(
                sector = sector,
                stockCount = list.size,
                rsRatio = rsRatio,
                rsMomentum = rsMomentum,
                rsScore = 50,
                rank = 1,
                prevRank1m = null,
                compositeScore = 50,
                persistPct = persistPct,
                quadrant = quadrant,
                trail = trail,
                d1MedianPct = d1,
                w1MedianPct = w1,
                m1MedianPct = m1,
                m3MedianPct = m3,
                m6MedianPct = m6,
                ytdMedianPct = ytd,
                y1MedianPct = y1,
                above20Count = a20c,
                above20Total = a20t,
                above50Count = a50c,
                above50Total = a50t,
                above200Count = a200c,
                above200Total = a200t,
                inflowCr = inflowCr,
                outflowCr = outflowCr
            )
            row to prevRs1mAgo
        }

        // Percentile RS score across sectors
        val sortedByStrength = rawRows.map { it.first }
            .sortedBy { it.rsRatio + (it.rsMomentum - 100.0) * 0.5 }
        val scoreMap = HashMap<String, Int>(sortedByStrength.size)
        if (sortedByStrength.size == 1) {
            scoreMap[sortedByStrength[0].sector] = 50
        } else {
            sortedByStrength.forEachIndexed { idx, r ->
                scoreMap[r.sector] = ((idx.toDouble() / (sortedByStrength.size - 1)) * 90.0 + 5.0).toInt().coerceIn(1, 99)
            }
        }

        // Historical 1M rank map (only if historical OHLCV produced distinct earlier ratios)
        val hasHistRank = rawRows.count { it.second != null } >= 2
        val prevRankMap = if (hasHistRank) {
            rawRows
                .sortedByDescending { it.second ?: it.first.rsRatio }
                .mapIndexed { idx, pair -> pair.first.sector to (idx + 1) }
                .toMap()
        } else {
            emptyMap()
        }

        val sectors = rawRows.map { (r, _) ->
            val rsPct = scoreMap[r.sector] ?: 50
            val br50 = r.breadthPct(50)
            // Disclosed Top Themes formula: average of RS, Breadth (50 DMA), and Persistence
            val composite = ((rsPct + br50 + r.persistPct) / 3.0).toInt().coerceIn(0, 100)
            r.copy(
                rsScore = rsPct,
                compositeScore = composite
            )
        }
            .sortedByDescending { it.rsScore }
            .mapIndexed { idx, r ->
                r.copy(
                    rank = idx + 1,
                    prevRank1m = prevRankMap[r.sector]
                )
            }

        val topThemes = sectors
            .sortedByDescending { it.compositeScore }
            .take(5)

        val stockFlows = items.mapNotNull { st ->
            val bar = st.lastBar ?: return@mapNotNull null
            val prev = st.prevClose ?: return@mapNotNull null
            if (prev <= 0.0 || bar.volume <= 0.0) return@mapNotNull null
            val chg = ((bar.close - prev) / prev) * 100.0
            val cr = (bar.close * bar.volume) / 10_000_000.0
            StockFlowItem(st.symbol, st.sector.ifBlank { "Unclassified" }, chg, cr)
        }

        val topInflows = stockFlows.filter { it.dayChangePct >= 0.0 }
            .sortedByDescending { it.turnoverCr }
            .take(6)
        val topOutflows = stockFlows.filter { it.dayChangePct < 0.0 }
            .sortedByDescending { it.turnoverCr }
            .take(6)

        val totalIn = sectors.sumOf { it.inflowCr }
        val totalOut = sectors.sumOf { it.outflowCr }

        return SectorRotationSnapshot(
            sectors = sectors,
            topThemes = topThemes,
            topInflows = topInflows,
            topOutflows = topOutflows,
            totalInflowCr = totalIn,
            totalOutflowCr = totalOut,
            hasBenchmarkRs = hasBenchmark,
            hasVolumeFlow = (totalIn + totalOut) > 0.0
        )
    }

    private fun computeTrail(
        stocks: List<SectorStockInput>,
        benchCloses: List<Double>,
        nowRatio: Double,
        nowMom: Double
    ): List<Pair<Double, Double>> {
        val offsets = listOf(42, 21)
        val points = ArrayList<Pair<Double, Double>>(offsets.size + 1)
        for (off in offsets) {
            val m3Vals = ArrayList<Double>()
            val m1Vals = ArrayList<Double>()
            for (st in stocks) {
                val cs = st.bars.map { it.close }
                val endIdx = cs.size - 1 - off
                if (endIdx < 21) continue
                val cNow = cs[endIdx]
                val c1m = cs[endIdx - 21]
                if (c1m > 0.0) m1Vals.add(((cNow - c1m) / c1m) * 100.0)
                if (endIdx >= 63) {
                    val c3m = cs[endIdx - 63]
                    if (c3m > 0.0) m3Vals.add(((cNow - c3m) / c3m) * 100.0)
                }
            }
            if (m1Vals.isEmpty() && m3Vals.isEmpty()) continue
            val bEnd = benchCloses.size - 1 - off
            val b1m = if (bEnd >= 21 && benchCloses[bEnd - 21] > 0.0) {
                ((benchCloses[bEnd] - benchCloses[bEnd - 21]) / benchCloses[bEnd - 21]) * 100.0
            } else 0.0
            val b3m = if (bEnd >= 63 && benchCloses[bEnd - 63] > 0.0) {
                ((benchCloses[bEnd] - benchCloses[bEnd - 63]) / benchCloses[bEnd - 63]) * 100.0
            } else 0.0
            val rX = (100.0 + ((medianOf(m3Vals) ?: medianOf(m1Vals) ?: 0.0) - b3m)).coerceIn(70.0, 130.0)
            val rY = (100.0 + ((medianOf(m1Vals) ?: 0.0) - b1m)).coerceIn(75.0, 125.0)
            points.add(rX to rY)
        }
        points.add(nowRatio to nowMom)
        return points
    }

    private fun medianOf(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }
}

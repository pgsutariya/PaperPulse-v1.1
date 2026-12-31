package com.example

import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.ReturnSnapshot
import com.example.domain.screener.RrgQuadrant
import com.example.domain.screener.SectorRotationEngine
import com.example.domain.screener.SwingSetupScannerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SectorRotationEngineTest {

    @Test
    fun classifiesLeadingAndLaggingQuadrantsAndTurnoverFlows() {
        val pharmaBars = (0 until 130).map { i ->
            val c = 100.0 + i * 0.9
            DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 1_000_000.0)
        }
        val metalsBars = (0 until 130).map { i ->
            val c = 200.0 - i * 0.6
            DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 800_000.0)
        }

        val pharmaScan = SwingSetupScannerEngine.evaluate(pharmaBars)
        val metalsScan = SwingSetupScannerEngine.evaluate(metalsBars)

        val snap = SectorRotationEngine.compute(
            items = listOf(
                SectorRotationEngine.SectorStockInput(
                    symbol = "DIVISLAB",
                    sector = "Pharma",
                    scan = pharmaScan,
                    lastBar = pharmaBars.last(),
                    prevClose = pharmaBars[pharmaBars.lastIndex - 1].close
                ),
                SectorRotationEngine.SectorStockInput(
                    symbol = "TATASTEEL",
                    sector = "Metals",
                    scan = metalsScan,
                    lastBar = metalsBars.last(),
                    prevClose = metalsBars[metalsBars.lastIndex - 1].close
                )
            ),
            benchmarkReturns = ReturnSnapshot(m1Pct = 1.0, m3Pct = 3.0)
        )

        assertTrue(snap.hasBenchmarkRs)
        assertTrue(snap.hasVolumeFlow)
        val pharma = snap.sectors.first { it.sector == "Pharma" }
        val metals = snap.sectors.first { it.sector == "Metals" }
        assertEquals(RrgQuadrant.LEADING, pharma.quadrant)
        assertEquals(RrgQuadrant.LAGGING, metals.quadrant)
        assertEquals(100, pharma.breadthPct(50))
        assertEquals(0, metals.breadthPct(50))
        assertTrue(pharma.inflowCr > 0.0)
        assertTrue(metals.outflowCr > 0.0)
        assertEquals("DIVISLAB", snap.topInflows.first().symbol)
        assertEquals("TATASTEEL", snap.topOutflows.first().symbol)
    }
}

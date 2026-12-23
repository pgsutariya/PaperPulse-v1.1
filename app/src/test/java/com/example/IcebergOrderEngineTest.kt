package com.example

import com.example.domain.iceberg.DetectedIcebergStatus
import com.example.domain.iceberg.IcebergOrderEngine
import com.example.domain.iceberg.IcebergOrderStatus
import com.example.domain.iceberg.IcebergSliceMode
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcebergOrderEngineTest {

    @Test
    fun freezeLimitAutoSplit_slicesNiftyAbove1800IntoCompliantLegs() {
        val split = IcebergOrderEngine.autoSplitFreezeLimit(
            totalQty = 5_000L,
            symbol = "NIFTY24DECFUT",
            segment = MarketSegment.NSE,
            lotSize = 25
        )
        assertNotNull(split)
        val (sliceQty, legs) = split!!
        assertTrue("Slice must be <= NIFTY freeze limit 1800", sliceQty <= 1_800L)
        assertEquals(0L, sliceQty % 25L)
        assertTrue("Total leg capacity must cover 5000", sliceQty * legs >= 5_000L)
    }

    @Test
    fun createIcebergOrder_exposesOnlyLeg1AndKeepsBalanceHidden() {
        val order = IcebergOrderEngine.createIcebergOrder(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            side = OrderSide.BUY,
            limitPrice = 2500.0,
            totalQty = 1_000L,
            sliceMode = IcebergSliceMode.DISCLOSED_QTY,
            disclosedQtyInput = 200L
        ).getOrThrow()

        assertEquals(IcebergOrderStatus.ACTIVE, order.status)
        assertEquals(200L, order.activeLegQty)
        assertEquals(800L, order.hiddenReserveQty)
        assertEquals(5, order.splitLegCount)
        assertEquals(0L, order.filledQty)
    }

    @Test
    fun splitLegsMode_computesEvenSlicesFor2To20Legs() {
        val order = IcebergOrderEngine.createIcebergOrder(
            symbol = "BTCUSDT",
            segment = MarketSegment.CRYPTO,
            side = OrderSide.SELL,
            limitPrice = 95000.0,
            totalQty = 100L,
            sliceMode = IcebergSliceMode.SPLIT_LEGS,
            splitLegCountInput = 10
        ).getOrThrow()

        assertEquals(10L, order.disclosedQty)
        assertEquals(10, order.splitLegCount)
        assertEquals(90L, order.hiddenReserveQty)
    }

    @Test
    fun processMarketTick_reloadsNextSliceDeterministicallyUntilCompleted() {
        val initial = IcebergOrderEngine.createIcebergOrder(
            symbol = "HDFCBANK",
            segment = MarketSegment.NSE,
            side = OrderSide.BUY,
            limitPrice = 1700.0,
            totalQty = 1_000L,
            sliceMode = IcebergSliceMode.DISCLOSED_QTY,
            disclosedQtyInput = 250L
        ).getOrThrow()

        // Tick above limit should not fill BUY iceberg
        val untouched = IcebergOrderEngine.processMarketTick(initial, tickPrice = 1705.0, tickVolume = 500L)
        assertEquals(0L, untouched.filledQty)
        assertEquals(IcebergOrderStatus.ACTIVE, untouched.status)

        // Partial fill inside Leg 1
        val partial1 = IcebergOrderEngine.processMarketTick(initial, tickPrice = 1700.0, tickVolume = 100L)
        assertEquals(100L, partial1.filledQty)
        assertEquals(150L, partial1.activeLegRemainingQty)
        assertEquals(750L, partial1.hiddenReserveQty)
        assertEquals(IcebergOrderStatus.PARTIALLY_FILLED, partial1.status)

        // Fill remaining 150 of Leg 1 + trigger automatic reload of Leg 2
        val afterReload = IcebergOrderEngine.processMarketTick(partial1, tickPrice = 1699.5, tickVolume = 150L)
        assertEquals(250L, afterReload.filledQty)
        assertEquals(2, afterReload.activeLegNumber)
        assertEquals(250L, afterReload.activeLegRemainingQty)
        assertEquals(500L, afterReload.hiddenReserveQty)
        assertEquals(1, afterReload.sliceFills.size)

        // Sweep remaining 750 -> COMPLETED
        val completed = IcebergOrderEngine.processMarketTick(afterReload, tickPrice = 1698.0, tickVolume = 900L)
        assertEquals(1_000L, completed.filledQty)
        assertEquals(0L, completed.hiddenReserveQty)
        assertEquals(0L, completed.activeLegRemainingQty)
        assertEquals(IcebergOrderStatus.COMPLETED, completed.status)
        assertEquals(4, completed.sliceFills.size)
    }

    @Test
    fun cancelIcebergOrder_preservesPartialFillAndClearsHiddenReserve() {
        val initial = IcebergOrderEngine.createIcebergOrder(
            symbol = "GOLD",
            segment = MarketSegment.MCX,
            side = OrderSide.SELL,
            limitPrice = 75000.0,
            totalQty = 100L,
            sliceMode = IcebergSliceMode.DISCLOSED_QTY,
            disclosedQtyInput = 25L
        ).getOrThrow()
        val partial = IcebergOrderEngine.processMarketTick(initial, tickPrice = 75010.0, tickVolume = 30L)
        val canceled = IcebergOrderEngine.cancelIcebergOrder(partial)

        assertEquals(IcebergOrderStatus.CANCELED, canceled.status)
        assertEquals(30L, canceled.filledQty)
        assertEquals(0L, canceled.hiddenReserveQty)
        assertEquals(0L, canceled.activeLegQty)
    }

    @Test
    fun institutionalIcebergs_pinAbsorptionThenExhaustOrBreak() {
        val markers = IcebergOrderEngine.spawnInstitutionalIcebergs(
            symbol = "NIFTY",
            referencePrice = 24150.0,
            vwap = 24120.0,
            pdh = 24250.0,
            pdl = 24050.0,
            tickSize = 0.05,
            lotSize = 25
        )
        assertTrue("Should spawn VWAP/PDH/PDL/Round markers", markers.size >= 4)

        val buyVwap = markers.first { it.side == OrderSide.BUY }
        val pinRes = IcebergOrderEngine.processAbsorptionTick(
            markers = listOf(buyVwap),
            tickPrice = buyVwap.priceLevel - 0.05,
            tickVolume = buyVwap.displayedSize,
            tickSize = 0.05
        )
        assertTrue("Active iceberg should pin price flat", pinRes.wasPinnedByIceberg)
        assertEquals(buyVwap.priceLevel, pinRes.effectivePrice, 0.01)

        // Heavy volume exhausts the hidden reserve
        val exhaustRes = IcebergOrderEngine.processAbsorptionTick(
            markers = pinRes.markers,
            tickPrice = buyVwap.priceLevel,
            tickVolume = buyVwap.estimatedReserveQty * 2L,
            tickSize = 0.05
        )
        assertEquals(DetectedIcebergStatus.EXHAUSTED, exhaustRes.markers.first().status)

        // Aggressive pierce far beyond wall marks it BROKEN
        val pdhSell = markers.first { it.side == OrderSide.SELL }
        val breakRes = IcebergOrderEngine.processAbsorptionTick(
            markers = listOf(pdhSell),
            tickPrice = pdhSell.priceLevel * 1.02,
            tickVolume = 50L,
            tickSize = 0.05
        )
        assertEquals(DetectedIcebergStatus.BROKEN, breakRes.markers.first().status)
    }

    @Test
    fun domLadder_supports5And20DepthWithIcebergBadges() {
        val markers = IcebergOrderEngine.spawnInstitutionalIcebergs("NIFTY", 24150.0, vwap = 24149.95, tickSize = 0.05)
        val snap5 = IcebergOrderEngine.buildDomLadder("NIFTY", 24150.0, 0.05, depth = 5, markers = markers)
        val snap20 = IcebergOrderEngine.buildDomLadder("NIFTY", 24150.0, 0.05, depth = 20, markers = markers)

        assertEquals(10, snap5.rows.size)
        assertEquals(40, snap20.rows.size)
        assertTrue("Nearby VWAP iceberg row should be flagged", snap5.rows.any { it.hasBidIceberg })
    }
}

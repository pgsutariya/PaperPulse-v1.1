package com.example.ui.screens.signals

import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.model.ValidityType
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternZone
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Timeframe
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.screens.chart.ChartZoneBoxSpec
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Maps an advisory [PatternSignal] into a pre-filled [InstrumentDetailRoute] for the Order Ticket.
 * Strictly advisory: populates draft fields only and NEVER auto-submits an order.
 */
object PatternSetupRouteMapper {

    fun buildPrefilledOrderRoute(
        setup: PatternSignal,
        useTarget2: Boolean = false
    ): InstrumentDetailRoute = buildPrefilledOrderRoute(
        setup = setup,
        targetIndex = if (useTarget2) 2 else 1
    )

    fun buildPrefilledOrderRoute(
        setup: PatternSignal,
        targetIndex: Int
    ): InstrumentDetailRoute {
        val side = if (setup.side == TradeSide.LONG) OrderSide.BUY else OrderSide.SELL
        val chosenTarget = when (targetIndex) {
            3 -> setup.target3
            2 -> setup.target2
            else -> setup.target1
        }
        val product = if (setup.timeframe.durationMillis >= Timeframe.H1.durationMillis) {
            ProductType.CARRY_FORWARD
        } else {
            ProductType.INTRADAY
        }
        val validity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT else ValidityType.DAY
        return InstrumentDetailRoute(
            symbol = setup.symbol,
            prefillSide = side.name,
            prefillEntry = formatDecimal(setup.entryPrice),
            prefillSl = formatDecimal(setup.stopLoss),
            prefillTarget = formatDecimal(chosenTarget),
            prefillProduct = product.name,
            prefillValidity = validity.name,
            prefillStrategyTag = setup.patternType.shortLabel
        )
    }

    private fun formatDecimal(value: Double): String =
        BigDecimal.valueOf(value)
            .setScale(if (value >= 100.0) 2 else 4, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
}

/**
 * Maps active [PatternZone] records to Lightweight Charts `addZoneBox(...)` overlay specs.
 * Invalidated zones are excluded so invalidated Order Blocks disappear cleanly from the chart.
 */
object PatternZoneChartMapper {

    fun toZoneBoxSpecs(
        zones: List<PatternZone>,
        activeTimeframe: Timeframe,
        latestCandleEpochMillis: Long,
        maxZones: Int = 8
    ): List<ChartZoneBoxSpec> {
        return zones
            .asSequence()
            .filter { !it.isInvalidated }
            .filter { z ->
                z.timeframe == activeTimeframe || z.timeframe == Timeframe.M30
            }
            .sortedByDescending { it.startTimeMillis }
            .take(maxZones.coerceAtLeast(1))
            .map { z ->
                val endMillis = maxOf(z.endTimeMillis, latestCandleEpochMillis, z.startTimeMillis + z.timeframe.durationMillis)
                ChartZoneBoxSpec(
                    id = z.id,
                    high = z.high,
                    low = z.low,
                    startTimeSec = z.startTimeMillis / 1000L,
                    endTimeSec = endMillis / 1000L,
                    colorHex = z.colorHex,
                    label = z.label
                )
            }
            .toList()
    }
}

package com.example.domain.chart

import java.math.BigDecimal
import java.math.RoundingMode

/** Supported interactive chart drawing tools rendered strictly inside the chart WebView. */
enum class DrawingToolType(val label: String, val defaultColorHex: String) {
    HORIZONTAL_LINE("Horizontal Line", "#F59E0B"),
    TRENDLINE("Trendline", "#38BDF8"),
    RAY("Trend Ray", "#22C55E"),
    FIB_RETRACEMENT("Fibonacci Retracement", "#A855F7"),
    RECTANGLE_ZONE("Supply / Demand Zone", "#EC4899")
}

/**
 * User-authored chart drawing anchor definition stored in pure domain memory/state and compiled
 * to WebView drawing instructions (never overlaid with Compose widgets over chart surfaces).
 *
 * @property id Unique drawing ID.
 * @property symbol Instrument symbol this drawing belongs to.
 * @property tool Drawing geometry type.
 * @property label Optional human-readable tag.
 * @property priceStart First price anchor (or horizontal price level).
 * @property priceEnd Second price anchor (used by trendlines, Fibonacci, and zones).
 * @property timeStartSec Start candle epoch time in seconds.
 * @property timeEndSec End candle epoch time in seconds.
 * @property colorHex CSS hex color string.
 */
data class ChartDrawing(
    val id: String,
    val symbol: String,
    val tool: DrawingToolType,
    val label: String,
    val priceStart: BigDecimal,
    val priceEnd: BigDecimal = priceStart,
    val timeStartSec: Long = 0L,
    val timeEndSec: Long = 0L,
    val colorHex: String = tool.defaultColorHex
)

/** Compiled horizontal level (including Fibonacci retracement levels) passed into chart WebView. */
data class CompiledHorizontalLevel(
    val id: String,
    val price: BigDecimal,
    val label: String,
    val colorHex: String,
    val dashed: Boolean = false
)

/** Compiled two-point line segment or ray passed into chart WebView. */
data class CompiledTrendSegment(
    val id: String,
    val timeStartSec: Long,
    val priceStart: BigDecimal,
    val timeEndSec: Long,
    val priceEnd: BigDecimal,
    val extendRight: Boolean,
    val label: String,
    val colorHex: String
)

/** Compiled shaded price zone rectangle passed into chart WebView. */
data class CompiledZoneOverlay(
    val id: String,
    val timeStartSec: Long,
    val timeEndSec: Long,
    val priceHigh: BigDecimal,
    val priceLow: BigDecimal,
    val label: String,
    val colorHex: String
)

/** Complete compiled drawing payload rendered inside the chart WebView canvas. */
data class CompiledDrawingSet(
    val horizontalLevels: List<CompiledHorizontalLevel> = emptyList(),
    val trendSegments: List<CompiledTrendSegment> = emptyList(),
    val zones: List<CompiledZoneOverlay> = emptyList()
)

/**
 * Pure-Kotlin compiler that transforms [ChartDrawing] definitions into chart-engine primitives
 * (including standard Fibonacci ratios `0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0`).
 */
object DrawingOverlayCompiler {

    /** Standard Fibonacci retracement ratios. */
    val FIB_RATIOS: List<Double> = listOf(0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0)

    /**
     * Compiles a list of [ChartDrawing] items into WebView-ready [CompiledDrawingSet] overlays.
     */
    fun compile(drawings: List<ChartDrawing>): CompiledDrawingSet {
        val hLines = mutableListOf<CompiledHorizontalLevel>()
        val segments = mutableListOf<CompiledTrendSegment>()
        val zones = mutableListOf<CompiledZoneOverlay>()

        drawings.forEach { d ->
            when (d.tool) {
                DrawingToolType.HORIZONTAL_LINE -> {
                    hLines += CompiledHorizontalLevel(
                        id = d.id,
                        price = d.priceStart.setScale(2, RoundingMode.HALF_UP),
                        label = d.label.ifBlank { "H-Line ${d.priceStart.setScale(2, RoundingMode.HALF_UP)}" },
                        colorHex = d.colorHex,
                        dashed = false
                    )
                }
                DrawingToolType.TRENDLINE -> {
                    segments += CompiledTrendSegment(
                        id = d.id,
                        timeStartSec = d.timeStartSec,
                        priceStart = d.priceStart.setScale(2, RoundingMode.HALF_UP),
                        timeEndSec = d.timeEndSec,
                        priceEnd = d.priceEnd.setScale(2, RoundingMode.HALF_UP),
                        extendRight = false,
                        label = d.label.ifBlank { "Trendline" },
                        colorHex = d.colorHex
                    )
                }
                DrawingToolType.RAY -> {
                    segments += CompiledTrendSegment(
                        id = d.id,
                        timeStartSec = d.timeStartSec,
                        priceStart = d.priceStart.setScale(2, RoundingMode.HALF_UP),
                        timeEndSec = d.timeEndSec,
                        priceEnd = d.priceEnd.setScale(2, RoundingMode.HALF_UP),
                        extendRight = true,
                        label = d.label.ifBlank { "Ray" },
                        colorHex = d.colorHex
                    )
                }
                DrawingToolType.FIB_RETRACEMENT -> {
                    val high = d.priceStart.max(d.priceEnd)
                    val low = d.priceStart.min(d.priceEnd)
                    val range = high.subtract(low)
                    FIB_RATIOS.forEach { ratio ->
                        val levelPrice = high.subtract(range.multiply(BigDecimal.valueOf(ratio)))
                            .setScale(2, RoundingMode.HALF_UP)
                        val pct = String.format(java.util.Locale.US, "%.1f%%", ratio * 100.0)
                        hLines += CompiledHorizontalLevel(
                            id = "${d.id}_fib_$ratio",
                            price = levelPrice,
                            label = "Fib $pct (${levelPrice.toPlainString()})",
                            colorHex = d.colorHex,
                            dashed = ratio != 0.0 && ratio != 1.0 && ratio != 0.618
                        )
                    }
                }
                DrawingToolType.RECTANGLE_ZONE -> {
                    zones += CompiledZoneOverlay(
                        id = d.id,
                        timeStartSec = d.timeStartSec,
                        timeEndSec = d.timeEndSec,
                        priceHigh = d.priceStart.max(d.priceEnd).setScale(2, RoundingMode.HALF_UP),
                        priceLow = d.priceStart.min(d.priceEnd).setScale(2, RoundingMode.HALF_UP),
                        label = d.label.ifBlank { "Zone" },
                        colorHex = d.colorHex
                    )
                }
            }
        }
        return CompiledDrawingSet(
            horizontalLevels = hLines,
            trendSegments = segments,
            zones = zones
        )
    }
}

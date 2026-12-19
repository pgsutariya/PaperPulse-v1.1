package com.example.domain.chart

import com.example.domain.engine.RiskMath
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.Position
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

enum class DraggableLineKind {
    ALERT,
    POS_SL,
    POS_TARGET,
    DRAFT_SL,
    DRAFT_TARGET
}

data class ChartDraggableTarget(
    val id: String,
    val kind: DraggableLineKind,
    val price: Double,
    val label: String,
    val colorHex: String
)

data class ChartDragReadout(
    val kind: DraggableLineKind,
    val lineId: String,
    val label: String,
    val newPrice: Double,
    val formattedPrice: String,
    val pnlText: String?,
    val rrText: String?,
    val colorHex: String
)

object ChartDragHelper {

    fun snapPriceToTick(rawPrice: Double, tickSize: Double): Double {
        if (!rawPrice.isFinite() || rawPrice <= 0.0) return rawPrice
        val tick = if (tickSize.isFinite() && tickSize > 0.0) tickSize else 0.05
        val steps = round(rawPrice / tick)
        val snapped = (steps * tick).coerceAtLeast(tick)
        val scale = BigDecimal.valueOf(tick).stripTrailingZeros().scale().coerceIn(0, 4)
        return BigDecimal.valueOf(snapped)
            .setScale(scale, RoundingMode.HALF_UP)
            .toDouble()
    }

    fun computeProjectedReadout(
        target: ChartDraggableTarget,
        rawNewPrice: Double,
        position: Position?,
        segment: MarketSegment,
        tickSize: Double
    ): ChartDragReadout {
        val snapped = snapPriceToTick(rawNewPrice, tickSize)
        val formatted = RiskMath.formatPrice(BigDecimal.valueOf(snapped), segment)
        var pnlText: String? = null
        var rrText: String? = null

        when (target.kind) {
            DraggableLineKind.ALERT -> {
                pnlText = "Alert Level"
            }
            DraggableLineKind.POS_SL, DraggableLineKind.POS_TARGET -> {
                if (position != null && position.quantity > 0) {
                    val entry = position.averageEntryPrice.toDouble()
                    val isBuy = position.side == OrderSide.BUY
                    val diff = if (isBuy) snapped - entry else entry - snapped
                    val projectedPnl = diff * position.quantity.toDouble()
                    val sign = if (projectedPnl >= 0.0) "+" else "-"
                    val absPnl = BigDecimal.valueOf(abs(projectedPnl)).setScale(2, RoundingMode.HALF_UP)
                    pnlText = "$sign${RiskMath.formatCurrency(absPnl, segment)}"

                    val slPx = if (target.kind == DraggableLineKind.POS_SL) snapped else position.activeSlPrice?.toDouble()
                    val tgtPx = if (target.kind == DraggableLineKind.POS_TARGET) snapped else position.activeTargetPrice?.toDouble()
                    if (slPx != null && tgtPx != null) {
                        val risk = abs(entry - slPx)
                        val reward = abs(tgtPx - entry)
                        if (risk > 1e-6 && reward > 1e-6) {
                            val ratio = reward / risk
                            rrText = String.format(Locale.US, "1:%.1fR", ratio)
                        }
                    }
                }
            }
            DraggableLineKind.DRAFT_SL -> pnlText = "Draft SL"
            DraggableLineKind.DRAFT_TARGET -> pnlText = "Draft Target"
        }

        return ChartDragReadout(
            kind = target.kind,
            lineId = target.id,
            label = target.label,
            newPrice = snapped,
            formattedPrice = formatted,
            pnlText = pnlText,
            rrText = rrText,
            colorHex = target.colorHex
        )
    }
}

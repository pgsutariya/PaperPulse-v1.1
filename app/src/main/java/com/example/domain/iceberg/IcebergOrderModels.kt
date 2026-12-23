package com.example.domain.iceberg

import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class IcebergOrderStatus(val label: String) {
    ACTIVE("ACTIVE"),
    PARTIALLY_FILLED("PARTIALLY FILLED"),
    COMPLETED("COMPLETED"),
    CANCELED("CANCELED")
}

@Serializable
enum class IcebergSliceMode(val label: String) {
    DISCLOSED_QTY("Disclosed Qty"),
    SPLIT_LEGS("Split Legs")
}

@Serializable
data class IcebergSliceFill(
    val legNumber: Int,
    val filledQty: Long,
    val fillPrice: Double,
    val filledAtMillis: Long
)

/**
 * Deterministic parent order state for multi-asset Iceberg execution.
 * Only [activeLegQty] is exposed on the simulated order book at any time;
 * the remaining balance stays inside [hiddenReserveQty] until the active leg
 * reaches 100% fill and triggers an automatic slice reload at [limitPrice].
 */
@Serializable
data class IcebergOrder(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val side: OrderSide,
    val limitPrice: Double,
    val totalQty: Long,
    val disclosedQty: Long,
    val splitLegCount: Int,
    val lotSize: Int = 1,
    val activeLegNumber: Int = 1,
    val activeLegQty: Long,
    val activeLegFilledQty: Long = 0L,
    val hiddenReserveQty: Long,
    val filledQty: Long = 0L,
    val avgFillPrice: Double = 0.0,
    val status: IcebergOrderStatus = IcebergOrderStatus.ACTIVE,
    val autoSplitFreezeLimit: Boolean = false,
    val freezeLimitApplied: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long = createdAtMillis,
    val sliceFills: List<IcebergSliceFill> = emptyList()
) {
    val remainingQty: Long get() = (totalQty - filledQty).coerceAtLeast(0L)
    val activeLegRemainingQty: Long get() = (activeLegQty - activeLegFilledQty).coerceAtLeast(0L)
    val fillProgress: Float
        get() = if (totalQty > 0L) (filledQty.toFloat() / totalQty.toFloat()).coerceIn(0f, 1f) else 0f

    val isTerminal: Boolean
        get() = status == IcebergOrderStatus.COMPLETED || status == IcebergOrderStatus.CANCELED

    fun progressSummary(): String =
        String.format(
            Locale.US,
            "Filled: %,d / %,d | Active Leg: %,d | Hidden: %,d",
            filledQty,
            totalQty,
            activeLegRemainingQty,
            hiddenReserveQty
        )
}

@Serializable
enum class IcebergLevelTag(val label: String) {
    VWAP("VWAP"),
    PDH("PDH"),
    PDL("PDL"),
    ROUND_LEVEL("Round Level")
}

@Serializable
enum class DetectedIcebergStatus(val label: String) {
    ACTIVE("Active"),
    EXHAUSTED("Exhausted"),
    BROKEN("Broken")
}

/**
 * Institutional iceberg wall marker rendered on both the price chart overlay
 * and the 5/20-depth Order Book (DOM) ladder.
 */
@Serializable
data class DetectedIcebergMarker(
    val id: String,
    val symbol: String,
    val side: OrderSide,
    val priceLevel: Double,
    val displayedSize: Long,
    val estimatedReserveQty: Long,
    val absorbedVolume: Long = 0L,
    val reloadCount: Int = 0,
    val levelTag: IcebergLevelTag,
    val status: DetectedIcebergStatus = DetectedIcebergStatus.ACTIVE,
    val detectedAtMillis: Long,
    val lastReloadAtMillis: Long = detectedAtMillis,
    val isSimulated: Boolean = true
) {
    val remainingReserveQty: Long
        get() = (estimatedReserveQty - absorbedVolume).coerceAtLeast(0L)

    val exhaustionFraction: Float
        get() = if (estimatedReserveQty > 0L) {
            (absorbedVolume.toFloat() / estimatedReserveQty.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

/** Single price row on a 5-depth or 20-depth Order Book (DOM) ladder. */
data class DomLadderRow(
    val price: Double,
    val bidDisplayedQty: Long,
    val askDisplayedQty: Long,
    val bidAbsorbedQty: Long = 0L,
    val askAbsorbedQty: Long = 0L,
    val bidReloadCount: Int = 0,
    val askReloadCount: Int = 0,
    val hasBidIceberg: Boolean = false,
    val hasAskIceberg: Boolean = false,
    val bidStatus: DetectedIcebergStatus? = null,
    val askStatus: DetectedIcebergStatus? = null,
    val isUserIcebergLevel: Boolean = false
)

data class DomDepthSnapshot(
    val symbol: String,
    val depth: Int,
    val midPrice: Double,
    val tickSize: Double,
    val rows: List<DomLadderRow>,
    val totalBidDisplayed: Long,
    val totalAskDisplayed: Long,
    val activeMarkersCount: Int
)

/** Result of an institutional absorption simulation tick (includes pinned price if absorbed). */
data class AbsorptionTickResult(
    val effectivePrice: Double,
    val wasPinnedByIceberg: Boolean,
    val markers: List<DetectedIcebergMarker>
)

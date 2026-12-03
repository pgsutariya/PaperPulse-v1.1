package com.example.domain.depth

import com.example.domain.model.MarketSegment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.math.BigDecimal

/**
 * Declares the level of order-book market depth a feed adapter genuinely provides.
 *
 * Consumers (such as DOM ladders, Time & Sales, and orderflow delta views) MUST gate
 * depth-dependent UI behind this flag rather than fabricating order-book levels.
 */
enum class DepthCapability(
    val label: String,
    val shortLabel: String,
    val supportsDom: Boolean
) {
    /** No real-time depth or tick order-book data is provided (e.g. delayed public quotes or simulator). */
    NONE(label = "No Market Depth", shortLabel = "NO DEPTH", supportsDom = false),

    /** Last-Traded Price / Level 1 quote only (e.g. Angel One SmartStream LTP mode). */
    L1_ONLY(label = "Level 1 Only (LTP)", shortLabel = "L1 ONLY", supportsDom = false),

    /** Level 2 aggregated price-level order book (e.g. Binance `@depth20@100ms`). */
    L2(label = "Level 2 Depth (DOM)", shortLabel = "L2 DEPTH", supportsDom = true),

    /** Level 3 order-by-order market-by-order depth. */
    L3(label = "Level 3 Full Depth", shortLabel = "L3 DEPTH", supportsDom = true)
}

/**
 * A single aggregated price level in an order book snapshot.
 *
 * Uses [BigDecimal] exclusively for monetary prices and quantities to preserve exact exchange precision.
 */
data class DepthLevel(
    val price: BigDecimal,
    val quantity: BigDecimal
)

/**
 * Point-in-time Level 2/3 order-book snapshot for an instrument.
 *
 * @property instrumentId Canonical PaperPulse instrument symbol (e.g. `BTCUSDT`).
 * @property bids Bid levels ordered from highest (best bid) to lowest price.
 * @property asks Ask levels ordered from lowest (best ask) to highest price.
 * @property lastUpdateId Monotonic exchange sequence/update identifier when provided.
 * @property timestampMillis Epoch timestamp in milliseconds when the snapshot was received.
 * @property capability The verified [DepthCapability] of the upstream feed producing this snapshot.
 */
data class DepthSnapshot(
    val instrumentId: String,
    val bids: List<DepthLevel>,
    val asks: List<DepthLevel>,
    val lastUpdateId: Long = 0L,
    val timestampMillis: Long = 0L,
    val capability: DepthCapability = DepthCapability.L2
) {
    /** Highest bid level, or `null` if the bid side is empty. */
    val bestBid: DepthLevel? get() = bids.firstOrNull()

    /** Lowest ask level, or `null` if the ask side is empty. */
    val bestAsk: DepthLevel? get() = asks.firstOrNull()

    /** Best ask minus best bid, or `null` if either side is empty. */
    val spread: BigDecimal?
        get() {
            val bid = bestBid?.price ?: return null
            val ask = bestAsk?.price ?: return null
            return ask.subtract(bid)
        }

    /** Sum of displayed bid quantities across all levels in this snapshot. */
    val totalBidQuantity: BigDecimal
        get() = bids.fold(BigDecimal.ZERO) { acc, level -> acc.add(level.quantity) }

    /** Sum of displayed ask quantities across all levels in this snapshot. */
    val totalAskQuantity: BigDecimal
        get() = asks.fold(BigDecimal.ZERO) { acc, level -> acc.add(level.quantity) }
}

/**
 * Pure domain contract for observing live Level 2/3 order-book snapshots and per-segment depth capability.
 */
interface MarketDepthRepository {

    /**
     * Emits live [DepthSnapshot] updates for [instrumentId] when the backing segment supports L2/L3 depth.
     * Emits nothing for segments whose [DepthCapability] is [DepthCapability.NONE] or [DepthCapability.L1_ONLY].
     */
    fun depthFor(instrumentId: String): Flow<DepthSnapshot>

    /**
     * Returns the current [DepthCapability] for [segment].
     */
    fun capabilityFor(segment: MarketSegment): DepthCapability

    /**
     * Observes the live [DepthCapability] map across all [MarketSegment]s.
     */
    fun observeCapabilities(): StateFlow<Map<MarketSegment, DepthCapability>>

    /**
     * Starts or updates the concurrent Crypto L2 depth WebSocket subscription for [symbols].
     */
    fun startCryptoDepth(symbols: Collection<String>)

    /**
     * Stops the concurrent Crypto L2 depth WebSocket subscription cleanly.
     */
    fun stopCryptoDepth()
}

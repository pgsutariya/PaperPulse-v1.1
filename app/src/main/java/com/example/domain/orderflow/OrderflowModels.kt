package com.example.domain.orderflow

import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthSnapshot
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.StateFlow
import java.math.BigDecimal

/**
 * Trade initiator (aggressor) direction for an executed orderflow tick.
 */
enum class AggressorSide {
    /** Buyer lifted the resting ask (aggressive buy). */
    BUY,

    /** Seller hit the resting bid (aggressive sell). */
    SELL,

    /** Feed does not supply aggressor direction (e.g., LTP-only or OHLCV fallback). */
    UNKNOWN
}

/**
 * Color matrix presets for rendering footprint / cluster cells.
 */
enum class FootprintColorPreset(val label: String, val description: String) {
    /** Green for positive delta, red for negative delta, alpha scaled by cluster volume. */
    DELTA_INTENSITY(
        label = "Delta Intensity",
        description = "Green/red by net delta, opacity scaled by total volume"
    ),

    /** Highlights 3:1 bid/ask diagonal or horizontal imbalances in high-contrast tones. */
    IMBALANCE_HEAT(
        label = "Imbalance Heat",
        description = "Highlights ≥ 3:1 buy/sell imbalances with heat intensity"
    )
}

/**
 * Single executed trade or tick event fed into [FootprintAggregator] and Time & Sales tape.
 *
 * @property symbol Canonical PaperPulse instrument symbol.
 * @property price Execution price in [BigDecimal] to preserve exchange tick precision.
 * @property volume Trade quantity / size (must be non-negative).
 * @property aggressorSide Trade initiator direction; [AggressorSide.UNKNOWN] triggers 50/50 split.
 * @property timestampMillis Epoch timestamp in milliseconds.
 */
data class OrderflowTradeEvent(
    val symbol: String,
    val price: BigDecimal,
    val volume: Double,
    val aggressorSide: AggressorSide,
    val timestampMillis: Long
)

/**
 * Aggregated footprint / cluster bar for a single time bucket.
 *
 * @property barStartMillis Epoch timestamp (ms) at the start of the bar bucket.
 * @property priceStep Quantization price increment separating rows in the cluster.
 * @property bidVolumeByPrice Seller-initiated (hit-bid) volume keyed by quantized price level.
 * @property askVolumeByPrice Buyer-initiated (lift-ask) volume keyed by quantized price level.
 * @property totalBidVolume Sum of [bidVolumeByPrice] values across this bar.
 * @property totalAskVolume Sum of [askVolumeByPrice] values across this bar.
 * @property delta Per-bar net volume delta (`totalAskVolume - totalBidVolume`).
 * @property cumulativeDelta Running Cumulative Volume Delta (CVD) reset at exchange session start.
 * @property pocPrice Point of Control — price level with the highest total volume in this bar.
 * @property isAggressorEstimated `true` whenever any event in this bar had [AggressorSide.UNKNOWN]
 *           or was synthesized from OHLCV candles without tick aggressor attribution. UI MUST show
 *           an explicit "Estimated" badge when `true`.
 */
data class FootprintBar(
    val barStartMillis: Long,
    val priceStep: BigDecimal,
    val bidVolumeByPrice: Map<BigDecimal, Double>,
    val askVolumeByPrice: Map<BigDecimal, Double>,
    val totalBidVolume: Double,
    val totalAskVolume: Double,
    val delta: Double,
    val cumulativeDelta: Double,
    val pocPrice: BigDecimal?,
    val isAggressorEstimated: Boolean
) {
    /** All distinct price levels in this bar sorted from highest price down to lowest price. */
    val sortedPriceLevelsDesc: List<BigDecimal>
        get() = (bidVolumeByPrice.keys + askVolumeByPrice.keys).sortedDescending()

    /** Total traded volume in this footprint bar. */
    val totalVolume: Double get() = totalBidVolume + totalAskVolume

    /** Maximum single-level total volume (used to normalize color intensity). */
    val maxLevelVolume: Double
        get() = sortedPriceLevelsDesc.maxOfOrNull { level ->
            (bidVolumeByPrice[level] ?: 0.0) + (askVolumeByPrice[level] ?: 0.0)
        } ?: 0.0
}

/**
 * Single point in the per-bar Delta histogram and session-resetting CVD line series.
 *
 * @property barStartMillis Epoch timestamp (ms) of the bar.
 * @property delta Per-bar `askVolume - bidVolume`.
 * @property cvd Cumulative Volume Delta across the visible range, reset at exchange session start.
 * @property sessionReset `true` on the first bar of a new exchange session day.
 * @property isEstimated `true` when aggressor side was estimated rather than exchange-reported.
 */
data class DeltaCvdPoint(
    val barStartMillis: Long,
    val delta: Double,
    val cvd: Double,
    val sessionReset: Boolean,
    val isEstimated: Boolean
)

/**
 * Single horizontal price bin in a visible-range Volume Profile histogram.
 */
data class VolumeProfileBin(
    val priceLevel: BigDecimal,
    val volume: Double,
    val isPoc: Boolean,
    val inValueArea: Boolean
)

/**
 * Visible-range Volume Profile summary with Point of Control and 70% Value Area bounds.
 */
data class VolumeProfileResult(
    val bins: List<VolumeProfileBin>,
    val pocPrice: BigDecimal?,
    val valueAreaHigh: BigDecimal?,
    val valueAreaLow: BigDecimal?,
    val totalVolume: Double
) {
    /** Maximum single-bin volume for normalizing horizontal histogram bar widths. */
    val maxBinVolume: Double get() = bins.maxOfOrNull { it.volume } ?: 0.0

    companion object {
        val EMPTY = VolumeProfileResult(
            bins = emptyList(),
            pocPrice = null,
            valueAreaHigh = null,
            valueAreaLow = null,
            totalVolume = 0.0
        )
    }
}

/**
 * Single price row in a Market Profile (TPO) histogram.
 *
 * @property priceLevel Midpoint price of this TPO row.
 * @property letters Concatenated 30-minute bracket letters (e.g. `"ABCD"`) that traded at this price.
 * @property count Number of 30-minute brackets (`letters.length`).
 * @property isPoc `true` if this row is the TPO Point of Control.
 * @property inValueArea `true` if this row falls within the 70% TPO Value Area.
 */
data class TpoRow(
    val priceLevel: BigDecimal,
    val letters: String,
    val count: Int,
    val isPoc: Boolean,
    val inValueArea: Boolean
)

/**
 * Market Profile (Time-Price Opportunity) histogram built purely from OHLCV candles.
 */
data class MarketProfileResult(
    val rows: List<TpoRow>,
    val pocPrice: BigDecimal?,
    val valueAreaHigh: BigDecimal?,
    val valueAreaLow: BigDecimal?,
    val bracketCount: Int
) {
    /** Highest TPO count across all rows for width normalization. */
    val maxTpoCount: Int get() = rows.maxOfOrNull { it.count } ?: 0

    companion object {
        val EMPTY = MarketProfileResult(
            rows = emptyList(),
            pocPrice = null,
            valueAreaHigh = null,
            valueAreaLow = null,
            bracketCount = 0
        )
    }
}

/**
 * Candle bar flagged as a Power Trade anomaly (`volume > 3x avg20` AND `range > 2x ATR14`).
 */
data class PowerTradeBar(
    val barIndex: Int,
    val barStartMillis: Long,
    val closePrice: BigDecimal,
    val volume: Double,
    val avgVolume20: Double,
    val volumeMultiple: Double,
    val barRange: Double,
    val atr14: Double,
    val rangeAtrMultiple: Double,
    val isBullish: Boolean
)

/**
 * Honest availability status for Commitment of Traders (COT) positioning data per market segment.
 *
 * COT reports are published weekly by the CFTC exclusively for US-regulated futures contracts;
 * NSE/BSE/MCX do not publish COT data in the required format, so PaperPulse explicitly surfaces
 * a "Data not available" state rather than fabricating numbers.
 */
data class CotAvailability(
    val segment: MarketSegment,
    val isAvailable: Boolean,
    val statusLabel: String,
    val reason: String
) {
    companion object {
        fun forSegment(segment: MarketSegment): CotAvailability = when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> CotAvailability(
                segment = segment,
                isAvailable = false,
                statusLabel = "Data not available",
                reason = "COT positioning reports are not published for Indian equity/F&O markets (${segment.label}) in the required CFTC format."
            )
            MarketSegment.MCX -> CotAvailability(
                segment = segment,
                isAvailable = false,
                statusLabel = "Data not available",
                reason = "MCX commodity futures do not publish weekly CFTC-format Commitment of Traders reports."
            )
            MarketSegment.CRYPTO -> CotAvailability(
                segment = segment,
                isAvailable = false,
                statusLabel = "Data not available",
                reason = "Spot Crypto pairs do not have a CFTC Commitment of Traders report."
            )
            MarketSegment.US_STOCK -> CotAvailability(
                segment = segment,
                isAvailable = false,
                statusLabel = "Data not available",
                reason = "CFTC COT reports apply to regulated futures contracts, not individual US cash equities."
            )
            MarketSegment.FOREX -> CotAvailability(
                segment = segment,
                isAvailable = false,
                statusLabel = "Data not available",
                reason = "Weekly CFTC FX futures COT ingestion is not configured for spot/CFD Forex feeds."
            )
        }
    }
}

/**
 * Aggregated Phase 2 Orderflow state consumed by the dedicated Chart Orderflow panel.
 */
data class OrderflowSnapshot(
    val symbol: String = "",
    val timeframe: Timeframe = Timeframe.M5,
    val footprintBars: List<FootprintBar> = emptyList(),
    val deltaCvdSeries: List<DeltaCvdPoint> = emptyList(),
    val volumeProfile: VolumeProfileResult = VolumeProfileResult.EMPTY,
    val marketProfile: MarketProfileResult = MarketProfileResult.EMPTY,
    val powerTrades: List<PowerTradeBar> = emptyList(),
    val whalePivotAnalysis: WhalePivotAnalysis = WhalePivotAnalysis.EMPTY,
    val depthCapability: DepthCapability = DepthCapability.NONE,
    val depthSnapshot: DepthSnapshot? = null,
    val hasTickFeed: Boolean = false,
    val recentTrades: List<OrderflowTradeEvent> = emptyList(),
    val cotAvailability: CotAvailability = CotAvailability.forSegment(MarketSegment.NSE),
    val isOrderflowEstimated: Boolean = true
)

/**
 * Pure domain repository contract providing live Time & Sales trade events for tick-capable feeds.
 */
interface OrderflowTapeRepository {
    /**
     * Observes the rolling recent trade tape (newest first) for [symbol].
     * Emits an empty list for segments without a real trade-tick feed.
     */
    fun tradesFor(symbol: String): StateFlow<List<OrderflowTradeEvent>>

    /**
     * Returns `true` ONLY when [segment] is backed by an active trade-tick stream (e.g. Binance `@trade`).
     */
    fun hasTickFeed(segment: MarketSegment): Boolean
}

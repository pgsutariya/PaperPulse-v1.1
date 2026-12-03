package com.example.data.feed

import com.example.domain.depth.DepthCapability
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.Instrument
import com.example.domain.model.PriceTick
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.math.BigDecimal

/**
 * Segment-scoped price feed adapter contract.
 */
interface PriceFeed {
    val ticks: Flow<PriceTick>
    val connectionState: StateFlow<FeedConnectionState>

    /**
     * Order-book depth level genuinely provided by this feed adapter.
     * Defaults to [DepthCapability.NONE] so adapters never silently pretend depth exists.
     */
    val depthCapability: DepthCapability get() = DepthCapability.NONE

    /**
     * True when the feed currently relies on a delayed public data source rather than a real-time stream.
     * The orchestrator uses this flag to render an honest `DELAYED` status badge.
     */
    val isDelayedSource: Boolean get() = false

    fun setUniverse(instruments: List<Instrument>)
    fun start()
    fun stop()
    suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal)
}

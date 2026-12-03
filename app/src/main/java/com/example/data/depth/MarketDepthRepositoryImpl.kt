package com.example.data.depth

import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthSnapshot
import com.example.domain.depth.MarketDepthRepository
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default [MarketDepthRepository] implementation backed by [BinanceDepthStreamClient] for Crypto
 * Level 2 order-book depth and truthful per-segment [DepthCapability] tracking for all markets.
 *
 * Indian segments (NSE/BSE/MCX) intentionally report [DepthCapability.L1_ONLY] until Angel One
 * SmartStream is upgraded from LTP mode to Full/Quote mode in a later phase.
 */
@Singleton
class MarketDepthRepositoryImpl @Inject constructor(
    private val binanceDepthClient: BinanceDepthStreamClient,
    appScope: CoroutineScope
) : MarketDepthRepository {

    private val latestByInstrument = MutableStateFlow<Map<String, DepthSnapshot>>(emptyMap())

    private val _capabilities = MutableStateFlow(defaultCapabilities())

    init {
        appScope.launch(Dispatchers.Default) {
            binanceDepthClient.snapshots.collect { snapshot ->
                publishSnapshot(snapshot)
            }
        }
    }

    override fun depthFor(instrumentId: String): Flow<DepthSnapshot> {
        val canonicalKey = normalizeInstrumentKey(instrumentId)
        return latestByInstrument
            .mapNotNull { map -> map[canonicalKey] }
            .distinctUntilChanged()
    }

    override fun capabilityFor(segment: MarketSegment): DepthCapability =
        _capabilities.value[segment] ?: DepthCapability.NONE

    override fun observeCapabilities(): StateFlow<Map<MarketSegment, DepthCapability>> =
        _capabilities.asStateFlow()

    override fun startCryptoDepth(symbols: Collection<String>) {
        binanceDepthClient.start(symbols)
    }

    override fun stopCryptoDepth() {
        binanceDepthClient.stop()
    }

    /**
     * Updates the observed [DepthCapability] for [segment] when the active feed adapter changes.
     */
    fun updateSegmentCapability(segment: MarketSegment, capability: DepthCapability) {
        if (_capabilities.value[segment] == capability) return
        _capabilities.value = _capabilities.value + (segment to capability)
    }

    /**
     * Publishes a [DepthSnapshot] into the in-memory latest-snapshot table (internal for tests).
     */
    internal fun publishSnapshot(snapshot: DepthSnapshot) {
        val key = normalizeInstrumentKey(snapshot.instrumentId)
        latestByInstrument.value = latestByInstrument.value + (key to snapshot)
    }

    companion object {
        internal fun normalizeInstrumentKey(instrumentId: String): String =
            instrumentId.trim().uppercase(Locale.US).removeSuffix("-PERP")

        fun defaultCapabilities(): Map<MarketSegment, DepthCapability> = mapOf(
            MarketSegment.NSE to DepthCapability.L1_ONLY,
            MarketSegment.BSE to DepthCapability.L1_ONLY,
            MarketSegment.MCX to DepthCapability.L1_ONLY,
            MarketSegment.CRYPTO to DepthCapability.L2,
            MarketSegment.US_STOCK to DepthCapability.NONE,
            MarketSegment.FOREX to DepthCapability.NONE
        )
    }
}

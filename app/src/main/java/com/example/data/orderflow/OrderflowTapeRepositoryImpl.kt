package com.example.data.orderflow

import com.example.data.feed.live.FeedType
import com.example.data.repository.MarketDataRepository
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import com.example.domain.orderflow.AggressorSide
import com.example.domain.orderflow.OrderflowTapeRepository
import com.example.domain.orderflow.OrderflowTradeEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default [OrderflowTapeRepository] collecting individual trade executions from tick-capable
 * feeds (such as Binance `@trade` ticks already emitted on [MarketDataRepository.ticks]).
 *
 * Strictly distinguishes real trade-tick feeds from LTP-only or delayed feeds:
 * - [hasTickFeed] returns `true` only for segments backed by an active trade stream
 *   (currently [MarketSegment.CRYPTO] on [FeedType.BINANCE_LIVE]).
 * - Non-tick segments never receive fabricated trades; the UI displays `"Requires tick feed"`.
 */
@Singleton
class OrderflowTapeRepositoryImpl @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    appScope: CoroutineScope
) : OrderflowTapeRepository {

    private val tapesBySymbol = ConcurrentHashMap<String, MutableStateFlow<List<OrderflowTradeEvent>>>()

    init {
        appScope.launch(Dispatchers.Default) {
            marketDataRepository.ticks.collect { tick ->
                recordTickIfTrade(tick)
            }
        }
    }

    override fun tradesFor(symbol: String): StateFlow<List<OrderflowTradeEvent>> {
        val key = normalizeKey(symbol)
        return tapesBySymbol.computeIfAbsent(key) { MutableStateFlow(emptyList()) }.asStateFlow()
    }

    override fun hasTickFeed(segment: MarketSegment): Boolean {
        if (segment != MarketSegment.CRYPTO) return false
        val cfg = marketDataRepository.segmentConfigs.value[segment]
        return cfg != null && cfg.isEnabled &&
            (cfg.feedType == FeedType.BINANCE_LIVE || cfg.feedType == FeedType.CRYPTO_FO_LIVE)
    }

    /**
     * Converts a [PriceTick] containing individual trade metadata (`tradeQuantity > 0`) into an
     * [OrderflowTradeEvent] and prepends it to the bounded per-symbol tape.
     */
    internal fun recordTickIfTrade(tick: PriceTick) {
        val qty = tick.tradeQuantity ?: return
        if (!qty.isFinite() || qty <= 0.0) return

        val side = when (tick.buyerInitiated) {
            true -> AggressorSide.BUY
            false -> AggressorSide.SELL
            null -> AggressorSide.UNKNOWN
        }
        val event = OrderflowTradeEvent(
            symbol = tick.symbol,
            price = tick.ltp,
            volume = qty,
            aggressorSide = side,
            timestampMillis = tick.timestampMillis
        )
        val key = normalizeKey(tick.symbol)
        val flow = tapesBySymbol.computeIfAbsent(key) { MutableStateFlow(emptyList()) }
        val updated = ArrayList<OrderflowTradeEvent>(minOf(flow.value.size + 1, MAX_TRADES_PER_SYMBOL))
        updated += event
        val copyLimit = MAX_TRADES_PER_SYMBOL - 1
        for (i in 0 until minOf(flow.value.size, copyLimit)) {
            updated += flow.value[i]
        }
        flow.value = updated
    }

    companion object {
        private const val MAX_TRADES_PER_SYMBOL = 200

        private fun normalizeKey(symbol: String): String =
            symbol.trim().uppercase(Locale.US)
    }
}

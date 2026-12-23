package com.example.data.iceberg

import com.example.domain.iceberg.DetectedIcebergMarker
import com.example.domain.iceberg.IcebergOrder
import com.example.domain.iceberg.IcebergOrderEngine
import com.example.domain.iceberg.IcebergSliceMode
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thread-safe, [Mutex]-guarded singleton store coordinating Iceberg parent orders
 * and per-symbol detected institutional iceberg markers across the Order Ticket,
 * Open Orders panel, DOM ladder, and Chart overlays.
 */
@Singleton
class IcebergOrderStore @Inject constructor() {

    private val mutex = Mutex()

    private val _orders = MutableStateFlow<List<IcebergOrder>>(emptyList())
    val orders: StateFlow<List<IcebergOrder>> = _orders.asStateFlow()

    private val _detectedBySymbol = MutableStateFlow<Map<String, List<DetectedIcebergMarker>>>(emptyMap())
    val detectedBySymbol: StateFlow<Map<String, List<DetectedIcebergMarker>>> = _detectedBySymbol.asStateFlow()

    suspend fun placeIcebergOrder(
        symbol: String,
        segment: MarketSegment,
        side: OrderSide,
        limitPrice: Double,
        totalQty: Long,
        sliceMode: IcebergSliceMode,
        disclosedQty: Long? = null,
        splitLegCount: Int? = null,
        lotSize: Int = 1,
        applyFreezeAutoSplit: Boolean = false
    ): Result<IcebergOrder> = mutex.withLock {
        val res = IcebergOrderEngine.createIcebergOrder(
            symbol = symbol,
            segment = segment,
            side = side,
            limitPrice = limitPrice,
            totalQty = totalQty,
            sliceMode = sliceMode,
            disclosedQtyInput = disclosedQty,
            splitLegCountInput = splitLegCount,
            lotSize = lotSize,
            applyFreezeAutoSplit = applyFreezeAutoSplit
        )
        res.onSuccess { created ->
            _orders.value = listOf(created) + _orders.value
        }
        res
    }

    suspend fun cancelOrder(orderId: String): Boolean = mutex.withLock {
        var found = false
        _orders.value = _orders.value.map { existing ->
            if (existing.id == orderId && !existing.isTerminal) {
                found = true
                IcebergOrderEngine.cancelIcebergOrder(existing)
            } else {
                existing
            }
        }
        found
    }

    suspend fun ensureIcebergsForSymbol(
        symbol: String,
        referencePrice: Double,
        vwap: Double? = null,
        pdh: Double? = null,
        pdl: Double? = null,
        tickSize: Double = 0.05,
        lotSize: Int = 1
    ): List<DetectedIcebergMarker> = mutex.withLock {
        val key = symbol.uppercase(Locale.US)
        val existing = _detectedBySymbol.value[key]
        if (!existing.isNullOrEmpty()) return@withLock existing
        val spawned = IcebergOrderEngine.spawnInstitutionalIcebergs(
            symbol = key,
            referencePrice = referencePrice,
            vwap = vwap,
            pdh = pdh,
            pdl = pdl,
            tickSize = tickSize,
            lotSize = lotSize
        )
        _detectedBySymbol.value = _detectedBySymbol.value + (key to spawned)
        spawned
    }

    /**
     * Advances both user Iceberg execution orders and institutional absorption markers
     * for [symbol] against a single incoming market tick atomically.
     */
    suspend fun simulateMarketTick(
        symbol: String,
        tickPrice: Double,
        tickVolume: Long,
        tickSize: Double = 0.05
    ) = mutex.withLock {
        val key = symbol.uppercase(Locale.US)
        val now = System.currentTimeMillis()
        val currentMarkers = _detectedBySymbol.value[key].orEmpty()
        val absResult = IcebergOrderEngine.processAbsorptionTick(
            markers = currentMarkers,
            tickPrice = tickPrice,
            tickVolume = tickVolume,
            tickSize = tickSize,
            nowMillis = now
        )
        if (currentMarkers.isNotEmpty()) {
            _detectedBySymbol.value = _detectedBySymbol.value + (key to absResult.markers)
        }
        _orders.value = _orders.value.map { order ->
            if (order.symbol.equals(key, ignoreCase = true) && !order.isTerminal) {
                IcebergOrderEngine.processMarketTick(
                    order = order,
                    tickPrice = absResult.effectivePrice,
                    tickVolume = tickVolume,
                    nowMillis = now
                )
            } else {
                order
            }
        }
    }

    suspend fun respawnInstitutionalIcebergs(
        symbol: String,
        referencePrice: Double,
        vwap: Double? = null,
        pdh: Double? = null,
        pdl: Double? = null,
        tickSize: Double = 0.05,
        lotSize: Int = 1
    ) = mutex.withLock {
        val key = symbol.uppercase(Locale.US)
        val spawned = IcebergOrderEngine.spawnInstitutionalIcebergs(
            symbol = key,
            referencePrice = referencePrice,
            vwap = vwap,
            pdh = pdh,
            pdl = pdl,
            tickSize = tickSize,
            lotSize = lotSize
        )
        _detectedBySymbol.value = _detectedBySymbol.value + (key to spawned)
    }
}

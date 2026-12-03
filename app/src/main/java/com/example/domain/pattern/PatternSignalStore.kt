package com.example.domain.pattern

import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Persistence abstraction for [PatternSignalEngine].
 * Backed by [InMemoryPatternSignalStore] in unit tests and by Room DAOs (`PatternSignalDao` /
 * `PatternZoneDao`) in production storage.
 */
interface PatternSignalStore {
    fun observeSignals(): Flow<List<PatternSignal>>
    fun observeZones(symbol: String? = null, timeframe: Timeframe? = null): Flow<List<PatternZone>>
    suspend fun saveSignals(signals: List<PatternSignal>)
    suspend fun saveZones(zones: List<PatternZone>)
    suspend fun getRecentSignals(
        symbol: String,
        timeframe: Timeframe,
        patternType: PatternType
    ): List<PatternSignal>
    suspend fun pruneOlderThan(cutoffMillis: Long)
}

/**
 * Thread-safe in-memory [PatternSignalStore] implementation for fast JVM tests and fallback use.
 */
class InMemoryPatternSignalStore(
    private val maxSignals: Int = 250
) : PatternSignalStore {

    private val mutex = Mutex()
    private val signalsFlow = MutableStateFlow<List<PatternSignal>>(emptyList())
    private val zonesFlow = MutableStateFlow<Map<String, PatternZone>>(emptyMap())

    override fun observeSignals(): Flow<List<PatternSignal>> = signalsFlow

    override fun observeZones(symbol: String?, timeframe: Timeframe?): Flow<List<PatternZone>> =
        zonesFlow.map { map ->
            map.values
                .asSequence()
                .filter { z -> symbol == null || z.symbol.equals(symbol, ignoreCase = true) }
                .filter { z -> timeframe == null || z.timeframe == timeframe }
                .sortedByDescending { it.startTimeMillis }
                .toList()
        }

    override suspend fun saveSignals(signals: List<PatternSignal>) {
        if (signals.isEmpty()) return
        mutex.withLock {
            val merged = LinkedHashMap<String, PatternSignal>()
            for (s in signals) {
                merged[s.id] = s
            }
            for (existing in signalsFlow.value) {
                merged.putIfAbsent(existing.id, existing)
            }
            signalsFlow.value = merged.values
                .sortedByDescending { it.signalTimestampMillis }
                .take(maxSignals)
        }
    }

    override suspend fun saveZones(zones: List<PatternZone>) {
        if (zones.isEmpty()) return
        mutex.withLock {
            val updated = LinkedHashMap(zonesFlow.value)
            for (z in zones) {
                updated[z.id] = z
            }
            zonesFlow.value = updated
        }
    }

    override suspend fun getRecentSignals(
        symbol: String,
        timeframe: Timeframe,
        patternType: PatternType
    ): List<PatternSignal> = signalsFlow.value.filter {
        it.symbol.equals(symbol, ignoreCase = true) &&
            it.timeframe == timeframe &&
            it.patternType == patternType
    }

    override suspend fun pruneOlderThan(cutoffMillis: Long) {
        mutex.withLock {
            signalsFlow.value = signalsFlow.value.filter { it.signalTimestampMillis >= cutoffMillis }
            zonesFlow.value = zonesFlow.value.filterValues { it.endTimeMillis >= cutoffMillis }
        }
    }
}

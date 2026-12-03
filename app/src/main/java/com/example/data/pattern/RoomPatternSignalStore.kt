package com.example.data.pattern

import com.example.data.local.PatternSignalDao
import com.example.data.local.PatternZoneDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternSignalStore
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.PatternZone
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed [PatternSignalStore] persisting advisory pattern setups and chartable zones
 * in `pattern_signals` and `pattern_zones` tables.
 */
@Singleton
class RoomPatternSignalStore @Inject constructor(
    private val signalDao: PatternSignalDao,
    private val zoneDao: PatternZoneDao
) : PatternSignalStore {

    override fun observeSignals(): Flow<List<PatternSignal>> =
        combine(
            signalDao.observeAllSignals(),
            zoneDao.observeAllZones()
        ) { signalEntities, zoneEntities ->
            val zoneById = zoneEntities.associate { it.id to it.toDomain() }
            signalEntities.map { entity ->
                entity.toDomain(zone = entity.zoneId?.let(zoneById::get))
            }
        }

    override fun observeZones(symbol: String?, timeframe: Timeframe?): Flow<List<PatternZone>> =
        when {
            symbol != null && timeframe != null ->
                zoneDao.observeZonesForSymbolAndTimeframe(symbol, timeframe.name)
            symbol != null ->
                zoneDao.observeZonesForSymbol(symbol)
            else ->
                zoneDao.observeAllZones()
        }.map { entities -> entities.map { it.toDomain() } }

    override suspend fun saveSignals(signals: List<PatternSignal>) {
        if (signals.isEmpty()) return
        val linkedZones = signals.mapNotNull { it.zone }
        if (linkedZones.isNotEmpty()) {
            zoneDao.upsertAll(linkedZones.map { it.toEntity() })
        }
        signalDao.upsertAll(signals.map { it.toEntity() })
    }

    override suspend fun saveZones(zones: List<PatternZone>) {
        if (zones.isEmpty()) return
        zoneDao.upsertAll(zones.map { it.toEntity() })
    }

    override suspend fun getRecentSignals(
        symbol: String,
        timeframe: Timeframe,
        patternType: PatternType
    ): List<PatternSignal> =
        signalDao.getRecentForDedup(
            symbol = symbol,
            timeframe = timeframe.name,
            patternType = patternType.name
        ).map { it.toDomain() }

    override suspend fun pruneOlderThan(cutoffMillis: Long) {
        signalDao.pruneOlderThan(cutoffMillis)
        zoneDao.pruneOlderThan(cutoffMillis)
    }
}

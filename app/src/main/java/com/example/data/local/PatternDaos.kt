package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PatternSignalDao {

    @Query("SELECT * FROM pattern_signals ORDER BY signalTimestampMillis DESC LIMIT :limit")
    fun observeAllSignals(limit: Int = 250): Flow<List<PatternSignalEntity>>

    @Query("SELECT * FROM pattern_signals WHERE symbol = :symbol ORDER BY signalTimestampMillis DESC LIMIT :limit")
    fun observeSignalsForSymbol(symbol: String, limit: Int = 50): Flow<List<PatternSignalEntity>>

    @Query(
        """
        SELECT * FROM pattern_signals
        WHERE UPPER(symbol) = UPPER(:symbol)
          AND timeframe = :timeframe
          AND patternType = :patternType
        ORDER BY signalTimestampMillis DESC
        LIMIT 25
        """
    )
    suspend fun getRecentForDedup(
        symbol: String,
        timeframe: String,
        patternType: String
    ): List<PatternSignalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<PatternSignalEntity>)

    @Query("DELETE FROM pattern_signals WHERE signalTimestampMillis < :cutoffMillis")
    suspend fun pruneOlderThan(cutoffMillis: Long)
}

@Dao
interface PatternZoneDao {

    @Query("SELECT * FROM pattern_zones ORDER BY startTimeMillis DESC")
    fun observeAllZones(): Flow<List<PatternZoneEntity>>

    @Query("SELECT * FROM pattern_zones WHERE UPPER(symbol) = UPPER(:symbol) ORDER BY startTimeMillis DESC")
    fun observeZonesForSymbol(symbol: String): Flow<List<PatternZoneEntity>>

    @Query(
        """
        SELECT * FROM pattern_zones
        WHERE UPPER(symbol) = UPPER(:symbol)
          AND timeframe = :timeframe
        ORDER BY startTimeMillis DESC
        """
    )
    fun observeZonesForSymbolAndTimeframe(symbol: String, timeframe: String): Flow<List<PatternZoneEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<PatternZoneEntity>)

    @Query("UPDATE pattern_zones SET isInvalidated = 1, invalidatedAtMillis = :invalidatedAtMillis WHERE id = :zoneId")
    suspend fun markInvalidated(zoneId: String, invalidatedAtMillis: Long)

    @Query("DELETE FROM pattern_zones WHERE endTimeMillis < :cutoffMillis")
    suspend fun pruneOlderThan(cutoffMillis: Long)
}

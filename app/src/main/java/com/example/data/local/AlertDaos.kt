package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AlertRuleDao {
    @Query("SELECT * FROM alert_rules ORDER BY createdAtMillis DESC")
    fun observeRules(): Flow<List<AlertRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(entity: AlertRuleEntity)

    @Query("UPDATE alert_rules SET isEnabled = :enabled WHERE id = :ruleId")
    suspend fun setEnabled(ruleId: String, enabled: Boolean)

    @Query("DELETE FROM alert_rules WHERE id = :ruleId")
    suspend fun deleteRule(ruleId: String)
}

@Dao
interface AlertEventDao {
    @Query("SELECT * FROM alert_events ORDER BY triggeredAtMillis DESC LIMIT 250")
    fun observeEvents(): Flow<List<AlertEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(entity: AlertEventEntity)

    @Query("DELETE FROM alert_events")
    suspend fun clearEvents()
}

package com.example.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * The latest composite read for one underlying.
 *
 * One row per underlying, replaced on each refresh: this is a current reading, not a time series.
 * The rotating refresh means a stock's row can be a few cycles old, so [updatedAtMillis] is stored
 * and surfaced — a score with no age attached invites reading a stale number as a live one.
 */
@Entity(
    tableName = "option_scores",
    indices = [Index(value = ["updatedAtMillis"])]
)
data class OptionScoreEntity(
    @PrimaryKey val underlying: String,
    val expiry: String,
    val score: Int,
    val label: String,
    val strength: Int,
    val pcr: Double,
    val support: Double?,
    val resistance: Double?,
    val maxPain: Double?,
    val spot: Double,
    val daysToExpiry: Int,
    /**
     * The chain geometry behind the score, stored so a reader can reason about levels without the
     * snapshot. Both are needed to size a stop against the strike grid or to scale the expected
     * move down to an intraday horizon, and neither is recoverable from the other columns.
     */
    val strikeStep: Double,
    val expectedMove: Double,
    /** `"pcr +0.97 · walls +0.25 · …"`, as the engine rendered it. */
    val breakdown: String,
    /** Comma-separated factor names that had no reading, so a thin score is visibly thin. */
    val missingFactors: String,
    val updatedAtMillis: Long
)

/**
 * A risk-reversal reading, kept so the skew factor has something to measure against.
 *
 * Absolute skew is a structural artefact — index puts are persistently richer than calls because
 * people hedge — so only the change from this underlying's own normal level carries information.
 * That normal level has to be learned over a couple of days, which is why these are persisted
 * rather than held in memory: a process restart would otherwise reset every baseline and silence
 * the factor for the next six scans.
 */
@Entity(
    tableName = "risk_reversal_samples",
    indices = [Index(value = ["underlying", "expiry"]), Index(value = ["observedAtMillis"])]
)
data class RiskReversalSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val underlying: String,
    val expiry: String,
    val riskReversal: Double,
    val observedAtMillis: Long
)

@Dao
interface OptionScoreDao {

    @Query("SELECT * FROM option_scores ORDER BY score DESC")
    fun observeScores(): Flow<List<OptionScoreEntity>>

    @Query("SELECT * FROM option_scores WHERE underlying = :underlying")
    suspend fun getScore(underlying: String): OptionScoreEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScore(score: OptionScoreEntity)

    @Query(
        """
        SELECT riskReversal FROM risk_reversal_samples
        WHERE underlying = :underlying AND expiry = :expiry
        ORDER BY observedAtMillis DESC
        LIMIT :limit
        """
    )
    suspend fun recentRiskReversals(underlying: String, expiry: String, limit: Int): List<Double>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRiskReversal(sample: RiskReversalSampleEntity)

    /**
     * Keeps only the newest [keep] samples for one underlying and expiry. Called after each insert:
     * at a five-minute cadence this table would otherwise grow by a few hundred rows a day forever,
     * and nothing older than the baseline window is ever read.
     */
    @Query(
        """
        DELETE FROM risk_reversal_samples
        WHERE underlying = :underlying AND expiry = :expiry
          AND id NOT IN (
            SELECT id FROM risk_reversal_samples
            WHERE underlying = :underlying AND expiry = :expiry
            ORDER BY observedAtMillis DESC
            LIMIT :keep
          )
        """
    )
    suspend fun trimRiskReversals(underlying: String, expiry: String, keep: Int)

    /** Drops samples for expiries that have rolled off; their baselines are meaningless now. */
    @Query("DELETE FROM risk_reversal_samples WHERE observedAtMillis < :cutoffMillis")
    suspend fun pruneSamplesBefore(cutoffMillis: Long)
}

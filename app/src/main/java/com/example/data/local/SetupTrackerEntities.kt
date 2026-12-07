package com.example.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.example.domain.score.EntryType
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TrackedSetup
import kotlinx.coroutines.flow.Flow

/**
 * One tracked setup, open or closed.
 *
 * Enums are stored by name rather than by ordinal so that adding a status — which this engine will
 * keep doing — cannot silently reinterpret rows already on disk.
 */
@Entity(
    tableName = "tracked_setups",
    indices = [
        Index(value = ["symbol", "tier"]),
        Index(value = ["status"]),
        Index(value = ["armedAtMillis"])
    ]
)
data class TrackedSetupEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    val tier: String,
    val direction: Int,
    val label: String,
    val trigger: Double,
    val stop: Double,
    val initialStop: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val status: String,
    val armedAtMillis: Long,
    val triggeredAtMillis: Long?,
    val t1AtMillis: Long?,
    val t2AtMillis: Long?,
    val closedAtMillis: Long?,
    val touchedAtMillis: Long?,
    val breakEvenAtMillis: Long?,
    val entryType: String,
    val confirmPoints: Double,
    val level: Double?,
    val expiryDay: Boolean,
    val mfe: Double,
    val mae: Double,
    val exitPrice: Double?,
    val resultR: Double,
    val note: String,
    /** ISO dates, comma-separated. A list column would need a converter for no benefit. */
    val sessions: String,
    val opposingSignalNote: String?,
    val compositeScore: Int?,
    val strength: Int?
)

/**
 * Per-symbol, per-tier confirmation state: how long the current signal direction has held, how long
 * it has been fading, and when the tier may arm again.
 *
 * Kept apart from the setups so a cooldown survives the setup that caused it.
 */
@Entity(tableName = "setup_tracker_tiers", primaryKeys = ["symbol", "tier"])
data class SetupTrackerTierEntity(
    val symbol: String,
    val tier: String,
    val streakDirection: Int,
    val streakSinceMillis: Long,
    val streakRuns: Int,
    val streakDay: String,
    val fadeSinceMillis: Long?,
    val fadeRuns: Int,
    val cooldownUntilMillis: Long?,
    /** The open setup in [tracked_setups], or null when the tier is idle. */
    val openSetupId: String?
)

/** The previous run's price, so the next run knows the range it has to account for. */
@Entity(tableName = "setup_tracker_symbols")
data class SetupTrackerSymbolEntity(
    @PrimaryKey val symbol: String,
    val lastSpot: Double?,
    val lastDay: String,
    val lastDayHigh: Double?,
    val lastDayLow: Double?,
    val runs: Long
)

@Dao
interface SetupTrackerDao {

    @Query("SELECT * FROM tracked_setups WHERE id = :id")
    suspend fun getSetup(id: String): TrackedSetupEntity?

    @Query("SELECT * FROM tracked_setups WHERE symbol = :symbol AND closedAtMillis IS NULL")
    suspend fun getOpenSetups(symbol: String): List<TrackedSetupEntity>

    @Query(
        """
        SELECT * FROM tracked_setups
        WHERE closedAtMillis IS NULL
        ORDER BY armedAtMillis DESC
        """
    )
    fun observeOpenSetups(): Flow<List<TrackedSetupEntity>>

    @Query(
        """
        SELECT * FROM tracked_setups
        WHERE closedAtMillis IS NOT NULL
        ORDER BY closedAtMillis DESC
        LIMIT :limit
        """
    )
    fun observeClosedSetups(limit: Int = 250): Flow<List<TrackedSetupEntity>>

    @Query(
        """
        SELECT * FROM tracked_setups
        WHERE closedAtMillis IS NOT NULL AND closedAtMillis >= :sinceMillis
        ORDER BY closedAtMillis DESC
        """
    )
    suspend fun closedSince(sinceMillis: Long): List<TrackedSetupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSetups(setups: List<TrackedSetupEntity>)

    @Query("SELECT * FROM setup_tracker_tiers WHERE symbol = :symbol")
    suspend fun getTierStates(symbol: String): List<SetupTrackerTierEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTierStates(states: List<SetupTrackerTierEntity>)

    @Query("SELECT * FROM setup_tracker_symbols WHERE symbol = :symbol")
    suspend fun getSymbolState(symbol: String): SetupTrackerSymbolEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSymbolState(state: SetupTrackerSymbolEntity)

    /** Keeps the journal from growing without bound; open setups are never pruned. */
    @Query("DELETE FROM tracked_setups WHERE closedAtMillis IS NOT NULL AND closedAtMillis < :cutoffMillis")
    suspend fun pruneClosedBefore(cutoffMillis: Long)
}

// ------------------------------------------------------------------ mappers

fun TrackedSetup.toEntity(): TrackedSetupEntity = TrackedSetupEntity(
    id = id,
    symbol = symbol,
    tier = tier.name,
    direction = direction,
    label = label,
    trigger = trigger,
    stop = stop,
    initialStop = initialStop,
    target1 = target1,
    target2 = target2,
    target3 = target3,
    status = status.name,
    armedAtMillis = armedAtMillis,
    triggeredAtMillis = triggeredAtMillis,
    t1AtMillis = t1AtMillis,
    t2AtMillis = t2AtMillis,
    closedAtMillis = closedAtMillis,
    touchedAtMillis = touchedAtMillis,
    breakEvenAtMillis = breakEvenAtMillis,
    entryType = entryType.name,
    confirmPoints = confirmPoints,
    level = level,
    expiryDay = expiryDay,
    mfe = mfe,
    mae = mae,
    exitPrice = exitPrice,
    resultR = resultR,
    note = note,
    sessions = sessions.joinToString(","),
    opposingSignalNote = opposingSignalNote,
    compositeScore = compositeScore,
    strength = strength
)

fun TrackedSetupEntity.toDomain(): TrackedSetup = TrackedSetup(
    id = id,
    symbol = symbol,
    tier = enumValueOrNull<SetupTier>(tier) ?: SetupTier.INTRADAY,
    direction = direction,
    label = label,
    trigger = trigger,
    stop = stop,
    initialStop = initialStop,
    target1 = target1,
    target2 = target2,
    target3 = target3,
    status = enumValueOrNull<SetupStatus>(status) ?: SetupStatus.EXPIRED,
    armedAtMillis = armedAtMillis,
    triggeredAtMillis = triggeredAtMillis,
    t1AtMillis = t1AtMillis,
    t2AtMillis = t2AtMillis,
    closedAtMillis = closedAtMillis,
    touchedAtMillis = touchedAtMillis,
    breakEvenAtMillis = breakEvenAtMillis,
    entryType = enumValueOrNull<EntryType>(entryType) ?: EntryType.STOP,
    confirmPoints = confirmPoints,
    level = level,
    expiryDay = expiryDay,
    mfe = mfe,
    mae = mae,
    exitPrice = exitPrice,
    resultR = resultR,
    note = note,
    sessions = sessions.split(",").filter { it.isNotBlank() },
    opposingSignalNote = opposingSignalNote,
    compositeScore = compositeScore,
    strength = strength
)

/**
 * A stored name that no longer matches any constant falls back rather than throwing: a row written
 * by a newer build must not crash an older one, and a journal entry is not worth a crash either way.
 */
private inline fun <reified T : Enum<T>> enumValueOrNull(name: String): T? =
    enumValues<T>().firstOrNull { it.name == name }

fun SetupTracker.TierState.toEntity(symbol: String, tier: SetupTier): SetupTrackerTierEntity =
    SetupTrackerTierEntity(
        symbol = symbol,
        tier = tier.name,
        streakDirection = streakDirection,
        streakSinceMillis = streakSinceMillis,
        streakRuns = streakRuns,
        streakDay = streakDay,
        fadeSinceMillis = fadeSinceMillis,
        fadeRuns = fadeRuns,
        cooldownUntilMillis = cooldownUntilMillis,
        openSetupId = open?.id
    )

fun SetupTrackerTierEntity.toDomain(open: TrackedSetup?): SetupTracker.TierState =
    SetupTracker.TierState(
        streakDirection = streakDirection,
        streakSinceMillis = streakSinceMillis,
        streakRuns = streakRuns,
        streakDay = streakDay,
        fadeSinceMillis = fadeSinceMillis,
        fadeRuns = fadeRuns,
        cooldownUntilMillis = cooldownUntilMillis,
        open = open
    )

fun SetupTracker.SymbolState.toEntity(): SetupTrackerSymbolEntity = SetupTrackerSymbolEntity(
    symbol = symbol,
    lastSpot = lastSpot,
    lastDay = lastDay,
    lastDayHigh = lastDayHigh,
    lastDayLow = lastDayLow,
    runs = runs
)

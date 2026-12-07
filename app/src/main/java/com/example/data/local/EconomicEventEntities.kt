package com.example.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventImportance
import com.example.domain.calendar.EventRegion
import kotlinx.coroutines.flow.Flow

/**
 * A cached economic-calendar row.
 *
 * Cached rather than fetched on demand because the upstream feed rate-limits hard — a second
 * request seconds after the first comes back 429 — and because the scanner asks "how long until the
 * next high-impact event" on every five-minute tick. Without a local table that question would
 * either hammer the feed or go unanswered whenever the device is offline, and an event gate that
 * silently stops working offline is worse than no gate.
 *
 * [region] and [importance] are stored as enum names, matching how the rest of this schema stores
 * segments and tiers.
 */
@Entity(
    tableName = "economic_events",
    indices = [Index(value = ["timestampMillis"]), Index(value = ["region", "importance"])]
)
data class EconomicEventEntity(
    @PrimaryKey val id: String,
    val timestampMillis: Long,
    val region: String,
    val title: String,
    val importance: String,
    val previous: String?,
    val forecast: String?,
    val actual: String?,
    /** When this row was last written, so a stale cache can be labelled as stale. */
    val fetchedAtMillis: Long
) {
    /** Null when the stored enum names no longer exist, i.e. a row written by an older build. */
    fun toDomain(): EconomicEvent? {
        val parsedRegion = EventRegion.entries.firstOrNull { it.name == region } ?: return null
        val parsedImportance = EventImportance.entries.firstOrNull { it.name == importance }
            ?: return null
        return EconomicEvent(
            id = id,
            timestampMillis = timestampMillis,
            region = parsedRegion,
            title = title,
            importance = parsedImportance,
            previous = previous,
            forecast = forecast,
            actual = actual
        )
    }

    companion object {
        fun fromDomain(event: EconomicEvent, fetchedAtMillis: Long): EconomicEventEntity =
            EconomicEventEntity(
                id = event.id,
                timestampMillis = event.timestampMillis,
                region = event.region.name,
                title = event.title,
                importance = event.importance.name,
                previous = event.previous,
                forecast = event.forecast,
                actual = event.actual,
                fetchedAtMillis = fetchedAtMillis
            )
    }
}

@Dao
interface EconomicEventDao {

    @Query("SELECT * FROM economic_events ORDER BY timestampMillis ASC")
    fun observeAll(): Flow<List<EconomicEventEntity>>

    @Query(
        "SELECT * FROM economic_events WHERE timestampMillis BETWEEN :fromMillis AND :toMillis " +
            "ORDER BY timestampMillis ASC"
    )
    suspend fun between(fromMillis: Long, toMillis: Long): List<EconomicEventEntity>

    /**
     * REPLACE, not IGNORE: a feed republishes the same row with a revised forecast, and later with
     * an actual. Ignoring the second copy would freeze every event at its first-seen state.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(events: List<EconomicEventEntity>)

    @Query("SELECT MAX(fetchedAtMillis) FROM economic_events")
    suspend fun lastFetchedAtMillis(): Long?

    /** Drops rows the horizon has moved past; nothing reads an event from last month. */
    @Query("DELETE FROM economic_events WHERE timestampMillis < :cutoffMillis")
    suspend fun pruneBefore(cutoffMillis: Long)
}

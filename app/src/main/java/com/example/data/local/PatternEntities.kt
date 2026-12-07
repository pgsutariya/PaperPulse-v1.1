package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.PatternZone
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Timeframe

@Entity(
    tableName = "pattern_zones",
    indices = [
        Index(value = ["symbol", "timeframe"]),
        Index(value = ["endTimeMillis"])
    ]
)
data class PatternZoneEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    val segment: String,
    val timeframe: String,
    val patternType: String,
    val side: String,
    val high: Double,
    val low: Double,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val label: String,
    val colorHex: String,
    val isInvalidated: Boolean,
    val invalidatedAtMillis: Long?
)

@Entity(
    tableName = "pattern_signals",
    indices = [
        Index(value = ["symbol", "timeframe", "patternType"]),
        Index(value = ["signalTimestampMillis"])
    ]
)
data class PatternSignalEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    val segment: String,
    val timeframe: String,
    val patternType: String,
    val side: String,
    val barIndex: Int,
    val signalTimestampMillis: Long,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    /** Added in schema v10; rows written before it default to the signal's T2. */
    val target3: Double = 0.0,
    val riskDistance: Double,
    val riskPercent: Double,
    val confidenceScore: Int,
    val isSecondEntry: Boolean,
    val zoneId: String?,
    val reasonsJoined: String
)

private const val REASONS_SEPARATOR = "||"

fun PatternZone.toEntity(): PatternZoneEntity = PatternZoneEntity(
    id = id,
    symbol = symbol,
    segment = segment.name,
    timeframe = timeframe.name,
    patternType = patternType.name,
    side = side.name,
    high = high,
    low = low,
    startTimeMillis = startTimeMillis,
    endTimeMillis = endTimeMillis,
    label = label,
    colorHex = colorHex,
    isInvalidated = isInvalidated,
    invalidatedAtMillis = invalidatedAtMillis
)

fun PatternZoneEntity.toDomain(): PatternZone = PatternZone(
    id = id,
    symbol = symbol,
    segment = runCatching { MarketSegment.valueOf(segment) }.getOrDefault(MarketSegment.NSE),
    timeframe = runCatching { Timeframe.valueOf(timeframe) }.getOrDefault(Timeframe.M30),
    patternType = runCatching { PatternType.valueOf(patternType) }.getOrDefault(PatternType.BLOCK),
    side = runCatching { TradeSide.valueOf(side) }.getOrDefault(TradeSide.LONG),
    high = high,
    low = low,
    startTimeMillis = startTimeMillis,
    endTimeMillis = endTimeMillis,
    label = label,
    colorHex = colorHex,
    isInvalidated = isInvalidated,
    invalidatedAtMillis = invalidatedAtMillis
)

fun PatternSignal.toEntity(): PatternSignalEntity = PatternSignalEntity(
    id = id,
    symbol = symbol,
    segment = segment.name,
    timeframe = timeframe.name,
    patternType = patternType.name,
    side = side.name,
    barIndex = barIndex,
    signalTimestampMillis = signalTimestampMillis,
    entryPrice = entryPrice,
    stopLoss = stopLoss,
    target1 = target1,
    target2 = target2,
    target3 = target3,
    riskDistance = riskDistance,
    riskPercent = riskPercent,
    confidenceScore = confidenceScore,
    isSecondEntry = isSecondEntry,
    zoneId = zone?.id,
    reasonsJoined = reasons.joinToString(REASONS_SEPARATOR)
)

fun PatternSignalEntity.toDomain(zone: PatternZone? = null): PatternSignal = PatternSignal(
    id = id,
    symbol = symbol,
    segment = runCatching { MarketSegment.valueOf(segment) }.getOrDefault(MarketSegment.NSE),
    timeframe = runCatching { Timeframe.valueOf(timeframe) }.getOrDefault(Timeframe.M30),
    patternType = runCatching { PatternType.valueOf(patternType) }.getOrDefault(PatternType.CZC),
    side = runCatching { TradeSide.valueOf(side) }.getOrDefault(TradeSide.LONG),
    barIndex = barIndex,
    signalTimestampMillis = signalTimestampMillis,
    entryPrice = entryPrice,
    stopLoss = stopLoss,
    target1 = target1,
    target2 = target2,
    // Pre-v10 rows stored 0.0; fall back to T2 so the runner target is never behind the entry.
    target3 = if (target3 > 0.0) target3 else target2,
    riskDistance = riskDistance,
    riskPercent = riskPercent,
    confidenceScore = confidenceScore,
    isSecondEntry = isSecondEntry,
    zone = zone,
    reasons = reasonsJoined.split(REASONS_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
)

package com.example.domain.strategy

import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SegmentFeedStatus
import com.example.domain.model.MarketSegment

enum class FeedHealthLevel(val label: String) {
    LIVE("LIVE"),
    SIMULATED("SIM"),
    CONNECTING("SYNCING"),
    STALE("STALE"),
    DISCONNECTED("OFFLINE")
}

data class FeedHealthSnapshot(
    val level: FeedHealthLevel,
    val label: String,
    val detail: String,
    val ageSeconds: Long? = null,
    val isStaleForAutoTrade: Boolean = false
)

/**
 * Pure evaluator converting repository feed states and tick timestamps into a unified health
 * snapshot used by both the Today Command Bar pill and Auto Trade stale-feed safety gating.
 */
object FeedHealthEvaluator {

    fun evaluateOverall(
        activeFeedType: FeedType,
        connectionStatus: LiveConnectionStatus,
        segmentStatuses: Map<MarketSegment, SegmentFeedStatus>,
        riskControlsSuspended: Boolean,
        maxStaleSeconds: Int = 60,
        nowMillis: Long = System.currentTimeMillis()
    ): FeedHealthSnapshot {
        if (riskControlsSuspended) {
            return FeedHealthSnapshot(
                level = FeedHealthLevel.STALE,
                label = "FEED LOST",
                detail = "Live stream unreachable for open position(s)",
                isStaleForAutoTrade = true
            )
        }
        if (activeFeedType == FeedType.SIMULATED) {
            return FeedHealthSnapshot(
                level = FeedHealthLevel.SIMULATED,
                label = "SIM",
                detail = "Paper simulation feed active",
                isStaleForAutoTrade = false
            )
        }

        val latestTickMs = segmentStatuses.values
            .mapNotNull { it.lastTickMillis }
            .maxOrNull()
        val ageSec = latestTickMs?.let { ((nowMillis - it) / 1000L).coerceAtLeast(0L) }

        return when (connectionStatus) {
            LiveConnectionStatus.RECONNECTING,
            LiveConnectionStatus.CONNECTING -> FeedHealthSnapshot(
                level = FeedHealthLevel.CONNECTING,
                label = "SYNC",
                detail = "${activeFeedType.name.replace('_', ' ')} reconnecting",
                ageSeconds = ageSec,
                isStaleForAutoTrade = true
            )
            LiveConnectionStatus.ERROR,
            LiveConnectionStatus.DISCONNECTED -> FeedHealthSnapshot(
                level = FeedHealthLevel.DISCONNECTED,
                label = "OFFLINE",
                detail = "Feed disconnected — auto-trade paused",
                ageSeconds = ageSec,
                isStaleForAutoTrade = true
            )
            LiveConnectionStatus.CONNECTED -> {
                if (ageSec != null && ageSec > maxStaleSeconds) {
                    FeedHealthSnapshot(
                        level = FeedHealthLevel.STALE,
                        label = "STALE ${ageSec}s",
                        detail = "No tick for ${ageSec}s (> ${maxStaleSeconds}s limit)",
                        ageSeconds = ageSec,
                        isStaleForAutoTrade = true
                    )
                } else {
                    FeedHealthSnapshot(
                        level = FeedHealthLevel.LIVE,
                        label = if (ageSec != null) "LIVE ${ageSec}s" else "LIVE",
                        detail = "${activeFeedType.name.replace('_', ' ')} streaming",
                        ageSeconds = ageSec,
                        isStaleForAutoTrade = false
                    )
                }
            }
        }
    }

    fun evaluateSegment(
        segment: MarketSegment,
        activeFeedType: FeedType,
        connectionStatus: LiveConnectionStatus,
        segmentStatus: SegmentFeedStatus?,
        riskControlsSuspended: Boolean,
        maxStaleSeconds: Int = 60,
        nowMillis: Long = System.currentTimeMillis()
    ): FeedHealthSnapshot {
        val segFeedType = segmentStatus?.activeFeedType ?: activeFeedType
        val segConn = segmentStatus?.connectionStatus ?: connectionStatus
        if (riskControlsSuspended) {
            return FeedHealthSnapshot(
                level = FeedHealthLevel.STALE,
                label = "FEED LOST",
                detail = "${segment.label} risk controls suspended",
                isStaleForAutoTrade = true
            )
        }
        if (segFeedType == FeedType.SIMULATED) {
            return FeedHealthSnapshot(
                level = FeedHealthLevel.SIMULATED,
                label = "SIM",
                detail = "Simulated ${segment.label} ticks",
                isStaleForAutoTrade = false
            )
        }
        val ageSec = segmentStatus?.lastTickMillis?.let { ((nowMillis - it) / 1000L).coerceAtLeast(0L) }
        return when (segConn) {
            LiveConnectionStatus.CONNECTED -> {
                if (ageSec != null && ageSec > maxStaleSeconds) {
                    FeedHealthSnapshot(
                        level = FeedHealthLevel.STALE,
                        label = "STALE ${ageSec}s",
                        detail = "${segment.label} feed stale (${ageSec}s)",
                        ageSeconds = ageSec,
                        isStaleForAutoTrade = true
                    )
                } else {
                    FeedHealthSnapshot(
                        level = FeedHealthLevel.LIVE,
                        label = if (ageSec != null) "LIVE ${ageSec}s" else "LIVE",
                        detail = "${segment.label} streaming",
                        ageSeconds = ageSec,
                        isStaleForAutoTrade = false
                    )
                }
            }
            LiveConnectionStatus.CONNECTING,
            LiveConnectionStatus.RECONNECTING -> FeedHealthSnapshot(
                level = FeedHealthLevel.CONNECTING,
                label = "SYNC",
                detail = "${segment.label} reconnecting",
                ageSeconds = ageSec,
                isStaleForAutoTrade = true
            )
            LiveConnectionStatus.ERROR,
            LiveConnectionStatus.DISCONNECTED -> FeedHealthSnapshot(
                level = FeedHealthLevel.DISCONNECTED,
                label = "OFFLINE",
                detail = "${segment.label} feed offline",
                ageSeconds = ageSec,
                isStaleForAutoTrade = true
            )
        }
    }
}

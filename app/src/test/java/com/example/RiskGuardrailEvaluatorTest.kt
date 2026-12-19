package com.example

import com.example.domain.engine.MarketClock
import com.example.domain.model.AccountState
import com.example.domain.model.ExitReason
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.model.TradeJournalEntry
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.RiskGuardrailEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class RiskGuardrailEvaluatorTest {

    private val account = AccountState(
        virtualCapital = BigDecimal("1000000.00"),
        availableMargin = BigDecimal("1000000.00"),
        realisedPnl = BigDecimal.ZERO
    )

    private val baseNowMillis: Long = LocalDate.of(2026, 6, 15)
        .atTime(LocalTime.of(12, 0))
        .atZone(MarketClock.IST_ZONE)
        .toInstant()
        .toEpochMilli()

    private fun entry(
        id: String,
        netPnl: String,
        closedAtMillis: Long,
        segment: MarketSegment = MarketSegment.NSE
    ) = TradeJournalEntry(
        id = id,
        symbol = "NIFTY",
        segment = segment,
        instrumentType = InstrumentType.OPTIONS,
        side = OrderSide.BUY,
        productType = ProductType.INTRADAY,
        quantity = 75,
        entryPrice = BigDecimal("150.00"),
        exitPrice = BigDecimal("140.00"),
        grossPnl = BigDecimal(netPnl),
        charges = BigDecimal.ZERO,
        netPnl = BigDecimal(netPnl),
        exitReason = ExitReason.SL_HIT,
        notes = "",
        openedAtMillis = closedAtMillis - 120_000L,
        closedAtMillis = closedAtMillis
    )

    @Test
    fun locksWhenDailyMaxLossPercentIsBreached() {
        val entries = listOf(
            entry("1", "-18000.00", baseNowMillis - 600_000L),
            entry("2", "-15000.00", baseNowMillis - 300_000L)
        )
        val status = RiskGuardrailEvaluator.evaluate(
            config = RiskGuardrailConfig(enabled = true, maxDailyLossPercent = 3.0),
            accountState = account,
            journalEntries = entries,
            isUsdBook = false,
            nowMillis = baseNowMillis
        )
        assertTrue(status.isLocked)
        assertTrue(status.todayLossUsedPercent >= 3.0)
        assertTrue(status.primaryReason?.contains("Daily max-loss") == true)
    }

    @Test
    fun triggersAndExpiresLossStreakCooldown() {
        val lastLossTime = baseNowMillis - 10 * 60_000L
        val entries = listOf(
            entry("1", "500.00", baseNowMillis - 50 * 60_000L),
            entry("2", "-1200.00", baseNowMillis - 30 * 60_000L),
            entry("3", "-1100.00", baseNowMillis - 20 * 60_000L),
            entry("4", "-900.00", lastLossTime)
        )
        val cfg = RiskGuardrailConfig(
            enabled = true,
            maxDailyLossPercent = 10.0,
            maxConsecutiveLosses = 3,
            cooldownMinutes = 30,
            maxTradesPerDay = 10
        )
        val activeCooldown = RiskGuardrailEvaluator.evaluate(
            config = cfg,
            accountState = account,
            journalEntries = entries,
            isUsdBook = false,
            nowMillis = baseNowMillis
        )
        assertTrue(activeCooldown.isLocked)
        assertEquals(3, activeCooldown.consecutiveLossesToday)
        assertEquals(20, activeCooldown.cooldownRemainingMinutes)

        val expiredCooldown = RiskGuardrailEvaluator.evaluate(
            config = cfg,
            accountState = account,
            journalEntries = entries,
            isUsdBook = false,
            nowMillis = lastLossTime + 35 * 60_000L
        )
        assertFalse(expiredCooldown.isLocked)
        assertEquals(0, expiredCooldown.cooldownRemainingMinutes)
    }

    @Test
    fun enforcesMaxTradesPerDayAndHonorsOverride() {
        val entries = (1..4).map { idx ->
            entry("t$idx", "250.00", baseNowMillis - (5 - idx) * 60_000L)
        }
        val locked = RiskGuardrailEvaluator.evaluate(
            config = RiskGuardrailConfig(enabled = true, maxTradesPerDay = 4),
            accountState = account,
            journalEntries = entries,
            isUsdBook = false,
            nowMillis = baseNowMillis
        )
        assertTrue(locked.isLocked)
        assertEquals(4, locked.tradesCountToday)

        val overridden = RiskGuardrailEvaluator.evaluate(
            config = RiskGuardrailConfig(
                enabled = true,
                maxTradesPerDay = 4,
                overrideUntilMillis = baseNowMillis + 600_000L
            ),
            accountState = account,
            journalEntries = entries,
            isUsdBook = false,
            nowMillis = baseNowMillis
        )
        assertFalse(overridden.isLocked)
        assertTrue(overridden.manualOverrideActive)
    }
}

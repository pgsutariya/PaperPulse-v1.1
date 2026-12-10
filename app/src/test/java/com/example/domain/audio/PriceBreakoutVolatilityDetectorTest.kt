package com.example.domain.audio

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceBreakoutVolatilityDetectorTest {

    @Test
    fun `first observation seeds high and low without firing false alert`() {
        val detector = PriceBreakoutVolatilityDetector()
        val first = detector.onTick(
            symbol = "NIFTY50",
            ltp = 24300.0,
            reportedDayHigh = 24400.0,
            reportedDayLow = 24200.0,
            timestampMs = 1_000L
        )
        assertTrue(first.isEmpty())
    }

    @Test
    fun `crossing intraday high fires breakout alert and respects cooldown`() {
        val detector = PriceBreakoutVolatilityDetector()
        detector.onTick("RELIANCE", ltp = 1320.0, reportedDayHigh = 1330.0, reportedDayLow = 1310.0, timestampMs = 1_000L)

        // Move inside range -> no breakout
        val inside = detector.onTick("RELIANCE", ltp = 1328.0, reportedDayHigh = 1330.0, reportedDayLow = 1310.0, timestampMs = 5_000L)
        assertTrue(inside.none { it.event == AudioCueEvent.INTRADAY_HIGH_BREAKOUT })

        // Cross above intraday high -> fires INTRADAY_HIGH_BREAKOUT
        val breakout = detector.onTick(
            symbol = "RELIANCE",
            ltp = 1332.5,
            reportedDayHigh = 1332.5,
            reportedDayLow = 1310.0,
            timestampMs = 10_000L,
            volatilityThresholdPct = 2.0,
            cooldownMs = 30_000L
        )
        assertEquals(1, breakout.count { it.event == AudioCueEvent.INTRADAY_HIGH_BREAKOUT })
        assertEquals(1330.0, breakout.first().referenceLevel, 0.001)

        // Immediate push higher inside cooldown -> suppressed
        val suppressed = detector.onTick(
            symbol = "RELIANCE",
            ltp = 1335.0,
            reportedDayHigh = 1335.0,
            reportedDayLow = 1310.0,
            timestampMs = 20_000L,
            volatilityThresholdPct = 2.0,
            cooldownMs = 30_000L
        )
        assertTrue(suppressed.none { it.event == AudioCueEvent.INTRADAY_HIGH_BREAKOUT })

        // After cooldown elapses -> fires again on new high break
        val afterCooldown = detector.onTick(
            symbol = "RELIANCE",
            ltp = 1338.0,
            reportedDayHigh = 1338.0,
            reportedDayLow = 1310.0,
            timestampMs = 45_000L,
            volatilityThresholdPct = 2.0,
            cooldownMs = 30_000L
        )
        assertEquals(1, afterCooldown.count { it.event == AudioCueEvent.INTRADAY_HIGH_BREAKOUT })
    }

    @Test
    fun `crossing intraday low fires breakdown alert`() {
        val detector = PriceBreakoutVolatilityDetector()
        detector.onTick("TCS", ltp = 4120.0, reportedDayHigh = 4150.0, reportedDayLow = 4100.0, timestampMs = 1_000L)

        val breakdown = detector.onTick(
            symbol = "TCS",
            ltp = 4096.0,
            reportedDayHigh = 4150.0,
            reportedDayLow = 4096.0,
            timestampMs = 4_000L,
            volatilityThresholdPct = 2.0
        )
        assertEquals(1, breakdown.count { it.event == AudioCueEvent.INTRADAY_LOW_BREAKDOWN })
        assertEquals(4100.0, breakdown.first().referenceLevel, 0.001)
    }

    @Test
    fun `rapid volatility spike fires within rolling window`() {
        val detector = PriceBreakoutVolatilityDetector(windowMs = 30_000L)
        detector.onTick("BTCUSDT", ltp = 90_000.0, reportedDayHigh = 95_000.0, reportedDayLow = 85_000.0, timestampMs = 1_000L)

        // +1.1% move inside 10s triggers 0.75% volatility spike without breaking day high
        val alerts = detector.onTick(
            symbol = "BTCUSDT",
            ltp = 90_990.0,
            reportedDayHigh = 95_000.0,
            reportedDayLow = 85_000.0,
            timestampMs = 11_000L,
            volatilityThresholdPct = 0.75
        )
        assertEquals(1, alerts.size)
        assertEquals(AudioCueEvent.PRICE_VOLATILITY_SPIKE, alerts.first().event)
        assertTrue(alerts.first().movePercent >= 1.0)
    }

    @Test
    fun `audio cue settings serializes new breakout and volatility profiles`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val custom = AudioCueSettings.DEFAULT.copy(
            volatilityThresholdPct = 1.25,
            breakoutCooldownSec = 60,
            intradayHighBreakout = AudioCueProfile(
                enabled = true,
                preset = AudioCuePreset.BREAKOUT_SURGE,
                waveform = AudioWaveform.TRIANGLE,
                pitchMultiplier = 1.15f
            ),
            intradayLowBreakdown = AudioCueProfile(enabled = false)
        )
        val decoded = json.decodeFromString(
            AudioCueSettings.serializer(),
            json.encodeToString(AudioCueSettings.serializer(), custom)
        )
        assertEquals(1.25, decoded.volatilityThresholdPct, 0.0001)
        assertEquals(60, decoded.breakoutCooldownSec)
        assertTrue(decoded.shouldPlay(AudioCueEvent.INTRADAY_HIGH_BREAKOUT))
        assertFalse(decoded.shouldPlay(AudioCueEvent.INTRADAY_LOW_BREAKDOWN))
        assertTrue(decoded.shouldPlay(AudioCueEvent.PRICE_VOLATILITY_SPIKE))
    }
}

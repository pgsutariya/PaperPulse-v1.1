package com.example.domain.zones

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class SupplyDemandZonesTest {

    private val t0 = Instant.parse("2026-01-05T03:45:00Z") // Monday 09:15 IST

    private fun bars(vararg rows: DoubleArray): List<Candle> = rows.mapIndexed { i, r ->
        Candle(t0.plusSeconds(86_400L * i), r[0], r[1], r[2], r[3], 1.0)
    }

    private fun row(o: Double, h: Double, l: Double, c: Double) = doubleArrayOf(o, h, l, c)

    @Test
    fun `DBR demand zone scores 7 of 7 when fresh`() {
        val zones = SupplyDemandZones.detect(
            bars(
                row(110.0, 111.0, 100.0, 101.0),
                row(101.0, 103.0, 99.0, 101.5),
                row(101.5, 102.5, 99.5, 101.0),
                row(101.0, 108.0, 100.5, 107.5),
                row(107.5, 113.0, 107.0, 112.5),
                row(112.5, 114.0, 111.5, 113.0)
            )
        )
        assertEquals(1, zones.size)
        val z = zones.single()
        assertEquals(SdZoneKind.DEMAND, z.kind)
        assertEquals(ZonePattern.DBR, z.pattern)
        assertEquals(101.5, z.proximal, 0.0)
        assertEquals(99.0, z.distal, 0.0)
        assertEquals(7.0, z.score.total, 0.0)
        assertEquals("DBR REV · 7/7 · FRESH", z.label)
        assertEquals("A", z.grade)
    }

    @Test
    fun `75-minute NSE bars start at 09 15 every session, not drifting with the epoch`() {
        val ist = ZoneId.of("Asia/Kolkata")
        val starts = (0 until 2).flatMap { day ->
            (0 until 25).map { i ->
                val t = LocalDateTime.of(2026, 1, 5 + day, 9, 15).plusMinutes(15L * i).atZone(ist).toInstant().toEpochMilli()
                SessionCalendar.bucketStart(Timeframe.M75, t, MarketSegment.NSE)
            }
        }.distinct()
        val times = starts.map { Instant.ofEpochMilli(it).atZone(ist).toLocalTime().toString() }
        assertEquals(listOf("09:15", "10:30", "11:45", "13:00", "14:15", "09:15", "10:30", "11:45", "13:00", "14:15"), times)
    }

    @Test
    fun `125-minute NSE bars start at 09 15, 11 20 and 13 25`() {
        val ist = ZoneId.of("Asia/Kolkata")
        val starts = (0 until 75).map { i ->
            val t = LocalDateTime.of(2026, 1, 6, 9, 15).plusMinutes(5L * i).atZone(ist).toInstant().toEpochMilli()
            SessionCalendar.bucketStart(Timeframe.M125, t, MarketSegment.NSE)
        }.distinct().map { Instant.ofEpochMilli(it).atZone(ist).toLocalTime().toString() }
        assertEquals(listOf("09:15", "11:20", "13:25"), starts)
    }

    @Test
    fun `a 15 30 print joins the last 75m and 125m bar of the NSE session`() {
        val ist = ZoneId.of("Asia/Kolkata")
        val t = LocalDateTime.of(2026, 1, 6, 15, 30).atZone(ist).toInstant().toEpochMilli()
        fun startOf(tf: Timeframe) = Instant.ofEpochMilli(SessionCalendar.bucketStart(tf, t, MarketSegment.NSE)).atZone(ist).toLocalTime().toString()
        assertEquals("14:15", startOf(Timeframe.M75))
        assertEquals("13:25", startOf(Timeframe.M125))
        assertEquals("15:30", startOf(Timeframe.M15))
    }

    @Test
    fun `quarterly bars start in January, April, July and October`() {
        val ist = ZoneId.of("Asia/Kolkata")
        val t = LocalDateTime.of(2026, 8, 19, 10, 0).atZone(ist).toInstant().toEpochMilli()
        val start = Instant.ofEpochMilli(SessionCalendar.bucketStart(Timeframe.Q1, t, MarketSegment.NSE)).atZone(ist)
        assertEquals("2026-07-01T00:00", start.toLocalDateTime().toString())
    }

    @Test
    fun `existing intraday buckets are unchanged by day anchoring`() {
        // 4H and 15m divide a day, so the day-anchored rule must give the old epoch-anchored buckets.
        val anchor = (3 * 60 + 45) * 60_000L
        for (tf in listOf(Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.M45)) {
            for (k in 0 until 200) {
                val t = 1_767_000_000_000L + k * 7_919_000L
                val old = Math.floorDiv(t - anchor, tf.durationMillis) * tf.durationMillis + anchor
                assertEquals("${tf.label} at $t", old, SessionCalendar.bucketStart(tf, t, MarketSegment.NSE))
            }
        }
    }

    @Test
    fun `MTFA reports No Setup when a frame has too few candles`() {
        val r = MtfaEngine.run(MtfaPreset.DIT, emptyList(), emptyList(), emptyList(), MtfaSide.BUY)
        assertEquals(MtfaVerdict.NO_SETUP, r.verdict)
        assertTrue(r.reason.startsWith("Not enough 1D candles"))
        assertTrue(MtfaEngine.formatReport(r, "TEST").contains("Preset: DIT (1D → 75m → 15m)"))
    }
}

package com.example.domain.zones

import com.example.domain.analysis.CandleResampler
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * The Kotlin zone engine must agree with `web/shared/zones.js`, which the web app and the
 * end-of-day scan use. The fixture is written by `node tools/zones/make-golden.cjs`.
 */
class SupplyDemandZonesGoldenTest {

    private val golden: JsonObject by lazy {
        val text = javaClass.classLoader!!.getResource("zones/golden.json")!!.readText()
        Json.parseToJsonElement(text).jsonObject
    }

    private fun candles(e: JsonElement): List<Candle> = e.jsonArray.map { row ->
        val r = row.jsonArray
        Candle(
            timestamp = Instant.ofEpochMilli(r[0].jsonPrimitive.long),
            open = r[1].jsonPrimitive.double,
            high = r[2].jsonPrimitive.double,
            low = r[3].jsonPrimitive.double,
            close = r[4].jsonPrimitive.double,
            volume = r[5].jsonPrimitive.double
        )
    }

    private fun JsonObject.d(key: String) = getValue(key).jsonPrimitive.double
    private fun JsonObject.i(key: String) = getValue(key).jsonPrimitive.int
    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun `zones match the JavaScript engine`() {
        for (case in golden.getValue("zoneCases").jsonArray) {
            val c = case.jsonObject
            val name = c.s("name")
            val actual = SupplyDemandZones.detect(candles(c.getValue("candles")))
            val expected = c.getValue("zones").jsonArray.map { it.jsonObject }
            assertEquals("$name zone count", expected.size, actual.size)
            expected.zip(actual).forEachIndexed { idx, (e, a) ->
                val at = "$name zone $idx"
                assertEquals(at, e.s("kind"), a.kind.name.lowercase())
                assertEquals(at, e.s("pattern"), a.pattern.label)
                assertEquals(at, e.s("context"), a.pattern.contextLabel)
                assertEquals(at, e.d("proximal"), a.proximal, 1e-9)
                assertEquals(at, e.d("distal"), a.distal, 1e-9)
                assertEquals(at, e.i("baseStart"), a.baseStart)
                assertEquals(at, e.i("baseEnd"), a.baseEnd)
                assertEquals(at, e.i("legOutStart"), a.legOutStart)
                assertEquals(at, e.i("legOutEnd"), a.legOutEnd)
                assertEquals(at, e.i("baseCount"), a.baseCount)
                assertEquals(at, e.i("legOutCount"), a.legOutCount)
                assertEquals(at, e.getValue("gap").jsonPrimitive.boolean, a.gap)
                assertEquals(at, e.i("tests"), a.tests)
                assertEquals(at, e.d("freshness"), a.score.freshness, 1e-9)
                assertEquals(at, e.d("legOut"), a.score.legOut, 1e-9)
                assertEquals(at, e.d("base"), a.score.base, 1e-9)
                assertEquals(at, e.d("total"), a.score.total, 1e-9)
            }
        }
    }

    @Test
    fun `75m, 125m, weekly, monthly and quarterly bars match the JavaScript resampler`() {
        val frames = mapOf(
            "75m" to Timeframe.M75, "125m" to Timeframe.M125, "1D" to Timeframe.D1,
            "1W" to Timeframe.W1, "1M" to Timeframe.MN1, "3M" to Timeframe.Q1
        )
        for (case in golden.getValue("resampleCases").jsonArray) {
            val c = case.jsonObject
            val name = c.s("name")
            val tf = frames.getValue(c.s("tf"))
            val actual = CandleResampler.resample(candles(c.getValue("candles")), tf, MarketSegment.NSE)
            val expected = candles(c.getValue("expected"))
            assertEquals("$name bar count", expected.size, actual.size)
            expected.zip(actual).forEachIndexed { idx, (e, a) ->
                val at = "$name bar $idx"
                assertEquals(at, e.timestamp, a.timestamp)
                assertEquals(at, e.open, a.open, 1e-9)
                assertEquals(at, e.high, a.high, 1e-9)
                assertEquals(at, e.low, a.low, 1e-9)
                assertEquals(at, e.close, a.close, 1e-9)
                assertEquals(at, e.volume, a.volume, 1e-6)
            }
        }
    }

    @Test
    fun `MTFA matches the JavaScript engine`() {
        val data = golden.getValue("mtfaData").jsonObject
        val htf = candles(data.getValue("htf"))
        val itf = candles(data.getValue("itf"))
        val ltf = candles(data.getValue("ltf"))
        for (case in golden.getValue("mtfaCases").jsonArray) {
            val c = case.jsonObject
            val side = when (c.s("side")) {
                "buy" -> MtfaSide.BUY
                "short" -> MtfaSide.SHORT
                else -> MtfaSide.BOTH
            }
            val preset = MtfaPreset.valueOf(c.s("preset"))
            val e = c.getValue("expected").jsonObject
            val r = MtfaEngine.run(preset, htf, itf, ltf, side)
            val at = "${preset.name} ${c.s("side")}"
            assertEquals(at, e.s("side"), r.side.name.lowercase())
            assertEquals(at, e.s("verdict"), r.verdict.label)
            assertEquals(at, e.i("points"), r.points)
            val coinciding = e.getValue("coinciding")
            if (coinciding is JsonNull) assertNull(at, r.coinciding) else assertEquals(at, coinciding.jsonPrimitive.content, r.coinciding)
            val levels = e.getValue("levels")
            if (levels is JsonNull) {
                assertNull(at, r.levels)
            } else {
                val l = levels.jsonObject
                val a = r.levels!!
                assertEquals(at, l.d("entry"), a.entry, 1e-9)
                assertEquals(at, l.d("stop"), a.stop, 1e-9)
                assertEquals(at, l.d("target"), a.target, 1e-9)
                assertEquals(at, l.d("risk"), a.risk, 1e-9)
                assertEquals(at, l.d("rr"), a.rewardToRisk, 1e-9)
            }
            val steps = (e.getValue("steps") as JsonArray).map { it.jsonObject }
            assertEquals(at, steps.size, r.steps.size)
            steps.zip(r.steps).forEach { (es, rs) ->
                assertEquals(at, es.s("status"), rs.status.name.lowercase().replaceFirstChar { it.uppercase() })
                assertEquals(at, es.s("label"), rs.label)
            }
            assertEquals(at, e.i("warnings"), r.warnings.size)
        }
    }
}

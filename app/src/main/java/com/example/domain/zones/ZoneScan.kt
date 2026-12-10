package com.example.domain.zones

import com.example.domain.analysis.CandleResampler
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

/**
 * End-of-day zone scan: which stocks close inside, or within 3% of, a fresh or once-tested
 * demand or supply zone on daily, weekly and monthly candles.
 *
 * The document shape matches what `tools/zones/scan.cjs` publishes with the web app, so the app
 * can show either its own scan or the published one.
 */
@Serializable
data class ZoneScanRow(
    val symbol: String,
    val name: String = "",
    val industry: String = "",
    val pattern: String,
    val context: String,
    val close: Double,
    val proximal: Double,
    val distal: Double,
    val distancePct: Double,
    val inside: Boolean,
    val score: Double,
    val tests: Int,
    val zoneStart: String = ""
)

@Serializable
data class ZoneScanSides(val demand: List<ZoneScanRow> = emptyList(), val supply: List<ZoneScanRow> = emptyList())

@Serializable
data class ZoneScanUniverse(val name: String, val source: String = "", val count: Int, val scanned: Int)

@Serializable
data class ZoneScanDocument(
    val generatedAt: String,
    val asOf: String? = null,
    val universe: ZoneScanUniverse,
    val frames: Map<String, ZoneScanSides>,
    val failures: List<String> = emptyList()
)

data class ScanStock(val symbol: String, val name: String, val industry: String)

object ZoneScanner {

    const val MAX_DISTANCE_PCT = 3.0
    val FRAMES = listOf("daily" to Timeframe.D1, "weekly" to Timeframe.W1, "monthly" to Timeframe.MN1)
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    /** The nearest qualifying zone of [kind] within [maxDistancePct] of the last close, or null. */
    fun scanCandles(candles: List<Candle>, kind: SdZoneKind, maxDistancePct: Double = MAX_DISTANCE_PCT): SupplyDemandZone? {
        if (candles.size < 20) return null
        val close = candles.last().close
        return scanZones(SupplyDemandZones.detect(candles, maxTests = 1), close, kind, maxDistancePct)
    }

    private fun scanZones(
        zones: List<SupplyDemandZone>,
        close: Double,
        kind: SdZoneKind,
        maxDistancePct: Double = MAX_DISTANCE_PCT
    ): SupplyDemandZone? {
        val zone = SupplyDemandZones.nearestOne(zones, close, kind, maxTests = 1) ?: return null
        return zone.takeIf { SupplyDemandZones.distancePct(it, close) <= maxDistancePct }
    }

    private fun r2(v: Double) = (v * 100.0).roundToLong() / 100.0

    fun row(stock: ScanStock, zone: SupplyDemandZone, close: Double) = ZoneScanRow(
        symbol = stock.symbol,
        name = stock.name,
        industry = stock.industry,
        pattern = zone.pattern.label,
        context = zone.pattern.contextLabel,
        close = r2(close),
        proximal = r2(zone.proximal),
        distal = r2(zone.distal),
        distancePct = r2(SupplyDemandZones.distancePct(zone, close)),
        inside = SupplyDemandZones.isInside(zone, close),
        score = zone.score.total,
        tests = zone.tests,
        zoneStart = Instant.ofEpochMilli(zone.startTimeMillis).atZone(IST).toLocalDate().toString()
    )

    private val order = compareByDescending<ZoneScanRow> { it.inside }.thenBy { it.distancePct }.thenByDescending { it.score }

    /** Builds the scan from each stock's daily candles; weekly and monthly bars are resampled from them. */
    fun build(
        dailyBySymbol: Map<ScanStock, List<Candle>>,
        universeCount: Int,
        source: String,
        failures: List<String>,
        now: Instant = Instant.now()
    ): ZoneScanDocument {
        val frames = LinkedHashMap<String, Pair<MutableList<ZoneScanRow>, MutableList<ZoneScanRow>>>()
        FRAMES.forEach { (key, _) -> frames[key] = ArrayList<ZoneScanRow>() to ArrayList() }
        var lastDaily = 0L
        for ((stock, daily) in dailyBySymbol) {
            if (daily.isEmpty()) continue
            lastDaily = maxOf(lastDaily, daily.last().timestamp.toEpochMilli())
            for ((key, tf) in FRAMES) {
                val candles = if (tf == Timeframe.D1) daily else CandleResampler.resample(daily, tf, MarketSegment.NSE)
                if (candles.size < 20) continue
                val close = candles.last().close
                val zones = SupplyDemandZones.detect(candles, maxTests = 1)
                val slot = frames.getValue(key)
                scanZones(zones, close, SdZoneKind.DEMAND)?.let { slot.first += row(stock, it, close) }
                scanZones(zones, close, SdZoneKind.SUPPLY)?.let { slot.second += row(stock, it, close) }
            }
        }
        return ZoneScanDocument(
            generatedAt = now.toString(),
            asOf = if (lastDaily > 0) Instant.ofEpochMilli(lastDaily).atZone(IST).toLocalDate().toString() else null,
            universe = ZoneScanUniverse("Nifty 100", source, universeCount, dailyBySymbol.count { it.value.isNotEmpty() }),
            frames = frames.mapValues { (_, v) -> ZoneScanSides(v.first.sortedWith(order), v.second.sortedWith(order)) },
            failures = failures
        )
    }

    /** NSE's index constituents CSV: Company Name, Industry, Symbol, Series, ISIN Code. */
    fun parseConstituents(csv: String): List<ScanStock> {
        val lines = csv.trim().lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val head = lines.first().split(',').map { it.trim() }
        val iName = head.indexOf("Company Name")
        val iInd = head.indexOf("Industry")
        val iSym = head.indexOf("Symbol")
        if (iSym < 0) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val cols = line.split(',').map { it.trim().trim('"') }
            val sym = cols.getOrNull(iSym)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ScanStock(sym, cols.getOrNull(iName).orEmpty(), cols.getOrNull(iInd).orEmpty())
        }
    }
}

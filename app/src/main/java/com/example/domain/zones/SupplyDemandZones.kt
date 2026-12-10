package com.example.domain.zones

import com.example.domain.signal.Candle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Demand and supply zones with a score out of 7.
 *
 * This is the Kotlin twin of `web/shared/zones.js`; the two must give the same zones for the
 * same candles, and `SupplyDemandZonesGoldenTest` checks this file against a fixture the
 * JavaScript writes (`tools/zones/make-golden.cjs`). Change both together.
 *
 * The rules:
 *  - A candle is a base candle when its body is at most half its range; otherwise it is an
 *    exciting candle moving up or down.
 *  - A zone is an exciting leg-in, one to six base candles and an exciting leg-out. The colours
 *    give the pattern: DBR and RBR are demand, RBD and DBD supply; DBR and RBD are reversals,
 *    RBR and DBD continuations. A leg-in straight into an opposite leg-out is WB (without base).
 *  - A leg-out candle must close beyond the leg-in and the base within three candles.
 *  - Lines are body-to-wick: proximal at the base bodies' near edge, distal at the farthest wick
 *    of the base and the first leg-out candle.
 *  - A candle body back at the proximal line is a test; price must leave before the next one
 *    counts. A close beyond the distal line breaks the zone.
 *  - Score: freshness 3 / 1.5 / 0, leg-out 2 (two exciting candles, or one and a gap) or 1,
 *    base 2 (1–3 candles), 1 (4–5) or 0 (6).
 */
enum class SdZoneKind { DEMAND, SUPPLY }

enum class ZonePattern(val label: String, val isReversal: Boolean) {
    DBR("DBR", true),
    RBR("RBR", false),
    RBD("RBD", true),
    DBD("DBD", false),
    WB("WB", true);

    val contextLabel: String get() = if (isReversal) "REV" else "CONT"
}

enum class CandleClass { BASE, UP, DOWN }

data class ZoneScore(val freshness: Double, val legOut: Double, val base: Double) {
    val total: Double get() = freshness + legOut + base
}

data class SupplyDemandZone(
    val kind: SdZoneKind,
    val pattern: ZonePattern,
    val proximal: Double,
    val distal: Double,
    val legInIndex: Int,
    val baseStart: Int,
    val baseEnd: Int,
    val legOutStart: Int,
    val legOutEnd: Int,
    val baseCount: Int,
    val legOutCount: Int,
    val gap: Boolean,
    val tests: Int,
    val lastTestIndex: Int,
    val score: ZoneScore,
    val startTimeMillis: Long
) {
    val isDemand: Boolean get() = kind == SdZoneKind.DEMAND
    val isFresh: Boolean get() = tests == 0
    val top: Double get() = max(proximal, distal)
    val bottom: Double get() = min(proximal, distal)
    val grade: String get() = SupplyDemandZones.gradeFor(score.total)
    val label: String
        get() = "${pattern.label} ${pattern.contextLabel} · ${SupplyDemandZones.formatScore(score.total)}/7 · " +
            (if (tests == 0) "FRESH" else "${tests}x")
}

data class ZoneTradePlan(
    val isLong: Boolean,
    val entry: Double,
    val stop: Double,
    val target: Double,
    val risk: Double,
    val rewardToRisk: Double
)

object SupplyDemandZones {

    const val MAX_BASE = 6
    private const val CLOSING_WINDOW = 3

    fun classify(c: Candle): CandleClass {
        val range = c.high - c.low
        val body = abs(c.close - c.open)
        if (!(range > 0.0) || body <= range * 0.5) return CandleClass.BASE
        return if (c.close > c.open) CandleClass.UP else CandleClass.DOWN
    }

    private fun bodyTop(c: Candle) = max(c.open, c.close)
    private fun bodyBottom(c: Candle) = min(c.open, c.close)

    fun freshnessPoints(tests: Int): Double = when {
        tests <= 0 -> 3.0
        tests == 1 -> 1.5
        else -> 0.0
    }

    fun legOutPoints(legOutCount: Int, gap: Boolean): Double = if (legOutCount >= 2 || gap) 2.0 else 1.0

    /** A without-base zone (0 candles) counts as the quickest decision. */
    fun basePoints(baseCount: Int): Double = when {
        baseCount <= 3 -> 2.0
        baseCount <= 5 -> 1.0
        else -> 0.0
    }

    fun gradeFor(total: Double): String = when {
        total >= 6.0 -> "A"
        total >= 4.5 -> "B"
        total >= 3.0 -> "C"
        else -> "D"
    }

    fun formatScore(v: Double): String =
        if (v == Math.floor(v)) v.toLong().toString() else String.format(Locale.US, "%.1f", v)

    private fun patternFor(legIn: CandleClass, legOut: CandleClass): ZonePattern = when {
        legIn == CandleClass.DOWN && legOut == CandleClass.UP -> ZonePattern.DBR
        legIn == CandleClass.UP && legOut == CandleClass.UP -> ZonePattern.RBR
        legIn == CandleClass.UP && legOut == CandleClass.DOWN -> ZonePattern.RBD
        else -> ZonePattern.DBD
    }

    /** Every unbroken zone tested at most [maxTests] times, oldest first. */
    fun detect(candles: List<Candle>, maxTests: Int = 2): List<SupplyDemandZone> {
        val n = candles.size
        val zones = ArrayList<SupplyDemandZone>()
        if (n < 3) return zones

        // Compact byte classification (0 = BASE, 1 = UP, 2 = DOWN) avoids enum-list boxing.
        val cls = ByteArray(n)
        for (idx in 0 until n) {
            val c = candles[idx]
            val range = c.high - c.low
            val body = abs(c.close - c.open)
            cls[idx] = when {
                !(range > 0.0) || body <= range * 0.5 -> 0
                c.close > c.open -> 1
                else -> 2
            }
        }

        // O(N) suffix close extremes let us reject ~90% of historical broken zones in O(1)
        // without scanning forward across every remaining candle.
        val suffixMinClose = DoubleArray(n)
        val suffixMaxClose = DoubleArray(n)
        var runMin = Double.POSITIVE_INFINITY
        var runMax = Double.NEGATIVE_INFINITY
        for (idx in n - 1 downTo 0) {
            val cl = candles[idx].close
            if (cl < runMin) runMin = cl
            if (cl > runMax) runMax = cl
            suffixMinClose[idx] = runMin
            suffixMaxClose[idx] = runMax
        }

        for (i in 1 until n) {
            val legIn = i - 1
            val legInDir = cls[legIn]
            if (legInDir == 0.toByte()) continue

            var k = i
            while (k < n && cls[k] == 0.toByte() && k - i < MAX_BASE) k++
            val baseCount = k - i
            if (k >= n) continue
            val legOutDir = cls[k]
            if (legOutDir == 0.toByte()) continue

            val pattern: ZonePattern
            val baseStart: Int
            val baseEnd: Int
            if (baseCount == 0) {
                if (legOutDir == legInDir) continue
                pattern = ZonePattern.WB
                baseStart = legIn
                baseEnd = legIn
            } else {
                pattern = patternFor(
                    if (legInDir == 1.toByte()) CandleClass.UP else CandleClass.DOWN,
                    if (legOutDir == 1.toByte()) CandleClass.UP else CandleClass.DOWN
                )
                baseStart = i
                baseEnd = k - 1
            }
            val demand = legOutDir == 1.toByte()

            var m = k
            while (m < n && cls[m] == legOutDir) m++
            val legOutEnd = m - 1
            val legOutCount = m - k

            var gap = false
            for (t in k..legOutEnd) {
                val prev = candles[t - 1]
                if (if (demand) candles[t].low > prev.high else candles[t].high < prev.low) {
                    gap = true
                    break
                }
            }

            var threshold = if (demand) candles[legIn].high else candles[legIn].low
            for (b in baseStart..baseEnd) {
                threshold = if (demand) max(threshold, candles[b].high) else min(threshold, candles[b].low)
            }
            var closed = false
            for (t in k until min(n, k + CLOSING_WINDOW)) {
                if (if (demand) candles[t].close > threshold else candles[t].close < threshold) {
                    closed = true
                    break
                }
            }
            if (!closed) continue

            var proximal: Double
            var distal: Double
            if (pattern == ZonePattern.WB) {
                val a = candles[legIn]
                val b = candles[k]
                proximal = if (demand) max(bodyBottom(a), bodyBottom(b)) else min(bodyTop(a), bodyTop(b))
                distal = if (demand) min(a.low, b.low) else max(a.high, b.high)
            } else {
                proximal = if (demand) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
                distal = if (demand) candles[k].low else candles[k].high
                for (b in baseStart..baseEnd) {
                    val c = candles[b]
                    proximal = if (demand) max(proximal, bodyTop(c)) else min(proximal, bodyBottom(c))
                    distal = if (demand) min(distal, c.low) else max(distal, c.high)
                }
            }
            if (!(if (demand) proximal > distal else proximal < distal)) continue

            val after = legOutEnd + 1
            if (after < n) {
                if (if (demand) suffixMinClose[after] < distal else suffixMaxClose[after] > distal) continue
            }

            var tests = 0
            var inside = false
            var lastTestIndex = -1
            for (t in after until n) {
                val c = candles[t]
                val touches = if (demand) bodyBottom(c) <= proximal else bodyTop(c) >= proximal
                if (!inside && touches) {
                    tests++
                    if (tests > maxTests) break
                    inside = true
                    lastTestIndex = t
                } else if (inside && (if (demand) c.low > proximal else c.high < proximal)) {
                    inside = false
                }
            }
            if (tests > maxTests) continue

            zones += SupplyDemandZone(
                kind = if (demand) SdZoneKind.DEMAND else SdZoneKind.SUPPLY,
                pattern = pattern,
                proximal = proximal,
                distal = distal,
                legInIndex = legIn,
                baseStart = baseStart,
                baseEnd = baseEnd,
                legOutStart = k,
                legOutEnd = legOutEnd,
                baseCount = baseCount,
                legOutCount = legOutCount,
                gap = gap,
                tests = tests,
                lastTestIndex = lastTestIndex,
                score = ZoneScore(freshnessPoints(tests), legOutPoints(legOutCount, gap), basePoints(baseCount)),
                startTimeMillis = candles[baseStart].timestamp.toEpochMilli()
            )
        }
        return zones
    }

    /** Percent from [price] to the proximal line; 0 inside the zone or past the proximal line. */
    fun distancePct(zone: SupplyDemandZone, price: Double): Double =
        if (zone.isDemand) {
            if (price <= zone.proximal) 0.0 else (price - zone.proximal) / zone.proximal * 100.0
        } else {
            if (price >= zone.proximal) 0.0 else (zone.proximal - price) / zone.proximal * 100.0
        }

    fun isInside(zone: SupplyDemandZone, price: Double): Boolean =
        if (zone.isDemand) price <= zone.proximal && price >= zone.distal
        else price >= zone.proximal && price <= zone.distal

    /** Single nearest zone of [kind] on the right side of [price], without allocating or sorting. */
    fun nearestOne(zones: List<SupplyDemandZone>, price: Double, kind: SdZoneKind, maxTests: Int = 1): SupplyDemandZone? {
        var best: SupplyDemandZone? = null
        var bestDist = Double.POSITIVE_INFINITY
        var bestScore = Double.NEGATIVE_INFINITY
        val demand = kind == SdZoneKind.DEMAND
        for (i in zones.indices) {
            val z = zones[i]
            if (z.kind != kind || z.tests > maxTests) continue
            if (if (demand) z.distal > price else z.distal < price) continue
            val d = distancePct(z, price)
            val s = z.score.total
            if (best == null || d < bestDist || (d == bestDist && s > bestScore)) {
                best = z
                bestDist = d
                bestScore = s
            }
        }
        return best
    }

    /** Zones of [kind] still on the right side of [price] (demand below, supply above), nearest first. */
    fun nearest(zones: List<SupplyDemandZone>, price: Double, kind: SdZoneKind, maxTests: Int = 1): List<SupplyDemandZone> =
        zones.asSequence()
            .filter { it.kind == kind && it.tests <= maxTests }
            .filter { if (kind == SdZoneKind.DEMAND) it.distal <= price else it.distal >= price }
            .map { it to distancePct(it, price) }
            .sortedWith(compareBy<Pair<SupplyDemandZone, Double>> { it.second }.thenByDescending { it.first.score.total })
            .map { it.first }
            .toList()

    /** Entry at the proximal line, stop 5% of the zone's height (min 0.05%) beyond the distal line. */
    fun tradePlan(zone: SupplyDemandZone, rewardToRisk: Double = 2.0): ZoneTradePlan {
        val ratio = if (rewardToRisk.isFinite() && rewardToRisk > 0.0) rewardToRisk else 2.0
        val height = abs(zone.proximal - zone.distal)
        val entry = zone.proximal
        val buffer = max(height * 0.05, entry * 0.0005)
        val long = zone.isDemand
        val stop = if (long) zone.distal - buffer else zone.distal + buffer
        val risk = abs(entry - stop)
        val target = if (long) entry + ratio * risk else entry - ratio * risk
        return ZoneTradePlan(long, entry, stop, target, risk, ratio)
    }
}

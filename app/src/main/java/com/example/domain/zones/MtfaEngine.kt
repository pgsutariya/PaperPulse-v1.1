package com.example.domain.zones

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

/**
 * Multi-timeframe analysis: the higher timeframe for location, the intermediate for trend and
 * the lower for an entry zone. Kotlin twin of `runMtfa` in `web/shared/zones.js`; the golden
 * test keeps them in step.
 */
enum class MtfaPreset(val label: String, val higher: Timeframe, val intermediate: Timeframe, val lower: Timeframe) {
    HIT("Hourly", Timeframe.M75, Timeframe.M15, Timeframe.M5),
    DIT("Daily", Timeframe.D1, Timeframe.M75, Timeframe.M15),
    WIT("Weekly", Timeframe.W1, Timeframe.D1, Timeframe.M75),
    MIT("Monthly", Timeframe.MN1, Timeframe.W1, Timeframe.D1),
    QIT("Quarterly", Timeframe.Q1, Timeframe.MN1, Timeframe.W1);

    val frames: List<Timeframe> get() = listOf(higher, intermediate, lower)
    val framesLabel: String get() = frames.joinToString(" → ") { MtfaEngine.frameLabel(it) }
}

enum class MtfaSide(val label: String) { BUY("Buy"), SHORT("Short"), BOTH("Both") }

enum class MtfaStatus { PASS, CAUTION, FAIL }

enum class MtfaVerdict(val label: String) { STRONG("Strong"), MODERATE("Moderate"), WEAK("Weak"), NO_SETUP("No Setup") }

data class MtfaStep(val title: String, val status: MtfaStatus, val label: String, val detail: String)

data class MtfaLevels(val entry: Double, val stop: Double, val target: Double, val risk: Double, val rewardToRisk: Double)

data class MtfaReport(
    val preset: MtfaPreset,
    val side: MtfaSide,
    val verdict: MtfaVerdict,
    val points: Int,
    val reason: String,
    val price: Double?,
    val zone: SupplyDemandZone?,
    val coinciding: String?,
    val levels: MtfaLevels?,
    val steps: List<MtfaStep>,
    val warnings: List<String>,
    val alternate: MtfaReport? = null,
    val analysedAt: Instant = Instant.now()
)

data class TrendRead(val trend: Trend, val basis: String) {
    enum class Trend(val label: String) { UP("Up"), DOWN("Down"), SIDEWAYS("Sideways") }
}

object MtfaEngine {

    private const val MIN_HTF = 12
    private const val MIN_ITF = 30
    private const val MIN_LTF = 30

    /** The engine's names for timeframes, matching the web app ("1D", "1W", "1M", "3M"). */
    fun frameLabel(tf: Timeframe): String = when (tf) {
        Timeframe.MN1 -> "1M"
        Timeframe.Q1 -> "3M"
        else -> tf.label
    }

    fun ema(values: List<Double>, period: Int): List<Double?> {
        val out = MutableList<Double?>(values.size) { null }
        if (values.size < period) return out
        var sum = 0.0
        for (i in 0 until period) sum += values[i]
        var prev = sum / period
        out[period - 1] = prev
        val k = 2.0 / (period + 1)
        for (i in period until values.size) {
            prev = values[i] * k + prev * (1 - k)
            out[i] = prev
        }
        return out
    }

    internal class FrameAnalysis(val candles: List<Candle>) {
        val zones: List<SupplyDemandZone> by lazy(LazyThreadSafetyMode.NONE) { SupplyDemandZones.detect(candles) }
        val trend: TrendRead by lazy(LazyThreadSafetyMode.NONE) { trendOf(candles) }
    }

    private data class Pivot(val index: Int, val price: Double)

    private fun swings(candles: List<Candle>, span: Int): Pair<List<Pivot>, List<Pivot>> {
        val highs = ArrayList<Pivot>()
        val lows = ArrayList<Pivot>()
        for (i in span until candles.size - span) {
            var isHigh = true
            var isLow = true
            val hi = candles[i].high
            val lo = candles[i].low
            for (j in i - span..i + span) {
                if (j == i) continue
                val c = candles[j]
                if (isHigh && (if (j < i) c.high >= hi else c.high > hi)) isHigh = false
                if (isLow && (if (j < i) c.low <= lo else c.low < lo)) isLow = false
                if (!isHigh && !isLow) break
            }
            if (isHigh) highs += Pivot(i, hi)
            if (isLow) lows += Pivot(i, lo)
        }
        return highs to lows
    }

    fun trendOf(candles: List<Candle>): TrendRead {
        val (highs, lows) = swings(candles, 2)
        if (highs.size >= 2 && lows.size >= 2) {
            val h2 = highs[highs.size - 1].price
            val h1 = highs[highs.size - 2].price
            val l2 = lows[lows.size - 1].price
            val l1 = lows[lows.size - 2].price
            val last = candles.last().close
            if (h2 > h1 && l2 > l1 && last > l2) return TrendRead(TrendRead.Trend.UP, "Higher highs and higher lows")
            if (h2 < h1 && l2 < l1 && last < h2) return TrendRead(TrendRead.Trend.DOWN, "Lower highs and lower lows")
            return TrendRead(TrendRead.Trend.SIDEWAYS, "Swings are mixed")
        }
        val closes = candles.map { it.close }
        val e20 = ema(closes, 20)
        val e50 = ema(closes, 50)
        val last = closes.lastIndex
        val a = e20.getOrNull(last)
        val b = e50.getOrNull(last)
        if (last < 0 || a == null || b == null) return TrendRead(TrendRead.Trend.SIDEWAYS, "Too few candles to read a trend")
        if (closes[last] > b && a > b) return TrendRead(TrendRead.Trend.UP, "Price above a rising 20/50 EMA pair")
        if (closes[last] < b && a < b) return TrendRead(TrendRead.Trend.DOWN, "Price below a falling 20/50 EMA pair")
        return TrendRead(TrendRead.Trend.SIDEWAYS, "Price between the 20 and 50 EMAs")
    }

    fun fmt(v: Double?): String {
        if (v == null || !v.isFinite()) return "—"
        return if (v >= 1000) String.format(Locale.US, "%.1f", v) else String.format(Locale.US, "%.2f", v)
    }

    private fun pct1(v: Double) = String.format(Locale.US, "%.1f", v)

    private fun overlapKindForKind(
        inner: SupplyDemandZone,
        htfZones: List<SupplyDemandZone>,
        itfZones: List<SupplyDemandZone>,
        kind: SdZoneKind
    ): String {
        var partly = false
        val innerBot = inner.bottom
        val innerTop = inner.top
        for (i in htfZones.indices) {
            val o = htfZones[i]
            if (o.kind != kind) continue
            if (innerBot >= o.bottom && innerTop <= o.top) return "Fully coinciding"
            if (innerTop >= o.bottom && innerBot <= o.top) partly = true
        }
        for (i in itfZones.indices) {
            val o = itfZones[i]
            if (o.kind != kind) continue
            if (innerBot >= o.bottom && innerTop <= o.top) return "Fully coinciding"
            if (innerTop >= o.bottom && innerBot <= o.top) partly = true
        }
        return if (partly) "Partly coinciding" else "Non-coinciding"
    }

    private fun nearestBlocker(
        itfZones: List<SupplyDemandZone>,
        ltfZones: List<SupplyDemandZone>,
        opposite: SdZoneKind,
        buy: Boolean,
        entry: Double,
        target: Double
    ): SupplyDemandZone? {
        var best: SupplyDemandZone? = null
        fun scan(list: List<SupplyDemandZone>) {
            for (i in list.indices) {
                val z = list[i]
                if (z.kind != opposite) continue
                val p = z.proximal
                val between = if (buy) p > entry && p < target else p < entry && p > target
                if (!between) continue
                if (best == null || (if (buy) p < best!!.proximal else p > best!!.proximal)) {
                    best = z
                }
            }
        }
        scan(itfZones)
        scan(ltfZones)
        return best
    }

    private data class Location(val status: MtfaStatus, val label: String, val detail: String)

    private fun locate(htfZones: List<SupplyDemandZone>, price: Double, want: SdZoneKind): Location {
        val opposite = if (want == SdZoneKind.DEMAND) SdZoneKind.SUPPLY else SdZoneKind.DEMAND
        val own = SupplyDemandZones.nearestOne(htfZones, price, want, maxTests = 2)
        val other = SupplyDemandZones.nearestOne(htfZones, price, opposite, maxTests = 2)
        val word = if (want == SdZoneKind.DEMAND) "demand" else "supply"
        val otherWord = if (want == SdZoneKind.DEMAND) "supply" else "demand"
        if (own != null && (SupplyDemandZones.isInside(own, price) || SupplyDemandZones.distancePct(own, price) <= 1.0)) {
            return Location(MtfaStatus.PASS, "In $word", "Price is at a ${own.pattern.label} $word zone (${fmt(own.distal)}–${fmt(own.proximal)}).")
        }
        if (other != null && SupplyDemandZones.isInside(other, price)) {
            return Location(MtfaStatus.FAIL, "In $otherWord", "Price is inside a ${other.pattern.label} $otherWord zone (${fmt(other.proximal)}–${fmt(other.distal)}).")
        }
        if (own != null && (other == null || SupplyDemandZones.distancePct(own, price) < SupplyDemandZones.distancePct(other, price))) {
            return Location(
                MtfaStatus.PASS, "From $word",
                "Nearest higher-timeframe zone is $word at ${fmt(own.proximal)}, ${pct1(SupplyDemandZones.distancePct(own, price))}% away."
            )
        }
        if (other != null) {
            return Location(
                MtfaStatus.CAUTION, "From $otherWord",
                "Nearest higher-timeframe zone is $otherWord at ${fmt(other.proximal)}, ${pct1(SupplyDemandZones.distancePct(other, price))}% away."
            )
        }
        return Location(MtfaStatus.CAUTION, "No zone", "No fresh or tested higher-timeframe zone near price.")
    }

    private fun noSetup(
        preset: MtfaPreset,
        side: MtfaSide,
        reason: String,
        steps: List<MtfaStep>,
        price: Double? = null,
        warnings: List<String> = emptyList()
    ) = MtfaReport(preset, side, MtfaVerdict.NO_SETUP, -1, reason, price, null, null, null, steps, warnings)

    fun analyseSide(preset: MtfaPreset, htf: List<Candle>, itf: List<Candle>, ltf: List<Candle>, side: MtfaSide): MtfaReport =
        analyseSide(preset, FrameAnalysis(htf), FrameAnalysis(itf), FrameAnalysis(ltf), side)

    internal fun analyseSide(
        preset: MtfaPreset,
        htfA: FrameAnalysis,
        itfA: FrameAnalysis,
        ltfA: FrameAnalysis,
        side: MtfaSide
    ): MtfaReport {
        require(side != MtfaSide.BOTH)
        val buy = side == MtfaSide.BUY
        val kind = if (buy) SdZoneKind.DEMAND else SdZoneKind.SUPPLY
        val opposite = if (buy) SdZoneKind.SUPPLY else SdZoneKind.DEMAND
        val hName = frameLabel(preset.higher)
        val iName = frameLabel(preset.intermediate)
        val lName = frameLabel(preset.lower)
        val steps = ArrayList<MtfaStep>(4)
        val warnings = ArrayList<String>()

        if (htfA.candles.size < MIN_HTF) return noSetup(preset, side, "Not enough $hName candles (${htfA.candles.size} of $MIN_HTF needed).", steps)
        if (itfA.candles.size < MIN_ITF) return noSetup(preset, side, "Not enough $iName candles (${itfA.candles.size} of $MIN_ITF needed).", steps)
        if (ltfA.candles.size < MIN_LTF) return noSetup(preset, side, "Not enough $lName candles (${ltfA.candles.size} of $MIN_LTF needed).", steps)

        val price = ltfA.candles.last().close

        val htfZones = htfA.zones
        val location = locate(htfZones, price, kind)
        steps += MtfaStep("Location · $hName", location.status, location.label, location.detail)

        val t = itfA.trend
        val aligned = if (buy) t.trend == TrendRead.Trend.UP else t.trend == TrendRead.Trend.DOWN
        val trendStatus = when {
            aligned -> MtfaStatus.PASS
            t.trend == TrendRead.Trend.SIDEWAYS -> MtfaStatus.CAUTION
            else -> MtfaStatus.FAIL
        }
        steps += MtfaStep("Trend · $iName", trendStatus, t.trend.label, t.basis + ".")

        val ltfZones = ltfA.zones
        val zone = SupplyDemandZones.nearestOne(ltfZones, price, kind, maxTests = 1)
        val kindWord = if (buy) "demand" else "supply"
        if (zone == null) {
            steps += MtfaStep("Entry zone · $lName", MtfaStatus.FAIL, "None", "No fresh or once-tested $kindWord zone on $lName on the right side of price.")
            return noSetup(preset, side, "No $kindWord zone on $lName to enter from.", steps, price)
        }
        val itfZones = itfA.zones
        val coinciding = overlapKindForKind(zone, htfZones, itfZones, kind)
        val zoneStatus = when {
            zone.score.total >= 5.0 -> MtfaStatus.PASS
            zone.score.total >= 3.5 -> MtfaStatus.CAUTION
            else -> MtfaStatus.FAIL
        }
        steps += MtfaStep(
            "Entry zone · $lName", zoneStatus,
            "${zone.pattern.label} ${SupplyDemandZones.formatScore(zone.score.total)}/7",
            "${zone.pattern.label} ${zone.pattern.contextLabel} zone ${fmt(zone.bottom)}–${fmt(zone.top)}, " +
                "${if (zone.tests == 0) "fresh" else "tested once"}, ${coinciding.lowercase(Locale.US)} with a higher-timeframe zone."
        )

        val plan = SupplyDemandZones.tradePlan(zone, 2.0)
        val blocker = nearestBlocker(itfZones, ltfZones, opposite, buy, plan.entry, plan.target)
        var target = plan.target
        var rr = 2.0
        if (blocker != null) {
            rr = abs(blocker.proximal - plan.entry) / plan.risk
            target = blocker.proximal
            warnings += "Opposing ${if (buy) "supply" else "demand"} zone at ${fmt(blocker.proximal)} sits before the 1:2 target."
        }
        val pathStatus = when {
            rr >= 2.0 -> MtfaStatus.PASS
            rr >= 1.0 -> MtfaStatus.CAUTION
            else -> MtfaStatus.FAIL
        }
        val rrText = String.format(Locale.US, "%.1f", rr)
        steps += MtfaStep(
            "Target path", pathStatus, "1:$rrText",
            if (rr >= 2.0) "Clear room to a 1:2 target." else "Only 1:$rrText before opposing structure."
        )

        if (location.status == MtfaStatus.FAIL) warnings += "Higher timeframe shows ${location.label.lowercase(Locale.US)}."
        if (trendStatus == MtfaStatus.FAIL) warnings += "$iName trend runs against a ${if (buy) "buy" else "short"}."
        if (zone.tests > 0) warnings += "Entry zone has been tested once."
        val distance = SupplyDemandZones.distancePct(zone, price)
        if (distance > 5.0) warnings += "Entry is ${pct1(distance)}% from price; the setup may never trigger."

        if (rr < 1.0) {
            return noSetup(preset, side, "Opposing ${if (buy) "supply" else "demand"} zone at ${fmt(target)} leaves less than 1:1.", steps, price, warnings)
        }

        var points = 0
        points += when (location.status) { MtfaStatus.PASS -> 2; MtfaStatus.CAUTION -> 1; MtfaStatus.FAIL -> 0 }
        points += when (trendStatus) { MtfaStatus.PASS -> 2; MtfaStatus.CAUTION -> 1; MtfaStatus.FAIL -> 0 }
        points += when {
            zone.score.total >= 6.0 -> 2
            zone.score.total >= 4.5 -> 1
            else -> 0
        }
        points += if (coinciding == "Non-coinciding") 0 else 1
        points += if (rr >= 2.0) 1 else 0

        val verdict = when {
            points >= 7 && location.status == MtfaStatus.PASS && trendStatus == MtfaStatus.PASS -> MtfaVerdict.STRONG
            points >= 5 && location.status != MtfaStatus.FAIL -> MtfaVerdict.MODERATE
            else -> MtfaVerdict.WEAK
        }
        val trendWord = t.trend.name.lowercase(Locale.US)
        val reason = when (verdict) {
            MtfaVerdict.STRONG -> "${location.label} on $hName, $trendWord trend on $iName and a ${SupplyDemandZones.formatScore(zone.score.total)}/7 $lName zone line up."
            MtfaVerdict.MODERATE -> "Most checks pass; read the cautions before planning."
            else -> "Location, trend or zone quality is against this ${if (buy) "buy" else "short"}."
        }
        return MtfaReport(
            preset = preset,
            side = side,
            verdict = verdict,
            points = points,
            reason = reason,
            price = price,
            zone = zone,
            coinciding = coinciding,
            levels = MtfaLevels(plan.entry, plan.stop, target, plan.risk, rr),
            steps = steps,
            warnings = warnings
        )
    }

    /** With [MtfaSide.BOTH] the better side is returned and the other kept as `alternate`. */
    fun run(preset: MtfaPreset, htf: List<Candle>, itf: List<Candle>, ltf: List<Candle>, side: MtfaSide): MtfaReport =
        run(preset, FrameAnalysis(htf), FrameAnalysis(itf), FrameAnalysis(ltf), side)

    internal fun run(
        preset: MtfaPreset,
        htfA: FrameAnalysis,
        itfA: FrameAnalysis,
        ltfA: FrameAnalysis,
        side: MtfaSide
    ): MtfaReport {
        if (side != MtfaSide.BOTH) return analyseSide(preset, htfA, itfA, ltfA, side)
        val buy = analyseSide(preset, htfA, itfA, ltfA, MtfaSide.BUY)
        val short = analyseSide(preset, htfA, itfA, ltfA, MtfaSide.SHORT)
        val best = if (short.points > buy.points) short else buy
        val other = if (best === buy) short else buy
        return best.copy(alternate = other)
    }

    fun formatReport(report: MtfaReport, symbol: String): String = buildString {
        appendLine("PaperPulse MTFA report — $symbol".trim())
        appendLine("Preset: ${report.preset.name} (${report.preset.framesLabel})")
        appendLine("Analysed: ${report.analysedAt}")
        appendLine("Side: ${report.side.label}")
        appendLine("Verdict: ${report.verdict.label}")
        appendLine("Reason: ${report.reason}")
        report.price?.let { appendLine("Price at analysis: ${fmt(it)}") }
        report.levels?.let { l ->
            appendLine()
            appendLine("Entry ${fmt(l.entry)} · Stop ${fmt(l.stop)} · Target ${fmt(l.target)} · Reward:risk 1:${String.format(Locale.US, "%.1f", l.rewardToRisk)}")
        }
        appendLine()
        appendLine("Steps")
        report.steps.forEach { s ->
            val status = s.status.name.lowercase(Locale.US).replaceFirstChar { it.uppercase() }
            appendLine("- [$status] ${s.title}: ${s.label}. ${s.detail}")
        }
        if (report.warnings.isNotEmpty()) {
            appendLine()
            appendLine("Warnings")
            report.warnings.forEach { appendLine("- $it") }
        }
        report.alternate?.let { a ->
            appendLine()
            appendLine("Other side (${a.side.label}): ${a.verdict.label}. ${a.reason}")
        }
        appendLine()
        append("Rule-based analysis for study, not a recommendation. Check live prices before acting.")
    }
}

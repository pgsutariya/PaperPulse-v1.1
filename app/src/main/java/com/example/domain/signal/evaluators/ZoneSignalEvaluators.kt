package com.example.domain.signal.evaluators

import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.StrategyEvaluator
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import com.example.domain.zones.MtfaEngine
import com.example.domain.zones.MtfaPreset
import com.example.domain.zones.MtfaReport
import com.example.domain.zones.MtfaSide
import com.example.domain.zones.MtfaVerdict
import com.example.domain.zones.SupplyDemandZones
import com.example.domain.zones.ZoneSignals
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.util.Locale

private fun bd(v: Double): BigDecimal = BigDecimal.valueOf(v).setScale(if (v >= 10.0) 2 else 4, RoundingMode.HALF_UP)

private fun expiryFor(tf: Timeframe, now: Instant): Instant = now.plus(
    when (tf) {
        Timeframe.M5 -> Duration.ofMinutes(60)
        Timeframe.M15 -> Duration.ofHours(3)
        Timeframe.M75 -> Duration.ofHours(24)
        else -> Duration.ofDays(5)
    }
)

/**
 * Price still between the stop and one risk unit past the entry: the setup is live and the
 * entry is still worth taking. Beyond 1R the move has gone without you.
 */
private fun stillTradeable(long: Boolean, ltp: Double, entry: Double, stop: Double, risk: Double): Boolean =
    if (long) ltp > stop && ltp < entry + risk else ltp < stop && ltp > entry - risk

/**
 * **D/S Zone retest**: the last closed 15-minute, 75-minute or daily candle is the first return
 * to a demand or supply zone that scored at least 5/7 while fresh, and multi-timeframe analysis
 * on the matching preset (DIT, WIT, MIT) rates that side Strong or Moderate. Entry at the
 * proximal line, stop beyond the distal line, targets at 2R and 3R.
 *
 * Runs only on real exchange history ([SignalContext.realHistory]).
 */
class DsZoneRetestEvaluator : StrategyEvaluator {
    override val strategy: SignalStrategy = SignalStrategy.DS_ZONE_RETEST

    private val plans = listOf(
        Timeframe.M15 to MtfaPreset.DIT,
        Timeframe.M75 to MtfaPreset.WIT,
        Timeframe.D1 to MtfaPreset.MIT
    )

    override fun evaluate(context: SignalContext): TradeSignal? {
        val ltp = context.currentLtp.toDouble()
        if (!(ltp > 0.0) || context.realHistory.isEmpty()) return null
        val session = ZoneSignals.sessionFor(context.candlesByTimeframe, context.segment, context.realHistory)

        for ((tf, preset) in plans) {
            // Check LTF availability and fresh retests BEFORE resampling HTF/ITF frames.
            val ltfA = session.analysis(tf) ?: continue
            if (ltfA.candles.size < 30) continue
            val hits = session.latestRetests(tf, maxPriorTests = 0)
            if (hits.isEmpty()) continue

            var htfA: MtfaEngine.FrameAnalysis? = null
            var itfA: MtfaEngine.FrameAnalysis? = null
            var loadedHigher = false

            for (hit in hits) {
                if (hit.scoreBefore < MIN_SCORE) break // hits are sorted by scoreBefore descending
                val zone = hit.zone
                val plan = SupplyDemandZones.tradePlan(zone, 2.0)
                if (!stillTradeable(plan.isLong, ltp, plan.entry, plan.stop, plan.risk)) continue

                if (!loadedHigher) {
                    htfA = session.analysis(preset.higher)
                    itfA = session.analysis(preset.intermediate)
                    loadedHigher = true
                }
                val htf = htfA ?: break
                val itf = itfA ?: break

                val side = if (zone.isDemand) MtfaSide.BUY else MtfaSide.SHORT
                val report = MtfaEngine.analyseSide(preset, htf, itf, ltfA, side)
                if (report.verdict != MtfaVerdict.STRONG && report.verdict != MtfaVerdict.MODERATE) continue

                val sign = if (plan.isLong) 1.0 else -1.0
                val t1 = plan.entry + sign * 2.0 * plan.risk
                val t2 = plan.entry + sign * 3.0 * plan.risk

                val confidence = if (report.verdict == MtfaVerdict.STRONG && hit.scoreBefore >= 6.0) SignalConfidence.HIGH else SignalConfidence.MEDIUM
                val score = SupplyDemandZones.formatScore(hit.scoreBefore)
                return TradeSignal(
                    id = "DSZ_${context.symbol}_${tf.name}_${zone.startTimeMillis}_${if (plan.isLong) "L" else "S"}",
                    symbol = context.symbol,
                    segment = context.segment,
                    strategy = strategy,
                    direction = if (plan.isLong) SignalDirection.LONG else SignalDirection.SHORT,
                    timeframe = tf,
                    entryPrice = bd(plan.entry),
                    stopLoss = bd(plan.stop),
                    target1 = bd(t1),
                    target2 = bd(t2),
                    riskRewardRatio = 2.0,
                    confidence = confidence,
                    reasons = buildList {
                        add("First retest of a fresh ${zone.pattern.label} ${zone.pattern.contextLabel} ${if (zone.isDemand) "demand" else "supply"} zone on ${MtfaEngine.frameLabel(tf)} ($score/7 when fresh)")
                        add("Zone ${MtfaEngine.fmt(zone.bottom)}–${MtfaEngine.fmt(zone.top)}; stop beyond the distal line")
                        add("MTFA ${preset.name} (${preset.framesLabel}): ${report.verdict.label}")
                        report.steps.take(2).forEach { add("${it.title}: ${it.label}") }
                    },
                    generatedAt = context.now,
                    expiresAt = expiryFor(tf, context.now),
                    instrumentType = context.instrumentType
                )
            }
        }
        return null
    }

    companion object {
        const val MIN_SCORE = 5.0
    }
}

/**
 * **MTFA setup**: a preset (HIT, DIT, WIT or MIT) rates a buy or a short **Strong**, and price is
 * still near the entry zone it found (between the stop and one risk unit past the entry). The
 * signal carries the report's entry, stop and target; a second target at 3R when the path to
 * it is clear.
 *
 * Runs only on real exchange history ([SignalContext.realHistory]).
 */
class MtfaSetupEvaluator : StrategyEvaluator {
    override val strategy: SignalStrategy = SignalStrategy.MTFA_SETUP

    private val presets = listOf(MtfaPreset.HIT, MtfaPreset.DIT, MtfaPreset.WIT, MtfaPreset.MIT)

    override fun evaluate(context: SignalContext): TradeSignal? {
        val ltp = context.currentLtp.toDouble()
        if (!(ltp > 0.0) || context.realHistory.isEmpty()) return null
        val session = ZoneSignals.sessionFor(context.candlesByTimeframe, context.segment, context.realHistory)

        var best: Pair<MtfaPreset, MtfaReport>? = null
        for (preset in presets) {
            val htf = session.analysis(preset.higher) ?: continue
            val itf = session.analysis(preset.intermediate) ?: continue
            val ltf = session.analysis(preset.lower) ?: continue
            val report = MtfaEngine.run(preset, htf, itf, ltf, MtfaSide.BOTH)
            val candidate = pickTradeableStrong(report, ltp) ?: continue
            val prev = best?.second
            if (prev == null ||
                candidate.points > prev.points ||
                (candidate.points == prev.points &&
                    (candidate.levels?.rewardToRisk ?: 0.0) > (prev.levels?.rewardToRisk ?: 0.0))
            ) {
                best = preset to candidate
            }
        }
        val (preset, report) = best ?: return null
        val levels = report.levels ?: return null
        val zone = report.zone ?: return null
        val long = report.side == MtfaSide.BUY
        val sign = if (long) 1.0 else -1.0
        val t2 = if (levels.rewardToRisk >= 2.0) levels.entry + sign * 3.0 * levels.risk else levels.target
        val confidence = if (report.coinciding != "Non-coinciding" && levels.rewardToRisk >= 2.0) SignalConfidence.HIGH else SignalConfidence.MEDIUM
        return TradeSignal(
            id = "MTFA_${context.symbol}_${preset.name}_${zone.startTimeMillis}_${if (long) "L" else "S"}",
            symbol = context.symbol,
            segment = context.segment,
            strategy = strategy,
            direction = if (long) SignalDirection.LONG else SignalDirection.SHORT,
            timeframe = preset.lower,
            entryPrice = bd(levels.entry),
            stopLoss = bd(levels.stop),
            target1 = bd(levels.target),
            target2 = bd(t2),
            riskRewardRatio = String.format(Locale.US, "%.2f", levels.rewardToRisk).toDouble(),
            confidence = confidence,
            reasons = buildList {
                add("MTFA ${preset.name} (${preset.framesLabel}): Strong ${report.side.label.lowercase(Locale.US)}")
                add(report.reason)
                report.steps.forEach { add("${it.title}: ${it.label}") }
                report.warnings.take(2).forEach { add("Caution: $it") }
            },
            generatedAt = context.now,
            expiresAt = expiryFor(preset.lower, context.now),
            instrumentType = context.instrumentType
        )
    }

    private fun pickTradeableStrong(report: MtfaReport, ltp: Double): MtfaReport? {
        fun eligible(r: MtfaReport?): MtfaReport? {
            if (r == null || r.verdict != MtfaVerdict.STRONG) return null
            val levels = r.levels ?: return null
            val long = r.side == MtfaSide.BUY
            return r.takeIf { stillTradeable(long, ltp, levels.entry, levels.stop, levels.risk) }
        }
        return eligible(report) ?: eligible(report.alternate)
    }
}

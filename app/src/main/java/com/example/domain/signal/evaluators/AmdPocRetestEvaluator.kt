package com.example.domain.signal.evaluators

import com.example.domain.orderflow.AmdFrvpDeltaEngine
import com.example.domain.orderflow.AmdRangeAnchorMode
import com.example.domain.orderflow.AmdSetupStage
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.StrategyEvaluator
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.util.Locale

/**
 * Evaluates live **AMD + Fixed Range Volume Profile (FRVP) + POC Retest + Delta Profile** setups.
 *
 * Strictly enforces segment guardrails:
 * - Never emits direct FRVP/Delta signals on Option contracts or zero-volume Spot Indices.
 * - Disables Delta confirmation on Spot Forex while allowing price-action AMD signals only on
 *   high-liquidity exchange instruments (Futures, Crypto Perps/Spot, Liquid Equities, MCX).
 */
class AmdPocRetestEvaluator : StrategyEvaluator {
    override val strategy: SignalStrategy = SignalStrategy.AMD_POC_RETEST

    override fun evaluate(context: SignalContext): TradeSignal? {
        val compat = AmdFrvpDeltaEngine.evaluateCompatibility(
            symbol = context.symbol,
            segment = context.segment,
            instrumentType = context.instrumentType
        )
        // Strictly block direct FRVP/Delta signals on Options, Spot Indices, and Spot Forex
        if (!compat.directChartingWorks || !compat.deltaProfileEnabled) return null

        val preferredFrames = listOf(Timeframe.M5, Timeframe.M15, Timeframe.M3, Timeframe.H1)
        val chosenPair = preferredFrames.firstNotNullOfOrNull { tf ->
            val list = context.candlesByTimeframe[tf]
            if (list != null && list.size >= 24) tf to list else null
        } ?: return null

        val (tf, candles) = chosenPair
        val analysis = AmdFrvpDeltaEngine.analyze(
            symbol = context.symbol,
            segment = context.segment,
            instrumentType = context.instrumentType,
            candles = candles,
            anchorMode = AmdRangeAnchorMode.AUTO_ACCUMULATION,
            rowCount = 28,
            enableDeltaVeto = true,
            now = context.now
        )

        if (!analysis.isActionable || analysis.retestDeltaVetoed) return null
        val direction = analysis.direction ?: return null
        val entry = analysis.entryPrice ?: return null
        val sl = analysis.stopLossPrice ?: return null
        val t1 = analysis.target1Price ?: return null
        val t2 = analysis.target2Price ?: return null
        val rr = analysis.riskRewardRatio ?: return null
        if (entry <= 0.0 || sl <= 0.0 || t1 <= 0.0 || t2 <= 0.0 || rr < 1.1) return null

        val confidence = when {
            analysis.stage == AmdSetupStage.POC_RETEST_ENTRY && analysis.retestDeltaConfirmed && analysis.sweepAbsorptionConfirmed ->
                SignalConfidence.HIGH
            analysis.convictionScore >= 72 -> SignalConfidence.HIGH
            analysis.convictionScore >= 55 -> SignalConfidence.MEDIUM
            else -> SignalConfidence.LOW
        }

        val scale = if (entry >= 10.0) 2 else 4
        fun bd(v: Double) = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP)

        val reasons = buildList {
            add("${analysis.stage.label} • POC ${bd(analysis.profile.pocPrice)} (${analysis.deltaDataLabel})")
            if (analysis.sweepExtremePrice != null) {
                add("Manipulation Sweep ${bd(analysis.sweepExtremePrice)} (${if (analysis.sweepAbsorptionConfirmed) "Absorption confirmed" else "Stop hunt"})")
            }
            if (analysis.retestDeltaConfirmed) {
                add("POC Retest Delta Confirmed (opposing flow absorbed/flipped)")
            }
            add("Session: ${analysis.sessionBlueprint.currentWindowLabel}")
            analysis.optionSuggestion?.let { opt ->
                add("Option Vehicle: ${opt.atmContractLabel} / ${opt.itm1ContractLabel} (SL on ${opt.underlyingFuturesSymbol} ${bd(opt.underlyingInvalidationSl)})")
            }
        }

        return TradeSignal(
            id = "AMD_POC_${context.symbol}_${tf.name}_${direction.name}",
            symbol = context.symbol,
            segment = context.segment,
            strategy = strategy,
            direction = direction,
            timeframe = tf,
            entryPrice = bd(entry),
            stopLoss = bd(sl),
            target1 = bd(t1),
            target2 = bd(t2),
            riskRewardRatio = String.format(Locale.US, "%.2f", rr).toDouble(),
            confidence = confidence,
            reasons = reasons,
            generatedAt = context.now,
            expiresAt = context.now.plus(Duration.ofMinutes(if (tf == Timeframe.H1) 180 else 75)),
            instrumentType = context.instrumentType
        )
    }
}

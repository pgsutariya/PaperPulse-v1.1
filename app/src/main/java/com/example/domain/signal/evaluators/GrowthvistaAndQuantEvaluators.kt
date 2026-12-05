package com.example.domain.signal.evaluators

import com.example.domain.model.InstrumentType
import com.example.domain.model.OrderSide
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.StrategyEvaluator
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import com.example.domain.strategy.GrowthvistaConfluenceEngine
import com.example.domain.strategy.GrowthvistaSegment
import com.example.domain.strategy.GrowthvistaStrategyEngine
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Evaluates the Growthvista Multi-MA + 4-Step Confluence framework directly inside the
 * real-time Signals feed so Growthvista setups appear alongside all other live strategies.
 */
class GrowthvistaConfluenceSignalEvaluator : StrategyEvaluator {
    override val strategy: SignalStrategy = SignalStrategy.GROWTHVISTA_CONFLUENCE

    override fun evaluate(context: SignalContext): TradeSignal? {
        val tfPair = pickBestTimeframe(context) ?: return null
        val (tf, candles) = tfPair
        if (candles.size < 25) return null

        val gvSegment = mapGrowthvistaSegment(context.symbol, context.instrumentType)
        val gvSignal = GrowthvistaStrategyEngine.evaluate(
            symbol = context.symbol,
            segment = gvSegment,
            candles = candles
        ) ?: return null

        val confluence = GrowthvistaConfluenceEngine.evaluateConfluence(
            symbol = context.symbol,
            candles = candles
        )

        val passRatio = if (gvSignal.checklistTotal > 0) {
            gvSignal.checklistScore.toDouble() / gvSignal.checklistTotal.toDouble()
        } else 0.0
        // Require either qualified Growthvista checklist OR strong multi-MA confluence
        if (!gvSignal.isQualified && passRatio < 0.55) return null

        val direction = if (gvSignal.side == OrderSide.BUY) SignalDirection.LONG else SignalDirection.SHORT
        val confidence = when {
            gvSignal.isQualified && passRatio >= 0.78 -> SignalConfidence.HIGH
            passRatio >= 0.62 -> SignalConfidence.MEDIUM
            else -> SignalConfidence.LOW
        }

        val reasons = buildList {
            add("Growthvista ${gvSignal.archetype.name.replace('_', ' ')}: ${gvSignal.maAlignedCount}/${gvSignal.maTotalCount} MAs aligned (${gvSignal.checklistScore}/${gvSignal.checklistTotal} checks)")
            add(
                "RSI(14) ${String.format(Locale.US, "%.1f", gvSignal.rsi14)} • " +
                    "VWAP ${if (gvSignal.vwapAligned) "Aligned" else "Neutral"} • " +
                    "MACD ${if (gvSignal.macdAligned) "Aligned" else "Neutral"}"
            )
            confluence?.let { c ->
                add("4-Step Confluence: ${c.alignedCount}/${c.totalSteps} steps (${c.verdictLabel})")
            }
            if (gvSignal.rationale.isNotBlank()) {
                add(gvSignal.rationale)
            }
        }

        val rr = gvSignal.riskRewardT1.coerceAtLeast(1.2)
        return TradeSignal(
            id = "${context.symbol}_${strategy.name}_${tf.name}_${direction.name}",
            symbol = context.symbol,
            segment = context.segment,
            strategy = strategy,
            direction = direction,
            timeframe = tf,
            entryPrice = gvSignal.entryPrice,
            stopLoss = gvSignal.stopLoss,
            target1 = gvSignal.target1,
            target2 = gvSignal.target2,
            riskRewardRatio = rr,
            confidence = confidence,
            reasons = reasons,
            generatedAt = context.now,
            expiresAt = context.now.plusMillis(tf.durationMillis * 10L),
            instrumentType = context.instrumentType
        )
    }

    private fun pickBestTimeframe(context: SignalContext): Pair<Timeframe, List<Candle>>? {
        val order = listOf(Timeframe.M15, Timeframe.M5, Timeframe.H1, Timeframe.M30, Timeframe.D1)
        for (tf in order) {
            val list = context.candlesByTimeframe[tf]
            if (!list.isNullOrEmpty() && list.size >= 25) return tf to list
        }
        return context.candlesByTimeframe.entries.firstOrNull { it.value.size >= 25 }?.let { it.key to it.value }
    }

    private fun mapGrowthvistaSegment(symbol: String, type: InstrumentType): GrowthvistaSegment {
        val isIndex = symbol.uppercase(Locale.US).let {
            it.startsWith("NIFTY") || it.startsWith("BANKNIFTY") || it.startsWith("FINNIFTY") ||
                it.startsWith("SENSEX") || it.startsWith("MIDCPNIFTY")
        }
        return when (type) {
            InstrumentType.OPTIONS -> if (isIndex) GrowthvistaSegment.INDEX_OPTIONS else GrowthvistaSegment.STOCK_OPTIONS
            InstrumentType.FUTURES -> if (isIndex) GrowthvistaSegment.INDEX_FUTURES else GrowthvistaSegment.STOCK_FUTURES
            InstrumentType.STOCK -> GrowthvistaSegment.CASH_EQUITY
        }
    }
}

/**
 * Quantitative multi-factor alpha evaluator combining Kaufman Efficiency Ratio (trend purity),
 * 20-bar Return Z-Score, Relative Volume (RVOL), EMA 9/21 trend alignment, and ATR-normalized
 * risk-reward framing.
 */
class QuantDeskAlphaEvaluator : StrategyEvaluator {
    override val strategy: SignalStrategy = SignalStrategy.QUANT_DESK_ALPHA

    override fun evaluate(context: SignalContext): TradeSignal? {
        val tf = listOf(Timeframe.M15, Timeframe.M5, Timeframe.H1, Timeframe.D1)
            .firstOrNull { (context.candlesByTimeframe[it]?.size ?: 0) >= 30 }
            ?: return null
        val candles = context.candlesByTimeframe[tf] ?: return null
        if (candles.size < 30) return null

        val closes = candles.map { it.close }
        val lastIdx = candles.lastIndex
        val lastClose = closes[lastIdx]
        if (lastClose <= 0.0) return null

        val ema9 = TechnicalIndicators.ema(closes, 9).getOrNull(lastIdx) ?: return null
        val ema21 = TechnicalIndicators.ema(closes, 21).getOrNull(lastIdx) ?: return null
        val rsi14 = TechnicalIndicators.rsi(closes, 14).getOrNull(lastIdx) ?: 50.0
        val atr14 = TechnicalIndicators.atr(candles, 14).getOrNull(lastIdx)
            ?.takeIf { it > 0.0 } ?: (lastClose * 0.008)

        // 1. Kaufman Efficiency Ratio (ER over 10 bars)
        val lookback = 10
        val netChange = abs(closes[lastIdx] - closes[lastIdx - lookback])
        var pathSum = 0.0
        for (i in (lastIdx - lookback + 1)..lastIdx) {
            pathSum += abs(closes[i] - closes[i - 1])
        }
        val er = if (pathSum > 1e-9) netChange / pathSum else 0.0

        // 2. 20-bar price Z-Score
        val window20 = closes.subList(lastIdx - 19, lastIdx + 1)
        val mean20 = window20.average()
        val variance20 = window20.map { (it - mean20) * (it - mean20) }.average()
        val std20 = sqrt(variance20).coerceAtLeast(lastClose * 0.0005)
        val zScore = (lastClose - mean20) / std20

        // 3. Relative Volume (RVOL vs 20-bar mean)
        val vols = candles.subList(lastIdx - 19, lastIdx + 1).map { it.volume }
        val avgVol = vols.average().coerceAtLeast(1.0)
        val rvol = candles[lastIdx].volume / avgVol

        val bullishFactors = listOf(
            ema9 > ema21,
            lastClose > ema9,
            zScore in 0.35..2.4,
            rsi14 in 52.0..76.0,
            er >= 0.32 || rvol >= 1.15
        ).count { it }

        val bearishFactors = listOf(
            ema9 < ema21,
            lastClose < ema9,
            zScore in -2.4..-0.35,
            rsi14 in 24.0..48.0,
            er >= 0.32 || rvol >= 1.15
        ).count { it }

        val direction = when {
            bullishFactors >= 4 -> SignalDirection.LONG
            bearishFactors >= 4 -> SignalDirection.SHORT
            else -> return null
        }

        val score = max(bullishFactors, bearishFactors)
        val confidence = when {
            score >= 5 && rvol >= 1.25 -> SignalConfidence.HIGH
            score >= 4 -> SignalConfidence.MEDIUM
            else -> SignalConfidence.LOW
        }

        val entry = context.currentLtp.takeIf { it > BigDecimal.ZERO }
            ?: BigDecimal.valueOf(lastClose).setScale(2, RoundingMode.HALF_UP)
        val entryD = entry.toDouble()
        val stopDist = max(atr14 * 1.25, entryD * 0.004)
        val slD = if (direction == SignalDirection.LONG) (entryD - stopDist).coerceAtLeast(0.05) else entryD + stopDist
        val t1D = if (direction == SignalDirection.LONG) entryD + stopDist * 1.8 else (entryD - stopDist * 1.8).coerceAtLeast(0.05)
        val t2D = if (direction == SignalDirection.LONG) entryD + stopDist * 3.0 else (entryD - stopDist * 3.0).coerceAtLeast(0.05)

        fun bd(v: Double) = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP)

        return TradeSignal(
            id = "${context.symbol}_${strategy.name}_${tf.name}_${direction.name}",
            symbol = context.symbol,
            segment = context.segment,
            strategy = strategy,
            direction = direction,
            timeframe = tf,
            entryPrice = entry,
            stopLoss = bd(slD),
            target1 = bd(t1D),
            target2 = bd(t2D),
            riskRewardRatio = 1.8,
            confidence = confidence,
            reasons = listOf(
                "Quant Multi-Factor Score $score/5 • Z-Score ${String.format(Locale.US, "%+.2f", zScore)}σ",
                "Efficiency Ratio ${String.format(Locale.US, "%.2f", er)} • RVOL ${String.format(Locale.US, "%.2f", rvol)}x • RSI ${String.format(Locale.US, "%.1f", rsi14)}",
                "EMA 9/21 ${if (direction == SignalDirection.LONG) "bullish" else "bearish"} spread with 1.25× ATR risk framing"
            ),
            generatedAt = context.now,
            expiresAt = context.now.plusMillis(tf.durationMillis * 8L),
            instrumentType = context.instrumentType
        )
    }
}

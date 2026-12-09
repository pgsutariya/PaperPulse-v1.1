package com.example.domain.signal

import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Configuration for filtering overbought and oversold RSI conditions out of the signal scanner,
 * with customizable period, thresholds, and bypass rules.
 *
 * When [enabled] is true and [bypassAll] is false, signals and scanner alerts whose closed-candle
 * RSI([period]) is at or above [overboughtThreshold] (default 70) or at or below
 * [oversoldThreshold] (default 30) are filtered out unless an enabled bypass rule matches.
 */
@Serializable
data class RsiScannerFilterConfig(
    val enabled: Boolean = false,
    val period: Int = 14,
    val overboughtThreshold: Double = 70.0,
    val oversoldThreshold: Double = 30.0,
    val bypassAll: Boolean = false,
    val bypassHighConfidence: Boolean = false,
    val bypassMeanReversionStrategies: Boolean = false,
    val bypassExplicitRsiRules: Boolean = true,
    val bypassSymbols: Set<String> = emptySet()
) {
    val bandLabel: String
        get() = "${oversoldThreshold.toInt()}–${overboughtThreshold.toInt()}"

    val activeBypassCount: Int
        get() = listOf(
            bypassAll,
            bypassHighConfidence,
            bypassMeanReversionStrategies,
            bypassExplicitRsiRules,
            bypassSymbols.isNotEmpty()
        ).count { it }

    val hasSignalBypass: Boolean
        get() = bypassAll || bypassHighConfidence || bypassMeanReversionStrategies || bypassSymbols.isNotEmpty()

    val activeBypassSummary: String
        get() = buildList {
            if (bypassAll) add("All")
            if (bypassHighConfidence) add("High/Sniper")
            if (bypassMeanReversionStrategies) add("Mean-Rev")
            if (bypassExplicitRsiRules) add("RSI Rules")
            if (bypassSymbols.isNotEmpty()) add("${bypassSymbols.size} Sym")
        }.joinToString(" · ")

    fun sanitized(): RsiScannerFilterConfig {
        val safePeriod = period.coerceIn(MIN_PERIOD, MAX_PERIOD)
        val safeOversold = oversoldThreshold.coerceIn(MIN_OVERSOLD, MAX_OVERSOLD)
        val safeOverbought = overboughtThreshold.coerceIn(maxOf(MIN_OVERBOUGHT, safeOversold + 5.0), MAX_OVERBOUGHT)
        val cleanSymbols = bypassSymbols
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()
        return copy(
            period = safePeriod,
            overboughtThreshold = safeOverbought,
            oversoldThreshold = safeOversold,
            bypassSymbols = cleanSymbols
        )
    }

    companion object {
        const val MIN_PERIOD = 2
        const val MAX_PERIOD = 50
        const val MIN_OVERSOLD = 5.0
        const val MAX_OVERSOLD = 45.0
        const val MIN_OVERBOUGHT = 55.0
        const val MAX_OVERBOUGHT = 95.0

        val DEFAULT = RsiScannerFilterConfig()
        val PERIOD_PRESETS: List<Int> = listOf(7, 14, 21)
        val PRESETS: List<Pair<String, Pair<Double, Double>>> = listOf(
            "30–70" to (30.0 to 70.0),
            "25–75" to (25.0 to 75.0),
            "35–65" to (35.0 to 65.0)
        )

        fun parseBypassSymbols(raw: String): Set<String> =
            raw.split(',', ';', ' ', '\n')
                .map { it.trim().uppercase(Locale.US) }
                .filter { it.isNotEmpty() }
                .toSet()
    }
}

/** Classification of a symbol's latest RSI reading against the configured OB/OS bounds. */
enum class RsiZone(val label: String) {
    OVERBOUGHT("Overbought"),
    OVERSOLD("Oversold"),
    NEUTRAL("Healthy"),
    UNAVAILABLE("N/A")
}

/** Result of evaluating an instrument's closed-candle RSI against [RsiScannerFilterConfig]. */
data class RsiFilterEvaluation(
    val rsiValue: Double?,
    val zone: RsiZone,
    val passes: Boolean,
    val badgeLabel: String? = null,
    val bypassed: Boolean = false,
    val bypassReason: String? = null
) {
    val isExtreme: Boolean get() = zone == RsiZone.OVERBOUGHT || zone == RsiZone.OVERSOLD

    companion object {
        /**
         * The reading for "RSI was not consulted": no value, no badge, and [passes] true so a
         * caller that skipped the work never filters anything out because of it. Returned both
         * when there are too few candles and when the filter is switched off.
         */
        val UNAVAILABLE = RsiFilterEvaluation(
            rsiValue = null,
            zone = RsiZone.UNAVAILABLE,
            passes = true,
            badgeLabel = null
        )
    }
}

/**
 * Pure Wilder-RSI evaluator used by both the Trade Signal Scanner ([CompositeSignalEngine] /
 * [com.example.data.signal.SignalRepository]) and the Rule Alert Scanner
 * ([com.example.domain.alerts.AlertScannerEngine]).
 */
object RsiScannerFilter {

    /** Strategies that intentionally look for mean-reversion or pullback entries at RSI extremes. */
    val MEAN_REVERSION_STRATEGIES: Set<SignalStrategy> = setOf(
        SignalStrategy.QUANT_MEAN_REVERSION,
        SignalStrategy.PULLBACK_SNIPER,
        SignalStrategy.REVERSAL,
        SignalStrategy.TRAP,
        SignalStrategy.DOUBLE_CONFIRMATION
    )

    fun evaluate(
        closes: List<Double>,
        config: RsiScannerFilterConfig
    ): RsiFilterEvaluation {
        val clean = config.sanitized()
        if (closes.size <= clean.period) {
            return RsiFilterEvaluation.UNAVAILABLE
        }
        val rsi = TechnicalIndicators.rsi(closes, clean.period).lastOrNull()
        if (rsi == null || !rsi.isFinite()) {
            return RsiFilterEvaluation.UNAVAILABLE
        }
        val zone = when {
            rsi >= clean.overboughtThreshold -> RsiZone.OVERBOUGHT
            rsi <= clean.oversoldThreshold -> RsiZone.OVERSOLD
            else -> RsiZone.NEUTRAL
        }
        val bypassedAll = clean.enabled && clean.bypassAll && (zone == RsiZone.OVERBOUGHT || zone == RsiZone.OVERSOLD)
        val passes = when {
            !clean.enabled -> true
            zone == RsiZone.NEUTRAL -> true
            bypassedAll -> true
            else -> false
        }
        val formatted = String.format(Locale.US, "%.1f", rsi)
        val badge = buildBadge(formatted, zone, bypassedAll)
        return RsiFilterEvaluation(
            rsiValue = rsi,
            zone = zone,
            passes = passes,
            badgeLabel = badge,
            bypassed = bypassedAll,
            bypassReason = if (bypassedAll) "Bypass All" else null
        )
    }

    /**
     * Evaluates RSI for [preferredTimeframe] from [candlesByTimeframe], falling back to the
     * closest available timeframe with enough closed bars if the exact timeframe is still warming up.
     */
    fun evaluateFromMap(
        candlesByTimeframe: Map<Timeframe, List<Candle>>,
        preferredTimeframe: Timeframe,
        config: RsiScannerFilterConfig
    ): RsiFilterEvaluation {
        val clean = config.sanitized()
        val preferred = candlesByTimeframe[preferredTimeframe].orEmpty()
        if (preferred.size > clean.period) {
            return evaluate(preferred.map { it.close }, clean)
        }
        val fallback = candlesByTimeframe.entries
            .filter { it.value.size > clean.period }
            .minByOrNull { kotlin.math.abs(it.key.durationMillis - preferredTimeframe.durationMillis) }
            ?.value
            .orEmpty()
        return evaluate(fallback.map { it.close }, clean)
    }

    /**
     * Evaluates RSI with signal-specific bypass rules (Bypass All, Symbol Bypass, High Confidence /
     * Sniper Bypass, and Mean-Reversion / Pullback Strategy Bypass).
     */
    fun evaluateFromMapForSignal(
        candlesByTimeframe: Map<Timeframe, List<Candle>>,
        signal: TradeSignal,
        config: RsiScannerFilterConfig,
        isSniper: Boolean = false
    ): RsiFilterEvaluation {
        val clean = config.sanitized()
        val base = evaluateFromMap(candlesByTimeframe, signal.timeframe, clean)
        return applySignalBypass(base, signal, clean, isSniper)
    }

    fun evaluateForSignal(
        closes: List<Double>,
        signal: TradeSignal,
        config: RsiScannerFilterConfig,
        isSniper: Boolean = false
    ): RsiFilterEvaluation {
        val clean = config.sanitized()
        val base = evaluate(closes, clean)
        return applySignalBypass(base, signal, clean, isSniper)
    }

    private fun applySignalBypass(
        base: RsiFilterEvaluation,
        signal: TradeSignal,
        clean: RsiScannerFilterConfig,
        isSniper: Boolean
    ): RsiFilterEvaluation {
        if (!clean.enabled || !base.isExtreme || base.passes) return base
        val symbolUpper = signal.symbol.trim().uppercase(Locale.US)
        val bypassReason = when {
            clean.bypassAll -> "Bypass All"
            symbolUpper in clean.bypassSymbols -> "Symbol Bypass"
            clean.bypassHighConfidence &&
                (signal.confidence == SignalConfidence.HIGH || isSniper || signal.strategy == SignalStrategy.PULLBACK_SNIPER) ->
                "High Conf / Sniper"
            clean.bypassMeanReversionStrategies && signal.strategy in MEAN_REVERSION_STRATEGIES ->
                "Mean-Reversion"
            else -> null
        } ?: return base

        val formatted = base.rsiValue?.let { String.format(Locale.US, "%.1f", it) }
        return base.copy(
            passes = true,
            bypassed = true,
            bypassReason = bypassReason,
            badgeLabel = formatted?.let { buildBadge(it, base.zone, bypassed = true) } ?: base.badgeLabel
        )
    }

    private fun buildBadge(formatted: String, zone: RsiZone, bypassed: Boolean): String? = when (zone) {
        RsiZone.OVERBOUGHT -> if (bypassed) "RSI $formatted OB · Bypass" else "RSI $formatted OB"
        RsiZone.OVERSOLD -> if (bypassed) "RSI $formatted OS · Bypass" else "RSI $formatted OS"
        RsiZone.NEUTRAL -> "RSI $formatted"
        RsiZone.UNAVAILABLE -> null
    }
}

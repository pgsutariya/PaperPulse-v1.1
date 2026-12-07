package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class TradeSide {
    LONG,
    SHORT
}

enum class InstrumentRiskProfile(
    val bufferAtrMultiplier: Double,
    val minRiskAtrMultiplier: Double,
    val maxRiskAtrMultiplier: Double,
    val minRiskPct: Double
) {
    EQUITY(
        bufferAtrMultiplier = 0.15,
        minRiskAtrMultiplier = 0.35,
        maxRiskAtrMultiplier = 2.00,
        minRiskPct = 0.0012
    ),
    INDEX(
        bufferAtrMultiplier = 0.18,
        minRiskAtrMultiplier = 0.40,
        maxRiskAtrMultiplier = 2.20,
        minRiskPct = 0.0010
    ),
    GOLD(
        bufferAtrMultiplier = 0.25,
        minRiskAtrMultiplier = 0.55,
        maxRiskAtrMultiplier = 2.60,
        minRiskPct = 0.0015
    ),
    BTC_CRYPTO(
        bufferAtrMultiplier = 0.30,
        minRiskAtrMultiplier = 0.65,
        maxRiskAtrMultiplier = 3.00,
        minRiskPct = 0.0025
    ),

    /** MCX energy and base metals: wide intraday ranges, gap-prone around inventory prints. */
    MCX_COMMODITY(
        bufferAtrMultiplier = 0.28,
        minRiskAtrMultiplier = 0.60,
        maxRiskAtrMultiplier = 2.80,
        minRiskPct = 0.0018
    ),

    /**
     * FX majors move in fractions of a percent, so a percentage floor sized for equities would
     * force a stop an order of magnitude too wide. The ATR multipliers carry the work here.
     */
    FOREX(
        bufferAtrMultiplier = 0.20,
        minRiskAtrMultiplier = 0.45,
        maxRiskAtrMultiplier = 2.40,
        minRiskPct = 0.0004
    ),

    US_EQUITY(
        bufferAtrMultiplier = 0.18,
        minRiskAtrMultiplier = 0.40,
        maxRiskAtrMultiplier = 2.20,
        minRiskPct = 0.0010
    )
}

data class MicroSLRequest(
    val side: TradeSide,
    val entryPrice: Double,
    val structureExtreme: Double,
    val atr: Double,
    val profile: InstrumentRiskProfile = InstrumentRiskProfile.EQUITY,
    val riskRewardT1: Double = 2.0,
    val riskRewardT2: Double = 3.0,
    /** Runner target. Defaults to 1:4, the extension the manual allows once T2 is banked. */
    val riskRewardT3: Double = 4.0,
    val customBufferMultiplier: Double? = null
)

data class MicroSLResult(
    val side: TradeSide,
    val entryPrice: Double,
    val stopLoss: Double,
    val riskDistance: Double,
    val riskPercent: Double,
    val bufferApplied: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val wasClampedToMin: Boolean,
    val wasClampedToMax: Boolean
)

/**
 * Pure-Kotlin tight ("micro") stop-loss and R-multiple target calculator.
 *
 * Places the stop just beyond the local structural extreme (trigger candle or zone edge) plus
 * an instrument-profile ATR buffer, then clamps risk distance within `[minRisk, maxRisk]` so
 * stops are neither noise-clipped nor over-wide.
 */
object MicroSLCalculator {

    private val GOLD_TOKENS = listOf("GOLD", "XAU", "SILVER", "XAG")
    private val CRYPTO_TOKENS = listOf("BTC", "ETH", "SOL", "USDT", "BNB", "XRP", "DOGE")
    private val INDEX_TOKENS = listOf("NIFTY", "SENSEX", "SPX", "NDX", "DOW", "NASDAQ", "FTSE", "NIKKEI")

    private val MCX_TOKENS = listOf("CRUDE", "NATURALGAS", "NATGAS", "COPPER", "ZINC", "ALUMINI", "LEAD", "NICKEL")

    fun resolveProfile(symbol: String): InstrumentRiskProfile {
        val upper = symbol.trim().uppercase(Locale.US)
        return when {
            GOLD_TOKENS.any { upper.contains(it) } -> InstrumentRiskProfile.GOLD
            CRYPTO_TOKENS.any { upper.contains(it) } -> InstrumentRiskProfile.BTC_CRYPTO
            INDEX_TOKENS.any { upper.contains(it) } -> InstrumentRiskProfile.INDEX
            else -> InstrumentRiskProfile.EQUITY
        }
    }

    /**
     * Profile for an instrument whose exchange is known.
     *
     * The segment decides first, because a symbol alone is ambiguous: "GOLD" is an MCX futures
     * contract on MCX and a spot metal on FOREX, and the two need different stop geometry. Bullion
     * keeps its own profile on either exchange, since its ranges are wider than base metals.
     */
    fun resolveProfile(symbol: String, segment: MarketSegment?): InstrumentRiskProfile {
        val upper = symbol.trim().uppercase(Locale.US)
        val isBullion = GOLD_TOKENS.any { upper.contains(it) }
        return when (segment) {
            null -> resolveProfile(symbol)
            MarketSegment.CRYPTO -> InstrumentRiskProfile.BTC_CRYPTO
            MarketSegment.FOREX -> if (isBullion) InstrumentRiskProfile.GOLD else InstrumentRiskProfile.FOREX
            MarketSegment.US_STOCK -> InstrumentRiskProfile.US_EQUITY
            // Everything on MCX that is not bullion takes the commodity profile; MCX_TOKENS lists
            // the contracts this covers for readers, it does not narrow the branch.
            MarketSegment.MCX -> if (isBullion) InstrumentRiskProfile.GOLD else InstrumentRiskProfile.MCX_COMMODITY
            MarketSegment.NSE, MarketSegment.BSE ->
                if (INDEX_TOKENS.any { upper.contains(it) }) InstrumentRiskProfile.INDEX
                else InstrumentRiskProfile.EQUITY
        }
    }

    fun calculate(request: MicroSLRequest): MicroSLResult {
        require(request.entryPrice.isFinite() && request.entryPrice > 0.0) {
            "entryPrice must be positive and finite, got ${request.entryPrice}"
        }
        require(request.structureExtreme.isFinite() && request.structureExtreme > 0.0) {
            "structureExtreme must be positive and finite, got ${request.structureExtreme}"
        }
        require(request.riskRewardT1 > 0.0 && request.riskRewardT2 >= request.riskRewardT1) {
            "riskRewardT2 must be >= riskRewardT1 > 0"
        }
        require(request.riskRewardT3 >= request.riskRewardT2) {
            "riskRewardT3 must be >= riskRewardT2"
        }

        val entry = request.entryPrice
        val safeAtr = request.atr.takeIf { it.isFinite() && it > 0.0 } ?: (entry * 0.005)
        val profile = request.profile
        val bufferMult = (request.customBufferMultiplier ?: profile.bufferAtrMultiplier).coerceAtLeast(0.0)
        val buffer = (safeAtr * bufferMult).coerceAtLeast(entry * 0.0002)

        val rawRisk = when (request.side) {
            TradeSide.LONG -> {
                val anchorLow = min(request.structureExtreme, entry)
                entry - (anchorLow - buffer)
            }
            TradeSide.SHORT -> {
                val anchorHigh = max(request.structureExtreme, entry)
                (anchorHigh + buffer) - entry
            }
        }

        val minRisk = max(safeAtr * profile.minRiskAtrMultiplier, entry * profile.minRiskPct)
        val maxRisk = max(minRisk, safeAtr * profile.maxRiskAtrMultiplier)

        val clampedToMin = rawRisk < minRisk
        val clampedToMax = rawRisk > maxRisk
        val riskDistance = rawRisk.coerceIn(minRisk, maxRisk)

        val stopLoss: Double
        val target1: Double
        val target2: Double
        val target3: Double
        when (request.side) {
            TradeSide.LONG -> {
                stopLoss = (entry - riskDistance).coerceAtLeast(1e-6)
                target1 = entry + riskDistance * request.riskRewardT1
                target2 = entry + riskDistance * request.riskRewardT2
                target3 = entry + riskDistance * request.riskRewardT3
            }
            TradeSide.SHORT -> {
                stopLoss = entry + riskDistance
                target1 = (entry - riskDistance * request.riskRewardT1).coerceAtLeast(1e-6)
                target2 = (entry - riskDistance * request.riskRewardT2).coerceAtLeast(1e-6)
                target3 = (entry - riskDistance * request.riskRewardT3).coerceAtLeast(1e-6)
            }
        }

        val effectiveRisk = when (request.side) {
            TradeSide.LONG -> entry - stopLoss
            TradeSide.SHORT -> stopLoss - entry
        }

        return MicroSLResult(
            side = request.side,
            entryPrice = entry,
            stopLoss = stopLoss,
            riskDistance = effectiveRisk,
            riskPercent = (effectiveRisk / entry) * 100.0,
            bufferApplied = buffer,
            target1 = target1,
            target2 = target2,
            target3 = target3,
            wasClampedToMin = clampedToMin,
            wasClampedToMax = clampedToMax
        )
    }
}

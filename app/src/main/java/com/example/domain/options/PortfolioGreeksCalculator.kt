package com.example.domain.options

import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.InstrumentType
import com.example.domain.model.OrderSide
import com.example.domain.model.Position
import java.math.BigDecimal
import java.util.Locale

data class PortfolioGreeksSummary(
    val netDelta: Double = 0.0,
    val netGamma: Double = 0.0,
    val netThetaPerDay: Double = 0.0,
    val netVega: Double = 0.0,
    val optionLegCount: Int = 0,
    val futuresLegCount: Int = 0
) {
    val hasExposure: Boolean get() = optionLegCount > 0 || futuresLegCount > 0
}

internal data class ParsedOptionSymbol(
    val underlying: String,
    val strike: Double,
    val isCall: Boolean,
    val expiry: String
)

object PortfolioGreeksCalculator {

    private val spaceOptionRegex = Regex(
        """^([A-Z0-9&-]+)\s+(?:(\d{1,2}[A-Z]{3}\d{2,4}|\d{4}-\d{2}-\d{2})\s+)?(\d+(?:\.\d+)?)\s+(CE|PE)$""",
        RegexOption.IGNORE_CASE
    )
    private val compactOptionRegex = Regex(
        """^([A-Z]+?)(\d{2}[A-Z]{3}|\d{5,6})?(\d{3,6})(CE|PE)$""",
        RegexOption.IGNORE_CASE
    )

    internal fun parseOptionSymbol(symbol: String): ParsedOptionSymbol? {
        val clean = symbol.trim().uppercase(Locale.US)
        spaceOptionRegex.matchEntire(clean)?.let { m ->
            val underlying = m.groupValues[1]
            val expiry = m.groupValues[2]
            val strike = m.groupValues[3].toDoubleOrNull() ?: return null
            val isCall = m.groupValues[4].equals("CE", ignoreCase = true)
            return ParsedOptionSymbol(underlying, strike, isCall, expiry)
        }
        compactOptionRegex.matchEntire(clean)?.let { m ->
            val underlying = m.groupValues[1]
            val strike = m.groupValues[3].toDoubleOrNull() ?: return null
            val isCall = m.groupValues[4].equals("CE", ignoreCase = true)
            return ParsedOptionSymbol(underlying, strike, isCall, "")
        }
        return null
    }

    fun computeForPositions(
        positionsWithLtp: List<Pair<Position, BigDecimal>>,
        spotLookup: (underlying: String) -> BigDecimal?
    ): PortfolioGreeksSummary {
        var netDelta = 0.0
        var netGamma = 0.0
        var netTheta = 0.0
        var netVega = 0.0
        var optionCount = 0
        var futuresCount = 0

        for ((pos, liveLtp) in positionsWithLtp) {
            val sign = if (pos.side == OrderSide.BUY) 1.0 else -1.0
            val qty = pos.quantity.coerceAtLeast(1).toDouble()
            when (pos.instrumentType) {
                InstrumentType.OPTIONS -> {
                    val parsed = parseOptionSymbol(pos.symbol)
                    val strike = parsed?.strike ?: liveLtp.toDouble().coerceAtLeast(1.0)
                    val underlying = parsed?.underlying ?: pos.symbol.substringBefore(" ")
                    val spot = spotLookup(underlying)?.takeIf { it > BigDecimal.ZERO }?.toDouble()
                        ?: strike
                    val isCall = parsed?.isCall ?: !pos.symbol.uppercase(Locale.US).endsWith("PE")
                    val tYears = parsed?.expiry?.takeIf { it.isNotBlank() }?.let {
                        OptionGreeksCalculator.parseExpiryToYears(it)
                    } ?: (7.0 / 365.0)
                    val optionPrice = liveLtp.takeIf { it > BigDecimal.ZERO }?.toDouble()
                        ?: pos.averageEntryPrice.toDouble().coerceAtLeast(0.05)

                    val greeks = OptionGreeksCalculator.computeGreeks(
                        spot = spot,
                        strike = strike,
                        timeToExpiryYears = tYears,
                        optionPrice = optionPrice,
                        isCall = isCall
                    )
                    netDelta += sign * qty * greeks.delta
                    netGamma += sign * qty * greeks.gamma
                    netTheta += sign * qty * greeks.thetaPerDay
                    netVega += sign * qty * greeks.vega
                    optionCount += 1
                }
                InstrumentType.FUTURES -> {
                    netDelta += sign * qty
                    futuresCount += 1
                }
                InstrumentType.STOCK -> Unit
            }
        }

        return PortfolioGreeksSummary(
            netDelta = netDelta,
            netGamma = netGamma,
            netThetaPerDay = netTheta,
            netVega = netVega,
            optionLegCount = optionCount,
            futuresLegCount = futuresCount
        )
    }

    fun computeForStrategyLegs(
        legs: List<StrategyLeg>,
        spotPrice: BigDecimal,
        ivPercentLookup: ((StrategyLeg) -> Double?)? = null
    ): PortfolioGreeksSummary {
        if (legs.isEmpty()) return PortfolioGreeksSummary()
        val spot = spotPrice.takeIf { it > BigDecimal.ZERO }?.toDouble()
            ?: legs.firstOrNull { it.strikePrice > BigDecimal.ZERO }?.strikePrice?.toDouble()
            ?: return PortfolioGreeksSummary()

        var netDelta = 0.0
        var netGamma = 0.0
        var netTheta = 0.0
        var netVega = 0.0
        var optionCount = 0
        var futuresCount = 0

        for (leg in legs) {
            val sign = if (leg.side == OrderSide.BUY) 1.0 else -1.0
            val qty = leg.totalQuantity.coerceAtLeast(1).toDouble()
            if (leg.instrumentType == OptionLegInstrumentType.FUT) {
                netDelta += sign * qty
                futuresCount += 1
                continue
            }

            val isCall = leg.instrumentType == OptionLegInstrumentType.CE
            val strike = leg.strikePrice.takeIf { it > BigDecimal.ZERO }?.toDouble() ?: spot
            val tYears = OptionGreeksCalculator.parseExpiryToYears(leg.expiry)
            val fallbackIv = ivPercentLookup?.invoke(leg)?.takeIf { it > 1.0 && it < 250.0 }?.div(100.0) ?: 0.18
            val greeks = OptionGreeksCalculator.computeGreeks(
                spot = spot,
                strike = strike,
                timeToExpiryYears = tYears,
                optionPrice = leg.entryPrice.toDouble().coerceAtLeast(0.05),
                isCall = isCall,
                fallbackIvDecimal = fallbackIv
            )
            netDelta += sign * qty * greeks.delta
            netGamma += sign * qty * greeks.gamma
            netTheta += sign * qty * greeks.thetaPerDay
            netVega += sign * qty * greeks.vega
            optionCount += 1
        }

        return PortfolioGreeksSummary(
            netDelta = netDelta,
            netGamma = netGamma,
            netThetaPerDay = netTheta,
            netVega = netVega,
            optionLegCount = optionCount,
            futuresLegCount = futuresCount
        )
    }
}

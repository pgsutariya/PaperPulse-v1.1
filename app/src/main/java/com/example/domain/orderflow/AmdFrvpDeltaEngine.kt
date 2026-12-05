package com.example.domain.orderflow

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class AmdCompatibilityTier(val label: String) {
    HIGH("High (Exchange Volume & Delta)"),
    MODERATE("Moderate (Liquid Cash Equity)"),
    REDIRECT_UNDERLYING("Analyze Underlying Futures"),
    LOW_FOREX("Low (Spot Forex • No Central Volume)")
}

enum class AmdRangeAnchorMode(val label: String) {
    AUTO_ACCUMULATION("Auto Box"),
    SESSION_WINDOW("Session Box"),
    MANUAL_RANGE("Manual Range")
}

enum class AmdSetupStage(val label: String, val shortLabel: String, val stepIndex: Int) {
    NO_RANGE("Scanning Range", "SCANNING", 0),
    ACCUMULATION("1. Accumulation Box", "ACCUMULATION", 1),
    MANIPULATION_SWEEP("2. Manipulation Sweep", "SWEEP", 2),
    POC_RECLAIM("3. POC Reclaim", "POC RECLAIM", 3),
    POC_RETEST_ENTRY("4. POC Retest Entry", "POC RETEST", 4),
    DISTRIBUTION("5. Distribution Leg", "DISTRIBUTION", 5),
    INVALIDATED_DELTA_VETO("Vetoed (Opposing Delta)", "Δ VETO", 0)
}

data class AmdSessionBlueprint(
    val marketTitle: String,
    val accumulationWindowIst: String,
    val manipulationDistributionWindowIst: String,
    val preferredTimeframes: String,
    val currentWindowLabel: String,
    val inAccumulationWindow: Boolean,
    val inManipulationWindow: Boolean,
    val isWeekendCryptoFilterActive: Boolean,
    val isWeeklyExpiryCautionActive: Boolean,
    val sizingMultiplier: Double,
    val sessionNote: String
)

data class AmdSegmentCompatibility(
    val tier: AmdCompatibilityTier,
    val directChartingWorks: Boolean,
    val deltaProfileEnabled: Boolean,
    val recommendedChartSymbol: String?,
    val recommendedChartLabel: String,
    val executionRule: String,
    val warningBanner: String?
)

data class AmdFrvpBin(
    val priceLow: Double,
    val priceHigh: Double,
    val midPrice: Double,
    val totalVolume: Double,
    val buyVolume: Double,
    val sellVolume: Double,
    val delta: Double,
    val isPoc: Boolean,
    val inValueArea: Boolean
)

data class AmdFrvpProfile(
    val bins: List<AmdFrvpBin>,
    val pocPrice: Double,
    val valueAreaHigh: Double,
    val valueAreaLow: Double,
    val totalVolume: Double,
    val totalBuyVolume: Double,
    val totalSellVolume: Double,
    val netDelta: Double,
    val isDeltaEstimated: Boolean,
    val rowCount: Int
) {
    companion object {
        val EMPTY = AmdFrvpProfile(
            bins = emptyList(),
            pocPrice = 0.0,
            valueAreaHigh = 0.0,
            valueAreaLow = 0.0,
            totalVolume = 0.0,
            totalBuyVolume = 0.0,
            totalSellVolume = 0.0,
            netDelta = 0.0,
            isDeltaEstimated = true,
            rowCount = 0
        )
    }
}

data class AmdOptionExecutionSuggestion(
    val underlyingFuturesSymbol: String,
    val optionType: String, // "CE" or "PE"
    val atmStrike: Int,
    val itm1Strike: Int,
    val atmContractLabel: String,
    val itm1ContractLabel: String,
    val underlyingInvalidationSl: Double,
    val note: String
)

data class AmdPocAnalysis(
    val symbol: String,
    val segment: MarketSegment,
    val instrumentType: InstrumentType,
    val compatibility: AmdSegmentCompatibility,
    val sessionBlueprint: AmdSessionBlueprint,
    val anchorMode: AmdRangeAnchorMode,
    val stage: AmdSetupStage,
    val direction: SignalDirection?,
    val rangeStartIndex: Int,
    val rangeEndIndex: Int,
    val rangeHigh: Double,
    val rangeLow: Double,
    val profile: AmdFrvpProfile,
    val sweepIndex: Int?,
    val sweepExtremePrice: Double?,
    val sweepBarDelta: Double?,
    val sweepAbsorptionConfirmed: Boolean,
    val reclaimIndex: Int?,
    val reclaimDeltaConfirmed: Boolean,
    val retestIndex: Int?,
    val retestBarDelta: Double?,
    val retestDeltaConfirmed: Boolean,
    val retestDeltaVetoed: Boolean,
    val currentPrice: Double,
    val entryPrice: Double?,
    val stopLossPrice: Double?,
    val target1Price: Double?,
    val target2Price: Double?,
    val target3Price: Double?,
    val riskRewardRatio: Double?,
    val convictionScore: Int,
    val deltaDataLabel: String,
    val headline: String,
    val checklist: List<String>,
    val optionSuggestion: AmdOptionExecutionSuggestion?
) {
    val isActionable: Boolean
        get() = stage == AmdSetupStage.POC_RETEST_ENTRY ||
            stage == AmdSetupStage.POC_RECLAIM ||
            stage == AmdSetupStage.DISTRIBUTION
}

/**
 * Pure-Kotlin engine implementing the **Accumulation → Manipulation → Fixed Range Volume Profile
 * (POC/VAH/VAL) + Delta Profile → POC Reclaim & Retest → Distribution** institutional setup.
 */
object AmdFrvpDeltaEngine {

    private val IST: ZoneId = SessionCalendar.IST

    private val SPOT_INDEX_SYMBOLS = setOf(
        "NIFTY", "NIFTY50", "NIFTY 50", "^NSEI",
        "BANKNIFTY", "NIFTYBANK", "BANK NIFTY", "^NSEBANK",
        "SENSEX", "^BSESN",
        "FINNIFTY", "MIDCPNIFTY", "NIFTYIT", "INDIAVIX", "BANKEX"
    )

    fun evaluateCompatibility(
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType,
        availableInstruments: List<Instrument> = emptyList()
    ): AmdSegmentCompatibility {
        val clean = symbol.trim().uppercase()

        if (segment == MarketSegment.FOREX) {
            return AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.LOW_FOREX,
                directChartingWorks = false,
                deltaProfileEnabled = false,
                recommendedChartSymbol = if (clean.contains("XAU")) "GOLD26DECFUT" else null,
                recommendedChartLabel = "CME Futures (6E / GC) or MCX Gold Futures",
                executionRule = "Spot Forex has no central exchange order book. Delta Profile is disabled; use price-action AMD + tick-activity FRVP or switch to Futures.",
                warningBanner = "Spot Forex lacks true exchange bid/ask volume — Delta Profile disabled to prevent false signals."
            )
        }

        if (instrumentType == InstrumentType.OPTIONS) {
            val futuresTarget = resolveUnderlyingFuturesSymbol(clean, segment, availableInstruments)
            return AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.REDIRECT_UNDERLYING,
                directChartingWorks = false,
                deltaProfileEnabled = false,
                recommendedChartSymbol = futuresTarget,
                recommendedChartLabel = futuresTarget ?: "Underlying Futures Contract",
                executionRule = "Never plot FRVP/Delta on option charts (theta decay, IV shifts & fragmented strike liquidity distort horizontal nodes). Chart $futuresTarget and execute ATM/1-ITM option on POC retest.",
                warningBanner = "Option contract detected — switch chart to underlying Futures (${futuresTarget ?: "Futures"}) for accurate Volume & Delta Profile."
            )
        }

        if (isSpotIndexSymbol(clean, instrumentType)) {
            val futuresTarget = resolveUnderlyingFuturesSymbol(clean, segment, availableInstruments)
            return AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.REDIRECT_UNDERLYING,
                directChartingWorks = false,
                deltaProfileEnabled = false,
                recommendedChartSymbol = futuresTarget,
                recommendedChartLabel = futuresTarget ?: "Current-Month Index Futures",
                executionRule = "Spot indices carry zero traded volume. Always anchor Fixed Range Volume & Delta Profile on ${futuresTarget ?: "current-month Futures"}.",
                warningBanner = "Spot index has zero exchange volume — switch to ${futuresTarget ?: "Index Futures"} to read genuine institutional POC & Delta."
            )
        }

        return when {
            segment == MarketSegment.CRYPTO && instrumentType == InstrumentType.FUTURES -> AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.HIGH,
                directChartingWorks = true,
                deltaProfileEnabled = true,
                recommendedChartSymbol = clean,
                recommendedChartLabel = "$clean (24/7 Perpetual Futures)",
                executionRule = "Ideal 24/7 centralized tick-by-tick environment. Anchor Asia range, watch London sweep & NY distribution; halve size on weekends.",
                warningBanner = null
            )
            segment == MarketSegment.CRYPTO -> {
                val perpTarget = findCryptoPerpSymbol(clean, availableInstruments)
                AmdSegmentCompatibility(
                    tier = AmdCompatibilityTier.HIGH,
                    directChartingWorks = true,
                    deltaProfileEnabled = true,
                    recommendedChartSymbol = perpTarget ?: clean,
                    recommendedChartLabel = perpTarget ?: "$clean (Exchange Spot)",
                    executionRule = "Binance trade stream provides live aggressor side (buyer-maker flag). For leverage/perps, you can also chart ${perpTarget ?: "BTCUSDT-PERP"}.",
                    warningBanner = null
                )
            }
            segment == MarketSegment.MCX -> AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.HIGH,
                directChartingWorks = true,
                deltaProfileEnabled = true,
                recommendedChartSymbol = clean,
                recommendedChartLabel = "$clean (MCX Front-Month Futures)",
                executionRule = "Anchor FRVP across 9:00 AM–5:00 PM IST daytime box; require decisive US-session (5:30 PM–10:30 PM IST) delta flip on POC reclaim.",
                warningBanner = null
            )
            instrumentType == InstrumentType.FUTURES -> AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.HIGH,
                directChartingWorks = true,
                deltaProfileEnabled = true,
                recommendedChartSymbol = clean,
                recommendedChartLabel = "$clean (Exchange Futures)",
                executionRule = "Best vehicle for NSE/BSE institutional volume & delta. Execute direct Futures or ATM/1-ITM Options on POC retest with SL beyond manipulation wick.",
                warningBanner = null
            )
            else -> AmdSegmentCompatibility(
                tier = AmdCompatibilityTier.MODERATE,
                directChartingWorks = true,
                deltaProfileEnabled = true,
                recommendedChartSymbol = clean,
                recommendedChartLabel = "$clean (Liquid Cash Equity)",
                executionRule = "Works cleanly on high-turnover Nifty 50/100 or liquid US equities. Avoid thin small caps where volume nodes fragment.",
                warningBanner = null
            )
        }
    }

    fun isSpotIndexSymbol(symbol: String, type: InstrumentType = InstrumentType.STOCK): Boolean {
        val clean = symbol.trim().uppercase()
        if (type == InstrumentType.FUTURES || type == InstrumentType.OPTIONS) return false
        if (clean in SPOT_INDEX_SYMBOLS) return true
        return clean.startsWith("^NSE") || clean.startsWith("^BSESN") || clean == "NIFTY 50" || clean == "NIFTY BANK"
    }

    fun resolveUnderlyingFuturesSymbol(
        symbol: String,
        segment: MarketSegment,
        availableInstruments: List<Instrument>
    ): String? {
        val clean = symbol.trim().uppercase()
        val root = when {
            clean.contains("BANKNIFTY") || clean.contains("NSEBANK") -> "BANKNIFTY"
            clean.contains("NIFTY") || clean.contains("NSEI") -> "NIFTY"
            clean.contains("SENSEX") || clean.contains("BSESN") -> "SENSEX"
            clean.contains("CRUDE") -> "CRUDEOIL"
            clean.contains("GOLD") || clean.contains("XAU") -> "GOLD"
            clean.contains("SILVER") -> "SILVER"
            clean.contains("NATURALGAS") || clean.contains("NATGAS") -> "NATURALGAS"
            clean.contains("BTC") -> "BTCUSDT"
            clean.contains("ETH") -> "ETHUSDT"
            clean.contains("SOL") -> "SOLUSDT"
            else -> clean
                .removePrefix("NSE:")
                .removePrefix("BSE:")
                .removePrefix("MCX:")
                .replace(Regex("\\d{2}[A-Z]{3}\\d+(CE|PE)$"), "")
                .replace(Regex("-\\d{2}[A-Z]{3}-\\d+[CP]$"), "")
        }

        // First look for an exact Futures instrument in the app's universe
        val matchFut = availableInstruments.firstOrNull { inst ->
            inst.type == InstrumentType.FUTURES &&
                inst.symbol.uppercase().startsWith(root)
        }
        if (matchFut != null) return matchFut.symbol

        // Next look for matching Crypto perp or cash stock
        val matchExact = availableInstruments.firstOrNull { inst ->
            inst.type != InstrumentType.OPTIONS &&
                !isSpotIndexSymbol(inst.symbol, inst.type) &&
                inst.symbol.uppercase().startsWith(root)
        }
        if (matchExact != null) return matchExact.symbol

        // Well-known seeded defaults
        return when (root) {
            "NIFTY" -> "NIFTY26NOVFUT"
            "BANKNIFTY" -> "BANKNIFTY26NOVFUT"
            "SENSEX" -> "SENSEX26NOVFUT"
            "CRUDEOIL" -> "CRUDEOIL26NOVFUT"
            "GOLD" -> "GOLD26DECFUT"
            "SILVER" -> "SILVERM26DECFUT"
            "BTCUSDT" -> "BTCUSDT-PERP"
            "ETHUSDT" -> "ETHUSDT-PERP"
            else -> if (segment == MarketSegment.NSE) root else null
        }
    }

    private fun findCryptoPerpSymbol(cleanSymbol: String, available: List<Instrument>): String? {
        val base = cleanSymbol.removeSuffix("-PERP")
        return available.firstOrNull {
            it.segment == MarketSegment.CRYPTO &&
                it.type == InstrumentType.FUTURES &&
                it.symbol.uppercase().startsWith(base)
        }?.symbol
    }

    fun evaluateSessionBlueprint(
        segment: MarketSegment,
        now: Instant = Instant.now()
    ): AmdSessionBlueprint {
        val zIst = now.atZone(IST)
        val tIst = zIst.toLocalTime()
        val dow = zIst.dayOfWeek
        val isWeekend = dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY

        return when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> {
                val inAcc = !tIst.isBefore(LocalTime.of(9, 15)) && tIst.isBefore(LocalTime.of(10, 15))
                val inManip1 = !tIst.isBefore(LocalTime.of(10, 15)) && tIst.isBefore(LocalTime.of(12, 30))
                val inManip2 = !tIst.isBefore(LocalTime.of(13, 30)) && tIst.isBefore(LocalTime.of(15, 0))
                val isExpiryAfternoon = (dow == DayOfWeek.TUESDAY || dow == DayOfWeek.THURSDAY) &&
                    !tIst.isBefore(LocalTime.of(13, 0)) && tIst.isBefore(LocalTime.of(15, 30))
                val currentLabel = when {
                    isWeekend -> "Weekend (Market Closed)"
                    inAcc -> "Opening Accumulation (09:15–10:15 IST)"
                    inManip1 -> "Morning Sweep & Distribution (10:15–12:30 IST)"
                    inManip2 -> "EU Overlap / Closing Move (13:30–15:00 IST)"
                    !tIst.isBefore(LocalTime.of(12, 30)) && tIst.isBefore(LocalTime.of(13, 30)) -> "Midday Lunch Chop (12:30–13:30 IST)"
                    else -> "Off-Hours (Next Open 09:15 IST)"
                }
                AmdSessionBlueprint(
                    marketTitle = "NSE / BSE Futures & Options",
                    accumulationWindowIst = "9:15 AM – 10:15 AM IST",
                    manipulationDistributionWindowIst = "10:15 AM – 12:30 PM & 1:30 PM – 3:00 PM IST",
                    preferredTimeframes = "5m / 15m structure • 1m / 3m POC retest",
                    currentWindowLabel = currentLabel,
                    inAccumulationWindow = inAcc,
                    inManipulationWindow = inManip1 || inManip2,
                    isWeekendCryptoFilterActive = false,
                    isWeeklyExpiryCautionActive = isExpiryAfternoon,
                    sizingMultiplier = if (isExpiryAfternoon) 0.75 else 1.0,
                    sessionNote = if (isExpiryAfternoon) {
                        "Weekly expiry afternoon theta caution: book targets promptly rather than holding through slow chop."
                    } else {
                        "Anchor FRVP & Delta on Index/Stock Futures opening balance; trigger ATM/1-ITM Options on POC retest."
                    }
                )
            }
            MarketSegment.MCX -> {
                val inAcc = !tIst.isBefore(LocalTime.of(9, 0)) && tIst.isBefore(LocalTime.of(17, 0))
                val inManip = !tIst.isBefore(LocalTime.of(17, 30)) && tIst.isBefore(LocalTime.of(22, 30))
                val currentLabel = when {
                    isWeekend -> "Weekend (MCX Closed)"
                    inAcc -> "Daytime Accumulation Box (09:00–17:00 IST)"
                    inManip -> "US NYMEX/COMEX Sweep & Distribution (17:30–22:30 IST)"
                    !tIst.isBefore(LocalTime.of(17, 0)) && tIst.isBefore(LocalTime.of(17, 30)) -> "Pre-US Volatility Transition (17:00–17:30 IST)"
                    else -> "Late Session / Off-Hours"
                }
                AmdSessionBlueprint(
                    marketTitle = "MCX Commodities (Crude, Gold, Silver)",
                    accumulationWindowIst = "9:00 AM – 5:00 PM IST",
                    manipulationDistributionWindowIst = "5:30 PM – 10:30 PM IST (US Open)",
                    preferredTimeframes = "15m daytime box • 5m US sweep & retest",
                    currentWindowLabel = currentLabel,
                    inAccumulationWindow = inAcc,
                    inManipulationWindow = inManip,
                    isWeekendCryptoFilterActive = false,
                    isWeeklyExpiryCautionActive = false,
                    sizingMultiplier = 1.0,
                    sessionNote = "Anchor FRVP across 9:00 AM–5:00 PM IST range; demand a decisive US-session delta flip on POC reclaim (6:00–7:00 PM IST sweep)."
                )
            }
            MarketSegment.CRYPTO -> {
                val inAsia = !tIst.isBefore(LocalTime.of(5, 30)) && tIst.isBefore(LocalTime.of(12, 30))
                val inLondon = !tIst.isBefore(LocalTime.of(12, 30)) && tIst.isBefore(LocalTime.of(15, 30))
                val inNy = !tIst.isBefore(LocalTime.of(18, 0)) && tIst.isBefore(LocalTime.of(21, 30))
                val currentLabel = when {
                    isWeekend -> "Weekend Thin Liquidity (0.5× Size Filter)"
                    inAsia -> "Asia Accumulation Range (05:30–12:30 IST)"
                    inLondon -> "London Manipulation Sweep (12:30–15:30 IST)"
                    inNy -> "New York Distribution Leg (18:00–21:30 IST)"
                    else -> "Inter-Session Transition"
                }
                AmdSessionBlueprint(
                    marketTitle = "Crypto Perpetuals (BTC / ETH)",
                    accumulationWindowIst = "5:30 AM – 12:30 PM IST (Asia)",
                    manipulationDistributionWindowIst = "12:30–3:30 PM (London) • 6:00–9:30 PM IST (NY)",
                    preferredTimeframes = "15m / 30m Asia box • 3m / 5m retest",
                    currentWindowLabel = currentLabel,
                    inAccumulationWindow = inAsia,
                    inManipulationWindow = inLondon || inNy,
                    isWeekendCryptoFilterActive = isWeekend,
                    isWeeklyExpiryCautionActive = false,
                    sizingMultiplier = if (isWeekend) 0.5 else 1.0,
                    sessionNote = if (isWeekend) {
                        "Weekend filter active: thin order books trigger false delta spikes — skip marginal setups or halve size (0.5×)."
                    } else {
                        "Anchor FRVP strictly on Asia session; wait for London stop sweep with trapped delta and NY POC retest."
                    }
                )
            }
            MarketSegment.US_STOCK -> {
                val inAcc = !tIst.isBefore(LocalTime.of(19, 0)) && tIst.isBefore(LocalTime.of(20, 0))
                val inManip = !tIst.isBefore(LocalTime.of(20, 0)) && tIst.isBefore(LocalTime.of(23, 30))
                AmdSessionBlueprint(
                    marketTitle = "US Liquid Equities",
                    accumulationWindowIst = "7:00 PM – 8:00 PM IST (NY Open)",
                    manipulationDistributionWindowIst = "8:00 PM – 11:30 PM IST",
                    preferredTimeframes = "5m / 15m structure • 1m / 3m retest",
                    currentWindowLabel = if (inAcc) "NY Opening Balance" else if (inManip) "NY Expansion Window" else "Off-Hours",
                    inAccumulationWindow = inAcc,
                    inManipulationWindow = inManip,
                    isWeekendCryptoFilterActive = false,
                    isWeeklyExpiryCautionActive = false,
                    sizingMultiplier = 1.0,
                    sessionNote = "Anchor opening hour range and enter POC retest with confirming momentum."
                )
            }
            MarketSegment.FOREX -> {
                val inAsia = !tIst.isBefore(LocalTime.of(5, 30)) && tIst.isBefore(LocalTime.of(12, 30))
                val inLondonNy = !tIst.isBefore(LocalTime.of(12, 30)) && tIst.isBefore(LocalTime.of(21, 30))
                AmdSessionBlueprint(
                    marketTitle = "Spot Forex (Price-Action AMD Only)",
                    accumulationWindowIst = "5:30 AM – 12:30 PM IST (Asia)",
                    manipulationDistributionWindowIst = "12:30 PM – 9:30 PM IST (London / NY)",
                    preferredTimeframes = "15m structure • 5m retest (No Delta)",
                    currentWindowLabel = if (inAsia) "Asia Range" else if (inLondonNy) "London / NY Active" else "Off-Peak",
                    inAccumulationWindow = inAsia,
                    inManipulationWindow = inLondonNy,
                    isWeekendCryptoFilterActive = false,
                    isWeeklyExpiryCautionActive = false,
                    sizingMultiplier = 0.75,
                    sessionNote = "Drop Delta Profile on Spot Forex (no central tape); use tick-activity FRVP or switch to CME 6E/GC Futures."
                )
            }
        }
    }

    /**
     * Computes the Fixed Range Volume Profile + side-by-side Delta Profile over [rangeCandles]
     * with [rowCount] constrained to the recommended 20..40 horizontal bars.
     */
    fun computeFixedRangeProfile(
        rangeCandles: List<Candle>,
        liveTrades: List<OrderflowTradeEvent> = emptyList(),
        rowCount: Int = 28,
        valueAreaFraction: Double = 0.70,
        deltaAllowed: Boolean = true
    ): AmdFrvpProfile {
        if (rangeCandles.isEmpty()) return AmdFrvpProfile.EMPTY
        val safeRows = rowCount.coerceIn(20, 40)
        val minLow = rangeCandles.minOf { it.low }
        val maxHigh = rangeCandles.maxOf { it.high }
        val span = maxHigh - minLow
        if (span <= 1e-9) {
            val vol = rangeCandles.sumOf { it.volume.coerceAtLeast(0.0) }
            val bin = AmdFrvpBin(
                priceLow = minLow,
                priceHigh = maxHigh,
                midPrice = minLow,
                totalVolume = vol,
                buyVolume = vol * 0.5,
                sellVolume = vol * 0.5,
                delta = 0.0,
                isPoc = true,
                inValueArea = true
            )
            return AmdFrvpProfile(
                bins = listOf(bin),
                pocPrice = minLow,
                valueAreaHigh = maxHigh,
                valueAreaLow = minLow,
                totalVolume = vol,
                totalBuyVolume = vol * 0.5,
                totalSellVolume = vol * 0.5,
                netDelta = 0.0,
                isDeltaEstimated = true,
                rowCount = 1
            )
        }

        val binHeight = span / safeRows
        val totalVols = DoubleArray(safeRows)
        val buyVols = DoubleArray(safeRows)
        val sellVols = DoubleArray(safeRows)

        val rangeStartMs = rangeCandles.first().timestamp.toEpochMilli()
        val rangeEndMs = rangeCandles.last().timestamp.toEpochMilli()
        val tradesInRange = if (deltaAllowed && liveTrades.isNotEmpty()) {
            liveTrades.filter { it.timestampMillis in rangeStartMs..rangeEndMs && it.aggressorSide != AggressorSide.UNKNOWN }
        } else {
            emptyList()
        }

        var exactDeltaBars = 0
        for (candle in rangeCandles) {
            val vol = candle.volume.coerceAtLeast(1.0)
            val lowIdx = ((candle.low - minLow) / binHeight).toInt().coerceIn(0, safeRows - 1)
            val highIdx = ((candle.high - minLow) / binHeight).toInt().coerceIn(lowIdx, safeRows - 1)
            val touched = (highIdx - lowIdx + 1).coerceAtLeast(1)

            val exactDelta = if (deltaAllowed) candle.delta else null
            if (exactDelta != null) exactDeltaBars++

            val barDelta = when {
                !deltaAllowed -> 0.0
                exactDelta != null -> exactDelta.coerceIn(-vol, vol)
                else -> estimateCandleDelta(candle, vol)
            }
            val barBuy = ((vol + barDelta) * 0.5).coerceIn(0.0, vol)
            val barSell = (vol - barBuy).coerceAtLeast(0.0)

            // Distribute candle volume with heavier weight on body vs wicks (realistic institutional acceptance)
            val bodyLow = min(candle.open, candle.close)
            val bodyHigh = max(candle.open, candle.close)
            val weights = DoubleArray(touched)
            var weightSum = 0.0
            for (k in 0 until touched) {
                val idx = lowIdx + k
                val binMid = minLow + (idx + 0.5) * binHeight
                val w = if (binMid in bodyLow..bodyHigh) 1.6 else 0.7
                weights[k] = w
                weightSum += w
            }
            if (weightSum <= 0.0) weightSum = touched.toDouble()

            for (k in 0 until touched) {
                val idx = lowIdx + k
                val frac = weights[k] / weightSum
                totalVols[idx] += vol * frac
                buyVols[idx] += barBuy * frac
                sellVols[idx] += barSell * frac
            }
        }

        // Blend in real tick-level trades when available inside the anchored range
        if (tradesInRange.isNotEmpty()) {
            for (t in tradesInRange) {
                val idx = ((t.price.toDouble() - minLow) / binHeight).toInt().coerceIn(0, safeRows - 1)
                totalVols[idx] += t.volume
                if (t.aggressorSide == AggressorSide.BUY) {
                    buyVols[idx] += t.volume
                } else if (t.aggressorSide == AggressorSide.SELL) {
                    sellVols[idx] += t.volume
                }
            }
        }

        val grandTotal = totalVols.sum()
        if (grandTotal <= 0.0) return AmdFrvpProfile.EMPTY

        val pocIdx = totalVols.indices.maxByOrNull { totalVols[it] } ?: 0
        val vaIndices = expandValueArea(totalVols, pocIdx, grandTotal * valueAreaFraction.coerceIn(0.55, 0.90))

        val binsDesc = (safeRows - 1 downTo 0).map { idx ->
            val pLow = minLow + idx * binHeight
            val pHigh = pLow + binHeight
            val bVol = buyVols[idx]
            val sVol = sellVols[idx]
            AmdFrvpBin(
                priceLow = pLow,
                priceHigh = pHigh,
                midPrice = (pLow + pHigh) * 0.5,
                totalVolume = totalVols[idx],
                buyVolume = bVol,
                sellVolume = sVol,
                delta = if (deltaAllowed) (bVol - sVol) else 0.0,
                isPoc = idx == pocIdx,
                inValueArea = idx in vaIndices
            )
        }

        val pocPrice = minLow + (pocIdx + 0.5) * binHeight
        val vahIdx = vaIndices.maxOrNull() ?: pocIdx
        val valIdx = vaIndices.minOrNull() ?: pocIdx
        val vah = minLow + (vahIdx + 1.0) * binHeight
        val valPrice = minLow + valIdx * binHeight
        val totalBuy = buyVols.sum()
        val totalSell = sellVols.sum()
        val hasExact = deltaAllowed && (tradesInRange.isNotEmpty() || exactDeltaBars >= (rangeCandles.size / 3).coerceAtLeast(1))

        return AmdFrvpProfile(
            bins = binsDesc,
            pocPrice = pocPrice,
            valueAreaHigh = vah,
            valueAreaLow = valPrice,
            totalVolume = grandTotal,
            totalBuyVolume = totalBuy,
            totalSellVolume = totalSell,
            netDelta = if (deltaAllowed) (totalBuy - totalSell) else 0.0,
            isDeltaEstimated = !hasExact,
            rowCount = safeRows
        )
    }

    /**
     * Full end-to-end AMD + Fixed Range Volume Profile + Delta Profile analysis on [candles].
     */
    fun analyze(
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType,
        candles: List<Candle>,
        liveTrades: List<OrderflowTradeEvent> = emptyList(),
        availableInstruments: List<Instrument> = emptyList(),
        anchorMode: AmdRangeAnchorMode = AmdRangeAnchorMode.AUTO_ACCUMULATION,
        manualStartIndex: Int? = null,
        manualEndIndex: Int? = null,
        rowCount: Int = 28,
        enableDeltaVeto: Boolean = true,
        now: Instant = Instant.now()
    ): AmdPocAnalysis {
        val compatibility = evaluateCompatibility(symbol, segment, instrumentType, availableInstruments)
        val blueprint = evaluateSessionBlueprint(segment, now)
        val lastPrice = candles.lastOrNull()?.close ?: 0.0

        if (candles.size < 18) {
            return AmdPocAnalysis(
                symbol = symbol,
                segment = segment,
                instrumentType = instrumentType,
                compatibility = compatibility,
                sessionBlueprint = blueprint,
                anchorMode = anchorMode,
                stage = AmdSetupStage.NO_RANGE,
                direction = null,
                rangeStartIndex = 0,
                rangeEndIndex = (candles.lastIndex).coerceAtLeast(0),
                rangeHigh = lastPrice,
                rangeLow = lastPrice,
                profile = AmdFrvpProfile.EMPTY,
                sweepIndex = null,
                sweepExtremePrice = null,
                sweepBarDelta = null,
                sweepAbsorptionConfirmed = false,
                reclaimIndex = null,
                reclaimDeltaConfirmed = false,
                retestIndex = null,
                retestBarDelta = null,
                retestDeltaConfirmed = false,
                retestDeltaVetoed = false,
                currentPrice = lastPrice,
                entryPrice = null,
                stopLossPrice = null,
                target1Price = null,
                target2Price = null,
                target3Price = null,
                riskRewardRatio = null,
                convictionScore = 0,
                deltaDataLabel = if (!compatibility.deltaProfileEnabled) "Delta Disabled" else "Warming Up",
                headline = "Waiting for at least 18 candles to establish an accumulation box.",
                checklist = listOf("Buffering intraday OHLCV & orderflow history..."),
                optionSuggestion = null
            )
        }

        val (boxStart, boxEnd) = resolveAccumulationRange(
            candles = candles,
            segment = segment,
            anchorMode = anchorMode,
            manualStartIndex = manualStartIndex,
            manualEndIndex = manualEndIndex
        )
        val rangeCandles = candles.subList(boxStart, (boxEnd + 1).coerceAtMost(candles.size))
        val rangeHigh = rangeCandles.maxOf { it.high }
        val rangeLow = rangeCandles.minOf { it.low }
        val rangeSpan = (rangeHigh - rangeLow).coerceAtLeast(lastPrice * 0.001)

        val profile = computeFixedRangeProfile(
            rangeCandles = rangeCandles,
            liveTrades = liveTrades,
            rowCount = rowCount,
            deltaAllowed = compatibility.deltaProfileEnabled
        )
        val poc = profile.pocPrice.takeIf { it > 0.0 } ?: ((rangeHigh + rangeLow) * 0.5)
        val avgBarVol = rangeCandles.map { it.volume.coerceAtLeast(1.0) }.average().coerceAtLeast(1.0)
        val pocTolerance = max(rangeSpan * 0.08, lastPrice * 0.0008)
        val sweepMargin = rangeSpan * 0.04

        // Scan post-accumulation bars for Bullish and Bearish AMD sequences
        val postStart = (boxEnd + 1).coerceAtMost(candles.lastIndex)
        val bullEval = evaluateDirectionAfterBox(
            candles = candles,
            postStart = postStart,
            rangeHigh = rangeHigh,
            rangeLow = rangeLow,
            poc = poc,
            pocTolerance = pocTolerance,
            sweepMargin = sweepMargin,
            avgBarVol = avgBarVol,
            deltaEnabled = compatibility.deltaProfileEnabled,
            enableDeltaVeto = enableDeltaVeto,
            bullish = true
        )
        val bearEval = evaluateDirectionAfterBox(
            candles = candles,
            postStart = postStart,
            rangeHigh = rangeHigh,
            rangeLow = rangeLow,
            poc = poc,
            pocTolerance = pocTolerance,
            sweepMargin = sweepMargin,
            avgBarVol = avgBarVol,
            deltaEnabled = compatibility.deltaProfileEnabled,
            enableDeltaVeto = enableDeltaVeto,
            bullish = false
        )

        val chosen = pickStrongerDirection(bullEval, bearEval)
        val dir = chosen?.direction
        val stage = chosen?.stage ?: AmdSetupStage.ACCUMULATION

        // Risk & Distribution Target levels anchored strictly beyond manipulation extreme
        val slBuffer = max(rangeSpan * 0.06, lastPrice * 0.0006)
        val (entryPx, slPx, t1Px, t2Px, t3Px, rr) = if (chosen != null && dir != null && chosen.sweepExtremePrice != null) {
            val isLong = dir == SignalDirection.LONG
            val entry = if (stage == AmdSetupStage.POC_RETEST_ENTRY || stage == AmdSetupStage.POC_RECLAIM) {
                // Enter at POC or current price when hugging POC
                if (abs(lastPrice - poc) <= pocTolerance * 1.6) lastPrice else poc
            } else {
                lastPrice
            }
            val rawSl = if (isLong) chosen.sweepExtremePrice - slBuffer else chosen.sweepExtremePrice + slBuffer
            val sl = if (isLong) min(rawSl, entry - lastPrice * 0.0012) else max(rawSl, entry + lastPrice * 0.0012)
            val risk = abs(entry - sl).coerceAtLeast(lastPrice * 0.001)
            val t1 = if (isLong) max(rangeHigh, entry + risk * 1.2) else min(rangeLow, entry - risk * 1.2)
            val t2 = if (isLong) max(rangeHigh + rangeSpan * 0.5, entry + risk * 2.0) else min(rangeLow - rangeSpan * 0.5, entry - risk * 2.0)
            val t3 = if (isLong) max(rangeHigh + rangeSpan, entry + risk * 3.0) else min(rangeLow - rangeSpan, entry - risk * 3.0)
            val rrVal = abs(t2 - entry) / risk
            SixTuple(entry, sl, t1, t2, t3, rrVal)
        } else {
            SixTuple(null, null, null, null, null, null)
        }

        val deltaLabel = when {
            !compatibility.deltaProfileEnabled -> "Delta Disabled (${segment.label})"
            !profile.isDeltaEstimated -> "True Tick Delta"
            else -> "Estimated Delta (OHLCV)"
        }

        val conviction = computeConvictionScore(
            stage = stage,
            compatibility = compatibility,
            blueprint = blueprint,
            profile = profile,
            eval = chosen,
            rr = rr
        )

        val checklist = buildChecklist(
            stage = stage,
            direction = dir,
            rangeHigh = rangeHigh,
            rangeLow = rangeLow,
            poc = poc,
            profile = profile,
            eval = chosen,
            compatibility = compatibility,
            blueprint = blueprint
        )

        val headline = buildHeadline(
            symbol = symbol,
            stage = stage,
            direction = dir,
            poc = poc,
            sweepExtreme = chosen?.sweepExtremePrice,
            compatibility = compatibility
        )

        val optSuggestion = if (dir != null && slPx != null && (segment == MarketSegment.NSE || segment == MarketSegment.BSE || segment == MarketSegment.MCX || segment == MarketSegment.CRYPTO)) {
            buildOptionSuggestion(
                symbol = symbol,
                segment = segment,
                availableInstruments = availableInstruments,
                direction = dir,
                underlyingPrice = lastPrice,
                underlyingInvalidationSl = slPx
            )
        } else {
            null
        }

        return AmdPocAnalysis(
            symbol = symbol,
            segment = segment,
            instrumentType = instrumentType,
            compatibility = compatibility,
            sessionBlueprint = blueprint,
            anchorMode = anchorMode,
            stage = stage,
            direction = dir,
            rangeStartIndex = boxStart,
            rangeEndIndex = boxEnd,
            rangeHigh = rangeHigh,
            rangeLow = rangeLow,
            profile = profile,
            sweepIndex = chosen?.sweepIndex,
            sweepExtremePrice = chosen?.sweepExtremePrice,
            sweepBarDelta = chosen?.sweepDelta,
            sweepAbsorptionConfirmed = chosen?.absorptionConfirmed == true,
            reclaimIndex = chosen?.reclaimIndex,
            reclaimDeltaConfirmed = chosen?.reclaimDeltaConfirmed == true,
            retestIndex = chosen?.retestIndex,
            retestBarDelta = chosen?.retestDelta,
            retestDeltaConfirmed = chosen?.retestDeltaConfirmed == true,
            retestDeltaVetoed = chosen?.retestDeltaVetoed == true,
            currentPrice = lastPrice,
            entryPrice = entryPx,
            stopLossPrice = slPx,
            target1Price = t1Px,
            target2Price = t2Px,
            target3Price = t3Px,
            riskRewardRatio = rr,
            convictionScore = conviction,
            deltaDataLabel = deltaLabel,
            headline = headline,
            checklist = checklist,
            optionSuggestion = optSuggestion
        )
    }

    private data class DirectionEval(
        val direction: SignalDirection,
        val stage: AmdSetupStage,
        val sweepIndex: Int,
        val sweepExtremePrice: Double,
        val sweepDelta: Double,
        val absorptionConfirmed: Boolean,
        val reclaimIndex: Int?,
        val reclaimDeltaConfirmed: Boolean,
        val retestIndex: Int?,
        val retestDelta: Double?,
        val retestDeltaConfirmed: Boolean,
        val retestDeltaVetoed: Boolean
    )

    private data class SixTuple(
        val a: Double?,
        val b: Double?,
        val c: Double?,
        val d: Double?,
        val e: Double?,
        val f: Double?
    )

    private fun resolveAccumulationRange(
        candles: List<Candle>,
        segment: MarketSegment,
        anchorMode: AmdRangeAnchorMode,
        manualStartIndex: Int?,
        manualEndIndex: Int?
    ): Pair<Int, Int> {
        val lastIdx = candles.lastIndex
        if (anchorMode == AmdRangeAnchorMode.MANUAL_RANGE && manualStartIndex != null && manualEndIndex != null) {
            val s = min(manualStartIndex, manualEndIndex).coerceIn(0, (lastIdx - 3).coerceAtLeast(0))
            val e = max(manualStartIndex, manualEndIndex).coerceIn((s + 4).coerceAtMost(lastIdx), lastIdx)
            return s to e
        }

        if (anchorMode == AmdRangeAnchorMode.SESSION_WINDOW) {
            val sessionBox = findSessionAccumulationIndices(candles, segment)
            if (sessionBox != null) return sessionBox
        }

        // AUTO_ACCUMULATION: find the tightest, cleanest consolidation window in the recent history
        // leaving 6..26 bars on the right for Manipulation -> POC Reclaim -> Retest -> Distribution.
        val n = candles.size
        val windowLen = (n / 3).coerceIn(12, 34)
        val minEnd = (windowLen - 1).coerceAtMost(lastIdx - 4)
        val maxEnd = (lastIdx - 5).coerceAtLeast(minEnd)

        var bestScore = Double.NEGATIVE_INFINITY
        var bestStart = (maxEnd - windowLen + 1).coerceAtLeast(0)
        var bestEnd = maxEnd

        val recentHigh = candles.takeLast(min(n, 60)).maxOf { it.high }
        val recentLow = candles.takeLast(min(n, 60)).minOf { it.low }
        val recentSpan = (recentHigh - recentLow).coerceAtLeast(1e-6)

        for (endIdx in minEnd..maxEnd) {
            val startIdx = (endIdx - windowLen + 1).coerceAtLeast(0)
            val slice = candles.subList(startIdx, endIdx + 1)
            val hi = slice.maxOf { it.high }
            val lo = slice.minOf { it.low }
            val span = (hi - lo).coerceAtLeast(1e-6)
            val tightness = 1.0 - (span / recentSpan).coerceIn(0.0, 1.0)

            // Check whether price actually swept outside this box afterwards (classic AMD structure)
            var sweptBelow = false
            var sweptAbove = false
            for (k in (endIdx + 1)..lastIdx) {
                if (candles[k].low < lo) sweptBelow = true
                if (candles[k].high > hi) sweptAbove = true
            }
            val sweepBonus = if (sweptBelow xor sweptAbove) 0.45 else if (sweptBelow || sweptAbove) 0.20 else 0.0
            val recencyBonus = ((endIdx - minEnd).toDouble() / (maxEnd - minEnd).coerceAtLeast(1)) * 0.25
            val score = tightness * 0.65 + sweepBonus + recencyBonus

            if (score > bestScore) {
                bestScore = score
                bestStart = startIdx
                bestEnd = endIdx
            }
        }
        return bestStart to bestEnd
    }

    private fun findSessionAccumulationIndices(
        candles: List<Candle>,
        segment: MarketSegment
    ): Pair<Int, Int>? {
        val (accStart, accEnd) = when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> LocalTime.of(9, 15) to LocalTime.of(10, 15)
            MarketSegment.MCX -> LocalTime.of(9, 0) to LocalTime.of(17, 0)
            MarketSegment.CRYPTO, MarketSegment.FOREX -> LocalTime.of(5, 30) to LocalTime.of(12, 30)
            MarketSegment.US_STOCK -> LocalTime.of(19, 0) to LocalTime.of(20, 0)
        }
        val latestDay = candles.last().timestamp.atZone(IST).toLocalDate()
        val matching = candles.indices.filter { idx ->
            val z = candles[idx].timestamp.atZone(IST)
            val t = z.toLocalTime()
            (z.toLocalDate() == latestDay || z.toLocalDate() == latestDay.minusDays(1)) &&
                !t.isBefore(accStart) && t.isBefore(accEnd)
        }
        if (matching.size < 5) return null
        val s = matching.first()
        val e = matching.last().coerceAtMost((candles.lastIndex - 2).coerceAtLeast(s + 3))
        return if (e > s + 2) s to e else null
    }

    private fun evaluateDirectionAfterBox(
        candles: List<Candle>,
        postStart: Int,
        rangeHigh: Double,
        rangeLow: Double,
        poc: Double,
        pocTolerance: Double,
        sweepMargin: Double,
        avgBarVol: Double,
        deltaEnabled: Boolean,
        enableDeltaVeto: Boolean,
        bullish: Boolean
    ): DirectionEval? {
        if (postStart > candles.lastIndex) return null

        // Step 1: Locate strongest Manipulation Sweep outside the accumulation box
        var sweepIdx: Int? = null
        var sweepExtreme = if (bullish) Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY

        for (i in postStart..candles.lastIndex) {
            val c = candles[i]
            if (bullish) {
                if (c.low < rangeLow - sweepMargin && c.low < sweepExtreme) {
                    sweepExtreme = c.low
                    sweepIdx = i
                }
            } else {
                if (c.high > rangeHigh + sweepMargin && c.high > sweepExtreme) {
                    sweepExtreme = c.high
                    sweepIdx = i
                }
            }
        }
        val sIdx = sweepIdx ?: return null
        val sweepCandle = candles[sIdx]
        val sweepDelta = barDelta(sweepCandle, deltaEnabled)

        // Absorption check on sweep: aggressive panic delta opposing our true direction, yet candle closes off extreme or next bar snaps back
        val sweepRange = (sweepCandle.high - sweepCandle.low).coerceAtLeast(1e-6)
        val rejectionWick = if (bullish) {
            (min(sweepCandle.open, sweepCandle.close) - sweepCandle.low) / sweepRange >= 0.30 ||
                sweepCandle.close >= rangeLow - sweepMargin
        } else {
            (sweepCandle.high - max(sweepCandle.open, sweepCandle.close)) / sweepRange >= 0.30 ||
                sweepCandle.close <= rangeHigh + sweepMargin
        }
        val nextBarSnap = candles.getOrNull(sIdx + 1)?.let { nxt ->
            if (bullish) nxt.close > sweepCandle.close else nxt.close < sweepCandle.close
        } ?: false
        val absorptionConfirmed = (rejectionWick || nextBarSnap) && (
            !deltaEnabled ||
                (if (bullish) (sweepDelta <= 0.0 || sweepCandle.close > sweepCandle.open) else (sweepDelta >= 0.0 || sweepCandle.close < sweepCandle.open))
            )

        // Step 2: Watch for POC Reclaim after the sweep
        var reclaimIdx: Int? = null
        var reclaimDeltaOk = false
        for (i in sIdx..candles.lastIndex) {
            val c = candles[i]
            val reclaimed = if (bullish) c.close > poc + pocTolerance * 0.25 else c.close < poc - pocTolerance * 0.25
            if (reclaimed) {
                reclaimIdx = i
                val d = barDelta(c, deltaEnabled)
                reclaimDeltaOk = !deltaEnabled || (if (bullish) d >= 0.0 else d <= 0.0)
                break
            }
        }

        if (reclaimIdx == null) {
            return DirectionEval(
                direction = if (bullish) SignalDirection.LONG else SignalDirection.SHORT,
                stage = AmdSetupStage.MANIPULATION_SWEEP,
                sweepIndex = sIdx,
                sweepExtremePrice = sweepExtreme,
                sweepDelta = sweepDelta,
                absorptionConfirmed = absorptionConfirmed,
                reclaimIndex = null,
                reclaimDeltaConfirmed = false,
                retestIndex = null,
                retestDelta = null,
                retestDeltaConfirmed = false,
                retestDeltaVetoed = false
            )
        }

        // Step 3: Look for POC Retest after reclaim (pullback touching POC band and holding)
        var retestIdx: Int? = null
        var retestDelta: Double? = null
        var retestDeltaOk = false
        var retestVetoed = false

        for (i in (reclaimIdx + 1)..candles.lastIndex) {
            val c = candles[i]
            val touchedPoc = if (bullish) {
                c.low <= poc + pocTolerance && c.low >= sweepExtreme
            } else {
                c.high >= poc - pocTolerance && c.high <= sweepExtreme
            }
            if (touchedPoc) {
                val d = barDelta(c, deltaEnabled)
                val slicedThrough = if (bullish) c.close < poc - pocTolerance * 1.1 else c.close > poc + pocTolerance * 1.1
                val strongOpposingDelta = deltaEnabled && abs(d) >= avgBarVol * 0.28 &&
                    (if (bullish) d < 0.0 else d > 0.0)

                if (slicedThrough && strongOpposingDelta && enableDeltaVeto) {
                    retestIdx = i
                    retestDelta = d
                    retestDeltaOk = false
                    retestVetoed = true
                } else if (if (bullish) c.close >= poc - pocTolerance * 0.35 else c.close <= poc + pocTolerance * 0.35) {
                    retestIdx = i
                    retestDelta = d
                    // Confirming retest delta: positive flip OR drying opposing delta
                    retestDeltaOk = !deltaEnabled ||
                        (if (bullish) d >= -avgBarVol * 0.12 else d <= avgBarVol * 0.12)
                    retestVetoed = false
                }
            }
        }

        val lastClose = candles.last().close
        val breachedInvalidation = if (bullish) lastClose < sweepExtreme else lastClose > sweepExtreme
        if (breachedInvalidation || retestVetoed) {
            return DirectionEval(
                direction = if (bullish) SignalDirection.LONG else SignalDirection.SHORT,
                stage = AmdSetupStage.INVALIDATED_DELTA_VETO,
                sweepIndex = sIdx,
                sweepExtremePrice = sweepExtreme,
                sweepDelta = sweepDelta,
                absorptionConfirmed = absorptionConfirmed,
                reclaimIndex = reclaimIdx,
                reclaimDeltaConfirmed = reclaimDeltaOk,
                retestIndex = retestIdx,
                retestDelta = retestDelta,
                retestDeltaConfirmed = false,
                retestDeltaVetoed = true
            )
        }

        // Step 4: Determine whether we are at POC Retest Entry or already expanding in Distribution
        val expandedPastBox = if (bullish) lastClose > rangeHigh else lastClose < rangeLow
        val stage = when {
            retestIdx != null && expandedPastBox -> AmdSetupStage.DISTRIBUTION
            retestIdx != null -> AmdSetupStage.POC_RETEST_ENTRY
            expandedPastBox -> AmdSetupStage.DISTRIBUTION
            else -> AmdSetupStage.POC_RECLAIM
        }

        return DirectionEval(
            direction = if (bullish) SignalDirection.LONG else SignalDirection.SHORT,
            stage = stage,
            sweepIndex = sIdx,
            sweepExtremePrice = sweepExtreme,
            sweepDelta = sweepDelta,
            absorptionConfirmed = absorptionConfirmed,
            reclaimIndex = reclaimIdx,
            reclaimDeltaConfirmed = reclaimDeltaOk,
            retestIndex = retestIdx,
            retestDelta = retestDelta,
            retestDeltaConfirmed = retestDeltaOk,
            retestDeltaVetoed = false
        )
    }

    private fun pickStrongerDirection(bull: DirectionEval?, bear: DirectionEval?): DirectionEval? {
        if (bull == null) return bear
        if (bear == null) return bull
        fun priority(e: DirectionEval): Int = when (e.stage) {
            AmdSetupStage.POC_RETEST_ENTRY -> 50 + if (e.retestDeltaConfirmed) 10 else 0
            AmdSetupStage.DISTRIBUTION -> 42 + if (e.retestIndex != null) 8 else 0
            AmdSetupStage.POC_RECLAIM -> 35 + if (e.reclaimDeltaConfirmed) 5 else 0
            AmdSetupStage.MANIPULATION_SWEEP -> 25 + if (e.absorptionConfirmed) 5 else 0
            AmdSetupStage.INVALIDATED_DELTA_VETO -> 10
            else -> 0
        } + (e.retestIndex ?: e.reclaimIndex ?: e.sweepIndex) / 10
        return if (priority(bull) >= priority(bear)) bull else bear
    }

    private fun barDelta(candle: Candle, deltaEnabled: Boolean): Double {
        if (!deltaEnabled) return 0.0
        return candle.delta ?: estimateCandleDelta(candle, candle.volume.coerceAtLeast(1.0))
    }

    private fun estimateCandleDelta(candle: Candle, vol: Double): Double {
        val range = candle.high - candle.low
        if (range <= 1e-9 || vol <= 0.0) return 0.0
        val ratio = ((candle.close - candle.open) / range).coerceIn(-1.0, 1.0)
        return vol * ratio
    }

    private fun computeConvictionScore(
        stage: AmdSetupStage,
        compatibility: AmdSegmentCompatibility,
        blueprint: AmdSessionBlueprint,
        profile: AmdFrvpProfile,
        eval: DirectionEval?,
        rr: Double?
    ): Int {
        if (stage == AmdSetupStage.NO_RANGE || stage == AmdSetupStage.INVALIDATED_DELTA_VETO) return 15
        var score = when (stage) {
            AmdSetupStage.POC_RETEST_ENTRY -> 68
            AmdSetupStage.DISTRIBUTION -> 62
            AmdSetupStage.POC_RECLAIM -> 54
            AmdSetupStage.MANIPULATION_SWEEP -> 42
            AmdSetupStage.ACCUMULATION -> 32
            else -> 15
        }
        if (eval?.absorptionConfirmed == true) score += 8
        if (eval?.reclaimDeltaConfirmed == true) score += 6
        if (eval?.retestDeltaConfirmed == true) score += 10
        if (!profile.isDeltaEstimated && compatibility.deltaProfileEnabled) score += 6
        if (blueprint.inManipulationWindow) score += 5
        if (rr != null && rr >= 2.0) score += 5
        if (blueprint.isWeekendCryptoFilterActive) score -= 14
        if (!compatibility.directChartingWorks) score -= 20
        return score.coerceIn(10, 96)
    }

    private fun buildChecklist(
        stage: AmdSetupStage,
        direction: SignalDirection?,
        rangeHigh: Double,
        rangeLow: Double,
        poc: Double,
        profile: AmdFrvpProfile,
        eval: DirectionEval?,
        compatibility: AmdSegmentCompatibility,
        blueprint: AmdSessionBlueprint
    ): List<String> {
        val list = mutableListOf<String>()
        list += "Accumulation Box: ${fmt(rangeLow)} – ${fmt(rangeHigh)} • POC ${fmt(poc)} (VA ${fmt(profile.valueAreaLow)}–${fmt(profile.valueAreaHigh)})"
        if (eval != null) {
            val sideText = if (direction == SignalDirection.LONG) "below box low" else "above box high"
            val absLabel = if (eval.absorptionConfirmed) "Absorption Confirmed" else "Wick Sweep Logged"
            list += "Manipulation: Swept $sideText to ${fmt(eval.sweepExtremePrice)} ($absLabel)"
            if (eval.reclaimIndex != null) {
                list += "POC Reclaim: Price reclaimed ${fmt(poc)} (${if (eval.reclaimDeltaConfirmed) "Delta aligned" else "Price reclaim"})"
            } else {
                list += "POC Reclaim: Waiting for decisive close back through ${fmt(poc)}"
            }
            when {
                eval.retestDeltaVetoed -> list += "POC Retest VETO: Heavy opposing delta sliced straight through POC — skip setup."
                eval.retestIndex != null -> list += "POC Retest: Held ${fmt(poc)} (${if (eval.retestDeltaConfirmed) "Opposing delta dried up / flipped" else "Price reaction confirmed"})"
                else -> list += "POC Retest: Wait for pullback into ${fmt(poc)} before entry."
            }
        } else {
            list += "Manipulation: Waiting for liquidity sweep outside ${fmt(rangeLow)} / ${fmt(rangeHigh)}."
        }
        if (blueprint.isWeekendCryptoFilterActive) {
            list += "Weekend Crypto Filter: Halve position size (0.5×) due to thin order books."
        }
        if (compatibility.warningBanner != null) {
            list += compatibility.warningBanner
        }
        return list
    }

    private fun buildHeadline(
        symbol: String,
        stage: AmdSetupStage,
        direction: SignalDirection?,
        poc: Double,
        sweepExtreme: Double?,
        compatibility: AmdSegmentCompatibility
    ): String {
        if (!compatibility.directChartingWorks && compatibility.recommendedChartSymbol != null) {
            return "Switch to ${compatibility.recommendedChartSymbol} for true exchange FRVP & Delta"
        }
        val dirWord = when (direction) {
            SignalDirection.LONG -> "Bullish"
            SignalDirection.SHORT -> "Bearish"
            null -> "Neutral"
        }
        return when (stage) {
            AmdSetupStage.POC_RETEST_ENTRY -> "$dirWord POC Retest Entry live near ${fmt(poc)} • SL beyond ${fmt(sweepExtreme ?: poc)}"
            AmdSetupStage.DISTRIBUTION -> "$dirWord Distribution expansion underway from POC ${fmt(poc)}"
            AmdSetupStage.POC_RECLAIM -> "$dirWord POC Reclaim at ${fmt(poc)} — wait for pullback retest"
            AmdSetupStage.MANIPULATION_SWEEP -> "$dirWord liquidity sweep at ${fmt(sweepExtreme ?: poc)} — watch for POC reclaim"
            AmdSetupStage.INVALIDATED_DELTA_VETO -> "Setup vetoed: opposing delta sliced through POC ${fmt(poc)}"
            AmdSetupStage.ACCUMULATION -> "$symbol consolidating in Accumulation box • POC anchored at ${fmt(poc)}"
            AmdSetupStage.NO_RANGE -> "Building initial candles for $symbol AMD + FRVP model"
        }
    }

    private fun buildOptionSuggestion(
        symbol: String,
        segment: MarketSegment,
        availableInstruments: List<Instrument>,
        direction: SignalDirection,
        underlyingPrice: Double,
        underlyingInvalidationSl: Double
    ): AmdOptionExecutionSuggestion? {
        if (underlyingPrice <= 0.0) return null
        val clean = symbol.trim().uppercase()
        val futSymbol = resolveUnderlyingFuturesSymbol(clean, segment, availableInstruments) ?: clean
        val step = when {
            clean.contains("BANKNIFTY") -> 100
            clean.contains("SENSEX") -> 100
            clean.contains("NIFTY") -> 50
            clean.contains("CRUDE") -> 100
            clean.contains("GOLD") -> 500
            clean.contains("BTC") -> 1000
            clean.contains("ETH") -> 50
            underlyingPrice >= 5000 -> 100
            underlyingPrice >= 1000 -> 20
            else -> 10
        }
        val atm = ((underlyingPrice / step).roundToInt() * step).coerceAtLeast(step)
        val isCall = direction == SignalDirection.LONG
        val optType = if (isCall) "CE" else "PE"
        val itm1 = if (isCall) (atm - step).coerceAtLeast(step) else atm + step
        val root = when {
            clean.contains("BANKNIFTY") -> "BANKNIFTY"
            clean.contains("NIFTY") -> "NIFTY"
            clean.contains("SENSEX") -> "SENSEX"
            clean.contains("CRUDE") -> "CRUDEOIL"
            clean.contains("GOLD") -> "GOLD"
            clean.contains("BTC") -> "BTC"
            clean.contains("ETH") -> "ETH"
            else -> clean.removeSuffix("FUT")
        }
        return AmdOptionExecutionSuggestion(
            underlyingFuturesSymbol = futSymbol,
            optionType = optType,
            atmStrike = atm,
            itm1Strike = itm1,
            atmContractLabel = "$root $atm $optType (ATM)",
            itm1ContractLabel = "$root $itm1 $optType (1-ITM)",
            underlyingInvalidationSl = underlyingInvalidationSl,
            note = "Exit option if underlying $futSymbol breaks ${fmt(underlyingInvalidationSl)} (never random option % SL)."
        )
    }

    private fun expandValueArea(
        weights: DoubleArray,
        pocIdx: Int,
        targetWeight: Double
    ): Set<Int> {
        val selected = linkedSetOf(pocIdx)
        var acc = weights[pocIdx]
        var low = pocIdx - 1
        var high = pocIdx + 1
        while (acc < targetWeight && (low >= 0 || high < weights.size)) {
            val lw = if (low >= 0) weights[low] else -1.0
            val hw = if (high < weights.size) weights[high] else -1.0
            if (hw >= lw) {
                if (high < weights.size) {
                    selected += high
                    acc += weights[high]
                    high++
                }
            } else {
                if (low >= 0) {
                    selected += low
                    acc += weights[low]
                    low--
                }
            }
        }
        return selected
    }

    private fun fmt(v: Double): String = when {
        abs(v) >= 1000 -> BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toPlainString()
        abs(v) >= 1 -> BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toPlainString()
        else -> BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).toPlainString()
    }
}

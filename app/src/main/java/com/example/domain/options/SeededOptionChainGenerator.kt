package com.example.domain.options

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Pure-Kotlin deterministic seeded sample option chain & analytics generator used ONLY as a
 * clearly labeled fallback when Angel One live option chain data is disconnected or unavailable.
 *
 * UI screens MUST display a prominent `"Connect Angel One to load live chain"` banner whenever
 * data from this generator is rendered.
 */
object SeededOptionChainGenerator {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val EXPIRY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("ddMMMyyyy", Locale.US)

    private data class UnderlyingSpec(
        val spot: Double,
        val step: Double,
        val lotSize: Int,
        val exchange: String,
        val segment: MarketSegment,
        val baseIv: Double
    )

    /**
     * The lot size [IndexLotSize] holds for an index this generator simulates.
     *
     * Reading it rather than repeating it is the point: the literals that used to sit in the specs
     * below were NIFTY 75, FINNIFTY 65 and SENSEX 20, each one an exchange re-cut out of date, and
     * a seeded chain whose lots are wrong sizes every paper trade taken against it wrongly.
     */
    private fun indexLot(name: String): Int = IndexLotSize.lotSizesByIndex.getValue(name)

    private fun specFor(underlying: String): UnderlyingSpec = when (underlying.uppercase(Locale.US)) {
        "NIFTY" -> UnderlyingSpec(24_350.0, 50.0, indexLot("NIFTY"), "NFO", MarketSegment.NSE, 0.145)
        "BANKNIFTY" -> UnderlyingSpec(52_100.0, 100.0, indexLot("BANKNIFTY"), "NFO", MarketSegment.NSE, 0.165)
        "FINNIFTY" -> UnderlyingSpec(24_150.0, 50.0, indexLot("FINNIFTY"), "NFO", MarketSegment.NSE, 0.155)
        "MIDCPNIFTY" -> UnderlyingSpec(12_850.0, 25.0, indexLot("MIDCPNIFTY"), "NFO", MarketSegment.NSE, 0.175)
        "SENSEX" -> UnderlyingSpec(80_100.0, 100.0, indexLot("SENSEX"), "BFO", MarketSegment.BSE, 0.142)
        "BANKEX" -> UnderlyingSpec(59_200.0, 100.0, indexLot("BANKEX"), "BFO", MarketSegment.BSE, 0.160)
        // Strike step and lot size read from the broker's scrip master; the level is the midpoint
        // of the listed strike range, which is the best proxy for spot available offline. Without
        // these two the `else` branch below gave both a 1,500 level on 20-point strikes, which for
        // an index trading in the tens of thousands is not a thin simulation but a wrong one.
        "NIFTYNXT50" -> UnderlyingSpec(70_000.0, 100.0, indexLot("NIFTYNXT50"), "NFO", MarketSegment.NSE, 0.170)
        "SENSEX50" -> UnderlyingSpec(25_375.0, 50.0, indexLot("SENSEX50"), "BFO", MarketSegment.BSE, 0.150)
        "RELIANCE" -> UnderlyingSpec(1_315.0, 20.0, 500, "NFO", MarketSegment.NSE, 0.22)
        "HDFCBANK" -> UnderlyingSpec(1_740.0, 20.0, 550, "NFO", MarketSegment.NSE, 0.19)
        "INFY" -> UnderlyingSpec(1_860.0, 20.0, 400, "NFO", MarketSegment.NSE, 0.24)
        "TCS" -> UnderlyingSpec(4_120.0, 50.0, 175, "NFO", MarketSegment.NSE, 0.21)
        "SBIN" -> UnderlyingSpec(840.0, 10.0, 750, "NFO", MarketSegment.NSE, 0.26)
        "ICICIBANK" -> UnderlyingSpec(1_290.0, 20.0, 700, "NFO", MarketSegment.NSE, 0.20)
        "CRUDEOIL" -> UnderlyingSpec(5_950.0, 50.0, indexLot("CRUDEOIL"), "MCX", MarketSegment.MCX, 0.31)
        "NATURALGAS" -> UnderlyingSpec(245.0, 5.0, 1250, "MCX", MarketSegment.MCX, 0.42)
        "GOLD" -> UnderlyingSpec(76_800.0, 100.0, 100, "MCX", MarketSegment.MCX, 0.14)
        "SILVER" -> UnderlyingSpec(91_500.0, 250.0, 30, "MCX", MarketSegment.MCX, 0.23)
        else -> UnderlyingSpec(1_500.0, 20.0, 250, "NFO", MarketSegment.NSE, 0.24)
    }

    /**
     * Generates a seeded sample [OptionChainSnapshot] containing exactly [strikeCount] strikes
     * (`32`, `64`, or `128`) centered around the ATM strike.
     */
    fun generateChain(
        underlying: String,
        requestedExpiry: String? = null,
        strikeCount: Int = 32,
        nowMillis: Long = System.currentTimeMillis()
    ): OptionChainSnapshot {
        val cleanUnderlying = underlying.trim().uppercase(Locale.US).ifBlank { "NIFTY" }
        val spec = specFor(cleanUnderlying)
        val count = strikeCount.coerceIn(8, 128)
        val expiries = upcomingExpiries(nowMillis)
        val activeExpiry = requestedExpiry?.takeIf { it in expiries } ?: expiries.first()
        val tYears = OptionGreeksCalculator.parseExpiryToYears(activeExpiry, nowMillis)

        val atmDouble = ((spec.spot / spec.step).roundToLong() * spec.step).coerceAtLeast(spec.step)
        val halfDown = (count - 1) / 2
        val startStrike = (atmDouble - halfDown * spec.step).coerceAtLeast(spec.step)

        val rows = ArrayList<OptionChainRow>(count)
        var totalCallOi = 0L
        var totalPutOi = 0L

        for (i in 0 until count) {
            val strikeD = startStrike + i * spec.step
            val strikeBd = BigDecimal.valueOf(strikeD).setScale(2, RoundingMode.HALF_UP)
            val isAtm = abs(strikeD - atmDouble) < spec.step * 0.5
            val distanceSteps = (strikeD - atmDouble) / spec.step
            // Subtle volatility smile (higher IV for far OTM puts & calls)
            val smileIv = (spec.baseIv + 0.0022 * abs(distanceSteps) + if (distanceSteps < 0) 0.008 else 0.0)
                .coerceIn(0.08, 1.25)

            val cePrice = max(0.05, OptionGreeksCalculator.blackScholesPrice(spec.spot, strikeD, tYears, 0.065, smileIv, true))
            val pePrice = max(0.05, OptionGreeksCalculator.blackScholesPrice(spec.spot, strikeD, tYears, 0.065, smileIv, false))

            val ceGreeks = OptionGreeksCalculator.blackScholesGreeks(spec.spot, strikeD, tYears, 0.065, smileIv, true)
            val peGreeks = OptionGreeksCalculator.blackScholesGreeks(spec.spot, strikeD, tYears, 0.065, smileIv, false)

            // Bell-shaped OI centered slightly OTM (Call writing above spot, Put writing below spot)
            val callOi = (4_200_000.0 * exp(-0.045 * (distanceSteps - 2.0) * (distanceSteps - 2.0)) + 25_000.0).roundToLong()
            val putOi = (4_600_000.0 * exp(-0.045 * (distanceSteps + 2.0) * (distanceSteps + 2.0)) + 25_000.0).roundToLong()
            val callVol = (callOi * (0.38 + 0.12 * abs(sin(i + 1.0)))).roundToLong()
            val putVol = (putOi * (0.36 + 0.12 * abs(sin(i + 2.0)))).roundToLong()

            totalCallOi += callOi
            totalPutOi += putOi

            val strikeStr = strikeBd.stripTrailingZeros().toPlainString()
            val callQuote = OptionLegQuote(
                symbol = "$cleanUnderlying$activeExpiry${strikeStr}CE",
                tradingSymbol = "$cleanUnderlying$activeExpiry${strikeStr}CE",
                exchange = spec.exchange,
                symbolToken = "SEED_CE_${cleanUnderlying}_$i",
                exchangeTypeCode = 2,
                segment = spec.segment,
                lotSize = spec.lotSize,
                tickSize = BigDecimal("0.05"),
                strikePrice = strikeBd,
                optionType = OptionType.CE,
                expiryLabel = activeExpiry,
                ltp = BigDecimal.valueOf(cePrice).setScale(2, RoundingMode.HALF_UP),
                netChange = BigDecimal.valueOf(cePrice * 0.03 * sin(i.toDouble() + 0.5)).setScale(2, RoundingMode.HALF_UP),
                changePercent = BigDecimal.valueOf(3.0 * sin(i.toDouble() + 0.5)).setScale(2, RoundingMode.HALF_UP),
                openInterest = callOi,
                oiChange = (callOi * 0.08 * sin(i.toDouble() + 1.2)).roundToLong(),
                volume = callVol,
                greeks = ceGreeks
            )
            val putQuote = OptionLegQuote(
                symbol = "$cleanUnderlying$activeExpiry${strikeStr}PE",
                tradingSymbol = "$cleanUnderlying$activeExpiry${strikeStr}PE",
                exchange = spec.exchange,
                symbolToken = "SEED_PE_${cleanUnderlying}_$i",
                exchangeTypeCode = 2,
                segment = spec.segment,
                lotSize = spec.lotSize,
                tickSize = BigDecimal("0.05"),
                strikePrice = strikeBd,
                optionType = OptionType.PE,
                expiryLabel = activeExpiry,
                ltp = BigDecimal.valueOf(pePrice).setScale(2, RoundingMode.HALF_UP),
                netChange = BigDecimal.valueOf(pePrice * 0.03 * sin(i.toDouble() + 2.1)).setScale(2, RoundingMode.HALF_UP),
                changePercent = BigDecimal.valueOf(3.0 * sin(i.toDouble() + 2.1)).setScale(2, RoundingMode.HALF_UP),
                openInterest = putOi,
                oiChange = (putOi * 0.08 * sin(i.toDouble() + 2.4)).roundToLong(),
                volume = putVol,
                greeks = peGreeks
            )

            rows += OptionChainRow(
                strikePrice = strikeBd,
                isAtm = isAtm,
                call = callQuote,
                put = putQuote
            )
        }

        val atmRow = rows.firstOrNull { it.isAtm } ?: rows[rows.size / 2]
        val pcr = if (totalCallOi > 0L) totalPutOi.toDouble() / totalCallOi.toDouble() else 1.0
        val maxPain = OptionGreeksCalculator.computeMaxPain(rows)

        return OptionChainSnapshot(
            underlying = cleanUnderlying,
            exchange = spec.exchange,
            spotPrice = BigDecimal.valueOf(spec.spot).setScale(2, RoundingMode.HALF_UP),
            spotChange = BigDecimal.valueOf(spec.spot * 0.0042).setScale(2, RoundingMode.HALF_UP),
            spotChangePercent = BigDecimal("0.42"),
            expiry = activeExpiry,
            availableExpiries = expiries,
            rows = rows,
            atmStrike = atmRow.strikePrice,
            totalCallOi = totalCallOi,
            totalPutOi = totalPutOi,
            pcr = pcr,
            maxPainStrike = maxPain,
            atmIvPercent = atmRow.call?.greeks?.ivPercent,
            greeksSourceLabel = "Seeded Sample (Connect Angel One for Live)",
            updatedAtMillis = nowMillis
        )
    }

    /**
     * Generates seeded intraday ATM Straddle premium trajectory (09:15 IST -> current slot)
     * for display when Angel One live intraday history is unavailable.
     */
    fun generateSeededStraddleSeries(snapshot: OptionChainSnapshot, pointsCount: Int = 18): List<StraddlePoint> {
        val current = OptionsAnalyticsCalculator.straddlePointFromSnapshot(snapshot) ?: return emptyList()
        val basePremium = current.combinedPremium.toDouble().coerceAtLeast(10.0)
        val today = LocalDate.now(IST)
        val openMillis = today.atTime(9, 15).atZone(IST).toInstant().toEpochMilli()

        return (0 until pointsCount).map { i ->
            val ts = openMillis + i * 15L * 60_000L
            val decay = 1.04 - (i.toDouble() / pointsCount.coerceAtLeast(1)) * 0.05
            val wave = 1.0 + 0.025 * sin(i * 0.65)
            val prem = (basePremium * decay * wave).coerceAtLeast(1.0)
            val ceShare = (prem * 0.51).let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
            val peShare = (prem * 0.49).let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
            StraddlePoint(
                timestampMillis = ts,
                timeLabel = OptionsAnalyticsCalculator.formatIstTime(ts),
                atmStrike = current.atmStrike,
                ceLtp = ceShare,
                peLtp = peShare,
                combinedPremium = ceShare.add(peShare)
            )
        }
    }

    /**
     * Generates seeded intraday Put-Call Ratio trajectory for display when Angel One live intraday
     * snapshots have not yet accumulated.
     */
    fun generateSeededPcrSeries(snapshot: OptionChainSnapshot, pointsCount: Int = 18): List<PcrPoint> {
        val basePcr = snapshot.pcr.coerceIn(0.45, 1.85)
        val today = LocalDate.now(IST)
        val openMillis = today.atTime(9, 15).atZone(IST).toInstant().toEpochMilli()

        return (0 until pointsCount).map { i ->
            val ts = openMillis + i * 15L * 60_000L
            val drift = (i.toDouble() / pointsCount.coerceAtLeast(1) - 0.5) * 0.14
            val wave = 0.06 * sin(i * 0.75)
            val pcr = (basePcr + drift + wave).coerceIn(0.35, 2.2)
            val callOi = snapshot.totalCallOi.coerceAtLeast(1_000_000L)
            val putOi = (callOi * pcr).roundToLong()
            PcrPoint(
                timestampMillis = ts,
                timeLabel = OptionsAnalyticsCalculator.formatIstTime(ts),
                totalCallOi = callOi,
                totalPutOi = putOi,
                pcr = pcr
            )
        }
    }

    /**
     * Produces the past 6 historical weekly expiries for the Phase 5.4 Expired Options Backtest stub.
     */
    fun historicalExpiries(underlying: String, nowMillis: Long = System.currentTimeMillis()): List<HistoricalExpiryPreset> {
        val clean = underlying.trim().uppercase(Locale.US).ifBlank { "NIFTY" }
        val spec = specFor(clean)
        val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(IST).toLocalDate()
        var thursday = today.with(TemporalAdjusters.previous(DayOfWeek.THURSDAY))
        val offsets = listOf(-0.018, 0.014, -0.009, 0.024, -0.026, 0.011)

        return offsets.mapIndexed { idx, movePct ->
            val expDate = thursday.minusWeeks(idx.toLong())
            val entrySpotD = spec.spot * (1.0 - (idx + 1) * 0.004)
            val settleSpotD = entrySpotD * (1.0 + movePct)
            val atmD = ((entrySpotD / spec.step).roundToLong() * spec.step).coerceAtLeast(spec.step)
            HistoricalExpiryPreset(
                underlying = clean,
                expiryLabel = EXPIRY_FMT.format(expDate).uppercase(Locale.US),
                settlementDateIso = expDate.toString(),
                entrySpot = BigDecimal.valueOf(entrySpotD).setScale(2, RoundingMode.HALF_UP),
                settlementSpot = BigDecimal.valueOf(settleSpotD).setScale(2, RoundingMode.HALF_UP),
                atmStrike = BigDecimal.valueOf(atmD).setScale(2, RoundingMode.HALF_UP),
                strikeStep = BigDecimal.valueOf(spec.step).setScale(2, RoundingMode.HALF_UP),
                lotSize = spec.lotSize
            )
        }
    }

    private fun upcomingExpiries(nowMillis: Long): List<String> {
        val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(IST).toLocalDate()
        var thursday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.THURSDAY))
        return (0 until 5).map { idx ->
            val d = thursday.plusWeeks(idx.toLong())
            EXPIRY_FMT.format(d).uppercase(Locale.US)
        }
    }
}

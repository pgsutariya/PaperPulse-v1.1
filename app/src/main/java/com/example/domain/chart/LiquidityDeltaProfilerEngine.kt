package com.example.domain.chart

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.Timeframe
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Market class selection matching Pine Script v6 `marketInput`.
 */
enum class LiquidityProfilerMarket(val label: String, val shortLabel: String) {
    AUTO("Auto", "Auto"),
    INDIA_INDEX("India Index (F&O)", "India Index"),
    INDIA_STOCK("India Stock (NSE/BSE)", "India Stock"),
    MCX_COMMODITY("MCX Commodity", "MCX"),
    CRYPTO("Crypto (24/7)", "Crypto 24/7"),
    FOREX("Forex", "Forex")
}

/**
 * Trading style selection matching Pine Script v6 `styleInput`.
 */
enum class LiquidityProfilerStyle(val label: String, val shortLabel: String) {
    AUTO("Auto", "Auto"),
    SCALP_SNIPER("Scalp / Sniper (1m-5m)", "Scalp (1m-5m)"),
    INTRADAY("Intraday (15m-1H)", "Intraday (15m-1H)"),
    SWING("Swing (4H-1D)", "Swing (4H-1D)")
}

/**
 * Higher-Timeframe (HTF) overlay timeframe selection matching Pine Script v6 `htfInput`.
 */
enum class LiquidityHtfOption(val label: String, val timeframe: Timeframe?) {
    AUTO("Auto", null),
    M15("15M", Timeframe.M15),
    H1("1H", Timeframe.H1),
    H4("4H", Timeframe.H4),
    D1("1D", Timeframe.D1)
}

/**
 * Sweep reversal classification matching Pine Script v6 (`REJ`, `EXH`, `ABS`).
 */
enum class LiquiditySweepKind(val code: String, val label: String) {
    REJ("REJ", "Rejection"),
    EXH("EXH", "Exhaustion"),
    ABS("ABS", "Absorption")
}

/**
 * Configurable inputs for **Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay
 * [India/MCX/Crypto/Forex] v6** across all 6 Pine Script input groups.
 */
data class LiquidityDeltaProfilerConfig(
    // 1. Universal Auto-Adaptation
    val market: LiquidityProfilerMarket = LiquidityProfilerMarket.AUTO,
    val mode: LiquidityProfilerStyle = LiquidityProfilerStyle.AUTO,
    val useSessionFilter: Boolean = true,
    // 2. Higher-Timeframe (HTF) Liquidity Overlay
    val showHtf: Boolean = true,
    val htfOnly: Boolean = false,
    val htfOption: LiquidityHtfOption = LiquidityHtfOption.AUTO,
    val htfSwingLen: Int = 8,
    val htfMaxZones: Int = 4,
    // 3. Current-TF Liquidity & Delta Engine
    val autoTune: Boolean = true,
    val manualMinHealth: Int = 68,
    val useVwapFilter: Boolean = true,
    // 4. Entry, Trailing SL & Multi-Target Levels
    val showLevels: Boolean = true,
    val autoTrailBe: Boolean = true,
    val useAutoRr: Boolean = true,
    val manualTp1: Double = 1.0,
    val manualTp2: Double = 2.0,
    val manualTp3: Double = 3.0,
    // 5. Universal Risk & Position Size Calculator
    val riskCapital: Double = 5_000.0,
    val optionDelta: Double = 0.50,
    val strikeOffset: Int = 0,
    val customLotSize: Int = 0,
    // 6. Visuals & Dashboard
    val showDashboard: Boolean = true
)

/**
 * One BSL (Resistance) or SSL (Support) liquidity zone box — either Current-TF (LTF) or Higher-TF (HTF).
 */
data class LiquidityProfilerZone(
    val id: String,
    val isBsl: Boolean,
    val isHtf: Boolean,
    val htfLabel: String,
    val startIndex: Int,
    val endIndex: Int,
    val top: Double,
    val bottom: Double,
    val healthPercent: Double,
    val isSwept: Boolean
) {
    val labelText: String
        get() = if (isHtf) {
            if (isSwept) "HTF $htfLabel SWEPT"
            else if (isBsl) "HTF $htfLabel BSL"
            else "HTF $htfLabel SSL"
        } else {
            if (isSwept) {
                "SWEPT"
            } else {
                val prefix = if (isBsl) "BSL" else "SSL"
                "$prefix ${healthPercent.roundToInt()}%"
            }
        }
}

/**
 * One sweep reversal signal (`BUY CE/PE` for India F&O & MCX, `LONG/SHORT` for Stocks/Crypto/Forex),
 * tagged with `+HTF` when confluent with an active Higher-Timeframe liquidity zone.
 */
data class LiquidityProfilerSignal(
    val index: Int,
    val direction: SignalDirection,
    val sweepKind: LiquiditySweepKind,
    val isHtfConfluent: Boolean,
    val usesOptionLabels: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val markerPrice: Double
) {
    val typeSuffix: String
        get() = if (isHtfConfluent) "${sweepKind.code}+HTF" else sweepKind.code

    val tagText: String
        get() = if (usesOptionLabels) {
            if (direction == SignalDirection.LONG) "BUY CE [$typeSuffix]" else "BUY PE [$typeSuffix]"
        } else {
            if (direction == SignalDirection.LONG) "LONG [$typeSuffix]" else "SHORT [$typeSuffix]"
        }
}

/**
 * Active or most recently drawn trade levels (Entry, SL / BE SL LOCKED, TP1, TP2, TP3).
 */
data class LiquidityProfilerTradeLevels(
    val direction: SignalDirection,
    val sweepKind: LiquiditySweepKind,
    val isHtfConfluent: Boolean,
    val usesOptionLabels: Boolean,
    val startIndex: Int,
    val endIndex: Int,
    val entry: Double,
    val initialSl: Double,
    val currentSl: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val tp1Mult: Double,
    val tp2Mult: Double,
    val tp3Mult: Double,
    val isBeLocked: Boolean,
    val isActive: Boolean
) {
    val sideTag: String
        get() {
            val suffix = if (isHtfConfluent) "${sweepKind.code}+HTF" else sweepKind.code
            return if (usesOptionLabels) {
                if (direction == SignalDirection.LONG) "BUY CE [$suffix]" else "BUY PE [$suffix]"
            } else {
                if (direction == SignalDirection.LONG) "LONG [$suffix]" else "SHORT [$suffix]"
            }
        }
}

/**
 * Complete 8-row Universal Market & HTF Dashboard snapshot matching Pine Script v6 Section 9.
 */
data class LiquidityProfilerDashboard(
    val activeMarket: LiquidityProfilerMarket,
    val activeStyle: LiquidityProfilerStyle,
    val activeHtfLabel: String,
    val htfStateLabel: String,
    val nearHtfBsl: Boolean,
    val nearHtfSsl: Boolean,
    val sessionAllowed: Boolean,
    val winRatePercent: Double,
    val totalSignals: Int,
    val winSignals: Int,
    val targetInstrumentText: String,
    val recommendedSizeText: String,
    val currencySymbol: String,
    val maxRiskCapital: Double,
    val slDistancePts: Double,
    val activeLotSize: Int,
    val effectiveMinHealth: Int,
    val effectiveTp1Mult: Double,
    val effectiveTp2Mult: Double,
    val effectiveTp3Mult: Double,
    val activeBslZones: Int,
    val activeSslZones: Int,
    val activeHtfBslZones: Int,
    val activeHtfSslZones: Int,
    val latestVwap: Double?,
    val latestAtr: Double?
)

/**
 * Complete evaluated output of **Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay v6**.
 */
data class LiquidityDeltaProfilerResult(
    val config: LiquidityDeltaProfilerConfig,
    val vwapSeries: List<Double?>,
    val htfBslZones: List<LiquidityProfilerZone>,
    val htfSslZones: List<LiquidityProfilerZone>,
    val bslZones: List<LiquidityProfilerZone>,
    val sslZones: List<LiquidityProfilerZone>,
    val signals: List<LiquidityProfilerSignal>,
    val activeTradeLevels: LiquidityProfilerTradeLevels?,
    val dashboard: LiquidityProfilerDashboard
) {
    val allHtfZones: List<LiquidityProfilerZone> get() = htfBslZones + htfSslZones
    val allLtfZones: List<LiquidityProfilerZone> get() = bslZones + sslZones
    val allZones: List<LiquidityProfilerZone> get() = htfBslZones + htfSslZones + bslZones + sslZones
}

/**
 * Pure-Kotlin implementation of **Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay
 * [India/MCX/Crypto/Forex] v6**:
 * - Auto-detects 5 market classes (`India Index (F&O)`, `India Stock (NSE/BSE)`, `MCX Commodity`,
 *   `Crypto (24/7)`, `Forex`) and auto-tunes swing length, decay multiplier, ATR SL buffer,
 *   minimum zone health %, and TP1/TP2/TP3 risk-reward ratios per asset class.
 * - Smart Market Session / Killzone Filter: IST NSE/BSE prime windows, IST MCX window,
 *   UTC Forex London–NY killzone (`07:00–17:00 UTC`), and 24/7 Crypto.
 * - Zero-lookahead Higher-Timeframe (HTF) BSL & SSL liquidity zone engine (`Auto`: 1H/4H/1D or
 *   manual 15M/1H/4H/1D) with `HTF Confluence Only (A+ Setups)` filtering and `+HTF` tagging.
 * - Automatic ATM/ITM/OTM Option Strike calculator + Universal Position Size calculator
 *   (Index/MCX CE/PE lots, Indian equity shares, Crypto units, Forex lots).
 * - Monotonic one-way breakeven SL lock (`BE SL (LOCKED)`) once TP1 hits.
 */
object LiquidityDeltaProfilerEngine {

    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val NSE_MORNING_START: LocalTime = LocalTime.of(9, 25)
    private val NSE_MORNING_END: LocalTime = LocalTime.of(11, 30)
    private val NSE_AFTERNOON_START: LocalTime = LocalTime.of(13, 30)
    private val NSE_AFTERNOON_END: LocalTime = LocalTime.of(15, 15)
    private val MCX_PRIME_START: LocalTime = LocalTime.of(9, 15)
    private val MCX_PRIME_END: LocalTime = LocalTime.of(23, 15)
    private val FOREX_KILL_START: LocalTime = LocalTime.of(7, 0)
    private val FOREX_KILL_END: LocalTime = LocalTime.of(17, 0)

    private const val MAX_LTF_ZONES_PER_SIDE = 15

    fun resolveStyle(
        timeframe: Timeframe,
        configured: LiquidityProfilerStyle
    ): LiquidityProfilerStyle {
        if (configured != LiquidityProfilerStyle.AUTO) return configured
        val tfSec = timeframe.durationMillis / 1000L
        return when {
            tfSec <= 300L -> LiquidityProfilerStyle.SCALP_SNIPER
            tfSec <= 3600L -> LiquidityProfilerStyle.INTRADAY
            else -> LiquidityProfilerStyle.SWING
        }
    }

    fun resolveHtfTimeframe(
        timeframe: Timeframe,
        configured: LiquidityHtfOption
    ): Timeframe {
        configured.timeframe?.let { return it }
        val tfSec = timeframe.durationMillis / 1000L
        return when {
            tfSec <= 300L -> Timeframe.H1
            tfSec <= 3600L -> Timeframe.H4
            else -> Timeframe.D1
        }
    }

    fun htfDisplayLabel(tf: Timeframe): String = when (tf) {
        Timeframe.M15 -> "15M"
        Timeframe.H1 -> "1H"
        Timeframe.H4 -> "4H"
        Timeframe.D1 -> "1D"
        else -> tf.label.uppercase(Locale.US)
    }

    fun detectMarketClass(
        symbol: String,
        segment: MarketSegment?,
        instrumentType: InstrumentType? = null
    ): LiquidityProfilerMarket {
        val tkr = symbol.uppercase(Locale.US)
        val isCryptoDet = segment == MarketSegment.CRYPTO ||
            tkr.contains("USDT") ||
            tkr.contains("BTC") ||
            tkr.contains("ETH") ||
            tkr.contains("SOL") ||
            tkr.contains("BNB") ||
            tkr.contains("XRP") ||
            tkr.contains("DOGE")
        if (isCryptoDet) return LiquidityProfilerMarket.CRYPTO

        val isForexDet = segment == MarketSegment.FOREX ||
            tkr.contains("USDINR") ||
            tkr.contains("EURUSD") ||
            tkr.contains("GBPUSD") ||
            tkr.contains("USDJPY") ||
            tkr.contains("XAUUSD") ||
            tkr.contains("AUDUSD")
        if (isForexDet) return LiquidityProfilerMarket.FOREX

        val isMcxDet = segment == MarketSegment.MCX ||
            tkr.contains("MCX") ||
            tkr.contains("GOLD") ||
            tkr.contains("SILVER") ||
            tkr.contains("CRUDE") ||
            tkr.contains("NATURALGAS") ||
            tkr.contains("COPPER") ||
            tkr.contains("ZINC")
        if (isMcxDet) return LiquidityProfilerMarket.MCX_COMMODITY

        val isIndianSegment = segment == MarketSegment.NSE ||
            segment == MarketSegment.BSE ||
            segment == null
        val isInIdxDet = isIndianSegment && (
            tkr.contains("NIFTY") ||
                tkr.contains("SENSEX") ||
                tkr.contains("BANKEX") ||
                tkr.contains("INDIAVIX")
            )
        if (isInIdxDet) return LiquidityProfilerMarket.INDIA_INDEX

        if (segment == MarketSegment.NSE || segment == MarketSegment.BSE) {
            return LiquidityProfilerMarket.INDIA_STOCK
        }
        return LiquidityProfilerMarket.INDIA_STOCK
    }

    data class ContractSpec(
        val baseSymbol: String,
        val autoLotSize: Int,
        val strikeStep: Int
    )

    fun detectContractSpec(
        symbol: String,
        activeMarket: LiquidityProfilerMarket,
        instrumentLotSize: Int? = null
    ): ContractSpec {
        val tkr = symbol.uppercase(Locale.US)
        return when (activeMarket) {
            LiquidityProfilerMarket.INDIA_INDEX -> when {
                tkr.contains("BANKNIFTY") -> ContractSpec("BANKNIFTY", 30, 100)
                tkr.contains("FINNIFTY") -> ContractSpec("FINNIFTY", 65, 50)
                tkr.contains("MIDCPNIFTY") -> ContractSpec("MIDCPNIFTY", 120, 25)
                tkr.contains("SENSEX") -> ContractSpec("SENSEX", 20, 100)
                tkr.contains("BANKEX") -> ContractSpec("BANKEX", 30, 100)
                else -> ContractSpec("NIFTY", 75, 50)
            }
            LiquidityProfilerMarket.MCX_COMMODITY -> when {
                tkr.contains("GOLDM") -> ContractSpec("GOLDM", 10, 100)
                tkr.contains("GOLD") -> ContractSpec("GOLD", 100, 100)
                tkr.contains("SILVERM") -> ContractSpec("SILVERM", 5, 250)
                tkr.contains("SILVER") -> ContractSpec("SILVER", 30, 250)
                tkr.contains("CRUDEOILM") -> ContractSpec("CRUDEOILM", 10, 50)
                tkr.contains("CRUDE") -> ContractSpec("CRUDEOIL", 100, 50)
                tkr.contains("NATURALGAS") -> ContractSpec("NATURALGAS", 1250, 5)
                else -> ContractSpec(tkr, instrumentLotSize?.takeIf { it > 1 } ?: 1, 50)
            }
            LiquidityProfilerMarket.FOREX -> ContractSpec(tkr, 100_000, 1)
            LiquidityProfilerMarket.INDIA_STOCK -> ContractSpec(
                baseSymbol = tkr.substringBefore("-").substringBefore(" "),
                autoLotSize = instrumentLotSize?.takeIf { it > 1 } ?: 1,
                strikeStep = 50
            )
            LiquidityProfilerMarket.CRYPTO, LiquidityProfilerMarket.AUTO -> ContractSpec(
                baseSymbol = tkr,
                autoLotSize = 1,
                strikeStep = 50
            )
        }
    }

    fun calculateOptionStrike(
        price: Double,
        strikeStep: Int,
        strikeOffset: Int,
        isCall: Boolean
    ): Int {
        val step = max(1, strikeStep)
        val atm = (price / step.toDouble()).roundToLong() * step
        val adj = if (isCall) strikeOffset * step else -strikeOffset * step
        return (atm + adj).toInt()
    }

    fun isSessionAllowed(
        timestampMillis: Long,
        activeMarket: LiquidityProfilerMarket,
        activeStyle: LiquidityProfilerStyle,
        config: LiquidityDeltaProfilerConfig
    ): Boolean {
        if (!config.useSessionFilter || activeStyle == LiquidityProfilerStyle.SWING) return true
        return when (activeMarket) {
            LiquidityProfilerMarket.CRYPTO, LiquidityProfilerMarket.AUTO -> true
            LiquidityProfilerMarket.INDIA_INDEX, LiquidityProfilerMarket.INDIA_STOCK -> {
                val zdt = Instant.ofEpochMilli(timestampMillis).atZone(IST_ZONE)
                if (zdt.dayOfWeek == DayOfWeek.SATURDAY || zdt.dayOfWeek == DayOfWeek.SUNDAY) return false
                val t = zdt.toLocalTime()
                (!t.isBefore(NSE_MORNING_START) && !t.isAfter(NSE_MORNING_END)) ||
                    (!t.isBefore(NSE_AFTERNOON_START) && !t.isAfter(NSE_AFTERNOON_END))
            }
            LiquidityProfilerMarket.MCX_COMMODITY -> {
                val zdt = Instant.ofEpochMilli(timestampMillis).atZone(IST_ZONE)
                if (zdt.dayOfWeek == DayOfWeek.SATURDAY || zdt.dayOfWeek == DayOfWeek.SUNDAY) return false
                val t = zdt.toLocalTime()
                !t.isBefore(MCX_PRIME_START) && !t.isAfter(MCX_PRIME_END)
            }
            LiquidityProfilerMarket.FOREX -> {
                val zdt = Instant.ofEpochMilli(timestampMillis).atZone(ZoneOffset.UTC)
                if (zdt.dayOfWeek == DayOfWeek.SATURDAY || zdt.dayOfWeek == DayOfWeek.SUNDAY) return false
                val t = zdt.toLocalTime()
                !t.isBefore(FOREX_KILL_START) && !t.isAfter(FOREX_KILL_END)
            }
        }
    }

    private data class MutableZone(
        val id: String,
        val isBsl: Boolean,
        val isHtf: Boolean,
        val htfLabel: String,
        val startIndex: Int,
        var endIndex: Int,
        val top: Double,
        val bottom: Double,
        var health: Double,
        val initVol: Double,
        var alive: Boolean = true,
        var swept: Boolean = false
    )

    private data class HtfPivotSnapshot(
        val confirmCloseMillis: Long,
        val phTop: Double?,
        val phBot: Double?,
        val plTop: Double?,
        val plBot: Double?
    )

    fun evaluate(
        symbol: String,
        candles: List<Candle>,
        timeframe: Timeframe,
        segment: MarketSegment? = null,
        instrumentType: InstrumentType? = null,
        instrumentLotSize: Int? = null,
        htfCandles: List<Candle>? = null,
        config: LiquidityDeltaProfilerConfig = LiquidityDeltaProfilerConfig()
    ): LiquidityDeltaProfilerResult {
        val detectedMkt = detectMarketClass(symbol, segment, instrumentType)
        val activeMkt = if (config.market == LiquidityProfilerMarket.AUTO) detectedMkt else config.market
        val isIndiaMkt = activeMkt == LiquidityProfilerMarket.INDIA_INDEX ||
            activeMkt == LiquidityProfilerMarket.INDIA_STOCK ||
            activeMkt == LiquidityProfilerMarket.MCX_COMMODITY
        val usesOptionLabels = activeMkt == LiquidityProfilerMarket.INDIA_INDEX ||
            activeMkt == LiquidityProfilerMarket.MCX_COMMODITY

        val activeStyle = resolveStyle(timeframe, config.mode)
        val activeHtfTf = resolveHtfTimeframe(timeframe, config.htfOption)
        val htfLabel = htfDisplayLabel(activeHtfTf)

        // 3. Auto-Adaptive Parameters per Market & Style
        val baseSwing = when (activeStyle) {
            LiquidityProfilerStyle.SCALP_SNIPER -> 6
            LiquidityProfilerStyle.INTRADAY -> 12
            LiquidityProfilerStyle.SWING, LiquidityProfilerStyle.AUTO -> 18
        }
        val evalBars = when (activeStyle) {
            LiquidityProfilerStyle.SCALP_SNIPER -> 15
            LiquidityProfilerStyle.INTRADAY -> 20
            LiquidityProfilerStyle.SWING, LiquidityProfilerStyle.AUTO -> 12
        }
        val swingLen = when (activeMkt) {
            LiquidityProfilerMarket.CRYPTO -> baseSwing + 2
            LiquidityProfilerMarket.FOREX -> baseSwing + 1
            else -> baseSwing
        }
        val decayMult = when (activeMkt) {
            LiquidityProfilerMarket.CRYPTO -> 1.15
            LiquidityProfilerMarket.FOREX -> 0.90
            LiquidityProfilerMarket.INDIA_INDEX -> 1.25
            else -> 1.0
        }
        val atrMultSl = when (activeMkt) {
            LiquidityProfilerMarket.CRYPTO -> 0.85
            LiquidityProfilerMarket.MCX_COMMODITY -> 0.75
            LiquidityProfilerMarket.FOREX -> 0.65
            else -> 0.60
        }
        val autoHealth = when (activeMkt) {
            LiquidityProfilerMarket.INDIA_INDEX -> 70
            LiquidityProfilerMarket.CRYPTO -> 72
            LiquidityProfilerMarket.MCX_COMMODITY -> 68
            else -> 65
        }
        val minHealth = if (config.autoTune) autoHealth else config.manualMinHealth.coerceIn(10, 95)

        val tp1Mult = if (!config.useAutoRr) config.manualTp1 else when (activeMkt) {
            LiquidityProfilerMarket.MCX_COMMODITY -> 1.25
            LiquidityProfilerMarket.CRYPTO -> 1.20
            else -> 1.0
        }
        val tp2Mult = if (!config.useAutoRr) config.manualTp2 else when (activeMkt) {
            LiquidityProfilerMarket.MCX_COMMODITY -> 2.50
            LiquidityProfilerMarket.CRYPTO -> 2.25
            LiquidityProfilerMarket.INDIA_INDEX -> 1.85
            else -> 2.0
        }
        val tp3Mult = if (!config.useAutoRr) config.manualTp3 else when (activeMkt) {
            LiquidityProfilerMarket.MCX_COMMODITY -> 3.50
            LiquidityProfilerMarket.CRYPTO -> 3.25
            else -> 2.75
        }

        val spec = detectContractSpec(symbol, activeMkt, instrumentLotSize)
        val activeLot = if (config.customLotSize > 0) config.customLotSize else spec.autoLotSize
        val curSym = if (isIndiaMkt) "₹" else "$"

        if (candles.isEmpty()) {
            return LiquidityDeltaProfilerResult(
                config = config,
                vwapSeries = emptyList(),
                htfBslZones = emptyList(),
                htfSslZones = emptyList(),
                bslZones = emptyList(),
                sslZones = emptyList(),
                signals = emptyList(),
                activeTradeLevels = null,
                dashboard = LiquidityProfilerDashboard(
                    activeMarket = activeMkt,
                    activeStyle = activeStyle,
                    activeHtfLabel = htfLabel,
                    htfStateLabel = if (config.htfOnly) "WAITING A+ ($htfLabel)" else "ALL SWEEPS ($htfLabel)",
                    nearHtfBsl = false,
                    nearHtfSsl = false,
                    sessionAllowed = true,
                    winRatePercent = 0.0,
                    totalSignals = 0,
                    winSignals = 0,
                    targetInstrumentText = spec.baseSymbol,
                    recommendedSizeText = "--",
                    currencySymbol = curSym,
                    maxRiskCapital = config.riskCapital,
                    slDistancePts = 0.0,
                    activeLotSize = activeLot,
                    effectiveMinHealth = minHealth,
                    effectiveTp1Mult = tp1Mult,
                    effectiveTp2Mult = tp2Mult,
                    effectiveTp3Mult = tp3Mult,
                    activeBslZones = 0,
                    activeSslZones = 0,
                    activeHtfBslZones = 0,
                    activeHtfSslZones = 0,
                    latestVwap = null,
                    latestAtr = null
                )
            )
        }

        val n = candles.size
        val minTick = estimateMinTick(candles, activeMkt)
        val atrSeries = computeWilderAtr(candles, period = 14)
        val actVolumes = DoubleArray(n) { i ->
            val c = candles[i]
            if (c.volume > 0.0) c.volume else (c.high - c.low) / max(minTick, 0.00001)
        }
        val volAvgSeries = computeSma(actVolumes, period = 20)
        val rawVwap = computeSessionVwap(candles, actVolumes, isIndiaMkt)
        val displayVwap = if (activeStyle != LiquidityProfilerStyle.SWING) {
            rawVwap.map { it }
        } else {
            List(n) { null }
        }

        // 5. Higher-Timeframe (HTF) Liquidity Zone Engine (zero-lookahead)
        val effectiveHtfCandles = resolveHtfCandles(candles, activeHtfTf, htfCandles)
        val htfSnapshots = computeHtfPivotSnapshots(
            htfCandles = effectiveHtfCandles,
            htfTimeframe = activeHtfTf,
            htfSwingLen = config.htfSwingLen.coerceIn(3, 25)
        )

        val htfBslList = ArrayDeque<MutableZone>()
        val htfSslList = ArrayDeque<MutableZone>()
        val bslList = ArrayDeque<MutableZone>()
        val sslList = ArrayDeque<MutableZone>()
        val emittedSignals = mutableListOf<LiquidityProfilerSignal>()

        var activeDir = 0
        var activeKind = LiquiditySweepKind.ABS
        var activeIsHtf = false
        var curEntry = Double.NaN
        var curInitialSl = Double.NaN
        var curSl = Double.NaN
        var curTp1 = Double.NaN
        var curTp2 = Double.NaN
        var curTp3 = Double.NaN
        var lastRiskPts: Double? = null
        var beMoved = false
        var barsInTrade = 0
        var totalSignals = 0
        var winSignals = 0
        var curOptType = "CE"
        var curStrike = calculateOptionStrike(candles.last().close, spec.strikeStep, config.strikeOffset, isCall = true)
        var lastLevelStart = 0
        var lastLevelEnd = 0
        var lastSessionAllowed = true
        var lastNearHtfBsl = false
        var lastNearHtfSsl = false
        var lastHtfPhTopSeen: Double? = null
        var lastHtfPlBotSeen: Double? = null
        var htfCursor = 0
        var zoneSeq = 0

        val htfMaxZones = config.htfMaxZones.coerceIn(1, 10)

        for (i in 0 until n) {
            val c = candles[i]
            val barMs = c.timestamp.toEpochMilli()
            val atrVal = atrSeries[i] ?: max(c.high - c.low, minTick)
            val actVol = actVolumes[i]
            val volAvg = volAvgSeries[i] ?: actVol
            val vwapVal = rawVwap[i]
            val sessOk = isSessionAllowed(
                timestampMillis = barMs,
                activeMarket = activeMkt,
                activeStyle = activeStyle,
                config = config
            )
            lastSessionAllowed = sessOk

            // Advance zero-lookahead HTF cursor: only HTF bars whose close <= current LTF bar time
            while (htfCursor < htfSnapshots.size && htfSnapshots[htfCursor].confirmCloseMillis <= barMs) {
                val snap = htfSnapshots[htfCursor]
                htfCursor += 1
                if (config.showHtf) {
                    if (snap.phTop != null && snap.phBot != null && snap.phTop != lastHtfPhTopSeen) {
                        lastHtfPhTopSeen = snap.phTop
                        htfBslList.addLast(
                            MutableZone(
                                id = "htf_bsl_${++zoneSeq}",
                                isBsl = true,
                                isHtf = true,
                                htfLabel = htfLabel,
                                startIndex = max(0, i - 2),
                                endIndex = min(i + 4, n - 1),
                                top = snap.phTop,
                                bottom = snap.phBot,
                                health = 100.0,
                                initVol = 1.0,
                                alive = true
                            )
                        )
                        if (htfBslList.size > htfMaxZones) htfBslList.removeFirst()
                    }
                    if (snap.plTop != null && snap.plBot != null && snap.plBot != lastHtfPlBotSeen) {
                        lastHtfPlBotSeen = snap.plBot
                        htfSslList.addLast(
                            MutableZone(
                                id = "htf_ssl_${++zoneSeq}",
                                isBsl = false,
                                isHtf = true,
                                htfLabel = htfLabel,
                                startIndex = max(0, i - 2),
                                endIndex = min(i + 4, n - 1),
                                top = snap.plTop,
                                bottom = snap.plBot,
                                health = 100.0,
                                initVol = 1.0,
                                alive = true
                            )
                        )
                        if (htfSslList.size > htfMaxZones) htfSslList.removeFirst()
                    }
                }
            }

            // Evaluate proximity to active HTF BSL/SSL zones & HTF sweep invalidation
            var nearHtfBsl = false
            var nearHtfSsl = false
            for (hIdx in htfBslList.indices.reversed()) {
                val hz = htfBslList[hIdx]
                if (hz.alive) {
                    hz.endIndex = min(i + 4, n - 1)
                    if (c.high >= hz.bottom - atrVal * 0.5 && c.low <= hz.top + atrVal * 0.5) {
                        nearHtfBsl = true
                    }
                    if (c.close > hz.top + atrVal * 0.75) {
                        hz.alive = false
                        hz.swept = true
                        hz.health = 0.0
                    }
                }
            }
            for (hIdx in htfSslList.indices.reversed()) {
                val hz = htfSslList[hIdx]
                if (hz.alive) {
                    hz.endIndex = min(i + 4, n - 1)
                    if (c.low <= hz.top + atrVal * 0.5 && c.high >= hz.bottom - atrVal * 0.5) {
                        nearHtfSsl = true
                    }
                    if (c.close < hz.bottom - atrVal * 0.75) {
                        hz.alive = false
                        hz.swept = true
                        hz.health = 0.0
                    }
                }
            }
            lastNearHtfBsl = nearHtfBsl
            lastNearHtfSsl = nearHtfSsl

            // 6. Current-TF Pivot High (BSL) & Pivot Low (SSL)
            if (i >= swingLen * 2) {
                val pIdx = i - swingLen
                if (isPivotHigh(candles, pIdx, swingLen)) {
                    val pCandle = candles[pIdx]
                    val zTop = pCandle.high
                    var zBot = max(pCandle.open, pCandle.close)
                    if (zTop - zBot < atrVal * 0.25) {
                        zBot = zTop - atrVal * 0.25
                    }
                    bslList.addLast(
                        MutableZone(
                            id = "bsl_${++zoneSeq}",
                            isBsl = true,
                            isHtf = false,
                            htfLabel = htfLabel,
                            startIndex = pIdx,
                            endIndex = i,
                            top = zTop,
                            bottom = zBot,
                            health = 100.0,
                            initVol = max(volAvg * 3.0, 1.0)
                        )
                    )
                    if (bslList.size > MAX_LTF_ZONES_PER_SIDE) bslList.removeFirst()
                }
                if (isPivotLow(candles, pIdx, swingLen)) {
                    val pCandle = candles[pIdx]
                    val zBot = pCandle.low
                    var zTop = min(pCandle.open, pCandle.close)
                    if (zTop - zBot < atrVal * 0.25) {
                        zTop = zBot + atrVal * 0.25
                    }
                    sslList.addLast(
                        MutableZone(
                            id = "ssl_${++zoneSeq}",
                            isBsl = false,
                            isHtf = false,
                            htfLabel = htfLabel,
                            startIndex = pIdx,
                            endIndex = i,
                            top = zTop,
                            bottom = zBot,
                            health = 100.0,
                            initVol = max(volAvg * 3.0, 1.0)
                        )
                    )
                    if (sslList.size > MAX_LTF_ZONES_PER_SIDE) sslList.removeFirst()
                }
            }

            // 7. Sweep Detection & HTF Confluence Filtering
            var shortSignal = false
            var shortKind = LiquiditySweepKind.ABS
            var shortHtfConf = false
            var shortEntry = Double.NaN
            var shortSl = Double.NaN
            var shortTp1 = Double.NaN
            var shortTp2 = Double.NaN
            var shortTp3 = Double.NaN

            for (zIdx in bslList.indices.reversed()) {
                val z = bslList[zIdx]
                if (z.health > 25.0) {
                    z.endIndex = min(i + 2, n - 1)
                    if (c.high >= z.bottom) {
                        val decay = (actVol / z.initVol) * 35.0 * decayMult
                        z.health = max(0.0, z.health - decay)

                        if (z.health >= minHealth && sessOk && c.close < z.top && c.close < c.open) {
                            val vwapOk = !config.useVwapFilter ||
                                activeStyle == LiquidityProfilerStyle.SWING ||
                                (vwapVal != null && c.close > vwapVal)
                            val htfOk = !config.htfOnly || nearHtfBsl
                            if (vwapOk && htfOk && !shortSignal) {
                                val isRej = c.high > z.top && c.close < z.bottom
                                val isExh = actVol < volAvg * 0.85 && c.high > z.top
                                shortKind = when {
                                    isRej -> LiquiditySweepKind.REJ
                                    isExh -> LiquiditySweepKind.EXH
                                    else -> LiquiditySweepKind.ABS
                                }
                                shortHtfConf = nearHtfBsl
                                shortSignal = true
                                shortEntry = c.close
                                shortSl = c.high + atrVal * atrMultSl
                                val risk = shortSl - shortEntry
                                shortTp1 = shortEntry - risk * tp1Mult
                                shortTp2 = shortEntry - risk * tp2Mult
                                shortTp3 = shortEntry - risk * tp3Mult
                                z.health = max(0.0, z.health - 35.0)
                            }
                        }
                    }
                    if (c.close > z.top + atrVal * 0.5) {
                        z.health = 0.0
                        z.swept = true
                    }
                }
            }

            var longSignal = false
            var longKind = LiquiditySweepKind.ABS
            var longHtfConf = false
            var longEntry = Double.NaN
            var longSl = Double.NaN
            var longTp1 = Double.NaN
            var longTp2 = Double.NaN
            var longTp3 = Double.NaN

            for (zIdx in sslList.indices.reversed()) {
                val z = sslList[zIdx]
                if (z.health > 25.0) {
                    z.endIndex = min(i + 2, n - 1)
                    if (c.low <= z.top) {
                        val decay = (actVol / z.initVol) * 35.0 * decayMult
                        z.health = max(0.0, z.health - decay)

                        if (z.health >= minHealth && sessOk && c.close > z.bottom && c.close > c.open) {
                            val vwapOk = !config.useVwapFilter ||
                                activeStyle == LiquidityProfilerStyle.SWING ||
                                (vwapVal != null && c.close < vwapVal)
                            val htfOk = !config.htfOnly || nearHtfSsl
                            if (vwapOk && htfOk && !longSignal) {
                                val isRej = c.low < z.bottom && c.close > z.top
                                val isExh = actVol < volAvg * 0.85 && c.low < z.bottom
                                longKind = when {
                                    isRej -> LiquiditySweepKind.REJ
                                    isExh -> LiquiditySweepKind.EXH
                                    else -> LiquiditySweepKind.ABS
                                }
                                longHtfConf = nearHtfSsl
                                longSignal = true
                                longEntry = c.close
                                longSl = c.low - atrVal * atrMultSl
                                val risk = longEntry - longSl
                                longTp1 = longEntry + risk * tp1Mult
                                longTp2 = longEntry + risk * tp2Mult
                                longTp3 = longEntry + risk * tp3Mult
                                z.health = max(0.0, z.health - 35.0)
                            }
                        }
                    }
                    if (c.close < z.bottom - atrVal * 0.5) {
                        z.health = 0.0
                        z.swept = true
                    }
                }
            }

            // 8. Active Trade Tracking & Monotonic Auto-Breakeven SL Lock
            if (activeDir != 0) {
                barsInTrade += 1
                lastLevelEnd = min(i + 6, n - 1)
                if (activeDir == 1) {
                    if (c.high >= curTp1 && !beMoved) {
                        winSignals += 1
                        beMoved = true
                        if (config.autoTrailBe) {
                            curSl = max(curSl, curEntry)
                        }
                    }
                    if (c.high >= curTp3 || c.low <= curSl || barsInTrade >= evalBars * 2) {
                        activeDir = 0
                    }
                } else {
                    if (c.low <= curTp1 && !beMoved) {
                        winSignals += 1
                        beMoved = true
                        if (config.autoTrailBe) {
                            curSl = min(curSl, curEntry)
                        }
                    }
                    if (c.low <= curTp3 || c.high >= curSl || barsInTrade >= evalBars * 2) {
                        activeDir = 0
                    }
                }
            }

            if (longSignal || shortSignal) {
                val isL = longSignal
                totalSignals += 1
                activeDir = if (isL) 1 else -1
                activeKind = if (isL) longKind else shortKind
                activeIsHtf = if (isL) longHtfConf else shortHtfConf
                curEntry = if (isL) longEntry else shortEntry
                curInitialSl = if (isL) longSl else shortSl
                curSl = curInitialSl
                curTp1 = if (isL) longTp1 else shortTp1
                curTp2 = if (isL) longTp2 else shortTp2
                curTp3 = if (isL) longTp3 else shortTp3
                lastRiskPts = abs(curEntry - curSl)
                beMoved = false
                barsInTrade = 0
                curOptType = if (isL) "CE" else "PE"
                curStrike = calculateOptionStrike(curEntry, spec.strikeStep, config.strikeOffset, isCall = isL)
                lastLevelStart = i
                lastLevelEnd = min(i + 8, n - 1)

                emittedSignals += LiquidityProfilerSignal(
                    index = i,
                    direction = if (isL) SignalDirection.LONG else SignalDirection.SHORT,
                    sweepKind = activeKind,
                    isHtfConfluent = activeIsHtf,
                    usesOptionLabels = usesOptionLabels,
                    entryPrice = curEntry,
                    stopLoss = curInitialSl,
                    tp1 = curTp1,
                    tp2 = curTp2,
                    tp3 = curTp3,
                    markerPrice = if (isL) c.low - atrVal * 0.2 else c.high + atrVal * 0.2
                )
            }
        }

        // 9. Universal Position Size Calculator & 8-Row Dashboard
        val latestClose = candles.last().close
        val latestAtr = atrSeries.lastOrNull() ?: max(candles.last().high - candles.last().low, minTick)
        val riskDist = lastRiskPts ?: latestAtr

        val (instStr, sizeStr) = when (activeMkt) {
            LiquidityProfilerMarket.INDIA_INDEX, LiquidityProfilerMarket.MCX_COMMODITY -> {
                val optRiskPts = riskDist * config.optionDelta
                val lotRiskInr = max(optRiskPts * activeLot, 1.0)
                val lots = max(1, floor(config.riskCapital / lotRiskInr).toInt())
                val qty = lots * activeLot
                "${spec.baseSymbol} $curStrike $curOptType" to "$lots Lots ($qty qty)"
            }
            LiquidityProfilerMarket.INDIA_STOCK -> {
                val shares = max(1, floor(config.riskCapital / max(riskDist, 0.05)).toInt())
                val value = (shares * latestClose).roundToLong()
                "${spec.baseSymbol} EQ / FUT" to "$shares Shares (₹${String.format(Locale.US, "%,d", value)})"
            }
            LiquidityProfilerMarket.CRYPTO -> {
                val coins = config.riskCapital / max(riskDist, minTick)
                val notional = (coins * latestClose).roundToLong()
                "${spec.baseSymbol} PERP / SPOT" to "${String.format(Locale.US, "%.4f", coins)} Units ($${String.format(Locale.US, "%,d", notional)})"
            }
            LiquidityProfilerMarket.FOREX, LiquidityProfilerMarket.AUTO -> {
                val fxLots = max(0.01, config.riskCapital / max(riskDist * activeLot, 1.0))
                "${spec.baseSymbol} FX" to "${String.format(Locale.US, "%.2f", fxLots)} FX Lots"
            }
        }

        val winRate = if (totalSignals > 0) (winSignals.toDouble() / totalSignals.toDouble()) * 100.0 else 0.0
        val htfStateLabel = when {
            lastNearHtfBsl -> "AT HTF $htfLabel BSL"
            lastNearHtfSsl -> "AT HTF $htfLabel SSL"
            config.htfOnly -> "WAITING A+ ($htfLabel)"
            else -> "ALL SWEEPS ($htfLabel)"
        }

        val tradeLevels = if (totalSignals > 0 && curEntry.isFinite() && curSl.isFinite()) {
            val latestDir = if (activeDir != 0) {
                if (activeDir > 0) SignalDirection.LONG else SignalDirection.SHORT
            } else {
                emittedSignals.last().direction
            }
            LiquidityProfilerTradeLevels(
                direction = latestDir,
                sweepKind = activeKind,
                isHtfConfluent = activeIsHtf,
                usesOptionLabels = usesOptionLabels,
                startIndex = lastLevelStart,
                endIndex = lastLevelEnd,
                entry = curEntry,
                initialSl = curInitialSl,
                currentSl = curSl,
                tp1 = curTp1,
                tp2 = curTp2,
                tp3 = curTp3,
                tp1Mult = tp1Mult,
                tp2Mult = tp2Mult,
                tp3Mult = tp3Mult,
                isBeLocked = beMoved && config.autoTrailBe,
                isActive = activeDir != 0
            )
        } else {
            null
        }

        fun MutableZone.toImmutable() = LiquidityProfilerZone(
            id = id,
            isBsl = isBsl,
            isHtf = isHtf,
            htfLabel = htfLabel,
            startIndex = startIndex,
            endIndex = endIndex,
            top = top,
            bottom = bottom,
            healthPercent = health,
            isSwept = swept
        )

        val htfBslOut = htfBslList.map { it.toImmutable() }
        val htfSslOut = htfSslList.map { it.toImmutable() }
        val bslOut = bslList.map { it.toImmutable() }
        val sslOut = sslList.map { it.toImmutable() }

        val dashboard = LiquidityProfilerDashboard(
            activeMarket = activeMkt,
            activeStyle = activeStyle,
            activeHtfLabel = htfLabel,
            htfStateLabel = htfStateLabel,
            nearHtfBsl = lastNearHtfBsl,
            nearHtfSsl = lastNearHtfSsl,
            sessionAllowed = lastSessionAllowed,
            winRatePercent = winRate,
            totalSignals = totalSignals,
            winSignals = winSignals,
            targetInstrumentText = instStr,
            recommendedSizeText = sizeStr,
            currencySymbol = curSym,
            maxRiskCapital = config.riskCapital,
            slDistancePts = riskDist,
            activeLotSize = activeLot,
            effectiveMinHealth = minHealth,
            effectiveTp1Mult = tp1Mult,
            effectiveTp2Mult = tp2Mult,
            effectiveTp3Mult = tp3Mult,
            activeBslZones = bslOut.count { !it.isSwept && it.healthPercent > 25.0 },
            activeSslZones = sslOut.count { !it.isSwept && it.healthPercent > 25.0 },
            activeHtfBslZones = htfBslOut.count { !it.isSwept },
            activeHtfSslZones = htfSslOut.count { !it.isSwept },
            latestVwap = rawVwap.lastOrNull(),
            latestAtr = latestAtr
        )

        return LiquidityDeltaProfilerResult(
            config = config,
            vwapSeries = displayVwap,
            htfBslZones = htfBslOut,
            htfSslZones = htfSslOut,
            bslZones = bslOut,
            sslZones = sslOut,
            signals = emittedSignals,
            activeTradeLevels = tradeLevels,
            dashboard = dashboard
        )
    }

    /**
     * Resolves HTF candles: prefers externally provided HTF history when sufficient for pivot detection,
     * otherwise cleanly resamples the current LTF candles into the requested HTF buckets.
     */
    private fun resolveHtfCandles(
        ltfCandles: List<Candle>,
        htfTimeframe: Timeframe,
        providedHtfCandles: List<Candle>?
    ): List<Candle> {
        if (!providedHtfCandles.isNullOrEmpty() && providedHtfCandles.size >= 10) {
            return providedHtfCandles
        }
        val bucketMs = htfTimeframe.durationMillis.coerceAtLeast(60_000L)
        val aggregated = ArrayList<Candle>()
        var currentBucket = Long.MIN_VALUE
        var o = 0.0
        var h = 0.0
        var l = 0.0
        var c = 0.0
        var v = 0.0
        var ts = Instant.EPOCH

        for (bar in ltfCandles) {
            val bKey = bar.timestamp.toEpochMilli() / bucketMs
            if (bKey != currentBucket) {
                if (currentBucket != Long.MIN_VALUE) {
                    aggregated += Candle(ts, o, h, l, c, v)
                }
                currentBucket = bKey
                ts = Instant.ofEpochMilli(bKey * bucketMs)
                o = bar.open
                h = bar.high
                l = bar.low
                c = bar.close
                v = bar.volume
            } else {
                h = max(h, bar.high)
                l = min(l, bar.low)
                c = bar.close
                v += bar.volume
            }
        }
        if (currentBucket != Long.MIN_VALUE) {
            aggregated += Candle(ts, o, h, l, c, v)
        }
        return aggregated
    }

    private fun computeHtfPivotSnapshots(
        htfCandles: List<Candle>,
        htfTimeframe: Timeframe,
        htfSwingLen: Int
    ): List<HtfPivotSnapshot> {
        if (htfCandles.size < htfSwingLen * 2 + 1) return emptyList()
        val hAtr = computeWilderAtr(htfCandles, period = 14)
        val out = ArrayList<HtfPivotSnapshot>()
        val htfDurMs = htfTimeframe.durationMillis

        for (i in (htfSwingLen * 2) until htfCandles.size) {
            val pIdx = i - htfSwingLen
            val atrVal = hAtr[i] ?: max(htfCandles[i].high - htfCandles[i].low, 1e-5)

            var phTop: Double? = null
            var phBot: Double? = null
            if (isPivotHigh(htfCandles, pIdx, htfSwingLen)) {
                val pBar = htfCandles[pIdx]
                phTop = pBar.high
                phBot = max(pBar.open, pBar.close)
                if (phTop - phBot < atrVal * 0.3) {
                    phBot = phTop - atrVal * 0.3
                }
            }

            var plTop: Double? = null
            var plBot: Double? = null
            if (isPivotLow(htfCandles, pIdx, htfSwingLen)) {
                val pBar = htfCandles[pIdx]
                plBot = pBar.low
                plTop = min(pBar.open, pBar.close)
                if (plTop - plBot < atrVal * 0.3) {
                    plTop = plBot + atrVal * 0.3
                }
            }

            if (phTop != null || plBot != null) {
                // Barmerge.lookahead_off: HTF confirmation bar `i` becomes available when HTF bar `i` closes
                val confirmCloseMs = htfCandles[i].timestamp.toEpochMilli() + htfDurMs
                out += HtfPivotSnapshot(
                    confirmCloseMillis = confirmCloseMs,
                    phTop = phTop,
                    phBot = phBot,
                    plTop = plTop,
                    plBot = plBot
                )
            }
        }
        return out
    }

    private fun estimateMinTick(candles: List<Candle>, market: LiquidityProfilerMarket): Double {
        if (market == LiquidityProfilerMarket.FOREX) {
            val ref = candles.lastOrNull()?.close ?: 1.0
            return if (ref < 20.0) 0.00001 else 0.001
        }
        val ref = candles.lastOrNull()?.close ?: 100.0
        return when {
            ref < 1.0 -> 0.0001
            ref < 50.0 -> 0.01
            else -> 0.05
        }
    }

    private fun isPivotHigh(candles: List<Candle>, pivotIdx: Int, len: Int): Boolean {
        val pivotHigh = candles[pivotIdx].high
        for (k in (pivotIdx - len)..(pivotIdx + len)) {
            if (k == pivotIdx) continue
            if (candles[k].high >= pivotHigh) return false
        }
        return true
    }

    private fun isPivotLow(candles: List<Candle>, pivotIdx: Int, len: Int): Boolean {
        val pivotLow = candles[pivotIdx].low
        for (k in (pivotIdx - len)..(pivotIdx + len)) {
            if (k == pivotIdx) continue
            if (candles[k].low <= pivotLow) return false
        }
        return true
    }

    private fun computeWilderAtr(candles: List<Candle>, period: Int): List<Double?> {
        val n = candles.size
        val out = MutableList<Double?>(n) { null }
        if (n == 0) return out
        val tr = DoubleArray(n)
        for (i in 0 until n) {
            val c = candles[i]
            tr[i] = if (i == 0) {
                c.high - c.low
            } else {
                val prevClose = candles[i - 1].close
                max(c.high - c.low, max(abs(c.high - prevClose), abs(c.low - prevClose)))
            }
        }
        var rma = 0.0
        for (i in 0 until n) {
            if (i < period) {
                rma += tr[i]
                if (i == period - 1) {
                    rma /= period.toDouble()
                    out[i] = rma
                } else {
                    out[i] = rma / (i + 1).toDouble()
                }
            } else {
                rma = ((rma * (period - 1)) + tr[i]) / period.toDouble()
                out[i] = rma
            }
        }
        return out
    }

    private fun computeSma(values: DoubleArray, period: Int): List<Double?> {
        val n = values.size
        val out = MutableList<Double?>(n) { null }
        var sum = 0.0
        for (i in 0 until n) {
            sum += values[i]
            if (i >= period) sum -= values[i - period]
            out[i] = if (i >= period - 1) sum / period.toDouble() else sum / (i + 1).toDouble()
        }
        return out
    }

    private fun computeSessionVwap(
        candles: List<Candle>,
        actVolumes: DoubleArray,
        isIndiaMarket: Boolean
    ): List<Double?> {
        val n = candles.size
        val out = MutableList<Double?>(n) { null }
        val zone = if (isIndiaMarket) IST_ZONE else ZoneOffset.UTC
        var currentDay: LocalDate? = null
        var cumPv = 0.0
        var cumVol = 0.0
        for (i in 0 until n) {
            val c = candles[i]
            val day = Instant.ofEpochMilli(c.timestamp.toEpochMilli()).atZone(zone).toLocalDate()
            if (day != currentDay) {
                currentDay = day
                cumPv = 0.0
                cumVol = 0.0
            }
            val hlc3 = (c.high + c.low + c.close) / 3.0
            val v = max(actVolumes[i], 1e-6)
            cumPv += hlc3 * v
            cumVol += v
            out[i] = if (cumVol > 0.0) cumPv / cumVol else hlc3
        }
        return out
    }
}

package com.example.data.local

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.sin

object SeedData {
    val INITIAL_CAPITAL = BigDecimal("1000000.00")
    val INITIAL_CRYPTO_CAPITAL = BigDecimal("100000.00")

    fun defaultAccount(): AccountStateEntity = AccountStateEntity(
        id = 1,
        virtualCapital = INITIAL_CAPITAL,
        availableMargin = INITIAL_CAPITAL,
        realisedPnl = BigDecimal.ZERO.setScale(2),
        cryptoVirtualCapital = INITIAL_CRYPTO_CAPITAL,
        cryptoAvailableMargin = INITIAL_CRYPTO_CAPITAL,
        cryptoRealisedPnl = BigDecimal.ZERO.setScale(2)
    )

    fun seedInstruments(): List<InstrumentEntity> = listOf(
        // NSE Stocks
        instrument(
            symbol = "RELIANCE",
            displayName = "Reliance Industries Ltd",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "1284.50",
            prevClose = "1268.20",
            volume = 8_420_110L
        ),
        instrument(
            symbol = "TCS",
            displayName = "Tata Consultancy Services",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "4142.80",
            prevClose = "4165.00",
            volume = 2_190_430L
        ),
        instrument(
            symbol = "HDFCBANK",
            displayName = "HDFC Bank Ltd",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "1742.35",
            prevClose = "1725.90",
            volume = 11_340_820L
        ),
        instrument(
            symbol = "TATAMOTORS",
            displayName = "Tata Motors Ltd",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "812.60",
            prevClose = "798.40",
            volume = 9_512_000L
        ),
        // NSE Futures & Options
        instrument(
            symbol = "NIFTY26NOVFUT",
            displayName = "NIFTY 50 Nov Futures",
            segment = MarketSegment.NSE,
            type = InstrumentType.FUTURES,
            lotSize = 65,
            tickSize = "0.05",
            ltp = "24468.50",
            prevClose = "24355.00",
            volume = 4_850_200L,
            expiryLabel = "26 Nov 2026"
        ),
        instrument(
            symbol = "BANKNIFTY26NOVFUT",
            displayName = "BANK NIFTY Nov Futures",
            segment = MarketSegment.NSE,
            type = InstrumentType.FUTURES,
            lotSize = 30,
            tickSize = "0.05",
            ltp = "52140.00",
            prevClose = "51910.25",
            volume = 3_210_900L,
            expiryLabel = "26 Nov 2026"
        ),
        instrument(
            symbol = "NIFTY26NOV24500CE",
            displayName = "NIFTY 24500 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 65,
            tickSize = "0.05",
            ltp = "164.25",
            prevClose = "142.80",
            volume = 18_420_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "24500.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "NIFTY26NOV24400PE",
            displayName = "NIFTY 24400 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 65,
            tickSize = "0.05",
            ltp = "148.60",
            prevClose = "169.40",
            volume = 16_250_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "24400.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "BANKNIFTY26NOV52200CE",
            displayName = "BANKNIFTY 52200 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 30,
            tickSize = "0.05",
            ltp = "324.80",
            prevClose = "286.50",
            volume = 14_120_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "52200.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "BANKNIFTY26NOV52000PE",
            displayName = "BANKNIFTY 52000 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 30,
            tickSize = "0.05",
            ltp = "298.40",
            prevClose = "334.10",
            volume = 12_910_500L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "52000.00",
            optionType = OptionType.PE
        ),
    ) + stockOptionInstruments() + listOf(

        // BSE Stocks, Futures & Options
        instrument(
            symbol = "BSE:SBIN",
            displayName = "State Bank of India (BSE)",
            segment = MarketSegment.BSE,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "836.90",
            prevClose = "829.15",
            volume = 1_842_000L
        ),
        instrument(
            symbol = "BSE:BHARTIARTL",
            displayName = "Bharti Airtel Ltd (BSE)",
            segment = MarketSegment.BSE,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "1612.40",
            prevClose = "1624.80",
            volume = 795_400L
        ),
        instrument(
            symbol = "SENSEX26NOVFUT",
            displayName = "SENSEX Nov Futures",
            segment = MarketSegment.BSE,
            type = InstrumentType.FUTURES,
            lotSize = 25,
            tickSize = "0.05",
            ltp = "80312.00",
            prevClose = "79945.50",
            volume = 910_400L,
            expiryLabel = "27 Nov 2026"
        ),
        instrument(
            symbol = "SENSEX26NOV80000CE",
            displayName = "SENSEX 80000 Call Nov",
            segment = MarketSegment.BSE,
            type = InstrumentType.OPTIONS,
            lotSize = 25,
            tickSize = "0.05",
            ltp = "442.75",
            prevClose = "389.00",
            volume = 4_230_100L,
            expiryLabel = "27 Nov 2026",
            strikePrice = "80000.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "SENSEX26NOV80000PE",
            displayName = "SENSEX 80000 Put Nov",
            segment = MarketSegment.BSE,
            type = InstrumentType.OPTIONS,
            lotSize = 25,
            tickSize = "0.05",
            ltp = "386.40",
            prevClose = "431.20",
            volume = 3_980_400L,
            expiryLabel = "27 Nov 2026",
            strikePrice = "80000.00",
            optionType = OptionType.PE
        ),

        // CRYPTO Spot, Perpetual Futures & Options
        instrument(
            symbol = "BTCUSDT",
            displayName = "Bitcoin / Tether Spot",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.50",
            ltp = "91420.50",
            prevClose = "89850.00",
            volume = 48_210L
        ),
        instrument(
            symbol = "ETHUSDT",
            displayName = "Ethereum / Tether Spot",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.10",
            ltp = "3184.20",
            prevClose = "3120.80",
            volume = 312_450L
        ),
        instrument(
            symbol = "SOLUSDT",
            displayName = "Solana / Tether Spot",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "236.45",
            prevClose = "241.10",
            volume = 1_450_000L
        ),
        instrument(
            symbol = "BTCUSDT-PERP",
            displayName = "Bitcoin Perpetual Futures",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.FUTURES,
            lotSize = 1,
            tickSize = "1.00",
            ltp = "91510.00",
            prevClose = "89910.00",
            volume = 92_100L,
            expiryLabel = "PERP"
        ),
        instrument(
            symbol = "ETHUSDT-PERP",
            displayName = "Ethereum Perpetual Futures",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.FUTURES,
            lotSize = 1,
            tickSize = "0.10",
            ltp = "3248.40",
            prevClose = "3124.00",
            volume = 184_200L,
            expiryLabel = "PERP"
        ),
        instrument(
            symbol = "BTC-26NOV-95000C",
            displayName = "BTC 95000 Call Option",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.OPTIONS,
            lotSize = 1,
            tickSize = "0.50",
            ltp = "1480.00",
            prevClose = "1295.00",
            volume = 6_420L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "95000.00",
            optionType = OptionType.CE
        ),

        // MCX Commodities Futures & Options
        instrument(
            symbol = "GOLD26DECFUT",
            displayName = "MCX Gold Dec Futures",
            segment = MarketSegment.MCX,
            type = InstrumentType.FUTURES,
            lotSize = 1,
            tickSize = "1.00",
            ltp = "75840.00",
            prevClose = "75410.00",
            volume = 18_340L,
            expiryLabel = "05 Dec 2026"
        ),
        instrument(
            symbol = "SILVERM26DECFUT",
            displayName = "MCX Silver Mini Dec Fut",
            segment = MarketSegment.MCX,
            type = InstrumentType.FUTURES,
            lotSize = 5,
            tickSize = "1.00",
            ltp = "90450.00",
            prevClose = "91120.00",
            volume = 24_800L,
            expiryLabel = "30 Dec 2026"
        ),
        instrument(
            symbol = "CRUDEOIL26NOVFUT",
            displayName = "MCX Crude Oil Nov Fut",
            segment = MarketSegment.MCX,
            type = InstrumentType.FUTURES,
            lotSize = 100,
            tickSize = "1.00",
            ltp = "5842.00",
            prevClose = "5788.00",
            volume = 67_900L,
            expiryLabel = "19 Nov 2026"
        ),
        instrument(
            symbol = "CRUDEOIL26NOV5900CE",
            displayName = "Crude Oil 5900 Call Nov",
            segment = MarketSegment.MCX,
            type = InstrumentType.OPTIONS,
            lotSize = 100,
            tickSize = "0.10",
            ltp = "112.40",
            prevClose = "96.80",
            volume = 31_200L,
            expiryLabel = "19 Nov 2026",
            strikePrice = "5900.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "CRUDEOIL26NOV5800PE",
            displayName = "Crude Oil 5800 Put Nov",
            segment = MarketSegment.MCX,
            type = InstrumentType.OPTIONS,
            lotSize = 100,
            tickSize = "0.10",
            ltp = "98.50",
            prevClose = "112.20",
            volume = 28_400L,
            expiryLabel = "19 Nov 2026",
            strikePrice = "5800.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "NATURALGAS26NOVFUT",
            displayName = "MCX Natural Gas Nov Fut",
            segment = MarketSegment.MCX,
            type = InstrumentType.FUTURES,
            lotSize = 1250,
            tickSize = "0.10",
            ltp = "248.60",
            prevClose = "242.10",
            volume = 94_500L,
            expiryLabel = "25 Nov 2026"
        ),
        instrument(
            symbol = "NATURALGAS26NOV250CE",
            displayName = "Natural Gas 250 Call Nov",
            segment = MarketSegment.MCX,
            type = InstrumentType.OPTIONS,
            lotSize = 1250,
            tickSize = "0.10",
            ltp = "14.80",
            prevClose = "12.20",
            volume = 42_100L,
            expiryLabel = "25 Nov 2026",
            strikePrice = "250.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "NATURALGAS26NOV240PE",
            displayName = "Natural Gas 240 Put Nov",
            segment = MarketSegment.MCX,
            type = InstrumentType.OPTIONS,
            lotSize = 1250,
            tickSize = "0.10",
            ltp = "11.40",
            prevClose = "13.90",
            volume = 36_800L,
            expiryLabel = "25 Nov 2026",
            strikePrice = "240.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "COPPER26NOVFUT",
            displayName = "MCX Copper Nov Futures",
            segment = MarketSegment.MCX,
            type = InstrumentType.FUTURES,
            lotSize = 2500,
            tickSize = "0.05",
            ltp = "822.40",
            prevClose = "815.60",
            volume = 21_400L,
            expiryLabel = "28 Nov 2026"
        ),
        instrument(
            symbol = "ZINC26NOVSTOCK",
            displayName = "MCX Zinc Spot Proxy",
            segment = MarketSegment.MCX,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.05",
            ltp = "278.40",
            prevClose = "276.10",
            volume = 14_500L,
            supportsCarryForward = false // Demonstrates intraday-only rule where product conversion is disabled
        )
    )

    fun stockOptionInstruments(): List<InstrumentEntity> = listOf(
        instrument(
            symbol = "RELIANCE26NOV1300CE",
            displayName = "RELIANCE 1300 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 250,
            tickSize = "0.05",
            ltp = "28.60",
            prevClose = "23.40",
            volume = 6_840_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1300.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "RELIANCE26NOV1260PE",
            displayName = "RELIANCE 1260 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 250,
            tickSize = "0.05",
            ltp = "19.85",
            prevClose = "24.10",
            volume = 4_920_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1260.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "HDFCBANK26NOV1750CE",
            displayName = "HDFCBANK 1750 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 550,
            tickSize = "0.05",
            ltp = "31.20",
            prevClose = "26.15",
            volume = 8_150_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1750.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "HDFCBANK26NOV1720PE",
            displayName = "HDFCBANK 1720 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 550,
            tickSize = "0.05",
            ltp = "22.40",
            prevClose = "27.80",
            volume = 5_410_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1720.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "TCS26NOV4200CE",
            displayName = "TCS 4200 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 175,
            tickSize = "0.05",
            ltp = "64.50",
            prevClose = "58.20",
            volume = 2_890_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "4200.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "TCS26NOV4100PE",
            displayName = "TCS 4100 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 175,
            tickSize = "0.05",
            ltp = "54.75",
            prevClose = "49.10",
            volume = 2_450_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "4100.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "TATAMOTORS26NOV820CE",
            displayName = "TATAMOTORS 820 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 550,
            tickSize = "0.05",
            ltp = "21.90",
            prevClose = "17.45",
            volume = 7_620_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "820.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "TATAMOTORS26NOV800PE",
            displayName = "TATAMOTORS 800 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 550,
            tickSize = "0.05",
            ltp = "19.20",
            prevClose = "22.85",
            volume = 6_410_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "800.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "SBIN26NOV840CE",
            displayName = "SBIN 840 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 750,
            tickSize = "0.05",
            ltp = "18.40",
            prevClose = "14.95",
            volume = 9_310_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "840.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "SBIN26NOV820PE",
            displayName = "SBIN 820 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 750,
            tickSize = "0.05",
            ltp = "15.65",
            prevClose = "18.90",
            volume = 7_850_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "820.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "ICICIBANK26NOV1320CE",
            displayName = "ICICIBANK 1320 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 700,
            tickSize = "0.05",
            ltp = "24.80",
            prevClose = "20.30",
            volume = 6_120_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1320.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "ICICIBANK26NOV1300PE",
            displayName = "ICICIBANK 1300 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 700,
            tickSize = "0.05",
            ltp = "21.30",
            prevClose = "25.40",
            volume = 5_340_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1300.00",
            optionType = OptionType.PE
        ),
        instrument(
            symbol = "INFY26NOV1900CE",
            displayName = "INFY 1900 Call Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 400,
            tickSize = "0.05",
            ltp = "34.10",
            prevClose = "29.25",
            volume = 4_780_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1900.00",
            optionType = OptionType.CE
        ),
        instrument(
            symbol = "INFY26NOV1860PE",
            displayName = "INFY 1860 Put Nov",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            lotSize = 400,
            tickSize = "0.05",
            ltp = "28.90",
            prevClose = "33.50",
            volume = 4_120_000L,
            expiryLabel = "26 Nov 2026",
            strikePrice = "1860.00",
            optionType = OptionType.PE
        )
    )

    /**
     * Major Indian Indices Spot instruments (NIFTY 50, BANK NIFTY, FIN NIFTY, SENSEX, MIDCAP NIFTY).
     * Automatically upserted for existing installations in `MarketDataRepositoryImpl.ensureSeeded()`.
     */
    fun spotIndexInstruments(): List<InstrumentEntity> = listOf(
        instrument(
            symbol = "NIFTY",
            displayName = "NIFTY 50 Spot Index",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 65,
            tickSize = "0.05",
            ltp = "24435.50",
            prevClose = "24318.20",
            volume = 342_500_000L
        ),
        instrument(
            symbol = "BANKNIFTY",
            displayName = "NIFTY BANK Spot Index",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 30,
            tickSize = "0.05",
            ltp = "52080.00",
            prevClose = "51865.40",
            volume = 188_900_000L
        ),
        instrument(
            symbol = "FINNIFTY",
            displayName = "NIFTY FIN SERVICE Spot Index",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 60,
            tickSize = "0.05",
            ltp = "23842.60",
            prevClose = "23750.10",
            volume = 64_200_000L
        ),
        instrument(
            symbol = "SENSEX",
            displayName = "BSE SENSEX Spot Index",
            segment = MarketSegment.BSE,
            type = InstrumentType.STOCK,
            lotSize = 25,
            tickSize = "0.05",
            ltp = "80245.30",
            prevClose = "79890.00",
            volume = 112_400_000L
        ),
        instrument(
            symbol = "MIDCPNIFTY",
            displayName = "NIFTY MIDCAP SELECT Spot Index",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 120,
            tickSize = "0.05",
            ltp = "12685.40",
            prevClose = "12598.75",
            volume = 51_800_000L
        )
    )

    /**
     * Starter instruments for extended global segments ([MarketSegment.US_STOCK] and [MarketSegment.FOREX]).
     * Automatically upserted for existing installations in `MarketDataRepositoryImpl.ensureSeeded()`.
     */
    fun extendedSegmentInstruments(): List<InstrumentEntity> = listOf(
        // US Stocks (CBOE / Delayed Public)
        instrument(
            symbol = "AAPL",
            displayName = "Apple Inc.",
            segment = MarketSegment.US_STOCK,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "228.45",
            prevClose = "226.80",
            volume = 41_250_000L
        ),
        instrument(
            symbol = "NVDA",
            displayName = "NVIDIA Corporation",
            segment = MarketSegment.US_STOCK,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "142.60",
            prevClose = "139.90",
            volume = 68_400_000L
        ),
        instrument(
            symbol = "MSFT",
            displayName = "Microsoft Corporation",
            segment = MarketSegment.US_STOCK,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "424.15",
            prevClose = "421.70",
            volume = 18_900_000L
        ),
        instrument(
            symbol = "TSLA",
            displayName = "Tesla Inc.",
            segment = MarketSegment.US_STOCK,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "332.80",
            prevClose = "328.10",
            volume = 72_150_000L
        ),
        instrument(
            symbol = "SPY",
            displayName = "SPDR S&P 500 ETF Trust",
            segment = MarketSegment.US_STOCK,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "598.40",
            prevClose = "596.25",
            volume = 39_800_000L
        ),
        // Forex (CFD / FX Delayed Public)
        instrument(
            symbol = "EURUSD",
            displayName = "Euro / US Dollar",
            segment = MarketSegment.FOREX,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.0001",
            ltp = "1.0584",
            prevClose = "1.0568",
            volume = 1_250_000L
        ),
        instrument(
            symbol = "GBPUSD",
            displayName = "British Pound / US Dollar",
            segment = MarketSegment.FOREX,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.0001",
            ltp = "1.2682",
            prevClose = "1.2655",
            volume = 980_000L
        ),
        instrument(
            symbol = "USDJPY",
            displayName = "US Dollar / Japanese Yen",
            segment = MarketSegment.FOREX,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "151.42",
            prevClose = "151.90",
            volume = 1_120_000L
        ),
        instrument(
            symbol = "XAUUSD",
            displayName = "Gold Spot / US Dollar",
            segment = MarketSegment.FOREX,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = "0.01",
            ltp = "2654.20",
            prevClose = "2641.50",
            volume = 860_000L
        )
    )

    private fun instrument(
        symbol: String,
        displayName: String,
        segment: MarketSegment,
        type: InstrumentType,
        lotSize: Int,
        tickSize: String,
        ltp: String,
        prevClose: String,
        volume: Long,
        expiryLabel: String? = null,
        strikePrice: String? = null,
        optionType: OptionType? = null,
        supportsCarryForward: Boolean = true
    ): InstrumentEntity {
        val ltpBd = BigDecimal(ltp)
        val prevBd = BigDecimal(prevClose)
        val high = ltpBd.max(prevBd).multiply(BigDecimal("1.006")).setScale(2, RoundingMode.HALF_UP)
        val low = ltpBd.min(prevBd).multiply(BigDecimal("0.994")).setScale(2, RoundingMode.HALF_UP)
        val spark = generateInitialSparkline(prevBd, ltpBd, symbol.hashCode())
        return InstrumentEntity(
            symbol = symbol,
            displayName = displayName,
            segment = segment,
            type = type,
            lotSize = lotSize,
            tickSize = BigDecimal(tickSize),
            ltp = ltpBd,
            previousClose = prevBd,
            dayHigh = high,
            dayLow = low,
            volume = volume,
            expiryLabel = expiryLabel,
            strikePrice = strikePrice?.let { BigDecimal(it) },
            optionType = optionType,
            supportsIntraday = true,
            supportsCarryForward = supportsCarryForward,
            sparkline = spark,
            lastTickDirection = if (ltpBd >= prevBd) 1 else -1
        )
    }

    private fun generateInitialSparkline(start: BigDecimal, end: BigDecimal, seed: Int): List<BigDecimal> {
        val count = 18
        val points = mutableListOf<BigDecimal>()
        for (i in 0 until count) {
            val t = i.toDouble() / (count - 1)
            val base = start.toDouble() + (end.toDouble() - start.toDouble()) * t
            val wave = sin(i * 0.85 + (seed % 7)) * (start.toDouble() * 0.0025)
            val value = if (i == count - 1) end.toDouble() else base + wave
            points.add(BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP))
        }
        return points
    }
}

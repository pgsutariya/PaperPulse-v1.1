package com.example.domain.analysis

import com.example.domain.market.GlobalMarketQuote
import com.example.domain.market.StockMarketSnapshot
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import java.util.Locale

/**
 * Shared mapper converting live PaperPulse instruments, NSE universe snapshots, and global
 * macro/FX quotes into a unified [BreadthRadarBundle] for both MarketPulse & Signals.
 */
object BreadthSnapshotBuilder {

    fun build(
        instruments: List<Instrument>,
        stocks: List<StockMarketSnapshot> = emptyList(),
        globals: List<GlobalMarketQuote> = emptyList(),
        config: BreadthFilterConfig = BreadthFilterConfig.DEFAULT,
        nowMillis: Long = System.currentTimeMillis()
    ): BreadthRadarBundle {
        val instBySym = instruments.associateBy { it.symbol.uppercase(Locale.US) }

        // 1. Indian Equity Constituent Map (live Angel/watchlist ticks override static snapshot)
        val equityQuotes = HashMap<String, ConstituentQuoteInput>(stocks.size + instruments.size)
        for (s in stocks) {
            val key = s.profile.symbol.uppercase(Locale.US)
            equityQuotes[key] = ConstituentQuoteInput(
                symbol = key,
                ltp = s.ltp.toDouble(),
                prevClose = s.previousClose.toDouble(),
                dayOpen = null,
                isLive = s.isLiveQuote
            )
        }
        for (inst in instruments) {
            if (inst.segment == MarketSegment.NSE || inst.segment == MarketSegment.BSE) {
                val key = inst.symbol.uppercase(Locale.US).removePrefix("BSE:")
                equityQuotes[key] = ConstituentQuoteInput(
                    symbol = key,
                    ltp = inst.ltp.toDouble(),
                    prevClose = inst.previousClose.toDouble(),
                    dayOpen = null,
                    isLive = true
                )
            }
        }

        val idxSnapshots = TrackedIndianIndex.entries.associateWith { idx ->
            val spot = instBySym[idx.symbol]?.ltp?.toDouble()?.takeIf { it > 0.0 } ?: idx.fallbackSpot
            IndexBreadthAlignmentEngine.evaluateIndexBreadth(
                index = idx,
                spotPrice = spot,
                quotesBySymbol = equityQuotes,
                config = config,
                nowMillis = nowMillis
            )
        }

        // 2. Crypto Big 3 + Perp Basis + Alt Breadth
        fun instQuote(sym: String): ConstituentQuoteInput? {
            val i = instBySym[sym.uppercase(Locale.US)] ?: return null
            return ConstituentQuoteInput(
                symbol = i.symbol,
                ltp = i.ltp.toDouble(),
                prevClose = i.previousClose.toDouble(),
                isLive = true
            )
        }
        val altQuotes = instruments
            .filter { it.segment == MarketSegment.CRYPTO && !it.symbol.contains("PERP", true) && !it.symbol.contains("-") }
            .map {
                ConstituentQuoteInput(
                    symbol = it.symbol,
                    ltp = it.ltp.toDouble(),
                    prevClose = it.previousClose.toDouble(),
                    isLive = true
                )
            }
        val cryptoSnap = IndexBreadthAlignmentEngine.evaluateCryptoBreadth(
            btcSpot = instQuote("BTCUSDT"),
            ethSpot = instQuote("ETHUSDT"),
            solSpot = instQuote("SOLUSDT"),
            btcPerpLtp = instBySym["BTCUSDT-PERP"]?.ltp?.toDouble(),
            ethPerpLtp = instBySym["ETHUSDT-PERP"]?.ltp?.toDouble(),
            altQuotes = altQuotes
        )

        // 3. Forex Synthetic USD Strength Basket (merge Instruments + Global Yahoo quotes)
        val fxQuotes = HashMap<String, ConstituentQuoteInput>()
        for (g in globals) {
            val clean = g.symbol.replace("/", "").uppercase(Locale.US)
            if (clean in setOf("EURUSD", "GBPUSD", "USDJPY", "USDCAD", "USDCHF", "AUDUSD")) {
                fxQuotes[clean] = ConstituentQuoteInput(
                    symbol = clean,
                    ltp = g.price,
                    prevClose = g.previousClose,
                    isLive = g.isLive
                )
            }
        }
        for (pair in listOf("EURUSD", "GBPUSD", "USDJPY", "USDCAD", "USDCHF", "AUDUSD")) {
            instQuote(pair)?.let { fxQuotes[pair] = it }
        }
        val forexSnap = if (fxQuotes.isNotEmpty()) {
            IndexBreadthAlignmentEngine.evaluateForexUsdBasket(
                pairQuotes = fxQuotes,
                nowMillis = nowMillis
            )
        } else null

        // 4. MCX Macro Driver & Gold Import Parity Radar
        val drivers = mutableListOf<McxDriverRow>()
        val globalBySym = globals.associateBy { it.symbol.uppercase(Locale.US) }
        fun addGlobalDriver(label: String, globalSym: String, role: String, fallbackInstSym: String? = null) {
            val g = globalBySym[globalSym.uppercase(Locale.US)]
            val inst = fallbackInstSym?.let { instBySym[it.uppercase(Locale.US)] }
            if (g != null && g.price > 0.0) {
                drivers.add(
                    McxDriverRow(
                        label = label,
                        symbol = g.symbol,
                        price = g.price,
                        changePct = g.changePercent,
                        role = role,
                        isLive = g.isLive
                    )
                )
            } else if (inst != null && inst.ltp.toDouble() > 0.0) {
                val p = inst.ltp.toDouble()
                val prev = inst.previousClose.toDouble()
                val pct = if (prev > 0.0) ((p - prev) / prev) * 100.0 else 0.0
                drivers.add(
                    McxDriverRow(
                        label = label,
                        symbol = inst.symbol,
                        price = p,
                        changePct = pct,
                        role = role,
                        isLive = true
                    )
                )
            }
        }
        addGlobalDriver("Global Gold Spot", "GOLD", "Bullion Anchor", "XAUUSD")
        addGlobalDriver("Global Silver", "SILVER", "Bullion Beta")
        addGlobalDriver("USD / INR", "USD/INR", "MCX FX Multiplier", "USDINR")
        addGlobalDriver("US Dollar Index", "DXY", "Inverse Metals Driver")
        addGlobalDriver("US 10Y Yield", "US 10Y", "Real-Rate Pressure")
        addGlobalDriver("WTI Crude", "CRUDE WTI", "Energy Anchor")
        addGlobalDriver("Brent Crude", "BRENT", "Energy Spread")
        addGlobalDriver("Henry Hub Gas", "NAT GAS", "NatGas Driver")
        addGlobalDriver("COMEX Copper", "COPPER", "Base Metal Driver")

        val mcxGoldLtp = instruments
            .firstOrNull { it.segment == MarketSegment.MCX && it.symbol.startsWith("GOLD", true) && !it.symbol.contains("CE", true) && !it.symbol.contains("PE", true) }
            ?.ltp?.toDouble()
        val mcxSnap = if (drivers.isNotEmpty()) {
            IndexBreadthAlignmentEngine.evaluateMcxMacroRadar(
                drivers = drivers,
                mcxGoldLtp = mcxGoldLtp,
                dutyFactor = config.mcxDutyFactor
            )
        } else null

        return BreadthRadarBundle(
            indexSnapshots = idxSnapshots,
            crypto = cryptoSnap,
            forex = forexSnap,
            mcx = mcxSnap,
            updatedAtMillis = nowMillis
        )
    }
}

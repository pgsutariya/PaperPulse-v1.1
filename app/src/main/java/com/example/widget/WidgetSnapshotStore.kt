package com.example.widget

import android.content.Context
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.OrderSide
import com.example.domain.model.PaperBook
import com.example.domain.model.Position
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

@Serializable
data class WidgetTickerItem(
    val symbol: String,
    val priceText: String,
    val changeText: String,
    val isUp: Boolean
)

@Serializable
data class WidgetSnapshot(
    val activeBookLabel: String = PaperBook.MAIN.shortLabel,
    val inrNetPnlText: String = "+₹0.00",
    val inrPositive: Boolean = true,
    val usdNetPnlText: String = "+$0.00",
    val usdPositive: Boolean = true,
    val openPositionsCount: Int = 0,
    val tickers: List<WidgetTickerItem> = emptyList(),
    val updatedLabel: String = "Ready"
)

object WidgetSnapshotStore {

    private const val PREFS_NAME = "paperpulse_home_widget"
    private const val KEY_SNAPSHOT_JSON = "widget_snapshot_v1"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss 'IST'", Locale.ENGLISH)

    fun save(context: Context, snapshot: WidgetSnapshot) {
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SNAPSHOT_JSON, json.encodeToString(snapshot)).apply()
        }
    }

    fun load(context: Context): WidgetSnapshot {
        return runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_SNAPSHOT_JSON, null) ?: return WidgetSnapshot()
            json.decodeFromString<WidgetSnapshot>(raw)
        }.getOrDefault(WidgetSnapshot())
    }

    fun computeSnapshot(
        activeBook: PaperBook,
        positions: List<Position>,
        instruments: List<Instrument>,
        nowMillis: Long = System.currentTimeMillis()
    ): WidgetSnapshot {
        val ltpMap = instruments.associate { it.symbol.uppercase(Locale.US) to it.ltp }
        var inrUnrealised = BigDecimal.ZERO
        var usdUnrealised = BigDecimal.ZERO

        for (pos in positions) {
            val ltp = ltpMap[pos.symbol.uppercase(Locale.US)] ?: pos.averageEntryPrice
            val pnl = RiskMath.calculateUnrealisedPnl(
                entryPrice = pos.averageEntryPrice,
                ltp = ltp,
                quantity = pos.quantity,
                isLong = pos.side == OrderSide.BUY
            )
            if (pos.segment.isUsdDenominated) {
                usdUnrealised = usdUnrealised.add(pnl)
            } else {
                inrUnrealised = inrUnrealised.add(pnl)
            }
        }

        val openSymbols = positions.map { it.symbol.uppercase(Locale.US) }.toSet()
        val tickers = instruments
            .sortedWith(
                compareByDescending<Instrument> { it.symbol.uppercase(Locale.US) in openSymbols }
                    .thenByDescending { kotlin.math.abs(it.changePercent.toDouble()) }
                    .thenBy { it.symbol }
            )
            .take(3)
            .map { inst ->
                val chg = inst.changePercent.toDouble()
                val sign = if (chg >= 0.0) "+" else ""
                WidgetTickerItem(
                    symbol = inst.symbol,
                    priceText = RiskMath.formatPrice(inst.ltp, inst.segment),
                    changeText = String.format(Locale.US, "%s%.2f%%", sign, chg),
                    isUp = chg >= 0.0
                )
            }

        val updatedIst = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).format(timeFmt)

        return WidgetSnapshot(
            activeBookLabel = activeBook.shortLabel,
            inrNetPnlText = RiskMath.formatPortfolioInr(inrUnrealised, signed = true),
            inrPositive = inrUnrealised >= BigDecimal.ZERO,
            usdNetPnlText = RiskMath.formatPortfolioUsd(usdUnrealised, signed = true),
            usdPositive = usdUnrealised >= BigDecimal.ZERO,
            openPositionsCount = positions.size,
            tickers = tickers,
            updatedLabel = "Updated $updatedIst"
        )
    }
}

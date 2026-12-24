package com.example.domain.analysis

import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

/**
 * One scanned watchlist instrument row produced by [VwapWatchlistScanner].
 */
data class VwapScanRow(
    val symbol: String,
    val displayName: String,
    val segment: MarketSegment,
    val assetGroup: VwapAssetGroup,
    val ltp: Double,
    val vwap: Double,
    val sdPct: Double,
    val zScore: Double,
    val rvol: Double,
    val regime: VwapMarketRegime,
    val isPercentageFallback: Boolean,
    val isExpanding: Boolean,
    val anchorLabel: String,
    val currencySymbol: String,
    val tickSize: Double,
    val latestSignal: VwapSignalMarker?,
    val latestAlert: VwapAlertEvent?,
    val priorityScore: Int
)

/**
 * Pure multi-asset batch scanner evaluating VWAP Bands Pro setups across NSE/BSE, MCX,
 * Crypto, Forex, and US Equities.
 */
object VwapWatchlistScanner {

    fun scanInstrument(
        instrument: Instrument,
        candles: List<Candle>,
        timeframe: Timeframe,
        config: VwapBandsConfig
    ): VwapScanRow? {
        if (candles.size < 25) return null
        val snapshot = MultiAssetVwapBandsEngine.compute(
            candles = candles,
            timeframe = timeframe,
            segment = instrument.segment,
            symbol = instrument.symbol,
            config = config
        )
        val lastPt = snapshot.lastVwap ?: return null
        val ltp = candles.last().close
        val sdPct = if (lastPt.vwap > 0.0) (lastPt.stdDev / lastPt.vwap) * 100.0 else 0.0
        val zScore = if (lastPt.stdDev > 1e-9) (ltp - lastPt.vwap) / lastPt.stdDev else 0.0

        // Simple expansion check: latest SD wider than 3 bars ago by >8%
        val prevPt = snapshot.sessionBands.getOrNull((snapshot.sessionBands.lastIndex - 3).coerceAtLeast(0))
        val isExpanding = prevPt != null && prevPt.stdDev > 1e-9 && lastPt.stdDev > prevPt.stdDev * 1.08

        val freshBarWindow = (candles.lastIndex - 5).coerceAtLeast(0)
        val recentSig = snapshot.latestSignal?.takeIf { it.index >= freshBarWindow }
        val recentAlert = snapshot.latestAlert?.takeIf { it.index >= freshBarWindow }

        var priority = 0
        if (recentSig != null) priority += 60 + recentSig.confidenceScore.coerceIn(0, 35)
        if (recentAlert != null) priority += 30
        if (isExpanding) priority += 12
        if (snapshot.currentRvol >= 1.5) priority += 10
        if (kotlin.math.abs(zScore) >= 2.0) priority += 18
        else if (kotlin.math.abs(zScore) >= 1.0) priority += 8

        return VwapScanRow(
            symbol = instrument.symbol,
            displayName = instrument.displayName.ifBlank { instrument.symbol },
            segment = instrument.segment,
            assetGroup = VwapAssetGroup.fromSegment(instrument.segment, instrument.symbol),
            ltp = ltp,
            vwap = lastPt.vwap,
            sdPct = sdPct,
            zScore = zScore,
            rvol = snapshot.currentRvol,
            regime = snapshot.currentRegime,
            isPercentageFallback = snapshot.isPercentageFallback,
            isExpanding = isExpanding,
            anchorLabel = snapshot.anchorLabel,
            currencySymbol = snapshot.currencySymbol,
            tickSize = snapshot.tickSize,
            latestSignal = snapshot.latestSignal,
            latestAlert = snapshot.latestAlert,
            priorityScore = priority
        )
    }

    fun sortRows(rows: List<VwapScanRow>): List<VwapScanRow> =
        rows.sortedWith(
            compareByDescending<VwapScanRow> { it.priorityScore }
                .thenByDescending { kotlin.math.abs(it.zScore) }
                .thenBy { it.symbol }
        )
}

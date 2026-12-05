package com.example.domain.strategy

import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.model.OrderSide
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin trade setup produced by the **3-Continuation Candles (1:2 Scalper)** strategy.
 *
 * All monetary price levels use [BigDecimal]; ratio and trend metrics use [Double].
 * This strategy never auto-executes orders — setups must be sent to the Order Ticket
 * for explicit user confirmation.
 *
 * @property symbol Instrument symbol (e.g. `"NIFTY"`, `"RELIANCE"`).
 * @property timeframe Active candle timeframe (strategy works on all timeframes).
 * @property side Directional trade bias ([OrderSide.BUY] or [OrderSide.SELL]).
 * @property entryPrice Market entry at the **closing print of the 3rd continuation candle**, as the
 *   manual's Triple Candle Continuation workflow specifies ("Execute a market order immediately at
 *   the exact closing second of the 3rd continuation candle").
 * @property stopLossPrice Exact **50% mathematical midpoint of the three-candle formation**,
 *   measured from the open of Candle 1 to the close of Candle 3.
 * @property targetPrice Exact 1:2 Risk-to-Reward target from [entryPrice] and [stopLossPrice].
 * @property riskRewardRatio Computed reward-to-risk multiple (2.0).
 * @property adxValue ADX(14) reading confirming non-sideways trending regime.
 * @property patternStartIndex Bar index of the first of the 2 setup candles.
 * @property triggerBarIndex Bar index of the 3rd continuation candle (or trigger bar).
 * @property isTriggered True when price has already broken past the 3rd candle's extreme.
 * @property summary Human-readable rationale for the setup card.
 */
data class ContinuationSetup(
    val symbol: String,
    val timeframe: Timeframe,
    val side: OrderSide,
    val entryPrice: BigDecimal,
    val stopLossPrice: BigDecimal,
    val targetPrice: BigDecimal,
    val riskRewardRatio: Double,
    val adxValue: Double,
    val patternStartIndex: Int,
    val triggerBarIndex: Int,
    val isTriggered: Boolean,
    val summary: String
)

/**
 * Pure-Kotlin detector for the **3-Continuation Candles Scalping Strategy** (all timeframes).
 *
 * Rules:
 * 1. **Trending Regime Filter**: Rejects sideways/choppy markets (`ADX < 18` AND flat EMA9/EMA20).
 * 2. **SELL Setup**: exactly 2 consecutive bullish (green) pullback candles immediately followed by
 *    3 consecutive strong bearish (red) continuation candles, where Candle 3 closes **beyond the
 *    body extreme of Candle 2** (manual: "Candle 3 must close beyond the extreme body of Candle 2").
 *    - Entry: **close of the 3rd red candle**.
 *    - Stop-Loss: Exact **50% midpoint from the open of Candle 1 to the close of Candle 3**.
 *    - Target: **1:2 Risk-to-Reward**.
 * 3. **BUY Setup**: exactly 2 consecutive bearish (red) pullback candles immediately followed by 3
 *    consecutive strong bullish (green) continuation candles, where Candle 3 closes beyond the body
 *    extreme of Candle 2.
 *    - Entry: **close of the 3rd green candle**.
 *    - Stop-Loss: Exact **50% midpoint from the open of Candle 1 to the close of Candle 3**.
 *    - Target: **1:2 Risk-to-Reward**.
 * 4. **Displacement purity** (manual §7.3): none of the three continuation candles may be a Neutral
 *    Marubozu — a news-spike print with extreme wicks and a collapsed body.
 */
object ThreeContinuationDetector {

    /** Minimum ADX(14) required to classify the market as trending rather than sideways. */
    const val MIN_TRENDING_ADX = 18.0

    /** Minimum body-to-range ratio for each of the 3 strong continuation candles. */
    const val MIN_CONTINUATION_BODY_RATIO = 0.40

    /** Fixed Risk-to-Reward multiple mandated by the strategy. */
    const val TARGET_RR_MULTIPLE = 2.0

    /**
     * Scans [candles] (oldest to newest) on [timeframe] and returns the most recent valid
     * [ContinuationSetup] within the trailing [lookbackBars], or `null` if sideways or absent.
     */
    fun detect(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>,
        lookbackBars: Int = 12
    ): ContinuationSetup? {
        if (candles.size < 8) return null

        val closes: List<Double?> = candles.map { it.close }
        val adxSeries = ExpandedIndicatorLibrary.adx(candles, 14).adx
        val ema9 = ExpandedIndicatorLibrary.ema(closes, 9)
        val ema20 = ExpandedIndicatorLibrary.ema(closes, 20)
        val atr14 = ExpandedIndicatorLibrary.atr(candles, 14)

        val lastIdx = candles.lastIndex
        val earliestThirdIdx = max(4, lastIdx - lookbackBars.coerceAtLeast(1))

        // Scan newest-first so the freshest actionable setup wins.
        for (c3Idx in lastIdx downTo earliestThirdIdx) {
            val s1 = candles[c3Idx - 4]
            val s2 = candles[c3Idx - 3]
            val c1 = candles[c3Idx - 2]
            val c2 = candles[c3Idx - 1]
            val c3 = candles[c3Idx]

            val adxVal = adxSeries.getOrNull(c3Idx) ?: computeDirectionalStrengthFallback(candles, c3Idx)
            val isTrending = isTrendingMarket(
                candles = candles,
                index = c3Idx,
                adxVal = adxVal,
                ema9Val = ema9.getOrNull(c3Idx),
                ema20Val = ema20.getOrNull(c3Idx),
                atrVal = atr14.getOrNull(c3Idx)
            )
            if (!isTrending) continue

            // Bearish: 2 Green followed by 3 strong Red continuation candles
            if (isBullish(s1) && isBullish(s2) &&
                isStrongBearish(c1) && isStrongBearish(c2) && isStrongBearish(c3) &&
                c2.close < c1.close &&
                // Manual: Candle 3 must close beyond the BODY extreme of Candle 2.
                c3.close < min(c2.open, c2.close) &&
                isPureContinuation(candles, c3Idx)
            ) {
                // Manual: 50% mathematical midpoint of the three-candle formation, measured from
                // the open of Candle 1 to the close of Candle 3.
                val slDouble = (c1.open + c3.close) / 2.0
                // Manual: market order at the exact closing second of the 3rd candle.
                val entryDouble = c3.close
                if (slDouble <= entryDouble) continue

                val risk = slDouble - entryDouble
                val targetDouble = max(0.05, entryDouble - TARGET_RR_MULTIPLE * risk)
                val triggered = true

                return ContinuationSetup(
                    symbol = symbol,
                    timeframe = timeframe,
                    side = OrderSide.SELL,
                    entryPrice = bd(entryDouble),
                    stopLossPrice = bd(slDouble),
                    targetPrice = bd(targetDouble),
                    riskRewardRatio = TARGET_RR_MULTIPLE,
                    adxValue = adxVal,
                    patternStartIndex = c3Idx - 4,
                    triggerBarIndex = c3Idx,
                    isTriggered = triggered,
                    summary = "2 Green → 3 Red continuation on ${timeframe.label}. Entry at 3rd close (${bd(entryDouble)}), 50% formation midpoint SL (${bd(slDouble)}), 1:2 Target (${bd(targetDouble)})."
                )
            }

            // Bullish: 2 Red followed by 3 strong Green continuation candles
            if (isBearish(s1) && isBearish(s2) &&
                isStrongBullish(c1) && isStrongBullish(c2) && isStrongBullish(c3) &&
                c2.close > c1.close &&
                // Manual: Candle 3 must close beyond the BODY extreme of Candle 2.
                c3.close > max(c2.open, c2.close) &&
                isPureContinuation(candles, c3Idx)
            ) {
                // Manual: 50% mathematical midpoint of the three-candle formation, measured from
                // the open of Candle 1 to the close of Candle 3.
                val slDouble = (c1.open + c3.close) / 2.0
                // Manual: market order at the exact closing second of the 3rd candle.
                val entryDouble = c3.close
                if (entryDouble <= slDouble) continue

                val risk = entryDouble - slDouble
                val targetDouble = entryDouble + TARGET_RR_MULTIPLE * risk
                val triggered = true

                return ContinuationSetup(
                    symbol = symbol,
                    timeframe = timeframe,
                    side = OrderSide.BUY,
                    entryPrice = bd(entryDouble),
                    stopLossPrice = bd(slDouble),
                    targetPrice = bd(targetDouble),
                    riskRewardRatio = TARGET_RR_MULTIPLE,
                    adxValue = adxVal,
                    patternStartIndex = c3Idx - 4,
                    triggerBarIndex = c3Idx,
                    isTriggered = triggered,
                    summary = "2 Red → 3 Green continuation on ${timeframe.label}. Entry at 3rd close (${bd(entryDouble)}), 50% formation midpoint SL (${bd(slDouble)}), 1:2 Target (${bd(targetDouble)})."
                )
            }
        }
        return null
    }

    /**
     * Manual §7.3 displacement purity: reject the formation when any of the three continuation
     * candles is a Neutral Marubozu (news spike with extreme wicks and a collapsed body, or a
     * symmetric-wick consolidation print).
     */
    private fun isPureContinuation(candles: List<Candle>, thirdIndex: Int): Boolean {
        val avgRange = com.example.domain.pattern.CandleQuality.averageRange(
            candles = candles,
            endIndex = thirdIndex,
            lookback = 14
        )
        for (i in (thirdIndex - 2)..thirdIndex) {
            val c = candles.getOrNull(i) ?: return false
            if (com.example.domain.pattern.InstitutionalCandleFilters.isNeutralMarubozu(c, avgRange)) {
                return false
            }
        }
        return true
    }

    private fun isBullish(c: Candle): Boolean = c.close > c.open

    private fun isBearish(c: Candle): Boolean = c.close < c.open

    private fun isStrongBullish(c: Candle): Boolean {
        val range = c.high - c.low
        if (range <= 1e-9 || c.close <= c.open) return false
        return ((c.close - c.open) / range) >= MIN_CONTINUATION_BODY_RATIO
    }

    private fun isStrongBearish(c: Candle): Boolean {
        val range = c.high - c.low
        if (range <= 1e-9 || c.close >= c.open) return false
        return ((c.open - c.close) / range) >= MIN_CONTINUATION_BODY_RATIO
    }

    private fun isTrendingMarket(
        candles: List<Candle>,
        index: Int,
        adxVal: Double,
        ema9Val: Double?,
        ema20Val: Double?,
        atrVal: Double?
    ): Boolean {
        if (adxVal >= MIN_TRENDING_ADX) return true
        // Secondary trend check for shorter series (< 28 bars) where Wilder ADX hasn't warmed up:
        // Require EMA9/EMA20 separation AND net displacement across the last 8 bars.
        val windowStart = max(0, index - 7)
        val netMove = abs(candles[index].close - candles[windowStart].close)
        var totalPath = 0.0
        for (i in (windowStart + 1)..index) {
            totalPath += abs(candles[i].close - candles[i - 1].close)
        }
        val efficiencyRatio = if (totalPath > 1e-9) netMove / totalPath else 0.0
        val emaSpreadOk = if (ema9Val != null && ema20Val != null && atrVal != null && atrVal > 1e-9) {
            abs(ema9Val - ema20Val) >= 0.30 * atrVal
        } else {
            efficiencyRatio >= 0.42
        }
        return efficiencyRatio >= 0.38 && emaSpreadOk
    }

    private fun computeDirectionalStrengthFallback(candles: List<Candle>, index: Int): Double {
        val start = max(0, index - 9)
        var totalRange = 0.0
        for (i in start..index) {
            totalRange += (candles[i].high - candles[i].low)
        }
        val net = abs(candles[index].close - candles[start].close)
        return if (totalRange > 1e-9) ((net / totalRange) * 100.0).coerceIn(0.0, 100.0) else 0.0
    }

    private fun bd(value: Double): BigDecimal =
        BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP)
}

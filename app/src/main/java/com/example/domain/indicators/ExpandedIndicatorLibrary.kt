package com.example.domain.indicators

import com.example.domain.signal.Candle
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** High-level category grouping for the expanded technical indicator library. */
enum class IndicatorCategory(val label: String) {
    MOVING_AVERAGES("Moving Averages"),
    MOMENTUM("Momentum"),
    TREND("Trend"),
    VOLATILITY("Volatility"),
    VOLUME("Volume")
}

/**
 * Metadata entry for one pre-built indicator in [ExpandedIndicatorLibrary.CATALOG].
 *
 * @property id Stable identifier (e.g. `"ema"`, `"supertrend"`, `"rsi"`).
 * @property displayName Human-readable indicator name.
 * @property category Functional category.
 * @property isPriceOverlay True when plotted on the price axis; false when plotted in a separate oscillator pane.
 * @property defaultPeriod Default lookback window length.
 * @property description Short technical summary.
 */
data class IndicatorCatalogEntry(
    val id: String,
    val displayName: String,
    val category: IndicatorCategory,
    val isPriceOverlay: Boolean,
    val defaultPeriod: Int,
    val description: String
)

/** Three-band volatility channel output (Bollinger, Keltner, Donchian). */
data class BandSeries(
    val upper: List<Double?>,
    val middle: List<Double?>,
    val lower: List<Double?>
)

/** MACD indicator output series. */
data class MacdSeries(
    val macdLine: List<Double?>,
    val signalLine: List<Double?>,
    val histogram: List<Double?>
)

/** Stochastic oscillator `%K` and `%D` output series. */
data class StochasticSeries(
    val percentK: List<Double?>,
    val percentD: List<Double?>
)

/** Directional Movement & ADX output series. */
data class AdxSeries(
    val adx: List<Double?>,
    val plusDi: List<Double?>,
    val minusDi: List<Double?>
)

/** Aroon Up & Aroon Down output series. */
data class AroonSeries(
    val up: List<Double?>,
    val down: List<Double?>
)

/** SuperTrend line and trend direction (`+1` bullish, `-1` bearish). */
data class SuperTrendSeries(
    val line: List<Double?>,
    val direction: List<Int>
)

/** Ichimoku Cloud core components. */
data class IchimokuSeries(
    val tenkanSen: List<Double?>,
    val kijunSen: List<Double?>,
    val senkouSpanA: List<Double?>,
    val senkouSpanB: List<Double?>
)

/** Vortex Indicator (`VI+`, `VI-`) output series. */
data class VortexSeries(
    val viPlus: List<Double?>,
    val viMinus: List<Double?>
)

/** Chained transform available in the Indicator-on-Indicator pipeline. */
enum class ChainedTransformType(val label: String) {
    SMA("SMA Smoothing"),
    EMA("EMA Smoothing"),
    WMA("WMA Smoothing"),
    HMA("HMA Smoothing"),
    RSI("RSI of Series"),
    ROC("Rate of Change %"),
    STDEV("Rolling StdDev"),
    BB_UPPER("Bollinger Upper (+2σ)"),
    BB_LOWER("Bollinger Lower (-2σ)")
}

/**
 * Result of an Indicator-on-Indicator pipeline calculation.
 *
 * @property baseLabel Label of the base series (e.g. `"RSI(14)"`).
 * @property chainedLabel Label of the composed series (e.g. `"EMA(RSI(14), 9)"`).
 * @property baseSeries Computed base indicator values aligned to candles.
 * @property chainedSeries Computed derived indicator values aligned to candles.
 * @property isPriceOverlay Whether the result shares the candle price axis.
 */
data class IndicatorOnIndicatorResult(
    val baseLabel: String,
    val chainedLabel: String,
    val baseSeries: List<Double?>,
    val chainedSeries: List<Double?>,
    val isPriceOverlay: Boolean
)

/**
 * Pure-Kotlin library of 30+ technical indicators using [Double] math with zero Android imports.
 *
 * All functions accept arbitrary [List] series or [Candle] lists and return index-aligned outputs
 * (`null` during warm-up periods).
 */
object ExpandedIndicatorLibrary {

    /** Registry of 32 built-in indicators exposed in the Lipi Studio & GoCharting indicator picker. */
    val CATALOG: List<IndicatorCatalogEntry> = listOf(
        // Moving Averages (8)
        IndicatorCatalogEntry("sma", "Simple Moving Average (SMA)", IndicatorCategory.MOVING_AVERAGES, true, 20, "Arithmetic mean over N bars"),
        IndicatorCatalogEntry("ema", "Exponential Moving Average (EMA)", IndicatorCategory.MOVING_AVERAGES, true, 20, "Exponentially weighted moving average"),
        IndicatorCatalogEntry("wma", "Weighted Moving Average (WMA)", IndicatorCategory.MOVING_AVERAGES, true, 20, "Linearly weighted moving average"),
        IndicatorCatalogEntry("rma", "Wilder's Smoothed MA (RMA)", IndicatorCategory.MOVING_AVERAGES, true, 14, "Wilder smoothing used in RSI and ATR"),
        IndicatorCatalogEntry("hma", "Hull Moving Average (HMA)", IndicatorCategory.MOVING_AVERAGES, true, 16, "Low-lag weighted moving average"),
        IndicatorCatalogEntry("dema", "Double Exponential MA (DEMA)", IndicatorCategory.MOVING_AVERAGES, true, 20, "Reduced-lag double EMA"),
        IndicatorCatalogEntry("tema", "Triple Exponential MA (TEMA)", IndicatorCategory.MOVING_AVERAGES, true, 20, "Ultra-responsive triple EMA"),
        IndicatorCatalogEntry("vwma", "Volume Weighted MA (VWMA)", IndicatorCategory.MOVING_AVERAGES, true, 20, "Price average weighted by bar volume"),
        // Momentum (10)
        IndicatorCatalogEntry("rsi", "Relative Strength Index (RSI)", IndicatorCategory.MOMENTUM, false, 14, "Wilder momentum oscillator (0–100)"),
        IndicatorCatalogEntry("stoch_k", "Stochastic %K", IndicatorCategory.MOMENTUM, false, 14, "Close position within N-bar range"),
        IndicatorCatalogEntry("stoch_rsi", "Stochastic RSI", IndicatorCategory.MOMENTUM, false, 14, "Stochastic oscillator applied to RSI"),
        IndicatorCatalogEntry("macd", "MACD Line (12, 26, 9)", IndicatorCategory.MOMENTUM, false, 12, "EMA(12) minus EMA(26)"),
        IndicatorCatalogEntry("cci", "Commodity Channel Index (CCI)", IndicatorCategory.MOMENTUM, false, 20, "Deviation from typical-price mean"),
        IndicatorCatalogEntry("williams_r", "Williams %R", IndicatorCategory.MOMENTUM, false, 14, "Momentum oscillator (-100 to 0)"),
        IndicatorCatalogEntry("roc", "Rate of Change (ROC %)", IndicatorCategory.MOMENTUM, false, 12, "Percentage price change over N bars"),
        IndicatorCatalogEntry("mfi", "Money Flow Index (MFI)", IndicatorCategory.MOMENTUM, false, 14, "Volume-weighted RSI (0–100)"),
        IndicatorCatalogEntry("cmo", "Chande Momentum Oscillator", IndicatorCategory.MOMENTUM, false, 14, "Normalized up vs down momentum (-100..+100)"),
        IndicatorCatalogEntry("ultimate_osc", "Ultimate Oscillator", IndicatorCategory.MOMENTUM, false, 14, "Multi-horizon buying pressure oscillator"),
        // Trend (6)
        IndicatorCatalogEntry("adx", "Average Directional Index (ADX)", IndicatorCategory.TREND, false, 14, "Trend strength oscillator"),
        IndicatorCatalogEntry("aroon_up", "Aroon Up", IndicatorCategory.TREND, false, 14, "Bars since N-period high (0–100)"),
        IndicatorCatalogEntry("supertrend", "SuperTrend (10, 3.0)", IndicatorCategory.TREND, true, 10, "ATR-based trailing trend stop"),
        IndicatorCatalogEntry("psar", "Parabolic SAR", IndicatorCategory.TREND, true, 14, "Accelerating stop-and-reverse dots"),
        IndicatorCatalogEntry("ichimoku_tenkan", "Ichimoku Tenkan-Sen", IndicatorCategory.TREND, true, 9, "Conversion line midpoint"),
        IndicatorCatalogEntry("vortex_plus", "Vortex VI+", IndicatorCategory.TREND, false, 14, "Positive trend vortex oscillator"),
        // Volatility (5)
        IndicatorCatalogEntry("atr", "Average True Range (ATR)", IndicatorCategory.VOLATILITY, false, 14, "Wilder average bar volatility"),
        IndicatorCatalogEntry("bb_upper", "Bollinger Bands (20, 2.0)", IndicatorCategory.VOLATILITY, true, 20, "SMA ± 2σ volatility envelope"),
        IndicatorCatalogEntry("keltner_upper", "Keltner Channels (20, 2.0)", IndicatorCategory.VOLATILITY, true, 20, "EMA ± 2×ATR volatility channel"),
        IndicatorCatalogEntry("donchian_high", "Donchian Channels (20)", IndicatorCategory.VOLATILITY, true, 20, "Rolling N-bar high/low channel"),
        IndicatorCatalogEntry("hist_vol", "Historical Volatility (%)", IndicatorCategory.VOLATILITY, false, 20, "Annualized log-return volatility"),
        // Volume (3)
        IndicatorCatalogEntry("obv", "On-Balance Volume (OBV)", IndicatorCategory.VOLUME, false, 14, "Cumulative volume flow"),
        IndicatorCatalogEntry("vwap", "Session VWAP", IndicatorCategory.VOLUME, true, 20, "Volume-weighted average price"),
        IndicatorCatalogEntry("cmf", "Chaikin Money Flow (CMF)", IndicatorCategory.VOLUME, false, 20, "Volume-weighted accumulation/distribution")
    )

    // -------------------------------------------------------------------------
    // Moving Averages
    // -------------------------------------------------------------------------

    /** Simple Moving Average over nullable [source] values. */
    fun sma(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val out = MutableList<Double?>(source.size) { null }
        for (i in source.indices) {
            if (i + 1 < len) continue
            var sum = 0.0
            var valid = true
            for (j in (i - len + 1)..i) {
                val v = source[j]
                if (v == null || !v.isFinite()) {
                    valid = false
                    break
                }
                sum += v
            }
            if (valid) out[i] = sum / len
        }
        return out
    }

    /** Exponential Moving Average over nullable [source] values. */
    fun ema(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val k = 2.0 / (len + 1.0)
        val out = MutableList<Double?>(source.size) { null }
        var prev: Double? = null
        var seedSum = 0.0
        var seedCount = 0
        for (i in source.indices) {
            val v = source[i] ?: continue
            if (!v.isFinite()) continue
            if (prev == null) {
                seedSum += v
                seedCount++
                if (seedCount == len) {
                    prev = seedSum / len
                    out[i] = prev
                }
            } else {
                prev = (v - prev) * k + prev
                out[i] = prev
            }
        }
        return out
    }

    /** Linearly Weighted Moving Average (WMA). */
    fun wma(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val denom = len * (len + 1) / 2.0
        val out = MutableList<Double?>(source.size) { null }
        for (i in source.indices) {
            if (i + 1 < len) continue
            var weighted = 0.0
            var valid = true
            for (w in 1..len) {
                val v = source[i - len + w]
                if (v == null || !v.isFinite()) {
                    valid = false
                    break
                }
                weighted += v * w
            }
            if (valid) out[i] = weighted / denom
        }
        return out
    }

    /** Wilder's Running/Smoothed Moving Average (RMA). */
    fun rma(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val alpha = 1.0 / len
        val out = MutableList<Double?>(source.size) { null }
        var prev: Double? = null
        var seedSum = 0.0
        var seedCount = 0
        for (i in source.indices) {
            val v = source[i] ?: continue
            if (!v.isFinite()) continue
            if (prev == null) {
                seedSum += v
                seedCount++
                if (seedCount == len) {
                    prev = seedSum / len
                    out[i] = prev
                }
            } else {
                prev = alpha * v + (1.0 - alpha) * prev
                out[i] = prev
            }
        }
        return out
    }

    /** Hull Moving Average: `WMA(2 * WMA(n/2) - WMA(n), sqrt(n))`. */
    fun hma(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(2)
        val half = max(1, len / 2)
        val sqrtLen = max(1, sqrt(len.toDouble()).roundToInt())
        val wmaHalf = wma(source, half)
        val wmaFull = wma(source, len)
        val diff = source.indices.map { i ->
            val a = wmaHalf[i]
            val b = wmaFull[i]
            if (a != null && b != null) 2.0 * a - b else null
        }
        return wma(diff, sqrtLen)
    }

    /** Double Exponential Moving Average: `2 * EMA - EMA(EMA)`. */
    fun dema(source: List<Double?>, period: Int): List<Double?> {
        val e1 = ema(source, period)
        val e2 = ema(e1, period)
        return source.indices.map { i ->
            val a = e1[i]
            val b = e2[i]
            if (a != null && b != null) 2.0 * a - b else null
        }
    }

    /** Triple Exponential Moving Average: `3 * EMA1 - 3 * EMA2 + EMA3`. */
    fun tema(source: List<Double?>, period: Int): List<Double?> {
        val e1 = ema(source, period)
        val e2 = ema(e1, period)
        val e3 = ema(e2, period)
        return source.indices.map { i ->
            val a = e1[i]
            val b = e2[i]
            val c = e3[i]
            if (a != null && b != null && c != null) 3.0 * a - 3.0 * b + c else null
        }
    }

    /** Volume Weighted Moving Average over [candles]. */
    fun vwma(candles: List<Candle>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val out = MutableList<Double?>(candles.size) { null }
        for (i in candles.indices) {
            if (i + 1 < len) continue
            var pv = 0.0
            var vol = 0.0
            for (j in (i - len + 1)..i) {
                val c = candles[j]
                val v = max(c.volume, 0.0)
                pv += c.close * v
                vol += v
            }
            out[i] = if (vol > 0.0) pv / vol else candles[i].close
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Rolling Stats & Helpers
    // -------------------------------------------------------------------------

    /** Rolling population standard deviation over nullable [source]. */
    fun stdev(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(2)
        val mean = sma(source, len)
        val out = MutableList<Double?>(source.size) { null }
        for (i in source.indices) {
            val m = mean[i] ?: continue
            var sumSq = 0.0
            var valid = true
            for (j in (i - len + 1)..i) {
                val v = source[j]
                if (v == null || !v.isFinite()) {
                    valid = false
                    break
                }
                val d = v - m
                sumSq += d * d
            }
            if (valid) out[i] = sqrt(sumSq / len)
        }
        return out
    }

    /** Rolling N-bar maximum. */
    fun highest(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val out = MutableList<Double?>(source.size) { null }
        for (i in source.indices) {
            if (i + 1 < len) continue
            var hi = Double.NEGATIVE_INFINITY
            var any = false
            for (j in (i - len + 1)..i) {
                val v = source[j]
                if (v != null && v.isFinite()) {
                    hi = max(hi, v)
                    any = true
                }
            }
            if (any) out[i] = hi
        }
        return out
    }

    /** Rolling N-bar minimum. */
    fun lowest(source: List<Double?>, period: Int): List<Double?> {
        val len = period.coerceAtLeast(1)
        val out = MutableList<Double?>(source.size) { null }
        for (i in source.indices) {
            if (i + 1 < len) continue
            var lo = Double.POSITIVE_INFINITY
            var any = false
            for (j in (i - len + 1)..i) {
                val v = source[j]
                if (v != null && v.isFinite()) {
                    lo = min(lo, v)
                    any = true
                }
            }
            if (any) out[i] = lo
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Momentum Indicators
    // -------------------------------------------------------------------------

    /** Wilder Relative Strength Index (0..100). */
    fun rsi(source: List<Double?>, period: Int = 14): List<Double?> {
        val len = period.coerceAtLeast(2)
        val gains = MutableList<Double?>(source.size) { null }
        val losses = MutableList<Double?>(source.size) { null }
        for (i in 1 until source.size) {
            val cur = source[i]
            val prev = source[i - 1]
            if (cur != null && prev != null) {
                val diff = cur - prev
                gains[i] = if (diff > 0.0) diff else 0.0
                losses[i] = if (diff < 0.0) -diff else 0.0
            }
        }
        val avgGain = rma(gains, len)
        val avgLoss = rma(losses, len)
        return source.indices.map { i ->
            val g = avgGain[i]
            val l = avgLoss[i]
            when {
                g == null || l == null -> null
                l == 0.0 -> if (g == 0.0) 50.0 else 100.0
                else -> 100.0 - (100.0 / (1.0 + g / l))
            }
        }
    }

    /** Stochastic Oscillator (`%K`, `%D`). */
    fun stochastic(candles: List<Candle>, kPeriod: Int = 14, dPeriod: Int = 3): StochasticSeries {
        val highs = highest(candles.map { it.high }, kPeriod)
        val lows = lowest(candles.map { it.low }, kPeriod)
        val k = candles.indices.map { i ->
            val h = highs[i]
            val l = lows[i]
            if (h != null && l != null && h > l) {
                ((candles[i].close - l) / (h - l)) * 100.0
            } else if (h != null && l != null) {
                50.0
            } else {
                null
            }
        }
        return StochasticSeries(percentK = k, percentD = sma(k, dPeriod))
    }

    /** Stochastic RSI (0..100). */
    fun stochRsi(source: List<Double?>, rsiPeriod: Int = 14, stochPeriod: Int = 14): List<Double?> {
        val r = rsi(source, rsiPeriod)
        val hi = highest(r, stochPeriod)
        val lo = lowest(r, stochPeriod)
        return source.indices.map { i ->
            val v = r[i]
            val h = hi[i]
            val l = lo[i]
            if (v != null && h != null && l != null) {
                if (h > l) ((v - l) / (h - l)) * 100.0 else 50.0
            } else {
                null
            }
        }
    }

    /** Moving Average Convergence Divergence (MACD). */
    fun macd(source: List<Double?>, fast: Int = 12, slow: Int = 26, signal: Int = 9): MacdSeries {
        val fastEma = ema(source, fast)
        val slowEma = ema(source, slow)
        val macdLine = source.indices.map { i ->
            val f = fastEma[i]
            val s = slowEma[i]
            if (f != null && s != null) f - s else null
        }
        val signalLine = ema(macdLine, signal)
        val hist = source.indices.map { i ->
            val m = macdLine[i]
            val sg = signalLine[i]
            if (m != null && sg != null) m - sg else null
        }
        return MacdSeries(macdLine = macdLine, signalLine = signalLine, histogram = hist)
    }

    /** Commodity Channel Index (CCI). */
    fun cci(candles: List<Candle>, period: Int = 20): List<Double?> {
        val len = period.coerceAtLeast(2)
        val tp: List<Double?> = candles.map { (it.high + it.low + it.close) / 3.0 }
        val tpSma = sma(tp, len)
        val out = MutableList<Double?>(candles.size) { null }
        for (i in candles.indices) {
            val mean = tpSma[i] ?: continue
            var devSum = 0.0
            for (j in (i - len + 1)..i) {
                devSum += abs((tp[j] ?: mean) - mean)
            }
            val meanDev = devSum / len
            out[i] = if (meanDev > 1e-9) ((tp[i] ?: mean) - mean) / (0.015 * meanDev) else 0.0
        }
        return out
    }

    /** Williams %R (-100..0). */
    fun williamsR(candles: List<Candle>, period: Int = 14): List<Double?> {
        val highs = highest(candles.map { it.high }, period)
        val lows = lowest(candles.map { it.low }, period)
        return candles.indices.map { i ->
            val h = highs[i]
            val l = lows[i]
            if (h != null && l != null) {
                if (h > l) ((h - candles[i].close) / (h - l)) * -100.0 else -50.0
            } else {
                null
            }
        }
    }

    /** Rate of Change (%) over [period] bars. */
    fun roc(source: List<Double?>, period: Int = 12): List<Double?> {
        val len = period.coerceAtLeast(1)
        return source.indices.map { i ->
            if (i < len) null
            else {
                val cur = source[i]
                val prev = source[i - len]
                if (cur != null && prev != null && abs(prev) > 1e-9) ((cur - prev) / prev) * 100.0 else null
            }
        }
    }

    /** Money Flow Index (MFI, 0..100). */
    fun mfi(candles: List<Candle>, period: Int = 14): List<Double?> {
        val len = period.coerceAtLeast(2)
        val out = MutableList<Double?>(candles.size) { null }
        val posFlow = DoubleArray(candles.size)
        val negFlow = DoubleArray(candles.size)
        for (i in 1 until candles.size) {
            val tpCur = (candles[i].high + candles[i].low + candles[i].close) / 3.0
            val tpPrev = (candles[i - 1].high + candles[i - 1].low + candles[i - 1].close) / 3.0
            val rawMf = tpCur * max(candles[i].volume, 0.0)
            if (tpCur >= tpPrev) posFlow[i] = rawMf else negFlow[i] = rawMf
        }
        for (i in len until candles.size) {
            var pos = 0.0
            var neg = 0.0
            for (j in (i - len + 1)..i) {
                pos += posFlow[j]
                neg += negFlow[j]
            }
            out[i] = when {
                neg == 0.0 && pos == 0.0 -> 50.0
                neg == 0.0 -> 100.0
                else -> 100.0 - (100.0 / (1.0 + pos / neg))
            }
        }
        return out
    }

    /** Chande Momentum Oscillator (-100..+100). */
    fun cmo(source: List<Double?>, period: Int = 14): List<Double?> {
        val len = period.coerceAtLeast(2)
        val out = MutableList<Double?>(source.size) { null }
        for (i in len until source.size) {
            var up = 0.0
            var down = 0.0
            var valid = true
            for (j in (i - len + 1)..i) {
                val c = source[j]
                val p = source[j - 1]
                if (c == null || p == null) {
                    valid = false
                    break
                }
                val d = c - p
                if (d > 0) up += d else down += -d
            }
            if (valid) {
                val denom = up + down
                out[i] = if (denom > 1e-9) 100.0 * (up - down) / denom else 0.0
            }
        }
        return out
    }

    /** Ultimate Oscillator (7 / 14 / 28). */
    fun ultimateOscillator(candles: List<Candle>): List<Double?> {
        val bp = DoubleArray(candles.size)
        val tr = DoubleArray(candles.size)
        for (i in 1 until candles.size) {
            val prevClose = candles[i - 1].close
            val tl = min(candles[i].low, prevClose)
            val th = max(candles[i].high, prevClose)
            bp[i] = candles[i].close - tl
            tr[i] = max(th - tl, 1e-9)
        }
        val out = MutableList<Double?>(candles.size) { null }
        for (i in 28 until candles.size) {
            fun avg(n: Int): Double {
                var bpSum = 0.0
                var trSum = 0.0
                for (j in (i - n + 1)..i) {
                    bpSum += bp[j]
                    trSum += tr[j]
                }
                return if (trSum > 1e-9) bpSum / trSum else 0.5
            }
            out[i] = 100.0 * (4.0 * avg(7) + 2.0 * avg(14) + avg(28)) / 7.0
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Volatility Indicators
    // -------------------------------------------------------------------------

    /** Wilder Average True Range (ATR). */
    fun atr(candles: List<Candle>, period: Int = 14): List<Double?> {
        if (candles.isEmpty()) return emptyList()
        val tr: List<Double?> = candles.indices.map { i ->
            val c = candles[i]
            if (i == 0) c.high - c.low
            else {
                val prevClose = candles[i - 1].close
                max(c.high - c.low, max(abs(c.high - prevClose), abs(c.low - prevClose)))
            }
        }
        return rma(tr, period)
    }

    /** Bollinger Bands (Middle SMA, Upper +mult×σ, Lower -mult×σ). */
    fun bollingerBands(source: List<Double?>, period: Int = 20, multiplier: Double = 2.0): BandSeries {
        val mid = sma(source, period)
        val sd = stdev(source, period)
        val upper = source.indices.map { i ->
            val m = mid[i]; val s = sd[i]
            if (m != null && s != null) m + multiplier * s else null
        }
        val lower = source.indices.map { i ->
            val m = mid[i]; val s = sd[i]
            if (m != null && s != null) m - multiplier * s else null
        }
        return BandSeries(upper = upper, middle = mid, lower = lower)
    }

    /** Keltner Channels (Middle EMA, Upper/Lower ±mult×ATR). */
    fun keltnerChannels(candles: List<Candle>, period: Int = 20, multiplier: Double = 2.0): BandSeries {
        val mid = ema(candles.map { it.close }, period)
        val a = atr(candles, period)
        val upper = candles.indices.map { i ->
            val m = mid[i]; val v = a[i]
            if (m != null && v != null) m + multiplier * v else null
        }
        val lower = candles.indices.map { i ->
            val m = mid[i]; val v = a[i]
            if (m != null && v != null) m - multiplier * v else null
        }
        return BandSeries(upper = upper, middle = mid, lower = lower)
    }

    /** Donchian Channels (Rolling N-bar High, Midpoint, Low). */
    fun donchianChannels(candles: List<Candle>, period: Int = 20): BandSeries {
        val upper = highest(candles.map { it.high }, period)
        val lower = lowest(candles.map { it.low }, period)
        val mid = candles.indices.map { i ->
            val u = upper[i]; val l = lower[i]
            if (u != null && l != null) (u + l) / 2.0 else null
        }
        return BandSeries(upper = upper, middle = mid, lower = lower)
    }

    /** Annualized Historical Volatility (%) using log returns. */
    fun historicalVolatility(candles: List<Candle>, period: Int = 20): List<Double?> {
        val returns: List<Double?> = candles.indices.map { i ->
            if (i == 0 || candles[i - 1].close <= 0.0 || candles[i].close <= 0.0) null
            else ln(candles[i].close / candles[i - 1].close)
        }
        val sd = stdev(returns, period)
        return sd.map { it?.let { v -> v * sqrt(252.0) * 100.0 } }
    }

    // -------------------------------------------------------------------------
    // Trend Indicators
    // -------------------------------------------------------------------------

    /** Average Directional Index (ADX, +DI, -DI). */
    fun adx(candles: List<Candle>, period: Int = 14): AdxSeries {
        if (candles.size < 2) return AdxSeries(emptyList(), emptyList(), emptyList())
        val tr = MutableList<Double?>(candles.size) { null }
        val plusDm = MutableList<Double?>(candles.size) { null }
        val minusDm = MutableList<Double?>(candles.size) { null }
        for (i in 1 until candles.size) {
            val c = candles[i]
            val p = candles[i - 1]
            tr[i] = max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
            val upMove = c.high - p.high
            val downMove = p.low - c.low
            plusDm[i] = if (upMove > downMove && upMove > 0.0) upMove else 0.0
            minusDm[i] = if (downMove > upMove && downMove > 0.0) downMove else 0.0
        }
        val atrSeries = rma(tr, period)
        val smoothPlus = rma(plusDm, period)
        val smoothMinus = rma(minusDm, period)
        val pDi = candles.indices.map { i ->
            val a = atrSeries[i]; val p = smoothPlus[i]
            if (a != null && p != null && a > 1e-9) 100.0 * p / a else null
        }
        val mDi = candles.indices.map { i ->
            val a = atrSeries[i]; val m = smoothMinus[i]
            if (a != null && m != null && a > 1e-9) 100.0 * m / a else null
        }
        val dx = candles.indices.map { i ->
            val p = pDi[i]; val m = mDi[i]
            if (p != null && m != null) {
                val sum = p + m
                if (sum > 1e-9) 100.0 * abs(p - m) / sum else 0.0
            } else null
        }
        return AdxSeries(adx = rma(dx, period), plusDi = pDi, minusDi = mDi)
    }

    /** Aroon Up and Aroon Down (0..100). */
    fun aroon(candles: List<Candle>, period: Int = 14): AroonSeries {
        val len = period.coerceAtLeast(2)
        val up = MutableList<Double?>(candles.size) { null }
        val down = MutableList<Double?>(candles.size) { null }
        for (i in len until candles.size) {
            var hiIdx = i
            var loIdx = i
            for (j in (i - len)..i) {
                if (candles[j].high >= candles[hiIdx].high) hiIdx = j
                if (candles[j].low <= candles[loIdx].low) loIdx = j
            }
            up[i] = ((len - (i - hiIdx)).toDouble() / len) * 100.0
            down[i] = ((len - (i - loIdx)).toDouble() / len) * 100.0
        }
        return AroonSeries(up = up, down = down)
    }

    /** SuperTrend trailing stop line & direction (`+1` bullish, `-1` bearish). */
    fun supertrend(candles: List<Candle>, period: Int = 10, multiplier: Double = 3.0): SuperTrendSeries {
        val atrVals = atr(candles, period)
        val line = MutableList<Double?>(candles.size) { null }
        val dir = MutableList(candles.size) { 1 }
        var finalUpper = 0.0
        var finalLower = 0.0
        var initialized = false

        for (i in candles.indices) {
            val a = atrVals[i] ?: continue
            val hl2 = (candles[i].high + candles[i].low) / 2.0
            val basicUpper = hl2 + multiplier * a
            val basicLower = hl2 - multiplier * a
            if (!initialized) {
                finalUpper = basicUpper
                finalLower = basicLower
                dir[i] = 1
                line[i] = finalLower
                initialized = true
                continue
            }
            val prevClose = candles[i - 1].close
            finalUpper = if (basicUpper < finalUpper || prevClose > finalUpper) basicUpper else finalUpper
            finalLower = if (basicLower > finalLower || prevClose < finalLower) basicLower else finalLower
            val prevDir = dir[i - 1]
            val curDir = when {
                prevDir == 1 && candles[i].close < finalLower -> -1
                prevDir == -1 && candles[i].close > finalUpper -> 1
                else -> prevDir
            }
            dir[i] = curDir
            line[i] = if (curDir == 1) finalLower else finalUpper
        }
        return SuperTrendSeries(line = line, direction = dir)
    }

    /** Parabolic SAR trailing stop. */
    fun parabolicSar(candles: List<Candle>, step: Double = 0.02, maxStep: Double = 0.2): List<Double?> {
        if (candles.size < 2) return List(candles.size) { null }
        val out = MutableList<Double?>(candles.size) { null }
        var isUp = candles[1].close >= candles[0].close
        var sar = if (isUp) candles[0].low else candles[0].high
        var ep = if (isUp) candles[1].high else candles[1].low
        var af = step
        out[0] = sar
        for (i in 1 until candles.size) {
            sar += af * (ep - sar)
            if (isUp) {
                sar = min(sar, candles[i - 1].low)
                if (i >= 2) sar = min(sar, candles[i - 2].low)
                if (candles[i].low < sar) {
                    isUp = false
                    sar = ep
                    ep = candles[i].low
                    af = step
                } else if (candles[i].high > ep) {
                    ep = candles[i].high
                    af = min(af + step, maxStep)
                }
            } else {
                sar = max(sar, candles[i - 1].high)
                if (i >= 2) sar = max(sar, candles[i - 2].high)
                if (candles[i].high > sar) {
                    isUp = true
                    sar = ep
                    ep = candles[i].high
                    af = step
                } else if (candles[i].low < ep) {
                    ep = candles[i].low
                    af = min(af + step, maxStep)
                }
            }
            out[i] = sar
        }
        return out
    }

    /** Ichimoku Cloud core lines (9, 26, 52). */
    fun ichimoku(candles: List<Candle>): IchimokuSeries {
        fun midpoint(p: Int): List<Double?> {
            val h = highest(candles.map { it.high }, p)
            val l = lowest(candles.map { it.low }, p)
            return candles.indices.map { i ->
                val hv = h[i]; val lv = l[i]
                if (hv != null && lv != null) (hv + lv) / 2.0 else null
            }
        }
        val tenkan = midpoint(9)
        val kijun = midpoint(26)
        val spanA = candles.indices.map { i ->
            val t = tenkan[i]; val k = kijun[i]
            if (t != null && k != null) (t + k) / 2.0 else null
        }
        val spanB = midpoint(52)
        return IchimokuSeries(tenkan, kijun, spanA, spanB)
    }

    /** Vortex Indicator (`VI+` and `VI-`). */
    fun vortex(candles: List<Candle>, period: Int = 14): VortexSeries {
        val len = period.coerceAtLeast(2)
        val vmPlus = DoubleArray(candles.size)
        val vmMinus = DoubleArray(candles.size)
        val tr = DoubleArray(candles.size)
        for (i in 1 until candles.size) {
            val c = candles[i]; val p = candles[i - 1]
            vmPlus[i] = abs(c.high - p.low)
            vmMinus[i] = abs(c.low - p.high)
            tr[i] = max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
        }
        val viP = MutableList<Double?>(candles.size) { null }
        val viM = MutableList<Double?>(candles.size) { null }
        for (i in len until candles.size) {
            var sp = 0.0; var sm = 0.0; var st = 0.0
            for (j in (i - len + 1)..i) {
                sp += vmPlus[j]; sm += vmMinus[j]; st += tr[j]
            }
            if (st > 1e-9) {
                viP[i] = sp / st
                viM[i] = sm / st
            }
        }
        return VortexSeries(viP, viM)
    }

    // -------------------------------------------------------------------------
    // Volume Indicators
    // -------------------------------------------------------------------------

    /** On-Balance Volume (OBV). */
    fun obv(candles: List<Candle>): List<Double?> {
        if (candles.isEmpty()) return emptyList()
        val out = MutableList<Double?>(candles.size) { null }
        var acc = 0.0
        out[0] = 0.0
        for (i in 1 until candles.size) {
            acc += when {
                candles[i].close > candles[i - 1].close -> candles[i].volume
                candles[i].close < candles[i - 1].close -> -candles[i].volume
                else -> 0.0
            }
            out[i] = acc
        }
        return out
    }

    /** Cumulative Session VWAP. */
    fun vwap(candles: List<Candle>): List<Double?> {
        var pv = 0.0
        var vol = 0.0
        return candles.map { c ->
            val tp = (c.high + c.low + c.close) / 3.0
            val v = max(c.volume, 1.0)
            pv += tp * v
            vol += v
            pv / vol
        }
    }

    /** Chaikin Money Flow (CMF). */
    fun cmf(candles: List<Candle>, period: Int = 20): List<Double?> {
        val len = period.coerceAtLeast(2)
        val mfv = DoubleArray(candles.size)
        for (i in candles.indices) {
            val c = candles[i]
            val range = c.high - c.low
            val mult = if (range > 1e-9) ((c.close - c.low) - (c.high - c.close)) / range else 0.0
            mfv[i] = mult * max(c.volume, 0.0)
        }
        val out = MutableList<Double?>(candles.size) { null }
        for (i in (len - 1) until candles.size) {
            var mfSum = 0.0
            var volSum = 0.0
            for (j in (i - len + 1)..i) {
                mfSum += mfv[j]
                volSum += max(candles[j].volume, 0.0)
            }
            out[i] = if (volSum > 1e-9) mfSum / volSum else 0.0
        }
        return out
    }

    /** Evaluates any indicator ID from [CATALOG] with [period] on [candles]. */
    fun computeById(candles: List<Candle>, indicatorId: String, period: Int): List<Double?> {
        val closes: List<Double?> = candles.map { it.close }
        return when (indicatorId.lowercase()) {
            "sma" -> sma(closes, period)
            "ema" -> ema(closes, period)
            "wma" -> wma(closes, period)
            "rma" -> rma(closes, period)
            "hma" -> hma(closes, period)
            "dema" -> dema(closes, period)
            "tema" -> tema(closes, period)
            "vwma" -> vwma(candles, period)
            "rsi" -> rsi(closes, period)
            "stoch_k" -> stochastic(candles, period).percentK
            "stoch_rsi" -> stochRsi(closes, period, period)
            "macd" -> macd(closes).macdLine
            "cci" -> cci(candles, period)
            "williams_r" -> williamsR(candles, period)
            "roc" -> roc(closes, period)
            "mfi" -> mfi(candles, period)
            "cmo" -> cmo(closes, period)
            "ultimate_osc" -> ultimateOscillator(candles)
            "adx" -> adx(candles, period).adx
            "aroon_up" -> aroon(candles, period).up
            "supertrend" -> supertrend(candles, period).line
            "psar" -> parabolicSar(candles)
            "ichimoku_tenkan" -> ichimoku(candles).tenkanSen
            "vortex_plus" -> vortex(candles, period).viPlus
            "atr" -> atr(candles, period)
            "bb_upper" -> bollingerBands(closes, period).upper
            "keltner_upper" -> keltnerChannels(candles, period).upper
            "donchian_high" -> donchianChannels(candles, period).upper
            "hist_vol" -> historicalVolatility(candles, period)
            "obv" -> obv(candles)
            "vwap" -> vwap(candles)
            "cmf" -> cmf(candles, period)
            else -> sma(closes, period)
        }
    }
}

/**
 * Pure-Kotlin Indicator-on-Indicator pipeline enabling users to feed the output of any base
 * indicator (e.g., `RSI(14)`, `VWAP`, `MACD`) into a secondary indicator transform (e.g.,
 * `EMA(9)`, `SMA(20)`, `BB Upper`).
 */
object IndicatorOnIndicatorEngine {

    /**
     * Evaluates a base indicator followed by a chained secondary transform over the base series.
     *
     * @param candles Input OHLCV candle series.
     * @param baseIndicatorId Base indicator ID from [ExpandedIndicatorLibrary.CATALOG].
     * @param basePeriod Lookback period for the base indicator.
     * @param chainedTransform Secondary transform applied to the base output.
     * @param chainedPeriod Lookback period for the chained transform.
     */
    fun compute(
        candles: List<Candle>,
        baseIndicatorId: String,
        basePeriod: Int,
        chainedTransform: ChainedTransformType,
        chainedPeriod: Int
    ): IndicatorOnIndicatorResult {
        val entry = ExpandedIndicatorLibrary.CATALOG.firstOrNull { it.id == baseIndicatorId }
        val baseSeries = ExpandedIndicatorLibrary.computeById(candles, baseIndicatorId, basePeriod)
        val chained = when (chainedTransform) {
            ChainedTransformType.SMA -> ExpandedIndicatorLibrary.sma(baseSeries, chainedPeriod)
            ChainedTransformType.EMA -> ExpandedIndicatorLibrary.ema(baseSeries, chainedPeriod)
            ChainedTransformType.WMA -> ExpandedIndicatorLibrary.wma(baseSeries, chainedPeriod)
            ChainedTransformType.HMA -> ExpandedIndicatorLibrary.hma(baseSeries, chainedPeriod)
            ChainedTransformType.RSI -> ExpandedIndicatorLibrary.rsi(baseSeries, chainedPeriod)
            ChainedTransformType.ROC -> ExpandedIndicatorLibrary.roc(baseSeries, chainedPeriod)
            ChainedTransformType.STDEV -> ExpandedIndicatorLibrary.stdev(baseSeries, chainedPeriod)
            ChainedTransformType.BB_UPPER -> ExpandedIndicatorLibrary.bollingerBands(baseSeries, chainedPeriod).upper
            ChainedTransformType.BB_LOWER -> ExpandedIndicatorLibrary.bollingerBands(baseSeries, chainedPeriod).lower
        }
        val baseName = "${baseIndicatorId.uppercase()}($basePeriod)"
        val chainedName = "${chainedTransform.name}($baseName, $chainedPeriod)"
        val overlay = (entry?.isPriceOverlay == true) && chainedTransform !in setOf(
            ChainedTransformType.RSI,
            ChainedTransformType.ROC,
            ChainedTransformType.STDEV
        )
        return IndicatorOnIndicatorResult(
            baseLabel = baseName,
            chainedLabel = chainedName,
            baseSeries = baseSeries,
            chainedSeries = chained,
            isPriceOverlay = overlay
        )
    }
}

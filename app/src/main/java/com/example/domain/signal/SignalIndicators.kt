package com.example.domain.signal

import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.analysis.VwapPoint
import com.example.domain.model.MarketSegment
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-evaluation memo for indicator series, shared by every evaluator reading the same bars.
 *
 * The strategy engine runs 26 evaluators against one [SignalContext], and they overlap heavily:
 * across the set there were 34 separate `ema` calls, 23 `atr` and 16 `rsi`, and almost all of them
 * recomputed the same series over the same candles of the same timeframe. Each one also rebuilt its
 * own `candles.map { it.close }` list first. For one symbol that is roughly a hundred full passes
 * over the bar history, and the signal path repeats it per symbol every few seconds.
 *
 * So the series are computed once per (timeframe, indicator, parameters) and handed to whoever asks
 * next. The returned lists are the same instances every caller sees, which is safe because every
 * function in [TechnicalIndicators] returns a fresh list it does not retain and no evaluator mutates
 * what it is given — but it does mean a caller must not mutate one either.
 *
 * Only series over a whole timeframe's candles live here. Several evaluators deliberately compute
 * over a slice instead — a session, or `takeLast(60)` — and those stay direct calls, because the
 * window is part of what the strategy means rather than an implementation detail.
 *
 * A cache instance belongs to one [SignalContext] and dies with it, so nothing here needs
 * invalidation: a later evaluation builds a new context around new candles.
 */
class SignalIndicators(
    private val candlesByTimeframe: Map<Timeframe, List<Candle>>,
    /**
     * Decides where a trading day starts for [sessionVwap]. Null falls back to the session
     * calendar's default, which is only right for a context that has no exchange at all.
     */
    private val segment: MarketSegment? = null
) {

    private enum class Kind {
        CLOSES, SMA, EMA, RSI, ATR, MACD, HEIKIN_ASHI, BOLLINGER, STOCHASTIC, WILLIAMS_R, SESSION_VWAP
    }

    private data class Key(
        val kind: Kind,
        val timeframe: Timeframe,
        val a: Int = 0,
        val b: Int = 0,
        val c: Int = 0,
        val multiplier: Double = 0.0
    )

    private val cache = ConcurrentHashMap<Key, Any>()

    /**
     * Computes [compute] once per [key].
     *
     * `computeIfAbsent` is atomic, which matters because a context could in principle be read from
     * more than one thread. It also forbids re-entering the same map while the mapping function
     * runs, and throws `IllegalStateException` when it detects that — so **no [compute] below may
     * touch this cache**. That is why every accessor resolves its source series into a local before
     * calling [memo] rather than inside the lambda: `closes` is itself cached, so computing
     * `ema(tf, 50)` on a cold cache used to re-enter the map and blow up, and only when the two
     * keys happened to land in the same bin — a crash that depended on hash layout and on which
     * evaluator asked first.
     *
     * Beyond that, each [compute] goes straight to [TechnicalIndicators], which does its own
     * internal work (macd builds its own EMAs) without coming back here.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> memo(key: Key, compute: () -> T): T =
        cache.computeIfAbsent(key) { compute() } as T

    private fun candles(timeframe: Timeframe): List<Candle> =
        candlesByTimeframe[timeframe].orEmpty()

    /** Closing prices for [timeframe], built once instead of once per evaluator. */
    fun closes(timeframe: Timeframe): List<Double> =
        memo(Key(Kind.CLOSES, timeframe)) { candles(timeframe).map { it.close } }

    fun sma(timeframe: Timeframe, period: Int): List<Double?> {
        val source = closes(timeframe)
        return memo(Key(Kind.SMA, timeframe, period)) { TechnicalIndicators.sma(source, period) }
    }

    fun ema(timeframe: Timeframe, period: Int): List<Double?> {
        val source = closes(timeframe)
        return memo(Key(Kind.EMA, timeframe, period)) { TechnicalIndicators.ema(source, period) }
    }

    fun rsi(timeframe: Timeframe, period: Int = 14): List<Double?> {
        val source = closes(timeframe)
        return memo(Key(Kind.RSI, timeframe, period)) { TechnicalIndicators.rsi(source, period) }
    }

    fun atr(timeframe: Timeframe, period: Int = 14): List<Double?> {
        val source = candles(timeframe)
        return memo(Key(Kind.ATR, timeframe, period)) { TechnicalIndicators.atr(source, period) }
    }

    fun macd(
        timeframe: Timeframe,
        fastPeriod: Int = 12,
        slowPeriod: Int = 26,
        signalPeriod: Int = 9
    ): List<MacdPoint?> {
        val source = closes(timeframe)
        return memo(Key(Kind.MACD, timeframe, fastPeriod, slowPeriod, signalPeriod)) {
            TechnicalIndicators.macd(source, fastPeriod, slowPeriod, signalPeriod)
        }
    }

    fun heikinAshi(timeframe: Timeframe): List<HeikinAshiCandle> {
        val source = candles(timeframe)
        return memo(Key(Kind.HEIKIN_ASHI, timeframe)) { TechnicalIndicators.heikinAshi(source) }
    }

    fun bollingerBands(
        timeframe: Timeframe,
        period: Int = 20,
        stdDevMult: Double = 2.0
    ): List<BollingerBandPoint?> {
        val source = closes(timeframe)
        return memo(Key(Kind.BOLLINGER, timeframe, period, multiplier = stdDevMult)) {
            TechnicalIndicators.bollingerBands(source, period, stdDevMult)
        }
    }

    fun stochastic(
        timeframe: Timeframe,
        kPeriod: Int = 14,
        dPeriod: Int = 3
    ): List<StochPoint?> {
        val source = candles(timeframe)
        return memo(Key(Kind.STOCHASTIC, timeframe, kPeriod, dPeriod)) {
            TechnicalIndicators.stochastic(source, kPeriod, dPeriod)
        }
    }

    fun williamsR(timeframe: Timeframe, period: Int = 14): List<Double?> {
        val source = candles(timeframe)
        return memo(Key(Kind.WILLIAMS_R, timeframe, period)) {
            TechnicalIndicators.williamsR(source, period)
        }
    }

    /**
     * VWAP anchored to the start of each trading session, with its σ bands.
     *
     * This replaced `vwap(candles.takeLast(50))` and `takeLast(60)` in three evaluators. A fixed
     * bar count is not a session: on M15, 50 bars is about two sessions, and on H1 — which
     * DoubleConfirmation reads as its execution timeframe — 60 bars is roughly nine. Those
     * strategies were comparing price against a "VWAP" anchored days back, while VWAP's whole
     * meaning as a reference is today's volume-weighted average. Resetting per session (see
     * [AdvancedIndicators.vwapWithBands]) is what SwigHybrid already did, so the evaluators now
     * agree on one definition.
     *
     * Read the current value as `sessionVwap(tf).lastOrNull()?.vwap`. On the first bar of a new
     * session it equals that bar's typical price, which is what session VWAP is at the open.
     */
    fun sessionVwap(timeframe: Timeframe): List<VwapPoint?> {
        val source = candles(timeframe)
        return memo(Key(Kind.SESSION_VWAP, timeframe)) {
            AdvancedIndicators.vwapWithBands(source, segment, resetEachSession = true)
        }
    }

    /** How many distinct series this cache has computed; for tests and diagnostics. */
    val computedSeriesCount: Int get() = cache.size
}

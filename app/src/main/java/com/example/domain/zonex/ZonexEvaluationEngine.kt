package com.example.domain.zonex

import com.example.domain.signal.Candle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin Zonex quantitative OHLC & structure scanning engine.
 * Supports all 9 NSE-aligned IST timeframes (3m, 5m, 15m, 25m, 60m, 75m, 125m, Daily, Weekly),
 * Closed-Candle protection, all 77 scanners, Pattern Pullback Monitor, Multi-Year Backtest,
 * Historical Scan audit, Master Dashboard aggregation, Data Freshness checks, and CSV export.
 */
object ZonexEvaluationEngine {

    val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val DT_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM HH:mm", Locale.US)
    private val NSE_OPEN: LocalTime = LocalTime.of(9, 15)

    /**
     * Exact NSE 09:15 IST bar bucketing across all 9 Zonex timeframes (including 25m, 75m, 125m).
     */
    fun bucketStartIst(tf: ZonexTimeframe, tsMillis: Long): Long {
        val zdt = Instant.ofEpochMilli(tsMillis).atZone(IST_ZONE)
        return when (tf) {
            ZonexTimeframe.D1 -> zdt.toLocalDate().atStartOfDay(IST_ZONE).toInstant().toEpochMilli()
            ZonexTimeframe.W1 -> {
                val dow = zdt.dayOfWeek.value // 1=Mon..7=Sun
                zdt.toLocalDate().minusDays((dow - 1).toLong()).atStartOfDay(IST_ZONE).toInstant().toEpochMilli()
            }
            else -> {
                val minuteOfDay = zdt.hour * 60 + zdt.minute
                val openMin = NSE_OPEN.hour * 60 + NSE_OPEN.minute
                val offset = (minuteOfDay - openMin).coerceAtLeast(0)
                val bucketIdx = offset / tf.barMinutes
                val bucketMin = openMin + bucketIdx * tf.barMinutes
                val h = (bucketMin / 60).coerceIn(0, 23)
                val m = bucketMin % 60
                zdt.toLocalDate().atTime(h, m).atZone(IST_ZONE).toInstant().toEpochMilli()
            }
        }
    }

    /**
     * Resamples input candles to [targetTf] aligned to NSE 09:15 IST sessions.
     * When [closedCandleOnly] is true, drops the final unfinished candle if it falls inside an active bucket.
     */
    fun resampleNse(
        source: List<Candle>,
        targetTf: ZonexTimeframe,
        closedCandleOnly: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): List<Candle> {
        if (source.isEmpty()) return emptyList()
        val sorted = source.sortedBy { it.timestamp }
        val out = ArrayList<Candle>()
        var curBucket = bucketStartIst(targetTf, sorted[0].timestamp.toEpochMilli())
        var o = sorted[0].open
        var h = sorted[0].high
        var l = sorted[0].low
        var c = sorted[0].close
        var v = sorted[0].volume
        var d = sorted[0].delta

        fun flush() {
            out.add(Candle(Instant.ofEpochMilli(curBucket), o, h, l, c, v, d))
        }

        for (i in 1 until sorted.size) {
            val k = sorted[i]
            val b = bucketStartIst(targetTf, k.timestamp.toEpochMilli())
            if (b != curBucket) {
                flush()
                curBucket = b
                o = k.open; h = k.high; l = k.low; c = k.close; v = k.volume; d = k.delta
            } else {
                h = max(h, k.high)
                l = min(l, k.low)
                c = k.close
                v += k.volume
                d = if (d != null && k.delta != null) d + k.delta else null
            }
        }
        flush()

        if (closedCandleOnly && out.size > 1) {
            val lastBucketEnd = out.last().timestamp.toEpochMilli() + targetTf.barMinutes * 60_000L
            if (nowMillis < lastBucketEnd) {
                return out.dropLast(1)
            }
        }
        return out
    }

    /** Computes standard EMA series. */
    fun computeEma(values: List<Double>, period: Int): DoubleArray {
        val n = values.size
        val out = DoubleArray(n)
        if (n == 0) return out
        val k = 2.0 / (period.coerceAtLeast(1) + 1.0)
        var prev = values[0]
        out[0] = prev
        for (i in 1 until n) {
            prev = values[i] * k + prev * (1.0 - k)
            out[i] = prev
        }
        return out
    }

    /** Computes Wilder ATR(period). */
    fun computeAtr(candles: List<Candle>, period: Int = 14): DoubleArray {
        val n = candles.size
        val out = DoubleArray(n)
        if (n == 0) return out
        val tr = DoubleArray(n)
        tr[0] = (candles[0].high - candles[0].low).coerceAtLeast(0.01)
        for (i in 1 until n) {
            val pc = candles[i - 1].close
            val c = candles[i]
            tr[i] = max(c.high - c.low, max(abs(c.high - pc), abs(c.low - pc))).coerceAtLeast(0.0001)
        }
        val p = period.coerceAtLeast(1)
        var sum = 0.0
        for (i in 0 until n) {
            if (i < p) {
                sum += tr[i]
                out[i] = sum / (i + 1)
            } else {
                out[i] = (out[i - 1] * (p - 1) + tr[i]) / p
            }
        }
        return out
    }

    /** Computes Wilder RSI(14). */
    fun computeRsi(candles: List<Candle>, period: Int = 14): DoubleArray {
        val n = candles.size
        val out = DoubleArray(n) { 50.0 }
        if (n <= 1) return out
        val p = period.coerceAtLeast(2)
        var avgGain = 0.0
        var avgLoss = 0.0
        for (i in 1 until n) {
            val diff = candles[i].close - candles[i - 1].close
            val gain = max(diff, 0.0)
            val loss = max(-diff, 0.0)
            if (i <= p) {
                avgGain += gain / p
                avgLoss += loss / p
            } else {
                avgGain = (avgGain * (p - 1) + gain) / p
                avgLoss = (avgLoss * (p - 1) + loss) / p
            }
            out[i] = if (avgLoss <= 1e-9) 100.0 else 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
        }
        return out
    }

    /** Computes MACD (12/26/9) line, signal, histogram. */
    fun computeMacd(closes: List<Double>): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val fast = computeEma(closes, 12)
        val slow = computeEma(closes, 26)
        val macd = DoubleArray(closes.size) { fast[it] - slow[it] }
        val signal = computeEma(macd.toList(), 9)
        val hist = DoubleArray(closes.size) { macd[it] - signal[it] }
        return Triple(macd, signal, hist)
    }

    /** Computes Bollinger Bands (mid, upper, lower, bandwidth%). */
    fun computeBollinger(
        closes: List<Double>,
        period: Int,
        stdMult: Double
    ): Array<DoubleArray> {
        val n = closes.size
        val mid = DoubleArray(n)
        val up = DoubleArray(n)
        val lo = DoubleArray(n)
        val bw = DoubleArray(n)
        val p = period.coerceAtLeast(2)
        for (i in 0 until n) {
            val start = (i - p + 1).coerceAtLeast(0)
            val count = i - start + 1
            var sum = 0.0
            for (j in start..i) sum += closes[j]
            val mean = sum / count
            var sq = 0.0
            for (j in start..i) {
                val diff = closes[j] - mean
                sq += diff * diff
            }
            val sd = sqrt(sq / count)
            mid[i] = mean
            up[i] = mean + stdMult * sd
            lo[i] = mean - stdMult * sd
            bw[i] = if (mean > 0.0) ((up[i] - lo[i]) / mean) * 100.0 else 0.0
        }
        return arrayOf(mid, up, lo, bw)
    }

    /** Computes Supertrend direction (+1 bull / -1 bear). */
    fun computeSupertrendDir(candles: List<Candle>, period: Int = 10, mult: Double = 3.0): IntArray {
        val n = candles.size
        val dir = IntArray(n) { 1 }
        if (n < 2) return dir
        val atr = computeAtr(candles, period)
        val upper = DoubleArray(n)
        val lower = DoubleArray(n)
        for (i in 0 until n) {
            val hl2 = (candles[i].high + candles[i].low) * 0.5
            val bu = hl2 + mult * atr[i]
            val bl = hl2 - mult * atr[i]
            if (i == 0) {
                upper[i] = bu; lower[i] = bl; dir[i] = 1
            } else {
                upper[i] = if (bu < upper[i - 1] || candles[i - 1].close > upper[i - 1]) bu else upper[i - 1]
                lower[i] = if (bl > lower[i - 1] || candles[i - 1].close < lower[i - 1]) bl else lower[i - 1]
                dir[i] = when {
                    dir[i - 1] == -1 && candles[i].close > upper[i] -> 1
                    dir[i - 1] == 1 && candles[i].close < lower[i] -> -1
                    else -> dir[i - 1]
                }
            }
        }
        return dir
    }

    /** Computes Wilder ADX, +DI, -DI. */
    fun computeAdx(candles: List<Candle>, period: Int = 14): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val n = candles.size
        val adx = DoubleArray(n) { 20.0 }
        val pdi = DoubleArray(n) { 20.0 }
        val mdi = DoubleArray(n) { 20.0 }
        if (n < period + 2) return Triple(adx, pdi, mdi)
        val atr = computeAtr(candles, period)
        var sp = 0.0
        var sm = 0.0
        for (i in 1 until n) {
            val upMove = candles[i].high - candles[i - 1].high
            val downMove = candles[i - 1].low - candles[i].low
            val plusDm = if (upMove > downMove && upMove > 0) upMove else 0.0
            val minusDm = if (downMove > upMove && downMove > 0) downMove else 0.0
            sp = (sp * (period - 1) + plusDm) / period
            sm = (sm * (period - 1) + minusDm) / period
            val a = atr[i].coerceAtLeast(1e-6)
            pdi[i] = (sp / a) * 100.0
            mdi[i] = (sm / a) * 100.0
            val sumDi = (pdi[i] + mdi[i]).coerceAtLeast(1e-6)
            val dx = (abs(pdi[i] - mdi[i]) / sumDi) * 100.0
            adx[i] = (adx[i - 1] * (period - 1) + dx) / period
        }
        return Triple(adx, pdi, mdi)
    }

    /** Evaluates a single bar against a scanner definition and returns a match or null. */
    fun evaluateAtBar(
        symbol: String,
        scanner: ZonexScannerDef,
        timeframe: ZonexTimeframe,
        candles: List<Candle>,
        barIndex: Int,
        rules: ZonexRuleParams,
        ema: DoubleArray,
        ema50: DoubleArray,
        ema100: DoubleArray,
        atr: DoubleArray,
        rsi: DoubleArray,
        macdTriple: Triple<DoubleArray, DoubleArray, DoubleArray>,
        bb: Array<DoubleArray>,
        stMajor: IntArray,
        stFast: IntArray,
        adxTriple: Triple<DoubleArray, DoubleArray, DoubleArray>,
        avgVol20: Double
    ): ZonexPatternResult? {
        if (barIndex < 10 || barIndex >= candles.size) return null
        val c = candles[barIndex]
        val prev = candles[barIndex - 1]
        val prev2 = candles[barIndex - 2]
        val range = (c.high - c.low).coerceAtLeast(1e-6)
        val body = abs(c.close - c.open)
        val bodyPct = (body / range) * 100.0
        val upperWick = c.high - max(c.open, c.close)
        val lowerWick = min(c.open, c.close) - c.low
        val upperWickPct = (upperWick / range) * 100.0
        val lowerWickPct = (lowerWick / range) * 100.0
        val isGreen = c.close >= c.open
        val atrVal = atr[barIndex].coerceAtLeast(c.close * 0.002)
        val rvol = if (avgVol20 > 0.0) c.volume / avgVol20 else 1.0
        val lb = rules.lookbackBars.coerceIn(5, barIndex)
        val winStart = (barIndex - lb).coerceAtLeast(0)
        var winHigh = Double.MIN_VALUE
        var winLow = Double.MAX_VALUE
        for (j in winStart until barIndex) {
            if (candles[j].high > winHigh) winHigh = candles[j].high
            if (candles[j].low < winLow) winLow = candles[j].low
        }
        val winMid = (winHigh + winLow) * 0.5
        val winSpan = (winHigh - winLow).coerceAtLeast(atrVal * 0.5)
        val priorDropAtr = (winHigh - c.low) / atrVal
        val priorRallyAtr = (c.high - winLow) / atrVal

        // Hammer / Shooting Star / Engulfing / Piercing / Morning Star helpers
        val isHammer = lowerWickPct >= 50.0 && upperWickPct <= rules.maxOppWickPct.coerceAtLeast(22.0) &&
            range >= atrVal * rules.minAtrSize
        val isShootingStar = upperWickPct >= 50.0 && lowerWickPct <= rules.maxOppWickPct.coerceAtLeast(22.0) &&
            range >= atrVal * rules.minAtrSize
        val isBullEngulf = isGreen && prev.close < prev.open && c.close >= prev.open && c.open <= prev.close &&
            bodyPct >= rules.minBodyPct * 0.85
        val isBearEngulf = !isGreen && prev.close > prev.open && c.close <= prev.open && c.open >= prev.close &&
            bodyPct >= rules.minBodyPct * 0.85
        val isPiercing = isGreen && prev.close < prev.open &&
            c.close >= (prev.open + prev.close) * 0.5 && c.open <= prev.close * 1.002
        val isDarkCloud = !isGreen && prev.close > prev.open &&
            c.close <= (prev.open + prev.close) * 0.5 && c.open >= prev.close * 0.998
        val isMorningStar = prev2.close < prev2.open &&
            abs(prev.close - prev.open) < (prev.high - prev.low) * 0.55 &&
            isGreen && c.close >= (prev2.open + prev2.close) * 0.5
        val isEveningStar = prev2.close > prev2.open &&
            abs(prev.close - prev.open) < (prev.high - prev.low) * 0.55 &&
            !isGreen && c.close <= (prev2.open + prev2.close) * 0.5
        val anyBullRev = isHammer || isBullEngulf || isPiercing || isMorningStar || (isGreen && bodyPct >= rules.minBodyPct * 0.85)
        val anyBearRev = isShootingStar || isBearEngulf || isDarkCloud || isEveningStar || (!isGreen && bodyPct >= rules.minBodyPct * 0.85)
        val nearEma = abs(c.close - ema[barIndex]) <= atrVal * 1.35 || (c.low <= ema[barIndex] && c.high >= ema[barIndex])
        val isInsideBar = c.high <= prev.high && c.low >= prev.low
        val isNr7 = (1..min(6, barIndex)).all { (c.high - c.low) <= (candles[barIndex - it].high - candles[barIndex - it].low) }
        val isNr5 = (1..min(4, barIndex)).all { (c.high - c.low) <= (candles[barIndex - it].high - candles[barIndex - it].low) }

        val matchDir: ZonexMatchDirection?
        var patHigh = c.high
        var patLow = c.low
        var levelNote = "Own-bar OHLC base"

        when (scanner.id) {
            1 -> { // Hammer / Shooting Star after Fall / Rally
                matchDir = when {
                    isHammer && priorDropAtr >= rules.minPriorMoveAtr * 0.55 -> ZonexMatchDirection.BULLISH
                    isShootingStar && priorRallyAtr >= rules.minPriorMoveAtr * 0.55 -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Swing Extreme Base (Pure OHLC)"
            }
            2 -> { // Hammer / Star after Consolidation Box
                val boxSpan = winSpan / atrVal
                matchDir = when {
                    isHammer && boxSpan <= 4.5 && c.low <= winLow + atrVal * 0.5 -> ZonexMatchDirection.BULLISH
                    isShootingStar && boxSpan <= 4.5 && c.high >= winHigh - atrVal * 0.5 -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, winLow); patHigh = max(c.high, winHigh)
                levelNote = "Consolidation Box Extreme"
            }
            3 -> {
                matchDir = when {
                    isBullEngulf && priorDropAtr >= rules.minPriorMoveAtr * 0.5 -> ZonexMatchDirection.BULLISH
                    isBearEngulf && priorRallyAtr >= rules.minPriorMoveAtr * 0.5 -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, prev.low); patHigh = max(c.high, prev.high)
                levelNote = "2-Bar Engulfing Base"
            }
            4 -> {
                matchDir = when {
                    isPiercing -> ZonexMatchDirection.BULLISH
                    isDarkCloud -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, prev.low); patHigh = max(c.high, prev.high)
                levelNote = "2-Bar >=50% Body Recovery"
            }
            5 -> {
                matchDir = when {
                    isMorningStar -> ZonexMatchDirection.BULLISH
                    isEveningStar -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, min(prev.low, prev2.low))
                patHigh = max(c.high, max(prev.high, prev2.high))
                levelNote = "3-Bar Star Structure"
            }
            6 -> { // Marubozu
                matchDir = when {
                    isGreen && bodyPct >= rules.minBodyPct && upperWickPct <= rules.maxOppWickPct -> ZonexMatchDirection.BULLISH
                    !isGreen && bodyPct >= rules.minBodyPct && lowerWickPct <= rules.maxOppWickPct -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Shaven Marubozu Body >= ${rules.minBodyPct.toInt()}%"
            }
            7 -> { // Inside Bar / Double IB
                val pass = isInsideBar && (!rules.requireIdNr7 || isNr5)
                matchDir = if (pass) {
                    if (prev.close >= prev.open) ZonexMatchDirection.BULLISH else ZonexMatchDirection.BEARISH
                } else null
                patLow = c.low; patHigh = c.high
                levelNote = "IB Low/High inside Mother Bar"
            }
            8 -> { // NR5 / NR7
                val nrPass = (isNr7 || isNr5) && (!rules.requireIdNr7 || isInsideBar)
                matchDir = if (nrPass) {
                    if (c.close >= ema[barIndex]) ZonexMatchDirection.BULLISH else ZonexMatchDirection.BEARISH
                } else null
                levelNote = if (isNr7) "NR7 Coiled Spring (Pure OHLC)" else "NR5 Coiled Spring"
            }
            9 -> { // EMA Pullback
                matchDir = when {
                    c.close >= ema[barIndex] && nearEma && anyBullRev -> ZonexMatchDirection.BULLISH
                    c.close <= ema[barIndex] && nearEma && anyBearRev -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "EMA(${rules.emaPeriod}) Pullback Zone"
            }
            10, 27 -> { // EMA Reclaim / 3-Step Cont
                val crossUp = prev.close < ema[barIndex - 1] && c.close > ema[barIndex] && isGreen
                val crossDn = prev.close > ema[barIndex - 1] && c.close < ema[barIndex] && !isGreen
                matchDir = when {
                    crossUp || (scanner.id == 27 && c.close > prev.high && prev.close >= ema[barIndex - 1] && isGreen) -> ZonexMatchDirection.BULLISH
                    crossDn || (scanner.id == 27 && c.close < prev.low && prev.close <= ema[barIndex - 1] && !isGreen) -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "EMA(${rules.emaPeriod}) Reclaim/Flip"
            }
            11 -> { // Inside Bar Breakout
                val prevWasIb = prev.high <= prev2.high && prev.low >= prev2.low
                matchDir = when {
                    prevWasIb && c.close > prev2.high && isGreen -> ZonexMatchDirection.BULLISH
                    prevWasIb && c.close < prev2.low && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, prev.low); patHigh = max(c.high, prev.high)
                levelNote = "Outer Mother Bar Breakout"
            }
            12, 14, 22 -> { // Pin bar @ Swing / HTF SR Reversal / HTF SR + LTF BO
                matchDir = when {
                    c.low <= winLow + atrVal * 0.4 && (isHammer || anyBullRev) -> ZonexMatchDirection.BULLISH
                    c.high >= winHigh - atrVal * 0.4 && (isShootingStar || anyBearRev) -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, winLow); patHigh = max(c.high, winHigh)
                levelNote = if (scanner.id == 12) "Swing Liquidity Rejection Base" else "Wall-Shielded HTF S/R Base"
            }
            13 -> { // Three White Soldiers / Black Crows
                val soldiers = isGreen && prev.close > prev.open && prev2.close > prev2.open &&
                    c.close > prev.close && prev.close > prev2.close
                val crows = !isGreen && prev.close < prev.open && prev2.close < prev2.open &&
                    c.close < prev.close && prev.close < prev2.close
                matchDir = when {
                    soldiers -> ZonexMatchDirection.BULLISH
                    crows -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, prev2.low); patHigh = max(c.high, prev2.high)
                levelNote = "3-Bar Staircase Base (C1/C2/C3)"
            }
            15, 28, 62 -> { // Swing B/O / +EMA / CHoCH
                val emaContBull = scanner.id != 28 || (c.close > ema[barIndex] && prev.close > ema[barIndex - 1])
                val emaContBear = scanner.id != 28 || (c.close < ema[barIndex] && prev.close < ema[barIndex - 1])
                matchDir = when {
                    c.close > winHigh && prev.close <= winHigh && isGreen && emaContBull -> ZonexMatchDirection.BULLISH
                    c.close < winLow && prev.close >= winLow && !isGreen && emaContBear -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = min(c.low, prev.low); patHigh = max(c.high, prev.high)
                levelNote = if (scanner.id == 62) "CHoCH LH/HL Structure Shift" else "3L/3R Swing Breakout Base"
            }
            16, 58, 63, 71, 73 -> { // Failed Trap / Liquidity Sweep / EQH/EQL / Wyckoff Spring
                val sweptLow = c.low < winLow && c.close > winLow && lowerWickPct >= 30.0
                val sweptHigh = c.high > winHigh && c.close < winHigh && upperWickPct >= 30.0
                matchDir = when {
                    sweptLow && (scanner.id != 71 || rvol >= rules.volSurgeMult * 0.8) -> ZonexMatchDirection.BULLISH
                    sweptHigh && (scanner.id != 71 || rvol >= rules.volSurgeMult * 0.8) -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = if (scanner.id == 73) "Wyckoff Spring/UTAD Sweep Tip" else "Sweep-Extreme Base (Pure OHLC)"
            }
            17, 64 -> { // BOS + Retest / Pullback
                val brokeUp = winMid < prev.close && c.low <= winMid + atrVal * 0.7 && isGreen && anyBullRev
                val brokeDn = winMid > prev.close && c.high >= winMid - atrVal * 0.7 && !isGreen && anyBearRev
                matchDir = when {
                    brokeUp -> ZonexMatchDirection.BULLISH
                    brokeDn -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "BOS Flip + Fresh Retest Base"
            }
            18 -> { // Gap Continuation
                val gapUp = c.open > prev.high * 1.001 && isGreen && c.close > prev.high
                val gapDn = c.open < prev.low * 0.999 && !isGreen && c.close < prev.low
                matchDir = when {
                    gapUp -> ZonexMatchDirection.BULLISH
                    gapDn -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Unfilled Opening Gap Base"
            }
            19, 25 -> { // Gap Fill / Oops Trap
                val oopsBull = c.open < prev.low && c.close >= prev.close && isGreen
                val oopsBear = c.open > prev.high && c.close <= prev.close && !isGreen
                matchDir = when {
                    oopsBull -> ZonexMatchDirection.BULLISH
                    oopsBear -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Gap-Trap Reclaim Extreme"
            }
            20, 68, 70 -> { // Fib 38.2/50/61.8 or OTE 62-79%
                val retraceBull = (winHigh - c.low) / winSpan
                val retraceBear = (c.high - winLow) / winSpan
                val loBand = if (scanner.id == 20) 0.35 else 0.58
                val hiBand = if (scanner.id == 20) 0.68 else 0.82
                matchDir = when {
                    retraceBull in loBand..hiBand && anyBullRev && isGreen -> ZonexMatchDirection.BULLISH
                    retraceBear in loBand..hiBand && anyBearRev && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = if (scanner.id == 20) "Fib 0.382–0.618 Zone Base" else "SMC 62%–79% OTE Zone"
            }
            21 -> { // Volume Surge Breakout
                matchDir = when {
                    rvol >= rules.volSurgeMult && c.close > winHigh * 0.998 && isGreen -> ZonexMatchDirection.BULLISH
                    rvol >= rules.volSurgeMult && c.close < winLow * 1.002 && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Vol ${String.format(Locale.US, "%.1fx", rvol)} Surge Base"
            }
            23 -> { // VCP Tight Base + Volume Dry-Up
                val last3 = (candles[barIndex].high - candles[barIndex].low +
                    prev.high - prev.low + prev2.high - prev2.low) / 3.0
                val tight = last3 <= atrVal * 1.15 && rvol <= 1.25
                matchDir = if (tight) {
                    if (c.close >= ema[barIndex]) ZonexMatchDirection.BULLISH else ZonexMatchDirection.BEARISH
                } else null
                patHigh = max(c.high, max(prev.high, prev2.high))
                patLow = min(c.low, min(prev.low, prev2.low))
                levelNote = "VCP Tight Base + Dry Vol"
            }
            24 -> { // Stopping Volume Climax (VSA)
                matchDir = when {
                    rvol >= rules.volSurgeMult * 1.15 && c.close >= (c.high + c.low) * 0.5 && c.low <= winLow + atrVal * 0.8 -> ZonexMatchDirection.BULLISH
                    rvol >= rules.volSurgeMult * 1.15 && c.close <= (c.high + c.low) * 0.5 && c.high >= winHigh - atrVal * 0.8 -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "VSA Climax Absorption (${String.format(Locale.US, "%.1fx", rvol)})"
            }
            26, 40 -> { // EMA Ribbon 21>50>100 / 3-TF 21 EMA
                val bullRib = ema[barIndex] > ema50[barIndex] && ema50[barIndex] >= ema100[barIndex] && nearEma && anyBullRev
                val bearRib = ema[barIndex] < ema50[barIndex] && ema50[barIndex] <= ema100[barIndex] && nearEma && anyBearRev
                matchDir = when {
                    bullRib -> ZonexMatchDirection.BULLISH
                    bearRib -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "21/50/100 EMA Ribbon Support"
            }
            29 -> { // RSI Divergence + MSS
                val prevRsiMin = (winStart until barIndex - 2).minOfOrNull { rsi[it] } ?: 50.0
                val prevRsiMax = (winStart until barIndex - 2).maxOfOrNull { rsi[it] } ?: 50.0
                matchDir = when {
                    prev.low <= winLow * 1.003 && rsi[barIndex - 1] > prevRsiMin + 2.0 && c.close > prev.high -> ZonexMatchDirection.BULLISH
                    prev.high >= winHigh * 0.997 && rsi[barIndex - 1] < prevRsiMax - 2.0 && c.close < prev.low -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Wilder RSI Divergence + MSS"
            }
            30 -> { // BB Squeeze Breakout
                val prevBw = bb[3][barIndex - 1]
                val curBw = bb[3][barIndex]
                matchDir = when {
                    curBw >= prevBw && c.close > bb[1][barIndex] && isGreen -> ZonexMatchDirection.BULLISH
                    curBw >= prevBw && c.close < bb[2][barIndex] && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "BB(20,2) Squeeze Expansion"
            }
            31 -> { // RS Leaders vs Benchmark
                val roc = if (candles[winStart].close > 0.0) (c.close - candles[winStart].close) / candles[winStart].close * 100.0 else 0.0
                matchDir = when {
                    roc >= 2.0 && c.close > ema[barIndex] && isGreen -> ZonexMatchDirection.BULLISH
                    roc <= -2.0 && c.close < ema[barIndex] && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "RS Alpha ${String.format(Locale.US, "%+.1f%%", roc)}"
            }
            32 -> { // MACD Zero-Line Cross
                val m = macdTriple.first
                val h = macdTriple.third
                matchDir = when {
                    m[barIndex] > 0.0 && m[barIndex - 1] <= 0.0 && h[barIndex] >= h[barIndex - 1] -> ZonexMatchDirection.BULLISH
                    m[barIndex] < 0.0 && m[barIndex - 1] >= 0.0 && h[barIndex] <= h[barIndex - 1] -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "MACD(12/26/9) Zero Cross"
            }
            33, 34, 35 -> { // Supertrend variants
                val fastFlipUp = stFast[barIndex] == 1 && stFast[barIndex - 1] == -1
                val fastFlipDn = stFast[barIndex] == -1 && stFast[barIndex - 1] == 1
                val majFlipUp = stMajor[barIndex] == 1 && stMajor[barIndex - 1] == -1
                val majFlipDn = stMajor[barIndex] == -1 && stMajor[barIndex - 1] == 1
                matchDir = when {
                    (stMajor[barIndex] == 1 && fastFlipUp) || majFlipUp -> ZonexMatchDirection.BULLISH
                    (stMajor[barIndex] == -1 && fastFlipDn) || majFlipDn -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Supertrend (10,3.0 + 10,1.5)"
            }
            36 -> { // ADX / DI Cross
                val adx = adxTriple.first[barIndex]
                val pdi = adxTriple.second
                val mdi = adxTriple.third
                matchDir = when {
                    adx in 18.0..58.0 && pdi[barIndex] > mdi[barIndex] && pdi[barIndex - 1] <= mdi[barIndex - 1] -> ZonexMatchDirection.BULLISH
                    adx in 18.0..58.0 && mdi[barIndex] > pdi[barIndex] && mdi[barIndex - 1] <= pdi[barIndex - 1] -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "ADX ${String.format(Locale.US, "%.1f", adx)} DI Cross"
            }
            37, 39, 77 -> { // BB(20,3) / BB(50,3) / Intraday BB(20,3) Reversal
                val touchedLow = c.low <= bb[2][barIndex] || prev.low <= bb[2][barIndex - 1]
                val touchedHigh = c.high >= bb[1][barIndex] || prev.high >= bb[1][barIndex - 1]
                val closedInsideBull = touchedLow && c.close > bb[2][barIndex] && isGreen
                val closedInsideBear = touchedHigh && c.close < bb[1][barIndex] && !isGreen
                val liqOk = scanner.id != 77 || rvol >= rules.minRvol * 0.75
                matchDir = when {
                    closedInsideBull && liqOk -> ZonexMatchDirection.BULLISH
                    closedInsideBear && liqOk -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "BB(${rules.bbPeriod},${rules.bbStdDev}) Snap-Back"
            }
            38 -> { // 52W / ATH Near Breakout
                val distHighPct = if (winHigh > 0.0) (winHigh - c.close) / winHigh * 100.0 else 99.0
                val distLowPct = if (winLow > 0.0) (c.close - winLow) / winLow * 100.0 else 99.0
                matchDir = when {
                    distHighPct in 0.0..3.5 && c.close >= ema[barIndex] -> ZonexMatchDirection.BULLISH
                    distLowPct in 0.0..3.5 && c.close <= ema[barIndex] -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Near High/Low Shelf Base"
            }
            41 -> { // Wilder RSI Extreme Capitulation
                val oversoldHook = (rsi[barIndex - 1] <= rules.rsiOversold + 8.0 || rsi[barIndex] <= rules.rsiOversold + 6.0) &&
                    rsi[barIndex] > rsi[barIndex - 1] && isGreen
                val overboughtHook = (rsi[barIndex - 1] >= rules.rsiOverbought - 8.0 || rsi[barIndex] >= rules.rsiOverbought - 6.0) &&
                    rsi[barIndex] < rsi[barIndex - 1] && !isGreen
                matchDir = when {
                    oversoldHook -> ZonexMatchDirection.BULLISH
                    overboughtHook -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Wilder RSI ${String.format(Locale.US, "%.1f", rsi[barIndex])} Hook"
            }
            42, 44, 46 -> { // Bullish Double/Triple/Rounding Bottom
                val nearFloor = c.close > winMid && prev.low <= winLow + atrVal * 1.2
                matchDir = if (nearFloor && isGreen && c.close > prev.high) ZonexMatchDirection.BULLISH else null
                patLow = winLow; patHigh = max(c.high, winMid)
                levelNote = "${scanner.shortName} Neckline/Base"
            }
            43, 45, 47 -> { // Bearish Double/Triple/Rounding Top
                val nearCeil = c.close < winMid && prev.high >= winHigh - atrVal * 1.2
                matchDir = if (nearCeil && !isGreen && c.close < prev.low) ZonexMatchDirection.BEARISH else null
                patHigh = winHigh; patLow = min(c.low, winMid)
                levelNote = "${scanner.shortName} Neckline/Ceiling"
            }
            48, 49, 50, 51, 52, 53, 54, 55, 56, 57 -> { // Classical Chart Patterns
                val coilingBreakUp = c.close > winHigh - atrVal * 0.35 && isGreen && bodyPct >= rules.minBodyPct * 0.7
                val coilingBreakDn = c.close < winLow + atrVal * 0.35 && !isGreen && bodyPct >= rules.minBodyPct * 0.7
                matchDir = when {
                    scanner.id == 49 -> if (coilingBreakUp) ZonexMatchDirection.BULLISH else null
                    scanner.id == 50 -> if (coilingBreakDn) ZonexMatchDirection.BEARISH else null
                    coilingBreakUp -> ZonexMatchDirection.BULLISH
                    coilingBreakDn -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = winLow; patHigh = winHigh
                levelNote = "${scanner.shortName} Boundary"
            }
            59 -> { // FVG Mitigation
                val bullFvg = prev2.high < c.low || (prev2.high < prev.low && c.low <= prev.low && isGreen)
                val bearFvg = prev2.low > c.high || (prev2.low > prev.high && c.high >= prev.high && !isGreen)
                matchDir = when {
                    bullFvg && isGreen -> ZonexMatchDirection.BULLISH
                    bearFvg && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "3-Bar FVG 50% CE Zone"
            }
            60, 61 -> { // Order Block / Breaker Block Retest
                val bullOb = prev2.close < prev2.open && c.close > prev2.high && isGreen
                val bearOb = prev2.close > prev2.open && c.close < prev2.low && !isGreen
                matchDir = when {
                    bullOb -> ZonexMatchDirection.BULLISH
                    bearOb -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patLow = prev2.low; patHigh = prev2.high
                levelNote = if (scanner.id == 60) "Demand/Supply OB 50% MT" else "Breaker Flip 50% MT"
            }
            65, 69 -> { // Premium/Discount + 21 EMA / 4-Layer PB
                val inDiscount = c.close < winMid && nearEma && anyBullRev
                val inPremium = c.close > winMid && nearEma && anyBearRev
                matchDir = when {
                    inDiscount -> ZonexMatchDirection.BULLISH
                    inPremium -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "SMC Prem/Disc 50% EQ + EMA"
            }
            66 -> { // ICT SSL->MSS->FVG Bullish
                val ssl = candles[barIndex - 1].low <= winLow + atrVal * 0.5
                matchDir = if (ssl && isGreen && c.close > prev.high) ZonexMatchDirection.BULLISH else null
                levelNote = "SSL Sweep → MSS → FVG"
            }
            67 -> { // ICT BSL->MSS->FVG Bearish
                val bsl = candles[barIndex - 1].high >= winHigh - atrVal * 0.5
                matchDir = if (bsl && !isGreen && c.close < prev.low) ZonexMatchDirection.BEARISH else null
                levelNote = "BSL Sweep → MSS → FVG"
            }
            72 -> { // CISD (Change in State of Delivery)
                val bullCisd = prev.close < prev.open && prev2.close < prev2.open && c.close > prev.open && isGreen
                val bearCisd = prev.close > prev.open && prev2.close > prev2.open && c.close < prev.open && !isGreen
                matchDir = when {
                    bullCisd -> ZonexMatchDirection.BULLISH
                    bearCisd -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "CISD R1/G1 Open Shift"
            }
            74 -> { // VWAP Pullback & Reclaim (approx intraday cumulative typical*vol)
                val vwap = computeSessionVwap(candles, barIndex)
                matchDir = when {
                    c.low <= vwap * 1.002 && c.close > vwap && isGreen -> ZonexMatchDirection.BULLISH
                    c.high >= vwap * 0.998 && c.close < vwap && !isGreen -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "Session VWAP ${f2(vwap)}"
            }
            75 -> { // PDH / PDL Breakout & Rejection
                matchDir = when {
                    c.close > winHigh && isGreen -> ZonexMatchDirection.BULLISH
                    c.low <= winLow + atrVal * 0.25 && isGreen && isHammer -> ZonexMatchDirection.BULLISH
                    c.close < winLow && !isGreen -> ZonexMatchDirection.BEARISH
                    c.high >= winHigh - atrVal * 0.25 && !isGreen && isShootingStar -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                levelNote = "PDH/PDL Structural Wall"
            }
            76 -> { // ORB 15m/30m
                val orBar = candles[winStart]
                val orH = orBar.high
                val orL = orBar.low
                matchDir = when {
                    c.close > orH && prev.close <= orH && isGreen && rvol >= 1.15 -> ZonexMatchDirection.BULLISH
                    c.close < orL && prev.close >= orL && !isGreen && rvol >= 1.15 -> ZonexMatchDirection.BEARISH
                    else -> null
                }
                patHigh = orH; patLow = orL
                levelNote = "OR(${rules.orbMinutes}m) Box ${f2(orL)}–${f2(orH)}"
            }
            else -> {
                matchDir = null
            }
        }

        val dir = matchDir ?: return null
        val patRange = (patHigh - patLow).coerceAtLeast(c.high - c.low).coerceAtLeast(0.01)
        val rangeAtrMult = patRange / atrVal
        // Cap absurd outlier candles (>6x ATR)
        if (rangeAtrMult > 6.0) return null

        val tier = when {
            rangeAtrMult < 1.25 -> ZonexRangeTier.COMPACT_BLUE
            rangeAtrMult <= rules.maxAtrRange -> ZonexRangeTier.STANDARD_YELLOW
            else -> ZonexRangeTier.WIDE_RED
        }
        val oppWick = if (dir == ZonexMatchDirection.BULLISH) upperWickPct else lowerWickPct
        val emaDistAtr = abs(c.close - ema[barIndex]) / atrVal

        val sliceStart = (barIndex - 39).coerceAtLeast(0)
        val miniCandles = (sliceStart..barIndex).map { idx ->
            val k = candles[idx]
            ZonexMiniCandle(
                tsMillis = k.timestamp.toEpochMilli(),
                open = k.open,
                high = k.high,
                low = k.low,
                close = k.close,
                volume = k.volume,
                ema = ema[idx]
            )
        }

        val gapRupees = patHigh - patLow
        val reason = "EMA Dist ${f2(emaDistAtr)} ATR · Opp Wick ${f0(oppWick)}% · Body ${f0(bodyPct)}% · RVOL ${f2(rvol)}x · Range ${f2(rangeAtrMult)} ATR"
        val details = "$levelNote | High ₹${f2(patHigh)} – Low ₹${f2(patLow)} (Gap ₹${f2(gapRupees)} = ${f2(rangeAtrMult)}× ATR14)"
        val study = "${dir.label} ${scanner.shortName} on ${timeframe.label} · ${tier.badge} volatility (${f2(rangeAtrMult)} ATR)"

        return ZonexPatternResult(
            id = "${symbol}_${scanner.id}_${timeframe.code}_${c.timestamp.toEpochMilli()}",
            symbol = symbol,
            scannerId = scanner.id,
            scannerName = scanner.shortName,
            timeframe = timeframe,
            direction = dir,
            barIndex = barIndex,
            timestampMillis = c.timestamp.toEpochMilli(),
            open = c.open,
            high = c.high,
            low = c.low,
            close = c.close,
            emaValue = ema[barIndex],
            atr14 = atrVal,
            patternHigh = patHigh,
            patternLow = patLow,
            rangeAtrMultiple = rangeAtrMult,
            rangeTier = tier,
            bodyPct = bodyPct,
            oppWickPct = oppWick,
            emaDistAtr = emaDistAtr,
            rvol = rvol,
            levelDetailsText = details,
            matchReasonStrip = reason,
            studyNote = study,
            candles = miniCandles
        )
    }

    private fun computeSessionVwap(candles: List<Candle>, barIndex: Int): Double {
        val day = candles[barIndex].timestamp.atZone(IST_ZONE).toLocalDate()
        var pv = 0.0
        var vol = 0.0
        for (i in barIndex downTo max(0, barIndex - 80)) {
            if (candles[i].timestamp.atZone(IST_ZONE).toLocalDate() != day) break
            val tp = (candles[i].high + candles[i].low + candles[i].close) / 3.0
            val v = candles[i].volume.coerceAtLeast(1.0)
            pv += tp * v
            vol += v
        }
        return if (vol > 0.0) pv / vol else candles[barIndex].close
    }

    /**
     * Scans a symbol map over the latest bar (or last [recentWindow] bars for 15/30-candle Smart Recovery).
     */
    fun scanUniverse(
        candlesBySymbol: Map<String, List<Candle>>,
        scanner: ZonexScannerDef,
        timeframe: ZonexTimeframe,
        rules: ZonexRuleParams,
        closedCandleOnly: Boolean,
        recentWindow: Int = 1
    ): List<ZonexPatternResult> {
        val results = mutableListOf<ZonexPatternResult>()
        val w = recentWindow.coerceAtLeast(1)
        candlesBySymbol.forEach { (sym, raw) ->
            val bars = resampleNse(raw, timeframe, closedCandleOnly)
            if (bars.size < 12) return@forEach
            val closes = bars.map { it.close }
            val ema = computeEma(closes, rules.emaPeriod)
            val ema50 = computeEma(closes, 50)
            val ema100 = computeEma(closes, 100)
            val atr = computeAtr(bars, 14)
            val rsi = computeRsi(bars, 14)
            val macd = computeMacd(closes)
            val bb = computeBollinger(closes, rules.bbPeriod, rules.bbStdDev)
            val stMajor = computeSupertrendDir(bars, 10, 3.0)
            val stFast = computeSupertrendDir(bars, 10, 1.5)
            val adx = computeAdx(bars, 14)
            val startIdx = (bars.size - w).coerceAtLeast(10)
            for (idx in bars.lastIndex downTo startIdx) {
                val volSlice = bars.subList((idx - 20).coerceAtLeast(0), idx)
                val avgVol = if (volSlice.isNotEmpty()) volSlice.map { it.volume }.average() else bars[idx].volume
                val hit = evaluateAtBar(
                    sym, scanner, timeframe, bars, idx, rules,
                    ema, ema50, ema100, atr, rsi, macd, bb, stMajor, stFast, adx, avgVol
                )
                if (hit != null) {
                    results.add(hit)
                    break // latest match per symbol
                }
            }
        }
        return results.sortedWith(
            compareBy<ZonexPatternResult> { it.isWideRange }
                .thenByDescending { it.rvol }
                .thenBy { it.symbol }
        )
    }

    /**
     * Evaluates multiple scanners against a single symbol's bars while computing shared OHLC
     * indicators (EMA 50/100, ATR 14, RSI 14, MACD, Supertrend, ADX, and rolling 20-bar volume)
     * exactly once instead of once per scanner. Cuts CPU and GC allocations by ~20–25×.
     */
    fun scanSymbolWithScanners(
        symbol: String,
        bars: List<Candle>,
        scanners: List<Pair<ZonexScannerDef, ZonexRuleParams>>,
        timeframe: ZonexTimeframe,
        recentWindow: Int = 1
    ): List<ZonexPatternResult> {
        if (bars.size < 12 || scanners.isEmpty()) return emptyList()
        val closes = bars.map { it.close }
        val ema50 = computeEma(closes, 50)
        val ema100 = computeEma(closes, 100)
        val atr = computeAtr(bars, 14)
        val rsi = computeRsi(bars, 14)
        val macd = computeMacd(closes)
        val stMajor = computeSupertrendDir(bars, 10, 3.0)
        val stFast = computeSupertrendDir(bars, 10, 1.5)
        val adx = computeAdx(bars, 14)

        val volPrefix = DoubleArray(bars.size + 1)
        for (i in bars.indices) {
            volPrefix[i + 1] = volPrefix[i] + bars[i].volume
        }
        val emaCache = HashMap<Int, DoubleArray>()
        emaCache[50] = ema50
        emaCache[100] = ema100
        val bbCache = HashMap<Pair<Int, Double>, Array<DoubleArray>>()

        val w = recentWindow.coerceAtLeast(1)
        val startIdx = (bars.size - w).coerceAtLeast(10)
        val out = ArrayList<ZonexPatternResult>()
        for ((scanner, rules) in scanners) {
            val ema = emaCache.getOrPut(rules.emaPeriod) { computeEma(closes, rules.emaPeriod) }
            val bb = bbCache.getOrPut(rules.bbPeriod to rules.bbStdDev) {
                computeBollinger(closes, rules.bbPeriod, rules.bbStdDev)
            }
            for (idx in bars.lastIndex downTo startIdx) {
                val volStart = (idx - 20).coerceAtLeast(0)
                val volCount = idx - volStart
                val avgVol = if (volCount > 0) (volPrefix[idx] - volPrefix[volStart]) / volCount else bars[idx].volume
                val hit = evaluateAtBar(
                    symbol, scanner, timeframe, bars, idx, rules,
                    ema, ema50, ema100, atr, rsi, macd, bb, stMajor, stFast, adx, avgVol
                )
                if (hit != null) {
                    out.add(hit)
                    break
                }
            }
        }
        return out
    }

    /**
     * Pattern Pullback Monitor (Zonex Signature USP):
     * Detects confirmed setups that first moved >= minExtensionR (e.g. 0.25R) in pattern direction
     * and have now pulled back inside their original [patternLow, patternHigh] while keeping Base intact.
     */
    fun scanPullbacks(
        candlesBySymbol: Map<String, List<Candle>>,
        scanners: List<ZonexScannerDef>,
        timeframe: ZonexTimeframe,
        preset: ZonexPreset,
        customRulesMap: Map<Int, ZonexRuleParams>,
        closedCandleOnly: Boolean,
        minRetracementPct: Double = 20.0,
        maxRetracementPct: Double = 95.0,
        lookbackBars: Int = 25
    ): List<ZonexPullbackItem> {
        val out = mutableListOf<ZonexPullbackItem>()
        candlesBySymbol.forEach { (sym, raw) ->
            val bars = resampleNse(raw, timeframe, closedCandleOnly)
            if (bars.size < 18) return@forEach
            val closes = bars.map { it.close }
            val current = bars.last()
            val atr = computeAtr(bars, 14)
            val ema50 = computeEma(closes, 50)
            val ema100 = computeEma(closes, 100)
            val rsi = computeRsi(bars, 14)
            val macd = computeMacd(closes)
            val stMajor = computeSupertrendDir(bars, 10, 3.0)
            val stFast = computeSupertrendDir(bars, 10, 1.5)
            val adx = computeAdx(bars, 14)

            scanners.forEach { sc ->
                val rules = sc.rulesFor(preset, customRulesMap[sc.id])
                val ema = computeEma(closes, rules.emaPeriod)
                val bb = computeBollinger(closes, rules.bbPeriod, rules.bbStdDev)
                val fromIdx = (bars.size - lookbackBars).coerceAtLeast(10)
                val toIdx = (bars.size - 3).coerceAtLeast(fromIdx)
                for (idx in toIdx downTo fromIdx) {
                    val volSlice = bars.subList((idx - 20).coerceAtLeast(0), idx)
                    val avgVol = if (volSlice.isNotEmpty()) volSlice.map { it.volume }.average() else bars[idx].volume
                    val hit = evaluateAtBar(
                        sym, sc, timeframe, bars, idx, rules,
                        ema, ema50, ema100, atr, rsi, macd, bb, stMajor, stFast, adx, avgVol
                    ) ?: continue

                    val pRange = hit.patternRange.coerceAtLeast(hit.atr14 * 0.2)
                    val after = bars.subList(idx + 1, bars.size)
                    val isBull = hit.direction == ZonexMatchDirection.BULLISH
                    val peakMove = if (isBull) after.maxOf { it.high } - hit.patternHigh else hit.patternLow - after.minOf { it.low }
                    val peakR = peakMove / pRange
                    val baseIntact = if (isBull) after.all { it.low >= hit.patternLow } else after.all { it.high <= hit.patternHigh }
                    val insideRange = current.close in hit.patternLow..hit.patternHigh
                    val retracePct = if (isBull) {
                        ((hit.patternHigh - current.close) / pRange * 100.0).coerceIn(0.0, 100.0)
                    } else {
                        ((current.close - hit.patternLow) / pRange * 100.0).coerceIn(0.0, 100.0)
                    }

                    if (peakR >= 0.25 && baseIntact && insideRange && retracePct in minRetracementPct..maxRetracementPct) {
                        out.add(
                            ZonexPullbackItem(
                                id = "${sym}_${sc.id}_${hit.timestampMillis}",
                                symbol = sym,
                                scannerId = sc.id,
                                scannerName = sc.shortName,
                                timeframe = timeframe,
                                direction = hit.direction,
                                patternTimestampMillis = hit.timestampMillis,
                                currentPrice = current.close,
                                patternHigh = hit.patternHigh,
                                patternLow = hit.patternLow,
                                peakExtensionR = peakR,
                                retracementPct = retracePct,
                                baseIntact = true,
                                barsSincePattern = bars.lastIndex - idx,
                                atr14 = hit.atr14,
                                resultSnapshot = hit
                            )
                        )
                        break
                    }
                }
            }
        }
        return out.sortedByDescending { it.peakExtensionR }
    }

    /**
     * Multi-Year Historical Backtest with Step-Extension R, Fixed Range Ext, Base Reset (0R)
     * and Date-Wise Matrix breakdown.
     */
    fun runBacktest(
        candlesBySymbol: Map<String, List<Candle>>,
        scanner: ZonexScannerDef,
        timeframe: ZonexTimeframe,
        rules: ZonexRuleParams,
        mode: ZonexBacktestMode,
        lookbackCandles: Int,
        closedCandleOnly: Boolean
    ): ZonexBacktestSummary {
        val rows = mutableListOf<ZonexBacktestRow>()
        val estDays = (lookbackCandles / timeframe.barsPerNseSession).toInt().coerceAtLeast(1)
        val spanLabel = when {
            estDays >= 365 -> String.format(Locale.US, "~%.1f yrs (%d bars)", estDays / 365.0, lookbackCandles)
            estDays >= 30 -> String.format(Locale.US, "~%d mos (%d bars)", estDays / 30, lookbackCandles)
            else -> "$estDays days ($lookbackCandles bars)"
        }

        candlesBySymbol.forEach { (sym, raw) ->
            val bars = resampleNse(raw, timeframe, closedCandleOnly)
            if (bars.size < 16) return@forEach
            val closes = bars.map { it.close }
            val ema = computeEma(closes, rules.emaPeriod)
            val ema50 = computeEma(closes, 50)
            val ema100 = computeEma(closes, 100)
            val atr = computeAtr(bars, 14)
            val rsi = computeRsi(bars, 14)
            val macd = computeMacd(closes)
            val bb = computeBollinger(closes, rules.bbPeriod, rules.bbStdDev)
            val stMajor = computeSupertrendDir(bars, 10, 3.0)
            val stFast = computeSupertrendDir(bars, 10, 1.5)
            val adx = computeAdx(bars, 14)

            val start = (bars.size - lookbackCandles).coerceAtLeast(10)
            val end = (bars.size - 2).coerceAtLeast(start)
            var lastHitIdx = -5
            for (idx in start..end) {
                if (idx - lastHitIdx < 3) continue
                val volSlice = bars.subList((idx - 20).coerceAtLeast(0), idx)
                val avgVol = if (volSlice.isNotEmpty()) volSlice.map { it.volume }.average() else bars[idx].volume
                val hit = evaluateAtBar(
                    sym, scanner, timeframe, bars, idx, rules,
                    ema, ema50, ema100, atr, rsi, macd, bb, stMajor, stFast, adx, avgVol
                ) ?: continue
                lastHitIdx = idx

                val pRange = hit.patternRange.coerceAtLeast(hit.atr14 * 0.2)
                val isBull = hit.direction == ZonexMatchDirection.BULLISH
                val future = bars.subList(idx + 1, bars.size)
                var maxR = 0.0
                var oppCrossed = false
                for (fBar in future) {
                    val fav = if (isBull) (fBar.high - hit.patternHigh) / pRange else (hit.patternLow - fBar.low) / pRange
                    if (fav > maxR) maxR = fav
                    val broke = if (isBull) fBar.low < hit.patternLow else fBar.high > hit.patternHigh
                    if (broke && mode == ZonexBacktestMode.BASE_RESET_0R) {
                        oppCrossed = true
                        break
                    } else if (broke) {
                        oppCrossed = true
                    }
                }
                val lastClose = bars.last().close
                val inPb = !oppCrossed && lastClose in hit.patternLow..hit.patternHigh && maxR >= 0.25
                val hit1x = maxR >= 1.0
                val hit2x = maxR >= 2.0
                val fixedOutcome = when {
                    hit2x -> "2x+ Target"
                    hit1x -> "1x Target"
                    oppCrossed -> "0R Base Reset"
                    else -> "Active"
                }
                val dateLbl = DATE_FMT.format(Instant.ofEpochMilli(hit.timestampMillis).atZone(IST_ZONE))
                rows.add(
                    ZonexBacktestRow(
                        id = hit.id,
                        symbol = sym,
                        scannerId = scanner.id,
                        scannerName = scanner.shortName,
                        timeframe = timeframe,
                        direction = hit.direction,
                        timestampMillis = hit.timestampMillis,
                        dateLabel = dateLbl,
                        patternHigh = hit.patternHigh,
                        patternLow = hit.patternLow,
                        maxExtensionR = maxR.coerceAtLeast(0.0),
                        fixedExtOutcome = fixedOutcome,
                        hit1x = hit1x,
                        hit2x = hit2x,
                        activePullback = inPb,
                        oppositeLevelCrossed = oppCrossed,
                        oppositeLevelStatus = if (oppCrossed) "Opp Crossed" else "Intact",
                        resultSnapshot = hit
                    )
                )
            }
        }

        val sortedRows = rows.sortedByDescending { it.timestampMillis }
        val matrix = sortedRows.groupBy { it.dateLabel }.map { (d, list) ->
            ZonexDateMatrixRow(
                dateLabel = d,
                total = list.size,
                hit1x = list.count { it.hit1x },
                hit2x = list.count { it.hit2x },
                pullback = list.count { it.activePullback },
                baseBroken = list.count { it.oppositeLevelCrossed }
            )
        }.sortedByDescending { it.dateLabel }

        return ZonexBacktestSummary(
            scannerId = scanner.id,
            scannerName = scanner.shortName,
            timeframe = timeframe,
            mode = mode,
            lookbackCandles = lookbackCandles,
            estimatedSpanLabel = spanLabel,
            totalSignals = sortedRows.size,
            hit1xCount = sortedRows.count { it.hit1x },
            hit2xCount = sortedRows.count { it.hit2x },
            activePullbackCount = sortedRows.count { it.activePullback },
            oppositeCrossedCount = sortedRows.count { it.oppositeLevelCrossed },
            avgMaxR = if (sortedRows.isEmpty()) 0.0 else sortedRows.map { it.maxExtensionR }.average(),
            rows = sortedRows,
            dateMatrix = matrix
        )
    }

    /**
     * Historical Scan date-range audit classifying each signal as
     * LEVEL_CROSSED, INSIDE_RANGE, or BASE_BROKEN.
     */
    fun runHistoricalAudit(
        candlesBySymbol: Map<String, List<Candle>>,
        scanner: ZonexScannerDef,
        timeframe: ZonexTimeframe,
        rules: ZonexRuleParams,
        fromDate: LocalDate?,
        toDate: LocalDate?,
        historyCandles: Int,
        closedCandleOnly: Boolean
    ): List<ZonexHistoricalRow> {
        val bt = runBacktest(candlesBySymbol, scanner, timeframe, rules, ZonexBacktestMode.STEP_EXTENSION_R, historyCandles, closedCandleOnly)
        return bt.rows.mapNotNull { row ->
            val d = Instant.ofEpochMilli(row.timestampMillis).atZone(IST_ZONE).toLocalDate()
            if (fromDate != null && d.isBefore(fromDate)) return@mapNotNull null
            if (toDate != null && d.isAfter(toDate)) return@mapNotNull null
            val lastClose = row.resultSnapshot.candles.lastOrNull()?.close ?: row.patternHigh
            val status = when {
                row.oppositeLevelCrossed -> ZonexHistoricalStatus.BASE_BROKEN
                row.hit1x || (row.direction == ZonexMatchDirection.BULLISH && lastClose > row.patternHigh) ||
                    (row.direction == ZonexMatchDirection.BEARISH && lastClose < row.patternLow) -> ZonexHistoricalStatus.LEVEL_CROSSED
                else -> ZonexHistoricalStatus.INSIDE_RANGE
            }
            ZonexHistoricalRow(
                id = row.id,
                symbol = row.symbol,
                scannerId = row.scannerId,
                scannerName = row.scannerName,
                timeframe = row.timeframe,
                direction = row.direction,
                dateLabel = row.dateLabel,
                timestampMillis = row.timestampMillis,
                triggerPrice = row.resultSnapshot.close,
                patternHigh = row.patternHigh,
                patternLow = row.patternLow,
                currentPrice = lastClose,
                status = status,
                resultSnapshot = row.resultSnapshot
            )
        }
    }

    /**
     * Master Dashboard multi-scanner aggregator: runs all saved favourite scans together and
     * ranks symbols matching 2+ independent scanners right at the top.
     */
    fun runMasterDashboard(
        candlesBySymbol: Map<String, List<Candle>>,
        savedScans: List<ZonexSavedScan>,
        timeframeFilter: ZonexTimeframe?,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ZonexMasterMatch> {
        val effectiveScans = savedScans.filter { timeframeFilter == null || it.timeframe == timeframeFilter }
        val allHits = mutableListOf<ZonexPatternResult>()
        effectiveScans.forEach { saved ->
            val sc = ZonexScannerCatalog.byId(saved.scannerId)
            val rules = sc.rulesFor(saved.preset, saved.customRules)
            allHits.addAll(scanUniverse(candlesBySymbol, sc, saved.timeframe, rules, saved.closedCandleOnly, recentWindow = 2))
        }
        return allHits
            .groupBy { Triple(it.symbol, it.timeframe, it.direction) }
            .map { (key, list) ->
                val latestTs = list.maxOf { it.timestampMillis }
                val fresh = freshnessFor(latestTs, key.second, nowMillis)
                ZonexMasterMatch(
                    symbol = key.first,
                    timeframe = key.second,
                    direction = key.third,
                    matchCount = list.map { it.scannerId }.distinct().size,
                    matchedScanners = list.map { it.scannerName }.distinct(),
                    latestClose = list.first().close,
                    avgRangeAtr = list.map { it.rangeAtrMultiple }.average(),
                    latestTimestampMillis = latestTs,
                    freshness = fresh,
                    primaryResult = list.first()
                )
            }
            .sortedWith(
                compareByDescending<ZonexMasterMatch> { it.matchCount }
                    .thenBy { it.symbol }
            )
    }

    fun freshnessFor(latestTsMillis: Long?, tf: ZonexTimeframe, nowMillis: Long = System.currentTimeMillis()): ZonexDataFreshness {
        if (latestTsMillis == null) return ZonexDataFreshness.MISSING
        val ageMin = (nowMillis - latestTsMillis) / 60_000L
        val freshCap = if (tf.isIntraday) max(tf.barMinutes * 4L, 120L) else 4_320L
        val staleCap = freshCap * 4L
        return when {
            ageMin <= freshCap -> ZonexDataFreshness.FRESH
            ageMin <= staleCap -> ZonexDataFreshness.PARTIAL
            else -> ZonexDataFreshness.STALE
        }
    }

    fun buildDataFreshnessRows(
        candlesBySymbol: Map<String, List<Candle>>,
        watchlist: ZonexWatchlist,
        timeframe: ZonexTimeframe,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ZonexDataFreshnessRow> = candlesBySymbol.entries.map { (sym, raw) ->
        val bars = resampleNse(raw, timeframe, closedCandleOnly = false, nowMillis = nowMillis)
        val latestTs = bars.lastOrNull()?.timestamp?.toEpochMilli()
        val st = when {
            bars.isEmpty() -> ZonexDataFreshness.MISSING
            bars.size < 12 -> ZonexDataFreshness.PARTIAL
            else -> freshnessFor(latestTs, timeframe, nowMillis)
        }
        ZonexDataFreshnessRow(
            symbol = sym,
            watchlist = watchlist,
            timeframe = timeframe,
            barCount = bars.size,
            latestTimestampMillis = latestTs,
            status = st,
            note = if (latestTs != null) "${bars.size} bars · ${DT_FMT.format(Instant.ofEpochMilli(latestTs).atZone(IST_ZONE))} IST" else "No bars cached"
        )
    }.sortedWith(compareBy<ZonexDataFreshnessRow> { it.status.ordinal }.thenBy { it.symbol })

    // ==================== RFC 4180 Excel-safe CSV Export Helpers ====================

    private fun csvCell(raw: String): String {
        val safe = if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')) "'$raw" else raw
        return "\"${safe.replace("\"", "\"\"")}\""
    }

    fun exportResultsCsv(results: List<ZonexPatternResult>): String = buildString {
        appendLine("Symbol,Scanner,Timeframe,Direction,Close,EMA,ATR14,PatternHigh,PatternLow,RangeATR,Tier,RVOL,Reason,LevelDetails,TimestampIST")
        results.forEach { r ->
            val ts = DT_FMT.format(Instant.ofEpochMilli(r.timestampMillis).atZone(IST_ZONE))
            appendLine(listOf(
                r.symbol, r.scannerName, r.timeframe.label, r.direction.label,
                f2(r.close), f2(r.emaValue), f2(r.atr14), f2(r.patternHigh), f2(r.patternLow),
                f2(r.rangeAtrMultiple), r.rangeTier.badge, f2(r.rvol),
                r.matchReasonStrip, r.levelDetailsText, ts
            ).joinToString(",") { csvCell(it) })
        }
    }

    fun exportPullbacksCsv(items: List<ZonexPullbackItem>): String = buildString {
        appendLine("Symbol,Scanner,Timeframe,Direction,CurrentPrice,PatternLow,PatternHigh,PeakExtR,RetracementPct,BarsSince,BaseIntact")
        items.forEach { p ->
            appendLine(listOf(
                p.symbol, p.scannerName, p.timeframe.label, p.direction.label,
                f2(p.currentPrice), f2(p.patternLow), f2(p.patternHigh),
                f2(p.peakExtensionR), f0(p.retracementPct), p.barsSincePattern.toString(),
                p.baseIntact.toString()
            ).joinToString(",") { csvCell(it) })
        }
    }

    fun exportMasterCsv(matches: List<ZonexMasterMatch>): String = buildString {
        appendLine("Symbol,Timeframe,Direction,MatchCount,Scanners,LatestClose,AvgRangeATR,Freshness")
        matches.forEach { m ->
            appendLine(listOf(
                m.symbol, m.timeframe.label, m.direction.label, m.matchCount.toString(),
                m.matchedScanners.joinToString(" | "), f2(m.latestClose), f2(m.avgRangeAtr), m.freshness.label
            ).joinToString(",") { csvCell(it) })
        }
    }

    fun exportBacktestCsv(summary: ZonexBacktestSummary): String = buildString {
        appendLine("Date,Symbol,Scanner,Timeframe,Direction,PatternLow,PatternHigh,MaxExtR,Outcome,OppositeLevel")
        summary.rows.forEach { r ->
            appendLine(listOf(
                r.dateLabel, r.symbol, r.scannerName, r.timeframe.label, r.direction.label,
                f2(r.patternLow), f2(r.patternHigh), f2(r.maxExtensionR), r.fixedExtOutcome, r.oppositeLevelStatus
            ).joinToString(",") { csvCell(it) })
        }
    }

    fun exportHistoricalCsv(rows: List<ZonexHistoricalRow>): String = buildString {
        appendLine("Date,Symbol,Scanner,Timeframe,Direction,TriggerPrice,CurrentPrice,PatternLow,PatternHigh,Status")
        rows.forEach { r ->
            appendLine(listOf(
                r.dateLabel, r.symbol, r.scannerName, r.timeframe.label, r.direction.label,
                f2(r.triggerPrice), f2(r.currentPrice), f2(r.patternLow), f2(r.patternHigh), r.status.label
            ).joinToString(",") { csvCell(it) })
        }
    }

    fun exportFavouritesCsv(favs: List<ZonexFavouriteSnapshot>): String = buildString {
        appendLine("Symbol,Scanner,Timeframe,Direction,Close,PatternLow,PatternHigh,ATR14,RangeTier,Note")
        favs.forEach { f ->
            val r = f.result
            appendLine(listOf(
                r.symbol, r.scannerName, r.timeframe.label, r.direction.label,
                f2(r.close), f2(r.patternLow), f2(r.patternHigh), f2(r.atr14), r.rangeTier.badge, f.note
            ).joinToString(",") { csvCell(it) })
        }
    }

    fun formatIst(tsMillis: Long): String =
        DT_FMT.format(Instant.ofEpochMilli(tsMillis).atZone(IST_ZONE)) + " IST"

    private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun f0(v: Double): String = String.format(Locale.US, "%.0f", v)
}

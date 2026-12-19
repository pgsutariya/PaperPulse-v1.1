package com.example

import com.example.domain.signal.Candle
import com.example.domain.signal.MtfConfluenceEvaluator
import com.example.domain.signal.MtfConfluenceStatus
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class MtfConfluenceEvaluatorTest {

    private fun trendingCandles(
        count: Int,
        startPrice: Double,
        stepPerBar: Double,
        stepSeconds: Long
    ): List<Candle> {
        val t0 = Instant.parse("2026-06-15T04:00:00Z").epochSecond
        return (0 until count).map { i ->
            val close = startPrice + i * stepPerBar
            val open = close - stepPerBar * 0.6
            val high = maxOf(open, close) + 2.0
            val low = minOf(open, close) - 2.0
            Candle(
                timestamp = Instant.ofEpochSecond(t0 + i * stepSeconds),
                open = open,
                high = high,
                low = low,
                close = close,
                volume = 10_000.0 + i * 150.0
            )
        }
    }

    @Test
    fun alignedBullishWhen15mAnd1hBothBullish() {
        val m15 = trendingCandles(60, 24_000.0, 4.0, 900L)
        val h1 = trendingCandles(60, 23_800.0, 12.0, 3_600L)

        val longEval = MtfConfluenceEvaluator.evaluateForSymbol(
            directionIsLong = true,
            candlesByTimeframe = mapOf(Timeframe.M15 to m15, Timeframe.H1 to h1)
        )
        assertEquals(MtfConfluenceStatus.ALIGNED, longEval.status)
        assertEquals(true, longEval.m15Bullish)
        assertEquals(true, longEval.h1Bullish)

        val shortEval = MtfConfluenceEvaluator.evaluateForSymbol(
            directionIsLong = false,
            candlesByTimeframe = mapOf(Timeframe.M15 to m15, Timeframe.H1 to h1)
        )
        assertEquals(MtfConfluenceStatus.COUNTER_TREND, shortEval.status)
    }

    @Test
    fun counterTrendWhenTimeframesDisagree() {
        val m15Bull = trendingCandles(60, 24_000.0, 4.0, 900L)
        val h1Bear = trendingCandles(60, 25_000.0, -10.0, 3_600L)

        val eval = MtfConfluenceEvaluator.evaluate(
            directionIsLong = true,
            m15Candles = m15Bull,
            h1Candles = h1Bear
        )
        assertEquals(MtfConfluenceStatus.COUNTER_TREND, eval.status)
        assertEquals(true, eval.m15Bullish)
        assertEquals(false, eval.h1Bullish)
    }

    @Test
    fun unavailableWhenHistoryInsufficient() {
        val shortList = trendingCandles(10, 24_000.0, 3.0, 900L)
        val eval = MtfConfluenceEvaluator.evaluate(
            directionIsLong = true,
            m15Candles = shortList,
            h1Candles = emptyList()
        )
        assertEquals(MtfConfluenceStatus.UNAVAILABLE, eval.status)
    }
}

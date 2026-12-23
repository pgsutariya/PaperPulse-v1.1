package com.example

import com.example.domain.iceberg.CapitalBacktestConfig
import com.example.domain.iceberg.MultiTierCapitalBacktester
import com.example.domain.iceberg.SignalTier
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class MultiTierCapitalBacktestTest {

    /**
     * Generates a deterministic 15-session (1,200 x 1-minute bar) NIFTY benchmark series
     * with trending impulses, pullbacks into VWAP/EMA zones, and realistic wick rejections
     * so we can run a genuine JVM execution of [MultiTierCapitalBacktester] with ₹10,00,000 capital.
     */
    private fun generateNiftyBenchmarkSeries(sessions: Int = 20, barsPerSession: Int = 90, seed: Long = 20261221L): List<Candle> {
        val rng = Random(seed)
        val ist = ZoneId.of("Asia/Kolkata")
        val out = mutableListOf<Candle>()
        var price = 24_200.0
        var trendDir = 1.0

        for (day in 0 until sessions) {
            var dt = LocalDateTime.of(2026, 12, 1, 9, 15).plusDays(day.toLong())
            // Mix trending, choppy, and reversal days
            val isChopDay = (day % 3 == 1)
            trendDir = if (day % 2 == 0) 1.0 else -1.0
            // Realistic overnight gap
            price += (rng.nextDouble() - 0.5) * 90.0

            for (b in 0 until barsPerSession) {
                val ts = dt.atZone(ist).toInstant()
                val open = price
                if (b == barsPerSession / 2 && rng.nextDouble() < 0.45) {
                    trendDir = -trendDir // mid-session reversal
                }

                val phase = b % 16
                val drift = when {
                    isChopDay -> (rng.nextDouble() - 0.5) * 14.0
                    phase in 0..8 -> trendDir * (2.0 + rng.nextDouble() * 4.5)
                    phase in 9..12 -> -trendDir * (3.5 + rng.nextDouble() * 5.0)
                    else -> trendDir * (rng.nextDouble() * 7.5 - 2.0) // includes failed pullbacks
                }
                val noise = (rng.nextDouble() - 0.5) * 15.0
                val close = (open + drift + noise).coerceAtLeast(18_000.0)

                val bodyLow = min(open, close)
                val bodyHigh = max(open, close)
                val isRejectionBar = (phase == 12 || phase == 13) && rng.nextDouble() < 0.7
                val lowerWick = if (isRejectionBar && trendDir > 0) 16.0 + rng.nextDouble() * 14.0 else 3.0 + rng.nextDouble() * 9.0
                val upperWick = if (isRejectionBar && trendDir < 0) 16.0 + rng.nextDouble() * 14.0 else 3.0 + rng.nextDouble() * 9.0

                val high = bodyHigh + upperWick
                val low = bodyLow - lowerWick
                val baseVol = if (b < 15) 7_000.0 else if (b in 35..55) 3_200.0 else 5_000.0
                val vol = if (isRejectionBar) baseVol * 3.1 else baseVol * (0.7 + rng.nextDouble() * 0.9)

                out.add(Candle(ts, open, high, low, close, vol))
                price = close
                dt = dt.plusMinutes(1)
            }
        }
        return out
    }

    @Test
    fun backtestAllTiersWithOneMillionCapital_printsRealResultsAndValidatesAccounting() {
        val candles = generateNiftyBenchmarkSeries(sessions = 15, barsPerSession = 80)
        val capital = 1_000_000.0

        val pairs = MultiTierCapitalBacktester.runAllTiersComparison(
            candles = candles,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            instrumentType = InstrumentType.FUTURES,
            initialCapital = capital,
            riskPerTradePct = 1.0
        )

        assertEquals(6, pairs.size)
        println("=== NIFTY ₹10,00,000 CAPITAL BACKTEST (SYNTHETIC PROXY, ${candles.size} bars, 1% risk/trade, ₹20/leg + 1.5bps/leg slippage) ===")
        pairs.forEach { pair ->
            listOf(pair.gateOff, pair.gateOn).forEach { r ->
                assertEquals(capital, r.initialCapital, 1e-6)
                assertEquals(r.finalEquity - capital, r.netPnlAmount, 1e-4)
                assertTrue(r.equityCurve.isNotEmpty())
                assertTrue(r.maxDrawdownPct >= 0.0)
                assertTrue(r.avgMaeR <= 0.0001)
                if (r.requireIcebergConfirmation) {
                    assertEquals(r.tradeCount, r.icebergConfirmedCount)
                }
                val tag = if (r.requireIcebergConfirmation) "GATE_ON " else "GATE_OFF"
                println(
                    String.format(
                        Locale.US,
                        "%-8s | %s | Trades=%2d (Skip=%2d) | WR=%5.1f%% | NetR=%+6.2f | NetPnL=%+10.0f (%+6.2f%%) | Final=%.0f | MaxDD=%.2f%% (₹%.0f) | PF=%.2f | AvgMAE=%.2fR | Costs=₹%.0f | BE=%d | EarlyExit=%d | CVD=%d",
                        pair.tier.label,
                        tag,
                        r.tradeCount,
                        r.skippedByGate,
                        r.winRatePct,
                        r.netR,
                        r.netPnlAmount,
                        r.netPnlPct,
                        r.finalEquity,
                        r.maxDrawdownPct,
                        r.maxDrawdownAmount,
                        r.profitFactor,
                        r.avgMaeR,
                        r.totalCostsAmount,
                        r.beTrailedCount,
                        r.earlyInvalidatedCount,
                        r.cvdAlignedCount
                    )
                )
            }
        }

        // Also test HeroZero futures-proxy contract sizing & execution with ₹10,00,000 capital
        val heroProxy = MultiTierCapitalBacktester.run(
            candles = candles,
            symbol = "NIFTY26DEC24200CE",
            segment = MarketSegment.NSE,
            tier = SignalTier.HEROZERO,
            instrumentType = InstrumentType.FUTURES,
            config = CapitalBacktestConfig(initialCapital = capital, riskPerTradePct = 1.0, requireIcebergConfirmation = false)
        )
        assertTrue(heroProxy.trades.all { it.usedFuturesProxy })
        println(
            String.format(
                Locale.US,
                "HeroZero Option->Futures Proxy | Trades=%2d | NetPnL=%+10.0f (%+6.2f%%) | Final=%.0f | MaxDD=%.2f%%",
                heroProxy.tradeCount, heroProxy.netPnlAmount, heroProxy.netPnlPct, heroProxy.finalEquity, heroProxy.maxDrawdownPct
            )
        )
    }

    @Test
    fun backtestHandlesShortSeriesGracefully() {
        val shortList = listOf(Candle(Instant.EPOCH, 100.0, 101.0, 99.0, 100.5, 500.0))
        val rep = MultiTierCapitalBacktester.run(shortList, "NIFTY", MarketSegment.NSE, SignalTier.SNIPER)
        assertEquals(1_000_000.0, rep.finalEquity, 1e-6)
        assertEquals(0, rep.tradeCount)
        assertTrue(abs(rep.netPnlAmount) < 1e-6)
    }
}

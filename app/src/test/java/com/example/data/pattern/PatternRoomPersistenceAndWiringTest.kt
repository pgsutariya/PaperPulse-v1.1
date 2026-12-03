package com.example.data.pattern

import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.PaperPulseDatabase
import com.example.data.local.PatternSignalDao
import com.example.data.local.PatternSignalEntity
import com.example.data.local.PatternZoneDao
import com.example.data.local.PatternZoneEntity
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.PatternZone
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Timeframe
import com.example.ui.screens.chart.LightweightChartJsCommands
import com.example.ui.screens.signals.PatternSetupRouteMapper
import com.example.ui.screens.signals.PatternZoneChartMapper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class PatternRoomPersistenceAndWiringTest {

    private fun sampleZone(
        id: String = "BLOCK_NIFTY_M30_LONG_1000",
        isInvalidated: Boolean = false,
        invalidatedAt: Long? = null,
        tf: Timeframe = Timeframe.M30
    ): PatternZone = PatternZone(
        id = id,
        symbol = "NIFTY",
        segment = MarketSegment.NSE,
        timeframe = tf,
        patternType = PatternType.BLOCK,
        side = TradeSide.LONG,
        high = 24_200.0,
        low = 24_120.0,
        startTimeMillis = 1_731_200_000_000L,
        endTimeMillis = 1_731_203_600_000L,
        label = "Bull OB (BoS)",
        colorHex = "#26A69A",
        isInvalidated = isInvalidated,
        invalidatedAtMillis = invalidatedAt
    )

    private fun sampleSignal(zone: PatternZone = sampleZone()): PatternSignal = PatternSignal(
        id = "BLOCK_NIFTY_M30_LONG_1731203600000_E1",
        symbol = "NIFTY",
        segment = MarketSegment.NSE,
        timeframe = Timeframe.M30,
        patternType = PatternType.BLOCK,
        side = TradeSide.LONG,
        barIndex = 42,
        signalTimestampMillis = 1_731_203_600_000L,
        entryPrice = 24_180.5,
        stopLoss = 24_105.0,
        target1 = 24_331.5,
        target2 = 24_407.0,
        riskDistance = 75.5,
        riskPercent = 0.3122,
        confidenceScore = 84,
        isSecondEntry = false,
        zone = zone,
        reasons = listOf("30m Bullish Order Block mitigation", "Micro SL below block low")
    )

    @Test
    fun entityRoundTrip_preservesPatternSignalAndPatternZoneFieldsExactly() {
        val zone = sampleZone(isInvalidated = true, invalidatedAt = 1_731_207_200_000L)
        val roundTrippedZone = zone.toEntity().toDomain()
        assertEquals(zone, roundTrippedZone)

        val signal = sampleSignal(zone)
        val roundTrippedSignal = signal.toEntity().toDomain(zone = roundTrippedZone)
        assertEquals(signal, roundTrippedSignal)
    }

    @Test
    fun migration6To7_createsPatternTablesAndIndicesWithoutDestructiveDrops() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            null
        } as SupportSQLiteDatabase

        assertEquals(6, PaperPulseDatabase.MIGRATION_6_7.startVersion)
        assertEquals(7, PaperPulseDatabase.MIGRATION_6_7.endVersion)
        PaperPulseDatabase.MIGRATION_6_7.migrate(fakeDb)

        assertTrue(
            "Migration must create pattern_zones table",
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `pattern_zones`") }
        )
        assertTrue(
            "Migration must create pattern_signals table",
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `pattern_signals`") }
        )
        assertTrue(
            "Migration must create indices",
            executedSql.count { it.startsWith("CREATE INDEX IF NOT EXISTS") } >= 4
        )
        assertFalse(
            "Safe migration must NEVER drop existing tables",
            executedSql.any { it.uppercase().contains("DROP TABLE") }
        )
    }

    @Test
    fun roomPatternSignalStore_persistsLinksZonesAndSupportsDedupAndPruning() = runBlocking {
        val signalDao = FakePatternSignalDao()
        val zoneDao = FakePatternZoneDao()
        val store = RoomPatternSignalStore(signalDao, zoneDao)

        val zone = sampleZone()
        val signal = sampleSignal(zone)
        store.saveSignals(listOf(signal))

        val observedSignals = store.observeSignals().first()
        assertEquals(1, observedSignals.size)
        assertEquals(signal.id, observedSignals.first().id)
        assertNotNull("Linked zone should be restored from PatternZoneDao", observedSignals.first().zone)
        assertEquals(zone.id, observedSignals.first().zone!!.id)

        val dedupList = store.getRecentSignals("nifty", Timeframe.M30, PatternType.BLOCK)
        assertEquals(1, dedupList.size)

        // Update zone invalidation
        store.saveZones(listOf(zone.copy(isInvalidated = true, invalidatedAtMillis = 1_731_209_000_000L)))
        val zonesNow = store.observeZones("NIFTY", Timeframe.M30).first()
        assertTrue(zonesNow.first().isInvalidated)

        // Prune older than future cutoff removes both signal and zone
        store.pruneOlderThan(1_800_000_000_000L)
        assertTrue(store.observeSignals().first().isEmpty())
        assertTrue(store.observeZones().first().isEmpty())
    }

    @Test
    fun setupToPrefilledOrderRoute_mapsLongAndShortTargetsWithoutAutoSubmitting() {
        val longSetup = sampleSignal()
        val routeT1 = PatternSetupRouteMapper.buildPrefilledOrderRoute(longSetup, useTarget2 = false)
        assertEquals("NIFTY", routeT1.symbol)
        assertEquals(OrderSide.BUY.name, routeT1.prefillSide)
        assertEquals("24180.5", routeT1.prefillEntry)
        assertEquals("24105", routeT1.prefillSl)
        assertEquals("24331.5", routeT1.prefillTarget)

        val routeT2 = PatternSetupRouteMapper.buildPrefilledOrderRoute(longSetup, useTarget2 = true)
        assertEquals("24407", routeT2.prefillTarget)

        val shortSetup = longSetup.copy(
            side = TradeSide.SHORT,
            entryPrice = 24_100.0,
            stopLoss = 24_180.0,
            target1 = 23_940.0,
            target2 = 23_860.0
        )
        val shortRoute = PatternSetupRouteMapper.buildPrefilledOrderRoute(shortSetup, useTarget2 = false)
        assertEquals(OrderSide.SELL.name, shortRoute.prefillSide)
        assertEquals("24180", shortRoute.prefillSl)
        assertEquals("23940", shortRoute.prefillTarget)
    }

    @Test
    fun zoneBoxMapping_excludesInvalidatedZonesAndGeneratesValidAddZoneBoxJs() {
        val activeZone = sampleZone(id = "Z_ACTIVE", isInvalidated = false, tf = Timeframe.M30)
        val invalidatedZone = sampleZone(id = "Z_DEAD", isInvalidated = true, invalidatedAt = 1_731_205_000_000L, tf = Timeframe.M30)

        val specs = PatternZoneChartMapper.toZoneBoxSpecs(
            zones = listOf(activeZone, invalidatedZone),
            activeTimeframe = Timeframe.M5,
            latestCandleEpochMillis = 1_731_210_000_000L
        )

        assertEquals("Only active non-invalidated zones should render", 1, specs.size)
        val spec = specs.first()
        assertEquals("Z_ACTIVE", spec.id)
        assertEquals(24_200.0, spec.high, 1e-9)
        assertEquals(24_120.0, spec.low, 1e-9)

        val js = LightweightChartJsCommands.addZoneBoxJs(spec)
        assertTrue(js.contains("window.PaperPulse.addZoneBox("))
        assertTrue(js.contains("\"Z_ACTIVE\""))
        assertTrue(js.contains("\"Bull OB (BoS)\""))
    }

    private class FakePatternSignalDao : PatternSignalDao {
        private val items = MutableStateFlow<Map<String, PatternSignalEntity>>(emptyMap())

        override fun observeAllSignals(limit: Int): Flow<List<PatternSignalEntity>> =
            items.map { map -> map.values.sortedByDescending { it.signalTimestampMillis }.take(limit) }

        override fun observeSignalsForSymbol(symbol: String, limit: Int): Flow<List<PatternSignalEntity>> =
            items.map { map ->
                map.values.filter { it.symbol.equals(symbol, ignoreCase = true) }
                    .sortedByDescending { it.signalTimestampMillis }
                    .take(limit)
            }

        override suspend fun getRecentForDedup(
            symbol: String,
            timeframe: String,
            patternType: String
        ): List<PatternSignalEntity> = items.value.values.filter {
            it.symbol.equals(symbol, ignoreCase = true) &&
                it.timeframe == timeframe &&
                it.patternType == patternType
        }.sortedByDescending { it.signalTimestampMillis }

        override suspend fun upsertAll(entities: List<PatternSignalEntity>) {
            val copy = LinkedHashMap(items.value)
            entities.forEach { copy[it.id] = it }
            items.value = copy
        }

        override suspend fun pruneOlderThan(cutoffMillis: Long) {
            items.value = items.value.filterValues { it.signalTimestampMillis >= cutoffMillis }
        }
    }

    private class FakePatternZoneDao : PatternZoneDao {
        private val items = MutableStateFlow<Map<String, PatternZoneEntity>>(emptyMap())

        override fun observeAllZones(): Flow<List<PatternZoneEntity>> =
            items.map { map -> map.values.sortedByDescending { it.startTimeMillis } }

        override fun observeZonesForSymbol(symbol: String): Flow<List<PatternZoneEntity>> =
            items.map { map ->
                map.values.filter { it.symbol.equals(symbol, ignoreCase = true) }
                    .sortedByDescending { it.startTimeMillis }
            }

        override fun observeZonesForSymbolAndTimeframe(symbol: String, timeframe: String): Flow<List<PatternZoneEntity>> =
            items.map { map ->
                map.values.filter {
                    it.symbol.equals(symbol, ignoreCase = true) && it.timeframe == timeframe
                }.sortedByDescending { it.startTimeMillis }
            }

        override suspend fun upsertAll(entities: List<PatternZoneEntity>) {
            val copy = LinkedHashMap(items.value)
            entities.forEach { copy[it.id] = it }
            items.value = copy
        }

        override suspend fun markInvalidated(zoneId: String, invalidatedAtMillis: Long) {
            val existing = items.value[zoneId] ?: return
            items.value = items.value + (zoneId to existing.copy(isInvalidated = true, invalidatedAtMillis = invalidatedAtMillis))
        }

        override suspend fun pruneOlderThan(cutoffMillis: Long) {
            items.value = items.value.filterValues { it.endTimeMillis >= cutoffMillis }
        }
    }
}

package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.engine.ExecutionEngine
import com.example.data.engine.TradingLedgerService
import com.example.data.feed.live.BrokerFeedSettings
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SecureBrokerCredentialsStore
import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.feed.live.SegmentFeedConfig
import com.example.data.feed.live.SegmentFeedStatus
import com.example.data.local.PaperPulseDatabase
import com.example.data.local.SeedData
import com.example.data.local.toDomain
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.engine.MarketClock
import com.example.domain.model.ExitReason
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderStatus
import com.example.domain.model.OrderType
import com.example.domain.model.PriceTick
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.TrailMode
import com.example.domain.model.ValidityType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PositionReconciliationAndMarketHoursTest {

    private lateinit var context: Context
    private lateinit var db: PaperPulseDatabase
    private lateinit var testScope: CoroutineScope
    private lateinit var suspendedSegmentsFlow: MutableStateFlow<Set<MarketSegment>>
    private lateinit var segmentStatusFlow: MutableStateFlow<Map<MarketSegment, SegmentFeedStatus>>
    private lateinit var executionEngine: ExecutionEngine
    private lateinit var tradingRepository: TradingRepository

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PaperPulseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.instrumentDao().upsertAll(SeedData.seedInstruments())
        db.accountDao().upsert(SeedData.defaultAccount())

        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val prefs = TradingPreferencesRepository(context)
        prefs.updateSlippageBps(0)
        suspendedSegmentsFlow = MutableStateFlow(emptySet())
        segmentStatusFlow = MutableStateFlow(emptyMap())

        val fakeMarketRepo = object : MarketDataRepository {
            override val instruments: Flow<List<Instrument>> =
                db.instrumentDao().observeAll().map { it.map { e -> e.toDomain() } }
            override val ticks: Flow<PriceTick> = MutableSharedFlow()
            override val connectionState: StateFlow<FeedConnectionState> =
                MutableStateFlow(FeedConnectionState.Connected(FeedSourceType.SIMULATED, "Test"))
            override val segmentConfigs: StateFlow<Map<MarketSegment, SegmentFeedConfig>> =
                MutableStateFlow(BrokerFeedSettings.defaultSegmentConfigs())
            override val activeFeedType: StateFlow<FeedType> = MutableStateFlow(FeedType.SIMULATED)
            override val liveConnectionStatus: StateFlow<LiveConnectionStatus> =
                MutableStateFlow(LiveConnectionStatus.CONNECTED)
            override val liveStatusMessage: StateFlow<String> = MutableStateFlow("Test")
            override val segmentStatuses: StateFlow<Map<MarketSegment, SegmentFeedStatus>> =
                segmentStatusFlow
            override val riskControlsSuspended: StateFlow<Boolean> = MutableStateFlow(false)
            override val suspendedSegments: StateFlow<Set<MarketSegment>> = suspendedSegmentsFlow
            override val suspendedBannerMessage: StateFlow<String> = MutableStateFlow("")
            override val brokerSettings: StateFlow<BrokerFeedSettings> =
                MutableStateFlow(BrokerFeedSettings())

            override fun observeInstrument(symbol: String): Flow<Instrument?> =
                db.instrumentDao().observeBySymbol(symbol).map { it?.toDomain() }
            override fun observeFeedStatus(): Flow<Map<FeedType, LiveConnectionStatus>> =
                MutableStateFlow(emptyMap())
            override fun setFeedForSegment(segment: MarketSegment, feedType: FeedType) = Unit
            override fun enableFeed(feedType: FeedType) = Unit
            override fun disableFeed(feedType: FeedType) = Unit
            override suspend fun ensureSeeded() = Unit
            override suspend fun setActiveFeed(feedType: FeedType) = Unit
            override suspend fun enableLiveForAllSupportedSegments() = Unit
            override suspend fun updateBrokerSettings(settings: BrokerFeedSettings) = Unit
            override suspend fun reconnectActiveFeed() = Unit
            override suspend fun reconnectSegment(segment: MarketSegment) = Unit
            override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) = Unit
        }

        val ledgerService = TradingLedgerService(
            db, db.instrumentDao(), db.orderDao(), db.positionDao(),
            db.ocoLinkDao(), db.tradeJournalDao(), db.accountDao()
        )
        executionEngine = ExecutionEngine(
            db, db.instrumentDao(), db.orderDao(), db.positionDao(),
            ledgerService, fakeMarketRepo, prefs, testScope
        )
        tradingRepository = TradingRepository(
            db, db.instrumentDao(), db.orderDao(), db.positionDao(),
            db.ocoLinkDao(), db.tradeJournalDao(), db.accountDao(),
            prefs, ledgerService, executionEngine,
            { istMillis(2026, 11, 18, 11, 0) }
        )
    }

    @After
    fun tearDown() {
        kotlinx.coroutines.runBlocking {
            testScope.coroutineContext[kotlinx.coroutines.Job]?.cancelAndJoin()
        }
        db.close()
    }

    @Test
    fun `MarketClock blocks NSE and BSE after 15_30 IST while keeping MCX open in evening`() {
        val midDay = istMillis(2026, 11, 18, 11, 0)       // Wednesday 11:00 IST
        val exactClose = istMillis(2026, 11, 18, 15, 30)  // Wednesday 15:30 IST
        val afterClose = istMillis(2026, 11, 18, 15, 31)  // Wednesday 15:31 IST
        val evening = istMillis(2026, 11, 18, 20, 11)     // Wednesday 20:11 IST
        val sunday = istMillis(2026, 11, 22, 11, 0)       // Sunday 11:00 IST

        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, midDay))
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, midDay))
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.MCX, midDay))
        assertTrue(MarketClock.isAngelExchangeOpen("NFO", exactClose))
        assertTrue(MarketClock.isAngelExchangeOpen("BFO", exactClose))

        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, afterClose))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, afterClose))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, evening))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, evening))
        assertFalse(MarketClock.isAngelExchangeOpen("NSE", evening))
        assertFalse(MarketClock.isAngelExchangeOpen("NFO", evening))
        assertFalse(MarketClock.isAngelExchangeOpen("BSE", evening))
        assertFalse(MarketClock.isAngelExchangeOpen("BFO", evening))

        // MCX remains open until 23:30 IST on weekdays; Crypto is 24/7
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.MCX, evening))
        assertTrue(MarketClock.isAngelExchangeOpen("MCX", evening))
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.CRYPTO, evening))

        // Weekend closes NSE, BSE, and MCX
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, sunday))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, sunday))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.MCX, sunday))
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.CRYPTO, sunday))
    }

    @Test
    fun `heartbeat reconciliation closes open position when stored LTP already crossed Target`() = runTest {
        // Seed RELIANCE LTP is 1284.50
        val placed = tradingRepository.placeOrder(
            OrderPlacementRequest(
                symbol = "RELIANCE",
                side = OrderSide.BUY,
                orderType = OrderType.MARKET,
                productType = ProductType.CARRY_FORWARD,
                quantity = 5,
                slEnabled = true,
                slMode = RiskInputMode.PRICE,
                slValue = BigDecimal("1260.00"),
                targetEnabled = true,
                targetMode = RiskInputMode.PRICE,
                targetValue = BigDecimal("1300.00"),
                validityType = ValidityType.GTT,
                gttDays = 7
            )
        )
        assertTrue(placed.isSuccess)
        assertEquals(1, db.positionDao().getAllOnce().size)

        // Simulate LTP updating directly in Room (e.g. quote refresh) past target without tick emission
        val inst = db.instrumentDao().getBySymbol("RELIANCE")!!
        db.instrumentDao().update(inst.copy(ltp = BigDecimal("1305.00")))

        // While segment is suspended, reconciliation must NOT auto-close
        suspendedSegmentsFlow.value = setOf(MarketSegment.NSE)
        executionEngine.evaluateTimeEvents(istMillis(2026, 11, 18, 12, 0))
        assertEquals(1, db.positionDao().getAllOnce().size)

        // Once segment is healthy, heartbeat immediately reconciles and books TARGET_HIT
        suspendedSegmentsFlow.value = emptySet()
        executionEngine.evaluateTimeEvents(istMillis(2026, 11, 18, 12, 1))
        assertTrue(db.positionDao().getAllOnce().isEmpty())
        val journal = tradingRepository.journalEntries.first()
        assertEquals(1, journal.size)
        assertEquals(ExitReason.TARGET_HIT, journal.first().exitReason)
    }

    @Test
    fun `updating position Target to already-crossed LTP reconciles and closes immediately`() = runTest {
        val placed = tradingRepository.placeOrder(
            OrderPlacementRequest(
                symbol = "TCS",
                side = OrderSide.BUY,
                orderType = OrderType.MARKET,
                productType = ProductType.CARRY_FORWARD,
                quantity = 2,
                validityType = ValidityType.GTT,
                gttDays = 7
            )
        )
        assertTrue(placed.isSuccess)
        val pos = db.positionDao().getAllOnce().first()
        val inst = db.instrumentDao().getBySymbol("TCS")!!
        val elevatedLtp = inst.ltp.add(BigDecimal("50.00"))
        db.instrumentDao().update(inst.copy(ltp = elevatedLtp))

        val updated = tradingRepository.updatePositionRiskControls(
            positionId = pos.id,
            newSlPrice = inst.ltp.subtract(BigDecimal("30.00")),
            newTargetPrice = inst.ltp.add(BigDecimal("20.00")),
            isTslEnabled = false,
            tslMode = TrailMode.ABSOLUTE,
            tslValue = BigDecimal.ONE,
            isTrailingTargetEnabled = false,
            trailingTargetMode = TrailMode.ABSOLUTE,
            trailingTargetValue = BigDecimal.ONE
        )
        assertTrue(updated.isSuccess)
        assertTrue(db.positionDao().getAllOnce().isEmpty())
    }

    @Test
    fun `saveCustomAngelToken keeps newest tokens beyond legacy 120 limit`() {
        val store = SecureBrokerCredentialsStore(context)
        for (i in 1..150) {
            store.saveCustomAngelToken("SYM$i", 2, "TOK$i")
        }
        store.saveCustomAngelToken("NATGASMINI23DEC26FUT", 5, "445566")

        val tokens = store.getCustomAngelTokens().associateBy { it.first }
        assertTrue("Newest MCX contract must be retained", tokens.containsKey("NATGASMINI23DEC26FUT"))
        assertEquals(Triple("NATGASMINI23DEC26FUT", 5, "445566"), tokens["NATGASMINI23DEC26FUT"])
        assertEquals(151, tokens.size)
    }

    @Test
    fun `heartbeat does not fill a pending entry while the exchange is closed`() = runTest {
        // Seed RELIANCE LTP is 1284.50, so a BUY LIMIT at 1300 is already fillable on price alone
        // (shouldFillPendingEntry fills a BUY LIMIT when ltp <= limit). The only thing that should
        // hold it back is that no exchange is open to produce that price.
        val placed = tradingRepository.placeOrder(
            OrderPlacementRequest(
                symbol = "RELIANCE",
                side = OrderSide.BUY,
                orderType = OrderType.LIMIT,
                productType = ProductType.CARRY_FORWARD,
                quantity = 5,
                limitPrice = BigDecimal("1300.00"),
                validityType = ValidityType.GTT,
                gttDays = 7
            )
        )
        assertTrue(placed.isSuccess)
        assertEquals(1, db.orderDao().getByStatus(OrderStatus.PENDING).size)

        // Saturday: NSE shut. The heartbeat runs every second regardless, so this is the call that
        // used to fill the order at Friday's close two days before the market reopened.
        executionEngine.evaluateTimeEvents(istMillis(2026, 11, 21, 12, 0))
        assertEquals(
            "A shut exchange must not fill a pending entry from the stored LTP",
            1,
            db.orderDao().getByStatus(OrderStatus.PENDING).size
        )
        assertTrue(db.positionDao().getAllOnce().isEmpty())

        // Wednesday 12:00 IST: NSE open, same stored LTP, and now it fills.
        executionEngine.evaluateTimeEvents(istMillis(2026, 11, 18, 12, 0))
        assertTrue(db.orderDao().getByStatus(OrderStatus.PENDING).isEmpty())
        assertEquals(1, db.positionDao().getAllOnce().size)
    }

    @Test
    fun `heartbeat still fills out of hours while the segment is on the simulated feed`() = runTest {
        // The simulator keeps generating fresh prices after the close on purpose, so paper trading
        // in the evening has to keep working. Its prices are synthetic but they are not stale.
        val placed = tradingRepository.placeOrder(
            OrderPlacementRequest(
                symbol = "RELIANCE",
                side = OrderSide.BUY,
                orderType = OrderType.LIMIT,
                productType = ProductType.CARRY_FORWARD,
                quantity = 5,
                limitPrice = BigDecimal("1300.00"),
                validityType = ValidityType.GTT,
                gttDays = 7
            )
        )
        assertTrue(placed.isSuccess)

        segmentStatusFlow.value = mapOf(
            MarketSegment.NSE to SegmentFeedStatus(
                segment = MarketSegment.NSE,
                badge = SegmentBadgeMode.SIMULATED,
                lastTickMillis = istMillis(2026, 11, 21, 12, 0),
                detail = "Simulated 1s feed",
                activeFeedType = FeedType.SIMULATED,
                connectionStatus = LiveConnectionStatus.CONNECTED,
                isEnabled = true
            )
        )

        executionEngine.evaluateTimeEvents(istMillis(2026, 11, 21, 12, 0))
        assertTrue(
            "A simulated segment stays fillable out of hours",
            db.orderDao().getByStatus(OrderStatus.PENDING).isEmpty()
        )
        assertEquals(1, db.positionDao().getAllOnce().size)
    }

    @Test
    fun `a suspended segment is not fillable even while its exchange is open`() = runTest {
        val placed = tradingRepository.placeOrder(
            OrderPlacementRequest(
                symbol = "RELIANCE",
                side = OrderSide.BUY,
                orderType = OrderType.LIMIT,
                productType = ProductType.CARRY_FORWARD,
                quantity = 5,
                limitPrice = BigDecimal("1300.00"),
                validityType = ValidityType.GTT,
                gttDays = 7
            )
        )
        assertTrue(placed.isSuccess)

        suspendedSegmentsFlow.value = setOf(MarketSegment.NSE)
        executionEngine.evaluateTimeEvents(istMillis(2026, 11, 18, 12, 0))
        assertFalse(
            "Feed-lost suspension still outranks an open exchange",
            db.orderDao().getByStatus(OrderStatus.PENDING).isEmpty()
        )
    }

    private fun istMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneId.of("Asia/Kolkata"))
            .toInstant()
            .toEpochMilli()
}

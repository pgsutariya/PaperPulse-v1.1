package com.example.di

import android.content.Context
import android.util.Log
import androidx.room.Room
import com.example.data.feed.live.Ipv4PreferredDns
import com.example.data.feed.live.createLiveWebSocketOkHttpClient
import com.example.data.local.AccountDao
import com.example.data.local.InstrumentDao
import com.example.data.local.OcoLinkDao
import com.example.data.local.OrderDao
import com.example.data.local.PaperPulseDatabase
import com.example.data.local.PositionDao
import com.example.data.local.TradeJournalDao
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.MarketDataRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    /**
     * Scope for work that outlives any one screen: feed collectors, the seeder, the scan watchdog.
     *
     * The [SupervisorJob] stops one failed child from cancelling its siblings, but on its own it does
     * **not** handle the failure — with no handler installed, an exception escaping a `launch` reaches
     * the thread's default handler and takes the process with it. Every child here is a long-lived
     * collector touching the database or a socket, so the failure that gets through is exactly the
     * kind that should be logged and survived: a tick arriving while the database is closing, a
     * socket dropping mid-read.
     */
    @Provides
    @Singleton
    fun provideApplicationScope(): CoroutineScope {
        val handler = CoroutineExceptionHandler { context, throwable ->
            Log.e("PaperPulse", "Unhandled failure in application scope ($context)", throwable)
        }
        return CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .dns(Ipv4PreferredDns)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Provides
    @Singleton
    @Named("liveWs")
    fun provideLiveWsOkHttpClient(): OkHttpClient {
        return createLiveWebSocketOkHttpClient()
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PaperPulseDatabase {
        return Room.databaseBuilder(
            context,
            PaperPulseDatabase::class.java,
            "paperpulse.db"
        )
            .addMigrations(
                PaperPulseDatabase.MIGRATION_3_4,
                PaperPulseDatabase.MIGRATION_4_5,
                PaperPulseDatabase.MIGRATION_5_6,
                PaperPulseDatabase.MIGRATION_6_7,
                PaperPulseDatabase.MIGRATION_7_8,
                PaperPulseDatabase.MIGRATION_8_9,
                PaperPulseDatabase.MIGRATION_9_10,
                PaperPulseDatabase.MIGRATION_10_11,
                PaperPulseDatabase.MIGRATION_11_12,
                PaperPulseDatabase.MIGRATION_12_13,
                PaperPulseDatabase.MIGRATION_13_14,
                PaperPulseDatabase.MIGRATION_14_15,
                PaperPulseDatabase.MIGRATION_15_16,
                PaperPulseDatabase.MIGRATION_16_17,
                PaperPulseDatabase.MIGRATION_17_18
            )
            .build()
    }

    @Provides fun provideInstrumentDao(db: PaperPulseDatabase): InstrumentDao = db.instrumentDao()
    @Provides fun provideOrderDao(db: PaperPulseDatabase): OrderDao = db.orderDao()
    @Provides fun providePositionDao(db: PaperPulseDatabase): PositionDao = db.positionDao()
    @Provides fun provideOcoLinkDao(db: PaperPulseDatabase): OcoLinkDao = db.ocoLinkDao()
    @Provides fun provideTradeJournalDao(db: PaperPulseDatabase): TradeJournalDao = db.tradeJournalDao()
    @Provides fun provideCapitalTransactionDao(db: PaperPulseDatabase): com.example.data.local.CapitalTransactionDao = db.capitalTransactionDao()
    @Provides fun provideAccountDao(db: PaperPulseDatabase): AccountDao = db.accountDao()
    @Provides fun provideCandleDao(db: PaperPulseDatabase): com.example.data.local.CandleDao = db.candleDao()
    @Provides fun provideSignalDao(db: PaperPulseDatabase): com.example.data.local.SignalDao = db.signalDao()
    @Provides fun provideSavedSignalDao(db: PaperPulseDatabase): com.example.data.local.SavedSignalDao = db.savedSignalDao()
    @Provides fun provideSignalRecordDao(db: PaperPulseDatabase): com.example.data.local.SignalRecordDao = db.signalRecordDao()
    @Provides fun providePriceAlertDao(db: PaperPulseDatabase): com.example.data.local.PriceAlertDao = db.priceAlertDao()
    @Provides fun providePatternZoneDao(db: PaperPulseDatabase): com.example.data.local.PatternZoneDao = db.patternZoneDao()
    @Provides fun providePatternSignalDao(db: PaperPulseDatabase): com.example.data.local.PatternSignalDao = db.patternSignalDao()
    @Provides fun provideAlertRuleDao(db: PaperPulseDatabase): com.example.data.local.AlertRuleDao = db.alertRuleDao()
    @Provides fun provideAlertEventDao(db: PaperPulseDatabase): com.example.data.local.AlertEventDao = db.alertEventDao()
    @Provides fun provideWatchlistDao(db: PaperPulseDatabase): com.example.data.local.WatchlistDao = db.watchlistDao()
    @Provides fun provideWorkspaceDao(db: PaperPulseDatabase): com.example.data.local.WorkspaceDao = db.workspaceDao()
    @Provides fun provideSetupTrackerDao(db: PaperPulseDatabase): com.example.data.local.SetupTrackerDao = db.setupTrackerDao()
    @Provides fun provideOptionScoreDao(db: PaperPulseDatabase): com.example.data.local.OptionScoreDao = db.optionScoreDao()
    @Provides fun provideEconomicEventDao(db: PaperPulseDatabase): com.example.data.local.EconomicEventDao = db.economicEventDao()

    @Provides
    @Singleton
    fun providePatternSignalStore(
        roomStore: com.example.data.pattern.RoomPatternSignalStore
    ): com.example.domain.pattern.PatternSignalStore = roomStore

    @Provides
    @Singleton
    fun provideFirebaseAuth(): com.google.firebase.auth.FirebaseAuth =
        com.google.firebase.auth.FirebaseAuth.getInstance()

    @Provides
    @Singleton
    fun provideFirebaseFirestore(
        @ApplicationContext context: Context
    ): com.google.firebase.firestore.FirebaseFirestore {
        val dbId = context.getString(com.example.R.string.firestore_database_id)
        return com.google.firebase.firestore.FirebaseFirestore.getInstance(
            com.google.firebase.FirebaseApp.getInstance(),
            dbId
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryBindingModule {
    @Binds
    @Singleton
    abstract fun bindMarketDataRepository(
        impl: MarketDataRepositoryImpl
    ): MarketDataRepository

    @Binds
    @Singleton
    abstract fun bindLiveFeedFactory(
        impl: com.example.data.feed.live.DefaultLiveFeedFactory
    ): com.example.data.feed.live.LiveFeedFactory

    @Binds
    @Singleton
    abstract fun bindSignalEngine(
        impl: com.example.domain.signal.CompositeSignalEngine
    ): com.example.domain.signal.SignalEngine

    @Binds
    @Singleton
    abstract fun bindAiMarketRepository(
        impl: com.example.data.ai.FirebaseAiMarketRepository
    ): com.example.data.ai.AiMarketRepository

    @Binds
    @Singleton
    abstract fun bindMarketDepthRepository(
        impl: com.example.data.depth.MarketDepthRepositoryImpl
    ): com.example.domain.depth.MarketDepthRepository

    @Binds
    @Singleton
    abstract fun bindOrderflowTapeRepository(
        impl: com.example.data.orderflow.OrderflowTapeRepositoryImpl
    ): com.example.domain.orderflow.OrderflowTapeRepository

    @Binds
    @Singleton
    abstract fun bindAlertRepository(
        impl: com.example.data.alerts.RoomAlertRepository
    ): com.example.domain.alerts.AlertRepository

    @Binds
    @Singleton
    abstract fun bindAlertWebhookDispatcher(
        impl: com.example.data.alerts.OkHttpAlertWebhookDispatcher
    ): com.example.domain.alerts.AlertWebhookDispatcher

    /**
     * The live economic-calendar feed.
     *
     * Swap this one line for [com.example.data.calendar.EmptyEconomicCalendarSource] to run the
     * whole calendar — storage, screen, event gate — against no feed at all. That is the point of
     * the interface: the feed it currently points at is an undocumented JSON endpoint behind a
     * third party's widget, and it will stop answering one day.
     */
    @Binds
    @Singleton
    abstract fun bindEconomicCalendarSource(
        impl: com.example.data.calendar.FairEconomyCalendarSource
    ): com.example.data.calendar.EconomicCalendarSource

    @Binds
    @Singleton
    abstract fun bindEconomicCalendarRepository(
        impl: com.example.data.calendar.RoomEconomicCalendarRepository
    ): com.example.domain.calendar.EconomicCalendarRepository
}

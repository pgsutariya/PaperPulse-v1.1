package com.example.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        InstrumentEntity::class,
        OrderEntity::class,
        PositionEntity::class,
        OcoLinkEntity::class,
        TradeJournalEntity::class,
        CapitalTransactionEntity::class,
        AccountStateEntity::class,
        CandleEntity::class,
        SignalEntity::class,
        SavedSignalEntity::class,
        SignalRecordEntity::class,
        PriceAlertEntity::class,
        PatternZoneEntity::class,
        PatternSignalEntity::class,
        AlertRuleEntity::class,
        AlertEventEntity::class,
        WatchlistEntity::class,
        WatchlistItemEntity::class,
        WorkspaceEntity::class,
        EconomicEventEntity::class,
        TrackedSetupEntity::class,
        SetupTrackerTierEntity::class,
        SetupTrackerSymbolEntity::class,
        OptionScoreEntity::class,
        RiskReversalSampleEntity::class
    ],
    version = 18,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class PaperPulseDatabase : RoomDatabase() {
    abstract fun instrumentDao(): InstrumentDao
    abstract fun orderDao(): OrderDao
    abstract fun positionDao(): PositionDao
    abstract fun ocoLinkDao(): OcoLinkDao
    abstract fun tradeJournalDao(): TradeJournalDao
    abstract fun capitalTransactionDao(): CapitalTransactionDao
    abstract fun accountDao(): AccountDao
    abstract fun candleDao(): CandleDao
    abstract fun signalDao(): SignalDao
    abstract fun savedSignalDao(): SavedSignalDao
    abstract fun signalRecordDao(): SignalRecordDao
    abstract fun priceAlertDao(): PriceAlertDao
    abstract fun patternZoneDao(): PatternZoneDao
    abstract fun patternSignalDao(): PatternSignalDao
    abstract fun alertRuleDao(): AlertRuleDao
    abstract fun alertEventDao(): AlertEventDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun setupTrackerDao(): SetupTrackerDao
    abstract fun optionScoreDao(): OptionScoreDao
    abstract fun economicEventDao(): EconomicEventDao

    companion object {
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE account_state ADD COLUMN cryptoVirtualCapital TEXT NOT NULL DEFAULT '10000.00'")
                db.execSQL("ALTER TABLE account_state ADD COLUMN cryptoAvailableMargin TEXT NOT NULL DEFAULT '10000.00'")
                db.execSQL("ALTER TABLE account_state ADD COLUMN cryptoRealisedPnl TEXT NOT NULL DEFAULT '0.00'")
                db.execSQL("ALTER TABLE capital_transactions ADD COLUMN currency TEXT NOT NULL DEFAULT 'INR'")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trade_journal ADD COLUMN tagsCsv TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `price_alerts` (
                        `id` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `segment` TEXT NOT NULL,
                        `targetPrice` TEXT NOT NULL,
                        `condition` TEXT NOT NULL,
                        `note` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `triggeredAtMillis` INTEGER,
                        `triggeredPrice` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pattern_zones` (
                        `id` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `segment` TEXT NOT NULL,
                        `timeframe` TEXT NOT NULL,
                        `patternType` TEXT NOT NULL,
                        `side` TEXT NOT NULL,
                        `high` REAL NOT NULL,
                        `low` REAL NOT NULL,
                        `startTimeMillis` INTEGER NOT NULL,
                        `endTimeMillis` INTEGER NOT NULL,
                        `label` TEXT NOT NULL,
                        `colorHex` TEXT NOT NULL,
                        `isInvalidated` INTEGER NOT NULL,
                        `invalidatedAtMillis` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pattern_zones_symbol_timeframe` ON `pattern_zones` (`symbol`, `timeframe`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pattern_zones_endTimeMillis` ON `pattern_zones` (`endTimeMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pattern_signals` (
                        `id` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `segment` TEXT NOT NULL,
                        `timeframe` TEXT NOT NULL,
                        `patternType` TEXT NOT NULL,
                        `side` TEXT NOT NULL,
                        `barIndex` INTEGER NOT NULL,
                        `signalTimestampMillis` INTEGER NOT NULL,
                        `entryPrice` REAL NOT NULL,
                        `stopLoss` REAL NOT NULL,
                        `target1` REAL NOT NULL,
                        `target2` REAL NOT NULL,
                        `riskDistance` REAL NOT NULL,
                        `riskPercent` REAL NOT NULL,
                        `confidenceScore` INTEGER NOT NULL,
                        `isSecondEntry` INTEGER NOT NULL,
                        `zoneId` TEXT,
                        `reasonsJoined` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pattern_signals_symbol_timeframe_patternType` ON `pattern_signals` (`symbol`, `timeframe`, `patternType`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pattern_signals_signalTimestampMillis` ON `pattern_signals` (`signalTimestampMillis`)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `alert_rules` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `conditionJson` TEXT NOT NULL,
                        `actionsJson` TEXT NOT NULL,
                        `scanScopeJson` TEXT NOT NULL,
                        `timeframe` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_alert_rules_createdAtMillis` ON `alert_rules` (`createdAtMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `alert_events` (
                        `id` TEXT NOT NULL,
                        `ruleId` TEXT NOT NULL,
                        `ruleName` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `segment` TEXT NOT NULL,
                        `timeframe` TEXT NOT NULL,
                        `triggeredPrice` TEXT NOT NULL,
                        `suggestedSide` TEXT NOT NULL,
                        `conditionSnapshot` TEXT NOT NULL,
                        `triggeredAtMillis` INTEGER NOT NULL,
                        `webhookStatus` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_alert_events_triggeredAtMillis` ON `alert_events` (`triggeredAtMillis`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_alert_events_ruleId` ON `alert_events` (`ruleId`)"
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watchlists` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_watchlists_sortOrder` ON `watchlists` (`sortOrder`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watchlist_items` (
                        `watchlistId` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        `flagColor` TEXT NOT NULL,
                        `addedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`watchlistId`, `symbol`),
                        FOREIGN KEY(`watchlistId`) REFERENCES `watchlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_watchlist_items_watchlistId_position` ON `watchlist_items` (`watchlistId`, `position`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `workspaces` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `activeWatchlistId` TEXT NOT NULL,
                        `openChartSymbol` TEXT NOT NULL,
                        `selectedIndicatorPresetId` TEXT,
                        `chartIntervalsCsv` TEXT NOT NULL,
                        `layoutMode` TEXT NOT NULL,
                        `chartCellsJson` TEXT NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_workspaces_updatedAtMillis` ON `workspaces` (`updatedAtMillis`)"
                )
            }
        }

        /**
         * Adds the runner target to pattern signals. Existing rows default to 0.0 and are read back
         * as their own T2 (see `PatternSignalEntity.toDomain`), so no stored setup gains a target
         * behind its entry.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pattern_signals ADD COLUMN target3 REAL NOT NULL DEFAULT 0.0")
            }
        }

        /**
         * Adds the setup tracker: the setups themselves, the per-tier confirmation state, and the
         * previous run's price per symbol.
         *
         * Three new tables and nothing touched, so there is nothing to back-fill — an install that
         * upgrades simply starts tracking from its next scan.
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tracked_setups` (
                        `id` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `tier` TEXT NOT NULL,
                        `direction` INTEGER NOT NULL,
                        `label` TEXT NOT NULL,
                        `trigger` REAL NOT NULL,
                        `stop` REAL NOT NULL,
                        `initialStop` REAL NOT NULL,
                        `target1` REAL NOT NULL,
                        `target2` REAL NOT NULL,
                        `target3` REAL NOT NULL,
                        `status` TEXT NOT NULL,
                        `armedAtMillis` INTEGER NOT NULL,
                        `triggeredAtMillis` INTEGER,
                        `t1AtMillis` INTEGER,
                        `t2AtMillis` INTEGER,
                        `closedAtMillis` INTEGER,
                        `touchedAtMillis` INTEGER,
                        `breakEvenAtMillis` INTEGER,
                        `entryType` TEXT NOT NULL,
                        `confirmPoints` REAL NOT NULL,
                        `level` REAL,
                        `expiryDay` INTEGER NOT NULL,
                        `mfe` REAL NOT NULL,
                        `mae` REAL NOT NULL,
                        `exitPrice` REAL,
                        `resultR` REAL NOT NULL,
                        `note` TEXT NOT NULL,
                        `sessions` TEXT NOT NULL,
                        `opposingSignalNote` TEXT,
                        `compositeScore` INTEGER,
                        `strength` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tracked_setups_symbol_tier` " +
                        "ON `tracked_setups` (`symbol`, `tier`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tracked_setups_status` " +
                        "ON `tracked_setups` (`status`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tracked_setups_armedAtMillis` " +
                        "ON `tracked_setups` (`armedAtMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `setup_tracker_tiers` (
                        `symbol` TEXT NOT NULL,
                        `tier` TEXT NOT NULL,
                        `streakDirection` INTEGER NOT NULL,
                        `streakSinceMillis` INTEGER NOT NULL,
                        `streakRuns` INTEGER NOT NULL,
                        `streakDay` TEXT NOT NULL,
                        `fadeSinceMillis` INTEGER,
                        `fadeRuns` INTEGER NOT NULL,
                        `cooldownUntilMillis` INTEGER,
                        `openSetupId` TEXT,
                        PRIMARY KEY(`symbol`, `tier`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `setup_tracker_symbols` (
                        `symbol` TEXT NOT NULL,
                        `lastSpot` REAL,
                        `lastDay` TEXT NOT NULL,
                        `lastDayHigh` REAL,
                        `lastDayLow` REAL,
                        `runs` INTEGER NOT NULL,
                        PRIMARY KEY(`symbol`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Adds the option-chain score and the risk-reversal history its skew factor measures against.
         *
         * Two new tables, nothing touched. The samples table is the one that needs the index: the
         * baseline query reads the newest rows for one underlying and expiry on every scan.
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `option_scores` (
                        `underlying` TEXT NOT NULL,
                        `expiry` TEXT NOT NULL,
                        `score` INTEGER NOT NULL,
                        `label` TEXT NOT NULL,
                        `strength` INTEGER NOT NULL,
                        `pcr` REAL NOT NULL,
                        `support` REAL,
                        `resistance` REAL,
                        `maxPain` REAL,
                        `spot` REAL NOT NULL,
                        `daysToExpiry` INTEGER NOT NULL,
                        `breakdown` TEXT NOT NULL,
                        `missingFactors` TEXT NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`underlying`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_option_scores_updatedAtMillis` " +
                        "ON `option_scores` (`updatedAtMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `risk_reversal_samples` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `underlying` TEXT NOT NULL,
                        `expiry` TEXT NOT NULL,
                        `riskReversal` REAL NOT NULL,
                        `observedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_risk_reversal_samples_underlying_expiry` " +
                        "ON `risk_reversal_samples` (`underlying`, `expiry`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_risk_reversal_samples_observedAtMillis` " +
                        "ON `risk_reversal_samples` (`observedAtMillis`)"
                )
            }
        }

        /**
         * Adds the economic-event cache.
         *
         * One new table and nothing touched, so there is nothing to back-fill — an install that
         * upgrades simply has an empty calendar until its first refresh. Both indexes are the ones
         * actually read: the window query filters on `timestampMillis`, and the event gate narrows
         * by region and importance before it looks at anything else.
         *
         * Index names follow Room's own `index_<table>_<cols>` convention so that the hand-written
         * schema and the one Room generates from the entity compare equal.
         *
         * Numbered 12 -> 13 rather than 11 -> 12 because the option-score tables landed on main
         * first and took that step.
         */
        /**
         * Two columns of chain geometry onto `option_scores`.
         *
         * Defaulted to 0.0 rather than back-filled: the values are only derivable from the chain
         * snapshot they were read from, which is long gone by the time a migration runs. A carried
         * over row is therefore geometry-less for one refresh cycle, and the two readers degrade
         * differently and deliberately —
         * [com.example.domain.score.ChainSniper] declines to propose a level at all, while
         * [com.example.domain.options.FnoStructurePlan] still answers a directional read, because
         * its decay arithmetic needs only the expiry and the holding period. Only its credit-spread
         * strikes need the strike step, and that path checks for it.
         */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE option_scores ADD COLUMN strikeStep REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE option_scores ADD COLUMN expectedMove REAL NOT NULL DEFAULT 0.0")
            }
        }

        /**
         * Indexes the columns the two per-second loops filter on.
         *
         * Nothing about the data changes here. The execution heartbeat reads
         * `orders WHERE status = 'PENDING'` three times a second and `positions` by symbol on
         * every tick, and the signal path reads `signals` and `signal_records` by symbol on every
         * tick — all four were full table scans. `orders` and `signal_records` are append-only, so
         * the cost of those scans grew with the install's trade history rather than staying flat.
         *
         * The index names and the SQL must match what Room generates for the `indices` on the
         * entities, or Room's schema validation rejects the migrated database on open.
         */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_orders_status` ON `orders` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_orders_symbol_status` ON `orders` (`symbol`, `status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_orders_validityState` ON `orders` (`validityState`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_positions_symbol` ON `positions` (`symbol`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_signals_symbol` ON `signals` (`symbol`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_signal_records_symbol` ON `signal_records` (`symbol`)")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `signals` ADD COLUMN `initialStopLoss` TEXT")
                db.execSQL("ALTER TABLE `signals` ADD COLUMN `triggeredAtMillis` INTEGER")
                db.execSQL("ALTER TABLE `signals` ADD COLUMN `breakEvenAtMillis` INTEGER")
                db.execSQL("ALTER TABLE `signals` ADD COLUMN `t1ReachedAtMillis` INTEGER")
                db.execSQL("ALTER TABLE `signals` ADD COLUMN `bestPrice` TEXT")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `orders` ADD COLUMN `strategyTag` TEXT")
                db.execSQL("ALTER TABLE `positions` ADD COLUMN `strategyTag` TEXT")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `orders` ADD COLUMN `bookId` TEXT NOT NULL DEFAULT 'MAIN'")
                db.execSQL("ALTER TABLE `orders` ADD COLUMN `scheduledActivationMillis` INTEGER")
                db.execSQL("ALTER TABLE `positions` ADD COLUMN `bookId` TEXT NOT NULL DEFAULT 'MAIN'")
                db.execSQL("ALTER TABLE `trade_journal` ADD COLUMN `bookId` TEXT NOT NULL DEFAULT 'MAIN'")
                db.execSQL("ALTER TABLE `price_alerts` ADD COLUMN `alertKind` TEXT NOT NULL DEFAULT 'PRICE'")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `economic_events` (
                        `id` TEXT NOT NULL,
                        `timestampMillis` INTEGER NOT NULL,
                        `region` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `importance` TEXT NOT NULL,
                        `previous` TEXT,
                        `forecast` TEXT,
                        `actual` TEXT,
                        `fetchedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_economic_events_timestampMillis` " +
                        "ON `economic_events` (`timestampMillis`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_economic_events_region_importance` " +
                        "ON `economic_events` (`region`, `importance`)"
                )
            }
        }
    }
}

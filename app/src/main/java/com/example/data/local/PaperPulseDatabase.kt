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
        WorkspaceEntity::class
    ],
    version = 10,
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
    }
}

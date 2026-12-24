package com.dwk.flowmoney

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** Exercises the registered `MIGRATION_12_13` against real v12 files: additive, empty, nothing rewritten. */
@RunWith(AndroidJUnit4::class)
class FlowMoneyMigration12To13Test {
    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            FlowMoneyDatabase::class.java,
        )

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun resetDatabases() = clearDatabases()

    @After fun cleanUpDatabases() = clearDatabases()

    @Test fun migrationAddsAnEmptyBudgetTableWithoutTouchingAnyExistingRow() {
        val before =
            helper.createDatabase(MIGRATION_DB, 12).use { db ->
                seedVersionTwelve(db)
                snapshot(db)
            }

        helper.runMigrationsAndValidate(MIGRATION_DB, 13, true, FlowMoneyDatabase.MIGRATION_12_13).use { migrated ->
            assertEquals(before, snapshot(migrated))
            assertEquals(emptyList<List<String?>>(), dump(migrated, "SELECT * FROM budget_limits", 3))
        }
    }

    @Test fun theRegisteredProductionMigrationOpensARealVersionTwelveFileAndStoresLimits() {
        val before =
            helper.createDatabase(PRODUCTION_DB, 12).use { db ->
                seedVersionTwelve(db)
                snapshot(db)
            }

        // No explicit addMigrations here: this must go through FlowMoneyDatabase.get's own list.
        val database = FlowMoneyDatabase.get(context)
        try {
            runBlocking {
                assertEquals(before, snapshot(database.openHelper.readableDatabase))
                val dao = database.budgetDao()
                assertEquals(emptyList<BudgetLimitEntity>(), dao.limits())

                dao.changeLimit(BudgetTarget.Overall, 200_000)
                dao.changeLimit(BudgetTarget.Category("Food"), 5_000)
                val zone = ZoneId.of("UTC")
                val budget = BudgetAnalytics.load(database, LocalDate.of(2025, 12, 19), zone)

                assertEquals(200_000L, budget.overall.limitCents)
                // Transfer legs stay out.
                assertEquals(121_234L, budget.overall.spentCents)
                assertEquals(1_234L, budget.category("Food").progress.spentCents)
                assertEquals(BudgetStatus.OnTrack, budget.category("Food").progress.status)
                assertEquals(before, snapshot(database.openHelper.readableDatabase))
            }
        } finally {
            FlowMoneyDatabase.resetForTest()
        }
    }

    private fun clearDatabases() {
        FlowMoneyDatabase.resetForTest()
        listOf(MIGRATION_DB, PRODUCTION_DB).forEach { context.deleteDatabase(it) }
    }

    private fun seedVersionTwelve(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO transactions (id, occurredAtEpochMillis, merchant, category, note, cents, recurringInterval, " +
                "source, accountKey, accountName, reviewedAtEpochMillis, providerDescription, merchantOverride, " +
                "flowKind, flowKindOverride, locationCity, locationState, locationCountry) VALUES " +
                "('synced-located', 1766145600000, 'TRADER JOES', 'Food', 'synced note', -1234, NULL, " +
                "'simplefin', 'simplefin:v2:origin:account', 'Checking', 1766145600001, " +
                "'TRADER JOES #123, PORTLAND OR', 'Trader Joe''s', 'NORMAL', NULL, 'PORTLAND', 'OR', 'US')",
        )
        db.execSQL(
            "INSERT INTO transactions (id, occurredAtEpochMillis, merchant, category, note, cents, recurringInterval, " +
                "source, accountKey, accountName, reviewedAtEpochMillis, providerDescription, merchantOverride, " +
                "flowKind, flowKindOverride, locationCity, locationState, locationCountry) VALUES " +
                "('synced-plain', 1766145600002, 'STARBUCKS', 'Coffee', '', -500, NULL, " +
                "'simplefin', 'simplefin:v2:origin:account', 'Checking', NULL, " +
                "'STARBUCKS STORE SEATTLE WA', NULL, 'NORMAL', 'TRANSFER', NULL, NULL, NULL)",
        )
        db.execSQL(
            "INSERT INTO transactions (id, occurredAtEpochMillis, merchant, category, note, cents, recurringInterval, " +
                "source, accountKey, accountName, reviewedAtEpochMillis, providerDescription, merchantOverride, " +
                "flowKind, flowKindOverride, locationCity, locationState, locationCountry) VALUES " +
                "('manual-local', 1766145600003, 'Rent', 'Home', 'manual', -120000, 'Monthly', " +
                "'local', NULL, NULL, 1766145600004, NULL, NULL, 'NORMAL', NULL, NULL, NULL, NULL)",
        )
        db.execSQL(
            "INSERT INTO transactions (id, occurredAtEpochMillis, merchant, category, note, cents, recurringInterval, " +
                "source, accountKey, accountName, reviewedAtEpochMillis, providerDescription, merchantOverride, " +
                "flowKind, flowKindOverride, locationCity, locationState, locationCountry) VALUES " +
                "('csv-local', 1766145600005, 'AUTOPAY PYMT #4321, AUSTIN TX', 'Other', 'imported', 500, 'Weekly', " +
                "'local', NULL, NULL, 1766145600006, NULL, NULL, 'TRANSFER', NULL, 'AUSTIN', 'TX', NULL)",
        )
        db.execSQL(
            "INSERT INTO simplefin_profile (id, connectionId, connectedAtEpochMillis, lastSyncAttemptAtEpochMillis, " +
                "lastSuccessfulSyncAtEpochMillis, lastError, isPaused, automaticSyncsPerDay) VALUES " +
                "('default', 'connection-1', 100, 200, 300, 'previous error', 1, 4)",
        )
        db.execSQL(
            "INSERT INTO simplefin_accounts (accountId, name, currency, institutionName, balanceAmount, " +
                "availableBalanceAmount, balanceDateEpochSeconds, lastSeenAtEpochMillis) VALUES " +
                "('simplefin:v2:origin:account', 'Checking', 'USD', 'First Bank', '12.34', '10.00', 1766145600, 400)",
        )
        db.execSQL(
            "INSERT INTO simplefin_ignored_transactions (transactionId, ignoredAtEpochMillis, occurredAtEpochMillis) " +
                "VALUES ('deleted-synced-row', 500, 1766145600007)",
        )
        db.execSQL("INSERT INTO simplefin_identity_state (id, reconciliationComplete) VALUES ('stable_v2', 1)")
        db.execSQL(
            "INSERT INTO merchant_rules (normalizedProviderMerchant, category, merchantOverride) VALUES " +
                "('trader joes', 'Food', 'Trader Joe''s')",
        )
        db.execSQL(
            "INSERT INTO place_geocodes (placeKey, city, state, country, latitude, longitude, resolvedAtEpochMillis) " +
                "VALUES ('portland|or|us', 'PORTLAND', 'OR', 'US', 45.5152, -122.6784, 1700000000000)",
        )
        db.execSQL("UPDATE transactions SET transactedAtEpochMillis = 1766059200000 WHERE id = 'synced-located'")
    }

    private fun snapshot(db: SupportSQLiteDatabase): Map<String, List<List<String?>>> =
        mapOf(
            "transactions" to
                dump(
                    db,
                    "SELECT id, occurredAtEpochMillis, merchant, category, note, cents, recurringInterval, source, " +
                        "accountKey, accountName, reviewedAtEpochMillis, providerDescription, merchantOverride, " +
                        "flowKind, flowKindOverride, locationCity, locationState, locationCountry, " +
                        "transactedAtEpochMillis FROM transactions ORDER BY id",
                    19,
                ),
            "simplefin_profile" to
                dump(
                    db,
                    "SELECT id, connectionId, connectedAtEpochMillis, lastSyncAttemptAtEpochMillis, " +
                        "lastSuccessfulSyncAtEpochMillis, lastError, isPaused, automaticSyncsPerDay " +
                        "FROM simplefin_profile ORDER BY id",
                    8,
                ),
            "simplefin_accounts" to
                dump(
                    db,
                    "SELECT accountId, name, currency, institutionName, balanceAmount, availableBalanceAmount, " +
                        "balanceDateEpochSeconds, lastSeenAtEpochMillis FROM simplefin_accounts ORDER BY accountId",
                    8,
                ),
            "simplefin_ignored_transactions" to
                dump(
                    db,
                    "SELECT transactionId, ignoredAtEpochMillis, occurredAtEpochMillis " +
                        "FROM simplefin_ignored_transactions ORDER BY transactionId",
                    3,
                ),
            "simplefin_identity_state" to
                dump(db, "SELECT id, reconciliationComplete FROM simplefin_identity_state ORDER BY id", 2),
            "merchant_rules" to
                dump(
                    db,
                    "SELECT normalizedProviderMerchant, category, merchantOverride FROM merchant_rules " +
                        "ORDER BY normalizedProviderMerchant",
                    3,
                ),
            "place_geocodes" to
                dump(
                    db,
                    "SELECT placeKey, city, state, country, latitude, longitude, resolvedAtEpochMillis " +
                        "FROM place_geocodes ORDER BY placeKey",
                    7,
                ),
        )

    private fun dump(
        db: SupportSQLiteDatabase,
        sql: String,
        columnCount: Int,
    ): List<List<String?>> =
        db.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add((0 until columnCount).map { index -> if (cursor.isNull(index)) null else cursor.getString(index) })
                }
            }
        }

    private companion object {
        const val MIGRATION_DB = "migration-12-to-13.db"
        const val PRODUCTION_DB = "flow_money.db"
    }
}

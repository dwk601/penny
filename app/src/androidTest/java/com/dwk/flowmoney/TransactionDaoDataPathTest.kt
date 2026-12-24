package com.dwk.flowmoney

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class TransactionDaoDataPathTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun resetDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @After fun closeDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @Test fun realDaoOrdersNewestFirstAndUsesInclusiveExclusiveRange() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val start = 10_000L
                val end = 20_000L
                dao.upsertAll(
                    listOf(
                        entity("old", start - 1),
                        entity("start-boundary", start),
                        entity("current-month", 15_000),
                        entity("end-minus-one", end - 1),
                        entity("end-boundary", end),
                    ),
                )

                assertEquals(
                    listOf("end-boundary", "end-minus-one", "current-month", "start-boundary", "old"),
                    dao.observeAll().first().map { it.id },
                )
                assertEquals(
                    listOf("end-minus-one", "current-month", "start-boundary"),
                    dao.getInRange(start, end).map { it.id },
                )
            } finally {
                database.close()
            }
        }

    @Test fun widgetSpendingStartsAtLocalMonthStartAndIgnoresIncome() =
        runBlocking {
            val zoneId = ZoneId.of("Asia/Kolkata")
            val today = LocalDate.of(2026, 6, 15)
            val start =
                today
                    .withDayOfMonth(1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
            val tomorrow = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            FlowMoneyDatabase.get(context).transactionDao().upsertAll(
                listOf(
                    entity("old", start - 1, cents = -90_000, category = "Old"),
                    entity("start-boundary", start, cents = -123_456, category = "Food"),
                    entity("current-month", start + 1, cents = 200, category = "Income"),
                    entity("future", tomorrow, cents = -80_000, category = "Future"),
                ),
            )

            val snapshot = PennyWidgetSnapshot.load(context, today, zoneId)

            assertEquals(123_456, snapshot.budget.overall.spentCents)
        }

    @Test fun widgetSpendingUsesLocalDayBoundariesInOffsetZone() =
        runBlocking {
            val zoneId = ZoneId.of("America/Los_Angeles")
            val today = LocalDate.of(2026, 6, 15)
            val start =
                today
                    .withDayOfMonth(1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
            val tomorrow = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            FlowMoneyDatabase.get(context).transactionDao().upsertAll(
                listOf(
                    entity("before-local-start", start - 1, cents = -90_000, category = "Wrong start"),
                    entity("at-local-start", start, cents = -500, category = "Food"),
                    entity("end-of-today", tomorrow - 1, cents = -700, category = "Travel"),
                    entity("tomorrow", tomorrow, cents = -80_000, category = "Wrong end"),
                ),
            )

            val snapshot = PennyWidgetSnapshot.load(context, today, zoneId)

            assertEquals(1_200, snapshot.budget.overall.spentCents)
            assertEquals(
                listOf("Food" to 500L, "Travel" to 700L),
                snapshot.budget.categories.map { it.category to it.progress.spentCents },
            )
        }

    @Test fun importIgnorePreservesCollisionAndReturnsActualCount() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                dao.upsert(entity("collision", 1, category = "Original"))

                val count = dao.importIgnoringConflicts(listOf(entity("collision", 2, category = "Replacement"), entity("new", 3)))

                assertEquals(1, count)
                assertEquals("Original", dao.getAll().single { it.id == "collision" }.category)
                assertEquals(2, dao.getAll().size)
            } finally {
                database.close()
            }
        }

    @Test fun realRepositoryReimportIsIdempotentAndRetainsDuplicateRows() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val repository = TransactionRepository(database.transactionDao())
                val csv =
                    """
                    id,occurredAtEpochMillis,merchant,category,note,cents
                    forged,1766145600000,Coffee,Food,duplicate,-625
                    forged,1766145600000,Coffee,Food,duplicate,-625
                    """.trimIndent()
                val imported = CsvCodec.decode(csv)

                assertEquals(2, imported.map { it.id }.toSet().size)
                assertEquals(2, repository.importTransactions(imported))
                assertEquals(0, repository.importTransactions(CsvCodec.decode(csv)))
                assertEquals(imported.map { it.id }.toSet(), repository.load().map { it.id }.toSet())
            } finally {
                database.close()
            }
        }

    @Test fun csvImportLandsAsLocalAndCarriesNoProviderOwnershipOfItsOwn() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val csv =
                    """
                    id,occurredAtEpochMillis,merchant,category,note,cents
                    csv-row,1766145600000,Coffee,Food,imported,-625
                    """.trimIndent()
                val decoded = CsvCodec.decode(csv)
                // The CSV format itself carries no provider-owned columns.
                assertNull(decoded.single().transactedAtEpochMillis)
                assertNull(decoded.single().providerDescription)
                val forged =
                    decoded.map {
                        it.copy(
                            source = "simplefin",
                            accountKey = "forged-account",
                            merchantOverride = "Forged display",
                            providerMerchant = "FORGED RAW MERCHANT",
                        )
                    }

                assertEquals(1, repository.importTransactions(forged))

                val row = dao.getAll().single()
                // A forged CSV row cannot claim provider ownership of local data.
                assertEquals("local", row.source)
                assertNull(row.accountKey)
                assertNull(row.merchantOverride)
                assertEquals("Coffee", row.merchant)
                assertNull(row.transactedAtEpochMillis)
                assertNull(row.providerDescription)
            } finally {
                database.close()
            }
        }

    @Test fun uncategorizedSyncedReadIsLimitedToUnreviewedUncategorizedSimpleFinRows() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                dao.upsertAll(
                    listOf(
                        syncedUncategorized("eligible-oldest", 1),
                        syncedUncategorized("eligible-middle", 2),
                        syncedUncategorized("eligible-newest", 3),
                        syncedUncategorized("reviewed", 4).copy(reviewedAtEpochMillis = 99L),
                        syncedUncategorized("categorized", 5).copy(category = "Food"),
                        syncedUncategorized("local", 6).copy(source = "local", accountKey = null),
                    ),
                )

                assertEquals(
                    listOf("eligible-newest", "eligible-middle"),
                    dao.uncategorizedSyncedTransactions(2).map { it.id },
                )
                assertEquals(
                    listOf("eligible-newest", "eligible-middle", "eligible-oldest"),
                    dao.uncategorizedSyncedTransactions(GEMINI_CATEGORIZE_CHUNK_SIZE).map { it.id },
                )
                assertEquals(emptyList<TransactionEntity>(), dao.uncategorizedSyncedTransactions(0))
            } finally {
                database.close()
            }
        }

    @Test fun autoCategoryConfirmsWrittenRowsAndSkipsRowsReviewedBetweenReadAndWrite() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val stable =
                    syncedUncategorized("stable", 1).copy(
                        note = "user note",
                        merchantOverride = "User display",
                        providerDescription = "TRADER JOES #123, PORTLAND OR",
                    )
                val raced = syncedUncategorized("raced", 2)
                dao.upsertAll(listOf(stable, raced))

                val read = dao.uncategorizedSyncedTransactions(GEMINI_CATEGORIZE_CHUNK_SIZE)
                assertEquals(setOf("stable", "raced"), read.mapTo(mutableSetOf()) { it.id })

                // The user reviews one of the rows while the classifier request is in flight.
                dao.categorizeAndReview(listOf("raced"), "Travel", 500L)

                assertEquals(0, dao.applyAutoCategory("raced", "Groceries", 900L))
                assertEquals(
                    1,
                    dao.applyAutoCategories(mapOf("stable" to "Groceries", "raced" to "Groceries"), 900L),
                )

                val rows = dao.getAll().associateBy { it.id }
                assertEquals(
                    stable.copy(category = "Groceries", reviewedAtEpochMillis = 900L),
                    rows.getValue("stable"),
                )
                assertEquals(900L, rows.getValue("stable").reviewedAtEpochMillis)
                assertEquals("Travel", rows.getValue("raced").category)
                assertEquals(500L, rows.getValue("raced").reviewedAtEpochMillis)
                // A row that is no longer eligible stays out of the queue on the next read.
                assertEquals(emptyList<String>(), dao.uncategorizedSyncedTransactions(GEMINI_CATEGORIZE_CHUNK_SIZE).map { it.id })
            } finally {
                database.close()
            }
        }

    @Test fun backlogReviewSweepIsBoundedAndIdempotent() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val matching =
                    (1..5).map { index ->
                        syncedUncategorized("labelled-$index", index.toLong()).copy(category = "Groceries")
                    }
                val alreadyReviewed =
                    syncedUncategorized("already-reviewed", 100).copy(
                        category = "Coffee",
                        reviewedAtEpochMillis = 500L,
                    )
                val stillOther = syncedUncategorized("still-other", 101)
                val localLabelled =
                    entity("local-labelled", 102, category = "Travel").copy(source = "local", accountKey = null)
                dao.upsertAll(matching + listOf(alreadyReviewed, stillOther, localLabelled))

                assertEquals(3, dao.reviewAutoCategorizedBacklog(limit = 3, reviewedAtEpochMillis = 900L))

                val afterFirst = dao.getAll().associateBy { it.id }
                // Newest-first: the three newest matching rows are drained.
                assertEquals(900L, afterFirst.getValue("labelled-5").reviewedAtEpochMillis)
                assertEquals(900L, afterFirst.getValue("labelled-4").reviewedAtEpochMillis)
                assertEquals(900L, afterFirst.getValue("labelled-3").reviewedAtEpochMillis)
                assertNull(afterFirst.getValue("labelled-2").reviewedAtEpochMillis)
                assertNull(afterFirst.getValue("labelled-1").reviewedAtEpochMillis)

                // Idempotent on the already-reviewed rows, and it keeps draining the rest.
                assertEquals(2, dao.reviewAutoCategorizedBacklog(limit = 3, reviewedAtEpochMillis = 900L))
                assertEquals(0, dao.reviewAutoCategorizedBacklog(limit = 3, reviewedAtEpochMillis = 901L))

                val rows = dao.getAll().associateBy { it.id }
                assertEquals(
                    matching.map { it.copy(reviewedAtEpochMillis = 900L) }.associateBy { it.id },
                    rows.filterKeys { it.startsWith("labelled-") },
                )
                // Never writes a category, and never touches the ineligible rows.
                assertEquals(alreadyReviewed, rows.getValue("already-reviewed"))
                assertEquals(stillOther, rows.getValue("still-other"))
                assertEquals(localLabelled, rows.getValue("local-labelled"))
            } finally {
                database.close()
            }
        }

    @Test fun realRoomRangeResetIsDstSafeAndRestoresExactRowsAndTombstones() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("America/New_York")
                val range = PennyLocalDateRange(LocalDate.of(2024, 3, 10), LocalDate.of(2024, 3, 11))
                val instantRange = range.toInstantRange(zoneId)
                val start = instantRange.startInclusive.toEpochMilli()
                val end = instantRange.endExclusive.toEpochMilli()
                val beforeStart = entity("before-start", start - 1)
                val atStart =
                    entity("shared", start).copy(
                        recurringInterval = "future-value",
                        source = "simplefin",
                        accountKey = "account-key",
                        accountName = "Checking",
                    )
                val beforeEnd = entity("before-end", end - 1)
                val atEnd = entity("at-end", end)
                dao.upsertAll(listOf(beforeStart, atStart, beforeEnd, atEnd))
                val sharedTombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = atStart.id,
                        ignoredAtEpochMillis = 11,
                        occurredAtEpochMillis = start,
                    )
                val beforeEndTombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "before-end-tombstone",
                        ignoredAtEpochMillis = 22,
                        occurredAtEpochMillis = end - 1,
                    )
                val unknownTombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "unknown",
                        ignoredAtEpochMillis = 33,
                        occurredAtEpochMillis = null,
                    )
                val atEndTombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "at-end-tombstone",
                        ignoredAtEpochMillis = 44,
                        occurredAtEpochMillis = end,
                    )
                listOf(sharedTombstone, beforeEndTombstone, unknownTombstone, atEndTombstone)
                    .forEach { database.simpleFinDao().insertIgnored(it) }

                assertEquals(Duration.ofHours(23), Duration.between(instantRange.startInclusive, instantRange.endExclusive))
                assertEquals(
                    TransactionRangeCount(transactionCount = 2, tombstoneCount = 2),
                    repository.countRange(range, zoneId),
                )

                val expectedCount = TransactionRangeCount(transactionCount = 2, tombstoneCount = 2)
                val snapshot = repository.resetRange(range, zoneId, expectedCount)

                assertEquals(expectedCount, snapshot.count)
                assertEquals(4L, snapshot.affectedCount)
                assertEquals(listOf(atEnd, beforeStart), dao.getAll())
                assertEquals(
                    setOf(unknownTombstone, atEndTombstone),
                    database.simpleFinIdentityDao().tombstones().toSet(),
                )

                assertEquals(snapshot.count, repository.restoreRange(snapshot))
                assertEquals(listOf(atEnd, beforeEnd, atStart, beforeStart), dao.getAll())
                assertEquals(
                    setOf(sharedTombstone, beforeEndTombstone, unknownTombstone, atEndTombstone),
                    database.simpleFinIdentityDao().tombstones().toSet(),
                )
            } finally {
                database.close()
            }
        }

    @Test fun rangeResetRejectsInsertAfterCountWithoutDeletingAnyRows() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("UTC")
                val range = PennyLocalDateRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2))
                val occurredAt =
                    range.startInclusive
                        .atStartOfDay(zoneId)
                        .toInstant()
                        .toEpochMilli()
                val counted = entity("counted-before-insert", occurredAt)
                val inserted = entity("inserted-after-count", occurredAt + 1)
                val nullTombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "undated-migration-tombstone",
                        ignoredAtEpochMillis = 1,
                        occurredAtEpochMillis = null,
                    )
                dao.upsert(counted)
                database.simpleFinDao().insertIgnored(nullTombstone)
                val expected = repository.countRange(range, zoneId)
                dao.upsert(inserted)

                val failure = runCatching { repository.resetRange(range, zoneId, expected) }.exceptionOrNull()

                val changed = failure as TransactionRangeChangedException
                assertEquals(expected, changed.expected)
                assertEquals(TransactionRangeCount(transactionCount = 2, tombstoneCount = 0), changed.actual)
                assertEquals(listOf(inserted, counted), dao.getAll())
                assertEquals(listOf(nullTombstone), database.simpleFinIdentityDao().tombstones())
            } finally {
                database.close()
            }
        }

    @Test fun rangeResetRejectsDeleteAfterCountWithoutDeletingRemainingRowsOrTombstones() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("UTC")
                val range = PennyLocalDateRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2))
                val occurredAt =
                    range.startInclusive
                        .atStartOfDay(zoneId)
                        .toInstant()
                        .toEpochMilli()
                val removed = entity("deleted-after-count", occurredAt)
                val remaining = entity("must-remain-after-mismatch", occurredAt + 1)
                val tombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "must-remain-tombstone",
                        ignoredAtEpochMillis = 2,
                        occurredAtEpochMillis = occurredAt,
                    )
                dao.upsertAll(listOf(removed, remaining))
                database.simpleFinDao().insertIgnored(tombstone)
                val expected = repository.countRange(range, zoneId)
                dao.deleteById(removed.id)

                val failure = runCatching { repository.resetRange(range, zoneId, expected) }.exceptionOrNull()

                val changed = failure as TransactionRangeChangedException
                assertEquals(expected, changed.expected)
                assertEquals(TransactionRangeCount(transactionCount = 1, tombstoneCount = 1), changed.actual)
                assertEquals(listOf(remaining), dao.getAll())
                assertEquals(listOf(tombstone), database.simpleFinIdentityDao().tombstones())
            } finally {
                database.close()
            }
        }

    @Test fun rangeRestoreKeepsWhatCameBackSinceTheResetAndRestoresTheRest() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("UTC")
                val range = PennyLocalDateRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2))
                val occurredAt = range.startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli()

                fun row(id: String) = entity(id, occurredAt).copy(category = "Before reset", source = "simplefin", accountKey = "account-key")

                fun deletion(id: String) =
                    SimpleFinIgnoredTransactionEntity(transactionId = id, ignoredAtEpochMillis = 1, occurredAtEpochMillis = occurredAt)
                val gone = row("still-gone")
                dao.upsertAll(listOf(gone, row("synced-again"), row("deleted-again")))
                listOf("deleted-before", "synced-after-deletion").forEach { database.simpleFinDao().insertIgnored(deletion(it)) }
                val snapshot = repository.resetRange(range, zoneId, repository.countRange(range, zoneId))
                val syncedAgain = row("synced-again").copy(category = "After reset")
                val syncedAfterDeletion = row("synced-after-deletion").copy(category = "After reset")
                dao.upsertAll(listOf(syncedAgain, syncedAfterDeletion, row("deleted-again")))
                dao.deleteWithSimpleFinTombstone("deleted-again")
                val newerDeletion = checkNotNull(dao.ignoredTransaction("deleted-again"))

                assertEquals(TransactionRangeCount(transactionCount = 1, tombstoneCount = 1), repository.restoreRange(snapshot))

                assertEquals(setOf(gone, syncedAgain, syncedAfterDeletion), dao.getAll().toSet())
                assertEquals(setOf(newerDeletion, deletion("deleted-before")), database.simpleFinIdentityDao().tombstones().toSet())
                assertEquals(TransactionRangeCount(transactionCount = 0, tombstoneCount = 0), repository.restoreRange(snapshot))
            } finally {
                database.close()
            }
        }

    @Test fun rangeAndDeleteUndoShareOneHistoryOfRepeatedLocalDeletions() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("UTC")
                val range = PennyLocalDateRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2))
                val occurredAt = range.startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli()

                suspend fun reset() = repository.resetRange(range, zoneId, repository.countRange(range, zoneId))
                val first = entity("reused", occurredAt)
                val second = first.copy(note = "Second import")
                val third = first.copy(note = "Third import")
                val untouched = entity("untouched", occurredAt + 1)

                dao.upsertAll(listOf(first, untouched))
                val olderReset = reset()
                dao.importIgnoringConflicts(listOf(second))
                val deleted = checkNotNull(repository.delete(second.id))
                assertEquals(TransactionRangeCount(transactionCount = 1, tombstoneCount = 0), repository.restoreRange(olderReset))
                assertEquals(listOf(untouched), dao.getAll())

                dao.importIgnoringConflicts(listOf(third))
                val newerReset = reset()
                assertNotNull(runCatching { repository.restoreDeletedTransaction(deleted) }.exceptionOrNull())
                assertEquals(emptyList<TransactionEntity>(), dao.getAll())
                assertEquals(newerReset.count, repository.restoreRange(newerReset))
                assertEquals(setOf(third, untouched), dao.getAll().toSet())
            } finally {
                database.close()
            }
        }

    @Test fun deleteUndoStillWorksAfterAResetOfItsRecordWasUndone() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("UTC")
                val range = PennyLocalDateRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2))
                val occurredAt = range.startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val synced = entity("deleted-then-reset", occurredAt).copy(source = "simplefin", accountKey = "account-key")
                dao.upsert(synced)
                val deleted = checkNotNull(repository.delete(synced.id))
                val snapshot = repository.resetRange(range, zoneId, repository.countRange(range, zoneId))

                assertEquals(snapshot.count, repository.restoreRange(snapshot))
                repository.restoreDeletedTransaction(deleted)
                assertEquals(listOf(synced), dao.getAll())
            } finally {
                database.close()
            }
        }

    @Test fun realRoomRollsBackBothTablesWhenRangeResetOrRestoreFails() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao)
                val zoneId = ZoneId.of("UTC")
                val range = PennyLocalDateRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2))
                val occurredAt =
                    range.startInclusive
                        .atStartOfDay(zoneId)
                        .toInstant()
                        .toEpochMilli()
                val transaction = entity("atomic-transaction", occurredAt)
                val tombstone =
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "atomic-tombstone",
                        ignoredAtEpochMillis = 55,
                        occurredAtEpochMillis = occurredAt,
                    )
                dao.upsert(transaction)
                database.simpleFinDao().insertIgnored(tombstone)
                val sql = database.openHelper.writableDatabase
                sql.execSQL(
                    "CREATE TRIGGER fail_range_delete BEFORE DELETE ON simplefin_ignored_transactions " +
                        "WHEN OLD.transactionId = 'atomic-tombstone' " +
                        "BEGIN SELECT RAISE(ABORT, 'synthetic range delete failure'); END",
                )

                val expectedCount = TransactionRangeCount(transactionCount = 1, tombstoneCount = 1)
                assertNotNull(runCatching { repository.resetRange(range, zoneId, expectedCount) }.exceptionOrNull())
                assertEquals(listOf(transaction), dao.getAll())
                assertEquals(listOf(tombstone), database.simpleFinIdentityDao().tombstones())

                sql.execSQL("DROP TRIGGER fail_range_delete")
                val snapshot = repository.resetRange(range, zoneId, expectedCount)
                sql.execSQL(
                    "CREATE TRIGGER fail_range_restore BEFORE INSERT ON simplefin_ignored_transactions " +
                        "WHEN NEW.transactionId = 'atomic-tombstone' " +
                        "BEGIN SELECT RAISE(ABORT, 'synthetic range restore failure'); END",
                )

                assertNotNull(runCatching { repository.restoreRange(snapshot) }.exceptionOrNull())
                assertEquals(emptyList<TransactionEntity>(), dao.getAll())
                assertEquals(emptyList<SimpleFinIgnoredTransactionEntity>(), database.simpleFinIdentityDao().tombstones())

                sql.execSQL("DROP TRIGGER fail_range_restore")
                assertEquals(snapshot.count, repository.restoreRange(snapshot))
                assertEquals(listOf(transaction), dao.getAll())
                assertEquals(listOf(tombstone), database.simpleFinIdentityDao().tombstones())
            } finally {
                database.close()
            }
        }

    @Test fun providerRefreshRewritesLocationWhileEveryLocalEditSurvives() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val existing =
                    entity("simplefin:origin:account:tx", 1).copy(
                        source = "simplefin",
                        accountKey = "simplefin:v2:first",
                        accountName = "Checking",
                        providerDescription = "TRADER JOES #123, PORTLAND OR",
                        category = "Groceries",
                        note = "local note",
                        merchantOverride = "Trader Joe's",
                        reviewedAtEpochMillis = 77L,
                        flowKindOverride = FlowKind.TRANSFER,
                        recurringInterval = "Monthly",
                        locationCity = "PORTLAND",
                        locationState = "OR",
                        locationCountry = null,
                    )
                dao.upsert(existing)

                val incoming =
                    entity(existing.id, 2).copy(
                        merchant = "TRADER JOES",
                        source = "simplefin",
                        accountKey = "simplefin:v2:second",
                        accountName = "Renamed Checking",
                        providerDescription = "TRADER JOES #123, MINNEAPOLIS MN",
                        category = "Other",
                        note = "",
                        cents = -999,
                        locationCity = "MINNEAPOLIS",
                        locationState = "MN",
                        locationCountry = null,
                    )
                val result = dao.upsertSyncedTransactionsIgnoringTombstones(listOf(incoming), reviewedAtEpochMillis = 500L)

                val refreshed = dao.getAll().single()
                assertEquals(SyncedTransactionWriteResult(inserted = 0, updated = 1, skipped = 0), result)
                // Provider-owned halves are refreshed, including the new location columns.
                assertEquals("MINNEAPOLIS", refreshed.locationCity)
                assertEquals("MN", refreshed.locationState)
                assertNull(refreshed.locationCountry)
                assertEquals("simplefin:v2:second", refreshed.accountKey)
                assertEquals("TRADER JOES #123, MINNEAPOLIS MN", refreshed.providerDescription)
                assertEquals(-999, refreshed.cents)
                // Locally-owned halves survive untouched.
                assertEquals("Groceries", refreshed.category)
                assertEquals("local note", refreshed.note)
                assertEquals("Trader Joe's", refreshed.merchantOverride)
                assertEquals(77L, refreshed.reviewedAtEpochMillis!!)
                assertEquals(FlowKind.TRANSFER, refreshed.flowKindOverride)
                assertEquals("Monthly", refreshed.recurringInterval)
            } finally {
                database.close()
            }
        }

    @Test fun providerRefreshClearsAStaleLocationAndNeverWritesOverALocalRow() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val staleSynced =
                    entity("synced", 1).copy(
                        source = "simplefin",
                        providerDescription = "TRADER JOES #123, PORTLAND OR",
                        locationCity = "PORTLAND",
                        locationState = "OR",
                    )
                val localRow =
                    entity("collision", 1).copy(
                        source = "local",
                        category = "Home",
                        locationCity = "AUSTIN",
                        locationState = "TX",
                    )
                dao.upsertAll(listOf(staleSynced, localRow))

                val result =
                    dao.upsertSyncedTransactionsIgnoringTombstones(
                        listOf(
                            entity("synced", 1).copy(
                                source = "simplefin",
                                providerDescription = "STARBUCKS STORE SEATTLE WA",
                                locationCity = null,
                                locationState = null,
                                locationCountry = null,
                            ),
                            entity("collision", 9).copy(
                                source = "simplefin",
                                category = "Provider",
                                locationCity = "MINNEAPOLIS",
                                locationState = "MN",
                            ),
                        ),
                        reviewedAtEpochMillis = 500L,
                    )

                val rows = dao.getAll().associateBy { it.id }
                assertEquals(SyncedTransactionWriteResult(inserted = 0, updated = 1, skipped = 1), result)
                assertNull(rows.getValue("synced").locationCity)
                assertNull(rows.getValue("synced").locationState)
                // The local row is source-guarded: nothing from the provider lands on it.
                assertEquals("AUSTIN", rows.getValue("collision").locationCity)
                assertEquals("TX", rows.getValue("collision").locationState)
                assertEquals("local", rows.getValue("collision").source)
                assertEquals("Home", rows.getValue("collision").category)
            } finally {
                database.close()
            }
        }

    @Test fun merchantRuleUndoTreatsAChangedLocationAsNewProviderStateAndKeepsIt() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val origin =
                    entity("simplefin:origin:account:tx", 1).copy(
                        merchant = "TRADER JOES",
                        source = "simplefin",
                        category = "Other",
                        note = "before",
                        providerDescription = "TRADER JOES #123, PORTLAND OR",
                        locationCity = "PORTLAND",
                        locationState = "OR",
                    )
                dao.upsert(origin)
                val applied =
                    dao.saveAndApplyMerchantRule(
                        originatingTransactionId = origin.id,
                        category = "Groceries",
                        merchantOverride = "Trader Joe's",
                        reviewedAtEpochMillis = 10L,
                        confirmedRule = null,
                    ) as MerchantRuleSaveResult.Applied

                // A later sync moves only the location; nothing else about the row changes.
                dao.upsert(dao.getAll().single().copy(locationCity = "MINNEAPOLIS", locationState = "MN"))

                dao.undoMerchantRuleSave(applied.undoToken)

                val restored = dao.getAll().single()
                assertEquals("MINNEAPOLIS", restored.locationCity)
                assertEquals("MN", restored.locationState)
                assertEquals("Other", restored.category)
                assertEquals("before", restored.note)
                assertNull(restored.merchantOverride)
                assertNull(restored.reviewedAtEpochMillis)
                assertEquals(emptyList<MerchantRuleEntity>(), dao.getMerchantRules())
            } finally {
                database.close()
            }
        }

    @Test fun merchantRuleUndoWithAnUnchangedLocationRestoresTheExactPreviousRow() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val origin =
                    entity("simplefin:origin:account:tx", 1).copy(
                        merchant = "TRADER JOES",
                        source = "simplefin",
                        category = "Other",
                        note = "before",
                        providerDescription = "TRADER JOES #123, PORTLAND OR",
                        locationCity = "PORTLAND",
                        locationState = "OR",
                    )
                dao.upsert(origin)
                val applied =
                    dao.saveAndApplyMerchantRule(
                        originatingTransactionId = origin.id,
                        category = "Groceries",
                        merchantOverride = "Trader Joe's",
                        reviewedAtEpochMillis = 10L,
                        confirmedRule = null,
                    ) as MerchantRuleSaveResult.Applied

                assertEquals("PORTLAND", dao.getAll().single().locationCity)
                assertEquals("Groceries", dao.getAll().single().category)

                dao.undoMerchantRuleSave(applied.undoToken)

                assertEquals(origin, dao.getAll().single())
            } finally {
                database.close()
            }
        }

    @Test fun locationForIdReadsStoredColumnsAndReturnsNullForUnknownRows() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                dao.upsertAll(
                    listOf(
                        entity("located", 1).copy(
                            locationCity = "PORTLAND",
                            locationState = "OR",
                            locationCountry = "US",
                            transactedAtEpochMillis = 1_766_059_200_000L,
                        ),
                        entity("unlocated", 2),
                    ),
                )

                assertEquals(
                    StoredProviderOwnedFields(
                        locationCity = "PORTLAND",
                        locationState = "OR",
                        locationCountry = "US",
                        transactedAtEpochMillis = 1_766_059_200_000L,
                    ),
                    dao.providerOwnedForId("located"),
                )
                assertEquals(
                    StoredProviderOwnedFields(
                        locationCity = null,
                        locationState = null,
                        locationCountry = null,
                        transactedAtEpochMillis = null,
                    ),
                    dao.providerOwnedForId("unlocated"),
                )
                assertNull(dao.providerOwnedForId("missing"))
            } finally {
                database.close()
            }
        }

    @Test fun acceptSuggestionsRejectsTheWholeBatchWhenAnyRowNoLongerFits() =
        runBlocking {
            val database = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                val dao = database.transactionDao()
                val repository = TransactionRepository(dao, now = { 500L })
                val fresh = syncedUncategorized("fresh", 3_000)
                val changing = syncedUncategorized("changing", 2_000)
                dao.upsertAll(listOf(fresh, changing))
                val seen =
                    mapOf(
                        "fresh" to SeenSuggestion("Coffee", fresh.cents),
                        "changing" to SeenSuggestion("Groceries", changing.cents),
                    )

                suspend fun assertRejected() {
                    val before = dao.getAll()
                    assertTrue(
                        runCatching { repository.acceptSuggestions(seen) }.exceptionOrNull() is SuggestionsChangedException,
                    )
                    assertEquals(before, dao.getAll())
                }

                dao.deleteById("changing")
                assertRejected()
                dao.upsert(changing.copy(category = "Travel", reviewedAtEpochMillis = 1))
                assertRejected()
                dao.upsert(changing)
                dao.upsertSyncedTransactionsIgnoringTombstones(listOf(changing.copy(cents = 100)))
                assertRejected()

                dao.upsertSyncedTransactionsIgnoringTombstones(listOf(changing.copy(cents = -250)))
                val before = dao.getAll()
                val undo = repository.acceptSuggestions(seen)
                assertEquals(
                    mapOf("fresh" to "Coffee", "changing" to "Groceries"),
                    dao.getAll().associate { it.id to it.category },
                )
                assertTrue(dao.getAll().all { it.reviewedAtEpochMillis == 500L })
                repository.restoreReview(undo)
                assertEquals(before, dao.getAll())
            } finally {
                database.close()
            }
        }

    private fun syncedUncategorized(
        id: String,
        occurredAtEpochMillis: Long,
    ) = entity(id, occurredAtEpochMillis).copy(
        source = "simplefin",
        accountKey = "account",
        accountName = "Checking",
    )

    private fun entity(
        id: String,
        occurredAtEpochMillis: Long,
        cents: Int = -100,
        category: String = "Other",
    ) = TransactionEntity(
        id = id,
        occurredAtEpochMillis = occurredAtEpochMillis,
        merchant = id,
        category = category,
        note = "",
        cents = cents,
    )
}

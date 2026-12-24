package com.dwk.flowmoney

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class MainViewModelDataPathTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun resetDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @After fun closeDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @Test fun rangeCountResetAndRestoreDelegateExactInputsToGateway() =
        runBlocking {
            val gateway = FakeGateway(MutableStateFlow(emptyList()))
            val range = PennyLocalDateRange(LocalDate.of(2024, 11, 3), LocalDate.of(2024, 11, 4))
            val zoneId = ZoneId.of("America/New_York")
            val count = TransactionRangeCount(transactionCount = 1, tombstoneCount = 1)
            val snapshot =
                TransactionRangeResetSnapshot(
                    transactionRows = listOf(transaction("restorable", 1, -100).toEntity()),
                    tombstoneRows =
                        listOf(
                            SimpleFinIgnoredTransactionEntity(
                                transactionId = "restorable-tombstone",
                                ignoredAtEpochMillis = 2,
                                occurredAtEpochMillis = 1,
                            ),
                        ),
                    generation = 0,
                )
            gateway.countResult = count
            gateway.resetResult = snapshot

            withContext(Dispatchers.Main) {
                val store = ViewModelStore()
                val viewModel =
                    ViewModelProvider(
                        store,
                        MainViewModel.Factory(
                            repository = gateway,
                            simpleFinRepository = SimpleFinSyncRepository(context),
                            simpleFinAccounts = MutableStateFlow(emptyList()),
                        ),
                    )[MainViewModel::class.java]
                try {
                    assertEquals(count, viewModel.countRange(range, zoneId))
                    val clock = Clock.fixed(Instant.parse("2024-11-03T12:00:00Z"), ZoneOffset.UTC)
                    val pending = viewModel.resetRange(range, zoneId, count, clock)
                    assertEquals(snapshot.count, pending.count)
                    assertEquals(count, gateway.resetExpectedCount)
                    val resetRefreshes = AtomicInteger()
                    assertTrue(viewModel.refreshWidgetsAfterRangeReset(pending.id) { resetRefreshes.incrementAndGet() })
                    assertFalse(viewModel.refreshWidgetsAfterRangeReset(pending.id) { resetRefreshes.incrementAndGet() })
                    assertEquals(PendingRangeResetRestoreResult.Restored, viewModel.restorePendingRangeReset(pending.id))
                    assertEquals(PendingRangeResetRestoreResult.Restored, viewModel.restorePendingRangeReset(pending.id))
                    val restoreRefreshes = AtomicInteger()
                    assertTrue(viewModel.completePendingRangeResetRestore(pending.id) { restoreRefreshes.incrementAndGet() })
                    assertFalse(viewModel.completePendingRangeResetRestore(pending.id) { restoreRefreshes.incrementAndGet() })
                    assertEquals(1, resetRefreshes.get())
                    assertEquals(1, restoreRefreshes.get())
                    assertEquals(listOf("count", "reset", "restore"), gateway.rangeCalls)
                    assertEquals(listOf(range to zoneId, range to zoneId), gateway.rangeRequests)
                    assertSame(snapshot, gateway.restoredSnapshot)
                    assertEquals(null, viewModel.pendingRangeReset.value)
                } finally {
                    store.clear()
                }
            }
        }

    @Test fun resetRangeDefensivelyRejectsSelectionThatAgedOutAcrossMidnight() =
        runBlocking {
            val gateway = FakeGateway(MutableStateFlow(emptyList()))
            val zoneId = ZoneOffset.UTC
            val range = PennyLocalDateRange(LocalDate.of(2026, 1, 30), LocalDate.of(2026, 1, 31))
            val expected = TransactionRangeCount(transactionCount = 0, tombstoneCount = 0)
            val afterMidnight = Clock.fixed(Instant.parse("2026-03-16T00:00:00Z"), zoneId)

            withContext(Dispatchers.Main) {
                val store = ViewModelStore()
                val viewModel =
                    ViewModelProvider(
                        store,
                        MainViewModel.Factory(
                            repository = gateway,
                            simpleFinRepository = SimpleFinSyncRepository(context),
                            simpleFinAccounts = MutableStateFlow(emptyList()),
                        ),
                    )[MainViewModel::class.java]
                try {
                    val failure =
                        runCatching {
                            viewModel.resetRange(range, zoneId, expected, afterMidnight)
                        }.exceptionOrNull()

                    assertTrue(failure is SimpleFinResetRangeOutOfWindowException)
                    assertEquals(emptyList<String>(), gateway.rangeCalls)
                    assertEquals(null, viewModel.pendingRangeReset.value)
                } finally {
                    store.clear()
                }
            }
        }

    @Test fun newestFirstGatewayFeedsRecentSuggestionsAndAnalyticsWithoutResorting() =
        runBlocking {
            val start =
                LocalDate
                    .now()
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            val newestFirst =
                listOf(
                    transaction("newest", start + 3, -300),
                    transaction("middle", start + 2, 200),
                    transaction("oldest", start + 1, -100),
                )

            withContext(Dispatchers.Main) {
                val store = ViewModelStore()
                val viewModel =
                    ViewModelProvider(
                        store,
                        MainViewModel.Factory(
                            repository = FakeGateway(MutableStateFlow(newestFirst)),
                            simpleFinRepository = SimpleFinSyncRepository(context),
                            simpleFinAccounts = MutableStateFlow(emptyList()),
                        ),
                    )[MainViewModel::class.java]
                try {
                    viewModel.reportInitializationComplete()
                    val state = viewModel.uiState.first { !it.isLoading }

                    assertEquals(listOf("newest", "middle", "oldest"), state.sortedTransactions.map { it.id })
                    assertEquals(newestFirst.take(4), state.overview.recent)
                    assertEquals(listOf(newestFirst[0], newestFirst[2]), state.rangeTransactions.filter { it.cents < 0 && it.effectiveFlowKind == FlowKind.NORMAL })
                    assertEquals(newestFirst, state.suggestionHistory.transactions)
                    assertEquals(
                        DashboardMetrics(spentCents = 400, incomeCents = 200, transactionCount = 3),
                        state.metrics,
                    )
                } finally {
                    store.clear()
                }
            }
        }

    @Test fun budgetsAndSuggestionReviewPersistAndUndoWithoutOverwritingNewerChanges() =
        runBlocking {
            val database = FlowMoneyDatabase.get(context)
            val dao = database.transactionDao()
            val now = System.currentTimeMillis()
            val learned =
                transaction("learned", now - 2, -200).copy(
                    merchant = "Invented Bistro",
                    category = "Restaurant",
                    source = "simplefin",
                    reviewedAtEpochMillis = 1,
                )
            val suggested =
                transaction("suggested", now - 1, -900).copy(
                    merchant = "Invented Bistro",
                    category = "Other",
                    source = "simplefin",
                )
            val unknown = suggested.copy(id = "unknown", merchant = "Invented Kiosk", cents = -300)
            listOf(learned, suggested, unknown).forEach { dao.upsert(it.toEntity()) }
            val refreshes = AtomicInteger()

            withContext(Dispatchers.Main) {
                val store = ViewModelStore()
                val viewModel =
                    ViewModelProvider(
                        store,
                        MainViewModel.Factory(
                            repository = TransactionRepository(dao),
                            simpleFinRepository = SimpleFinSyncRepository(context),
                            simpleFinAccounts = MutableStateFlow(emptyList()),
                            budgetDao = database.budgetDao(),
                            refreshWidgets = { refreshes.incrementAndGet() },
                        ),
                    )[MainViewModel::class.java]
                try {
                    viewModel.reportInitializationComplete()
                    val restaurant = BudgetTarget.Category("Restaurant")
                    val initial = viewModel.uiState.first { !it.isLoading }
                    assertEquals(mapOf("suggested" to "Restaurant"), initial.overview.suggestions)
                    assertEquals(1_200L, initial.budget.uncategorizedCents)
                    assertEquals(null, initial.budget.overall.limitCents)

                    viewModel.setLimit(BudgetTarget.Overall, 10_000)
                    val first = viewModel.setLimit(restaurant, 1_000)
                    viewModel.setLimit(BudgetTarget.Category("Restaurants"), 2_000)
                    val limited = viewModel.uiState.first { it.budget.categoryLimitsSumCents == 3_000L }
                    assertEquals(BudgetStatus.OnTrack, limited.budget.category("Restaurant").progress.status)
                    assertEquals(0L, limited.budget.category("Restaurants").progress.spentCents)
                    assertEquals(8_600L, limited.budget.overall.remainingCents)

                    val review = viewModel.acceptSuggestions(mapOf("suggested" to SeenSuggestion("Restaurant", -900)))
                    val manualReview = viewModel.categorizeAndReview(listOf("unknown"), "Coffee")
                    val reviewed = viewModel.uiState.first { it.budget.uncategorizedCents == 0L }
                    assertEquals(BudgetStatus.Over, reviewed.budget.category("Restaurant").progress.status)
                    assertEquals(300L, reviewed.budget.category("Coffee").progress.spentCents)
                    assertEquals(limited.budget.overall.spentCents, reviewed.budget.overall.spentCents)
                    viewModel.restoreReview(manualReview)
                    viewModel.restoreReview(review)
                    viewModel.uiState.first { it.budget.uncategorizedCents == 1_200L }

                    val removal = viewModel.removeLimit(restaurant)
                    viewModel.uiState.first { it.budget.categoryLimitsSumCents == 2_000L }
                    viewModel.undoLimit(removal)
                    viewModel.uiState.first { it.budget.category("Restaurant").progress.limitCents == 1_000L }
                    assertTrue(runCatching { viewModel.undoLimit(removal) }.exceptionOrNull() is IllegalStateException)
                    viewModel.setLimit(restaurant, 4_000)
                    assertTrue(runCatching { viewModel.undoLimit(first) }.exceptionOrNull() is IllegalStateException)
                    assertEquals(4_000L, database.budgetDao().limitCents(BudgetScope.CATEGORY, "Restaurant"))
                    assertEquals(6, refreshes.get())
                } finally {
                    store.clear()
                }
            }
        }

    @Test fun supersededLimitUndoFailsEvenWhenTheValueMatchesAgain() =
        runBlocking {
            val dao = FlowMoneyDatabase.get(context).budgetDao()
            val food = BudgetTarget.Category("Food")

            suspend fun MainViewModel.assertUndoRejected(token: BudgetUndoToken) {
                val before = dao.limits()
                assertTrue(runCatching { undoLimit(token) }.exceptionOrNull() is IllegalStateException)
                assertEquals(before, dao.limits())
            }

            val beforeRecreation =
                withBudgetViewModel(FakeGateway(MutableStateFlow(emptyList())), dao) { viewModel ->
                    viewModel.setLimit(food, 100)
                    val raised = viewModel.setLimit(food, 200)
                    viewModel.setLimit(food, 300)
                    val latest = viewModel.setLimit(BudgetTarget.Category(" Food "), 200)
                    viewModel.assertUndoRejected(raised)
                    viewModel.undoLimit(latest)
                    assertEquals(300L, dao.limitCents(BudgetScope.CATEGORY, "Food"))

                    val removal = viewModel.removeLimit(food)
                    val recreated = viewModel.setLimit(food, 400)
                    viewModel.removeLimit(food)
                    viewModel.assertUndoRejected(removal)
                    viewModel.assertUndoRejected(recreated)
                    viewModel.setLimit(food, 500)
                }
            withBudgetViewModel(FakeGateway(MutableStateFlow(emptyList())), dao) { viewModel ->
                viewModel.assertUndoRejected(beforeRecreation)
            }
        }

    @Test fun dashboardAndBudgetComeFromOneTransactionCollectionAndAlwaysAgree() =
        runBlocking {
            val rows = MutableStateFlow(listOf(transaction("spend", System.currentTimeMillis(), -100)))
            val collections = AtomicInteger()
            val gateway =
                FakeGateway(
                    flow {
                        collections.incrementAndGet()
                        emitAll(rows)
                    },
                )
            withBudgetViewModel(gateway, FlowMoneyDatabase.get(context).budgetDao()) { viewModel ->
                val states =
                    async {
                        viewModel.uiState.takeWhile { it.isLoading || it.overview.spentCents < 5_000 }.toList()
                    }
                viewModel.uiState.first { !it.isLoading }
                for (cents in 200..5_000 step 100) {
                    rows.value = rows.value.map { it.copy(cents = -cents) }
                    delay(2)
                }
                states.await().filterNot { it.isLoading }.forEach {
                    assertEquals(it.overview.spentCents, it.budget.overall.spentCents)
                }
                assertEquals(5_000L, viewModel.uiState.value.budget.overall.spentCents)
                assertEquals(1, collections.get())
            }
        }

    @Test fun blankCategoriesAreNotLearnedButAnExplicitOtherIs() =
        runBlocking {
            val now = System.currentTimeMillis()

            fun synced(
                id: String,
                merchant: String,
                category: String,
                reviewed: Boolean,
            ) = transaction(id, now, -100).copy(
                merchant = merchant,
                category = category,
                source = "simplefin",
                reviewedAtEpochMillis = if (reviewed) 1L else null,
            )
            val rows =
                listOf(
                    synced("blank-new", "Invented Kiosk", "Other", reviewed = false),
                    synced("other-new", "Invented Depot", "Other", reviewed = false),
                    synced("mixed-new", "Invented Bistro", "Other", reviewed = false),
                    synced("blank-old", "Invented Kiosk", " ", reviewed = true),
                    synced("other-old", "Invented Depot", "Other", reviewed = true),
                    synced("mixed-blank", "Invented Bistro", "", reviewed = true),
                    synced("mixed-old", "Invented Bistro", "Restaurants", reviewed = true),
                )
            withBudgetViewModel(FakeGateway(MutableStateFlow(rows)), FlowMoneyDatabase.get(context).budgetDao()) { viewModel ->
                val state = viewModel.uiState.first { !it.isLoading }
                assertEquals(mapOf("other-new" to "Other", "mixed-new" to "Restaurants"), state.overview.suggestions)
                assertEquals(1, state.suggestionHistory.expenseCategories.single { it.label == "Other" }.usageCount)
            }
        }

    @Test fun limitsFiltersAndTotalsShareTheTrimmedLabelAndKeepCaseDistinct() =
        runBlocking {
            val now = System.currentTimeMillis()
            val rows =
                listOf(
                    transaction("plain", now, -100),
                    transaction("padded", now, -200).copy(category = " Food "),
                    transaction("lowercase", now, -400).copy(category = "food"),
                    transaction("blank", now, -800).copy(category = " "),
                )
            val dao = FlowMoneyDatabase.get(context).budgetDao()
            withBudgetViewModel(FakeGateway(MutableStateFlow(rows)), dao) { viewModel ->
                viewModel.setLimit(BudgetTarget.Category(" Food "), 350)
                val state = viewModel.uiState.first { it.budget.categoryLimitsSumCents == 350L }

                assertEquals(
                    listOf(BudgetLimitEntity(BudgetScope.CATEGORY, "Food", 350)),
                    dao.limits(),
                )
                assertEquals(
                    mapOf("Food" to 300L, "food" to 400L, "Other" to 800L),
                    state.overview.categories.associate { it.category.label to it.cents },
                )
                assertEquals(listOf("Food", "food", "Other"), TransactionFilters.categories(rows))
                state.overview.categories.forEach { total ->
                    val label = total.category.label
                    val filtered = TransactionFilters.apply(rows, TransactionFilter(category = label))
                    assertEquals(total.cents, -filtered.sumOf { it.cents.toLong() })
                    assertEquals(total.cents, state.budget.category(label).progress.spentCents)
                }
                assertEquals(BudgetStatus.Near, state.budget.category("Food ").progress.status)
                assertEquals(350L, state.budget.category("Food ").progress.limitCents)
            }
        }

    @Test fun budgetPercentIsSafeForExtremeAmounts() {
        val over = BudgetProgress(limitCents = 1, spentCents = Long.MAX_VALUE, hint = null)
        assertEquals(Int.MAX_VALUE, over.percent)
        assertEquals(BudgetStatus.Over, over.status)
        val full = BudgetProgress(limitCents = Long.MAX_VALUE, spentCents = Long.MAX_VALUE, hint = null)
        assertEquals(100, full.percent)
        assertEquals(BudgetStatus.Near, full.status)
        assertEquals(BudgetStatus.OnTrack, BudgetProgress(10_000, 8_499, null).status)
        assertEquals(BudgetStatus.Near, BudgetProgress(10_000, 8_500, null).status)
    }

    private suspend fun <T> withBudgetViewModel(
        gateway: TransactionGateway,
        budgetDao: BudgetDao,
        test: suspend CoroutineScope.(MainViewModel) -> T,
    ): T =
        withContext(Dispatchers.Main) {
            val store = ViewModelStore()
            val viewModel =
                ViewModelProvider(
                    store,
                    MainViewModel.Factory(
                        repository = gateway,
                        simpleFinRepository = SimpleFinSyncRepository(context),
                        simpleFinAccounts = MutableStateFlow(emptyList()),
                        budgetDao = budgetDao,
                    ),
                )[MainViewModel::class.java]
            try {
                viewModel.reportInitializationComplete()
                test(viewModel)
            } finally {
                store.clear()
            }
        }

    private class FakeGateway(
        override val transactions: Flow<List<Transaction>>,
    ) : TransactionGateway {
        var countResult = TransactionRangeCount(transactionCount = 0, tombstoneCount = 0)
        var resetResult = TransactionRangeResetSnapshot(emptyList(), emptyList(), generation = 0)
        val rangeCalls = mutableListOf<String>()
        val rangeRequests = mutableListOf<Pair<PennyLocalDateRange, ZoneId>>()
        var restoredSnapshot: TransactionRangeResetSnapshot? = null
        var resetExpectedCount: TransactionRangeCount? = null

        override suspend fun load() = emptyList<Transaction>()

        override suspend fun upsert(transaction: Transaction) = Unit

        override suspend fun importTransactions(transactions: List<Transaction>) = transactions.size

        override suspend fun importTrustedLegacyTransactions(transactions: List<Transaction>) = transactions.size

        override suspend fun delete(id: String): DeletedTransaction? = null

        override suspend fun countRange(
            range: PennyLocalDateRange,
            zoneId: ZoneId,
        ): TransactionRangeCount {
            rangeCalls += "count"
            rangeRequests += range to zoneId
            return countResult
        }

        override suspend fun resetRange(
            range: PennyLocalDateRange,
            zoneId: ZoneId,
            expectedCount: TransactionRangeCount,
        ): TransactionRangeResetSnapshot {
            rangeCalls += "reset"
            rangeRequests += range to zoneId
            resetExpectedCount = expectedCount
            return resetResult
        }

        override suspend fun restoreRange(snapshot: TransactionRangeResetSnapshot): TransactionRangeCount {
            rangeCalls += "restore"
            restoredSnapshot = snapshot
            return snapshot.count
        }
    }

    private fun transaction(
        id: String,
        occurredAtEpochMillis: Long,
        cents: Int,
    ) = Transaction(
        id = id,
        occurredAtEpochMillis = occurredAtEpochMillis,
        merchant = id,
        category = "Food",
        note = "",
        cents = cents,
    )
}

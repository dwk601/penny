package com.dwk.flowmoney

import android.content.Context
import android.view.KeyEvent
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

class RangeResetUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var store: ViewModelStore

    @Before
    fun resetState() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        File(context.noBackupFilesDir, SimpleFinCredentialStore.CREDENTIAL_FILE_NAME).deleteRecursively()
        File(context.noBackupFilesDir, SimpleFinCredentialStore.PENDING_FILE_NAME).deleteRecursively()
        File(context.noBackupFilesDir, SimpleFinCredentialStore.ROLLBACK_FILE_NAME).deleteRecursively()
        store = ViewModelStore()
    }

    @After
    fun clearState() {
        store.clear()
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @Test
    fun resetBusyPreventsDismissThenClosesSheetAndPersistentAppUndoRestoresSnapshot() {
        val today = LocalDate.of(2026, 3, 15)
        val inRange = transaction("reset-one", today, 12, -500)
        val secondInRange = transaction("reset-two", today, 18, 900)
        val outside = transaction("outside", today.minusDays(1), 23, -100)
        val gateway = FakeRangeGateway(listOf(inRange, secondInRange, outside), initialTombstoneCount = 1)
        val resetStarted = CompletableDeferred<Unit>()
        val releaseReset = CompletableDeferred<Unit>()
        gateway.beforeReset = {
            resetStarted.complete(Unit)
            releaseReset.await()
        }
        val widgetRefreshes = AtomicInteger()
        val manualSyncs = AtomicInteger()
        val snackbarHostState = SnackbarHostState()
        val restoration = StateRestorationTester(composeRule)
        setApp(gateway, snackbarHostState, widgetRefreshes, manualSyncs, restoration)

        openResetConfirmation(gateway, expectedAffectedCount = 3)
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertIsDisplayed()
        composeRule
            .onNodeWithTag("simplefin_reset_days_confirmation_range")
            .assertTextContains("March 15, 2026")
        composeRule
            .onNodeWithTag("simplefin_reset_days_confirmation_count")
            .assertTextContains("3 items affected: 2 transactions + 1 deleted SimpleFIN record", substring = true)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()
        composeRule.waitUntil(5_000) { resetStarted.isCompleted }

        composeRule.onNodeWithTag("simplefin_reset_days_busy").assertIsDisplayed()
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("simplefin_reset_days_cancel_button").assertIsNotEnabled()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()

        releaseReset.complete(Unit)
        composeRule.waitUntil(5_000) {
            gateway.rows.value == listOf(outside) && widgetRefreshes.get() == 1
        }
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("app_snackbar_host").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").assertIsDisplayed()
        composeRule.runOnIdle {
            val data = snackbarHostState.currentSnackbarData
            assertNotNull(data)
            val visuals = requireNotNull(data).visuals
            assertEquals(SnackbarDuration.Indefinite, visuals.duration)
            assertEquals("Undo", visuals.actionLabel)
        }
        assertEquals(0, manualSyncs.get())

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) {
            gateway.rows.value == listOf(inRange, secondInRange, outside) &&
                gateway.tombstoneCount == 1 &&
                gateway.restoreCalls == 1 &&
                widgetRefreshes.get() == 2
        }
        composeRule.onNodeWithText("Restored March 15, 2026").assertIsDisplayed()
        assertEquals(1, gateway.resetCalls)
        assertEquals(0, manualSyncs.get())
    }

    @Test
    fun inFlightRangeRestoreBlocksEditorMutationsAndRunsOneRestoreAndRefresh() {
        val today = LocalDate.of(2026, 3, 15)
        val resetRow = transaction("range-restore-row", today, 12, -500)
        val editorTarget = transaction("range-editor-target", today.minusDays(1), 12, -600)
        val gateway = FakeRangeGateway(listOf(resetRow, editorTarget), initialTombstoneCount = 0)
        val restoreStarted = CompletableDeferred<Unit>()
        val releaseRestore = CompletableDeferred<Unit>()
        gateway.beforeRestore = {
            restoreStarted.complete(Unit)
            releaseRestore.await()
        }
        val widgetRefreshes = AtomicInteger()
        val manualSyncs = AtomicInteger()
        setApp(gateway, SnackbarHostState(), widgetRefreshes, manualSyncs)

        openResetConfirmation(gateway, expectedAffectedCount = 1)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()
        composeRule.waitUntil(5_000) {
            gateway.rows.value == listOf(editorTarget) && widgetRefreshes.get() == 1
        }
        val undoAction =
            composeRule
                .onNodeWithText("Undo")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        composeRule.onNodeWithTag("tab_activity").performClick()
        composeRule.onNodeWithTag("transactions_list").performScrollToNode(hasTestTag("transaction_content_${editorTarget.id}"))
        composeRule.onNodeWithTag("transaction_content_${editorTarget.id}").performClick()
        composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
        val saveAction =
            composeRule
                .onNodeWithTag("save_transaction_button")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        val deleteAction =
            composeRule
                .onNodeWithTag("delete_transaction_button")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!

        composeRule.runOnIdle {
            undoAction()
            undoAction()
        }
        composeRule.waitUntil(5_000) { restoreStarted.isCompleted }
        composeRule.onNodeWithTag("save_transaction_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("delete_transaction_button").assertIsNotEnabled()
        composeRule.runOnIdle {
            saveAction()
            deleteAction()
        }
        assertEquals(0, gateway.upsertCalls)
        assertEquals(0, gateway.deleteCalls)
        assertEquals(1, gateway.restoreCalls)

        releaseRestore.complete(Unit)
        composeRule.waitUntil(5_000) {
            gateway.rows.value.toSet() == setOf(resetRow, editorTarget) && widgetRefreshes.get() == 2
        }
        composeRule.onNodeWithTag("save_transaction_button").assertIsEnabled()
        composeRule.onNodeWithTag("delete_transaction_button").assertIsEnabled()
        assertEquals(1, gateway.restoreCalls)
        assertEquals(2, widgetRefreshes.get())
        assertEquals(0, manualSyncs.get())
    }

    @Test
    fun changingBudgetsNeverConsumesTheResetUndoOrItsRetry() {
        val today = LocalDate.of(2026, 3, 15)
        val resetRow = transaction("budget-reset-row", today, 12, -500)
        val outside = transaction("budget-outside", today.minusDays(1), 12, -600)
        val gateway = FakeRangeGateway(listOf(resetRow, outside), initialTombstoneCount = 1)
        gateway.beforeRestore = {
            gateway.beforeRestore = {}
            error("synthetic restore failure")
        }
        setApp(gateway, SnackbarHostState(), AtomicInteger(), AtomicInteger())
        openResetConfirmation(gateway, expectedAffectedCount = 2)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()
        composeRule.waitUntil(5_000) { gateway.rows.value == listOf(outside) }

        composeRule.onNodeWithTag("tab_budgets").performClick()
        listOf("1", "2").forEach(::saveOverallBudget)
        composeRule.onNodeWithText("Reset March 15, 2026: 2 items removed").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()

        composeRule.waitUntil(5_000) { gateway.restoreCalls == 1 }
        saveOverallBudget("3")
        composeRule.waitUntil(5_000) {
            runCatching { composeRule.onNodeWithText("Retry").assertIsDisplayed() }.isSuccess
        }
        saveOverallBudget("4")
        composeRule.onNodeWithText("Could not restore March 15, 2026.").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()

        composeRule.waitUntil(5_000) { gateway.rows.value == listOf(resetRow, outside) }
        assertEquals(1, gateway.tombstoneCount)
    }

    @Test
    fun undoKeepsRowsImportedAgainSinceTheResetAndSaysSo() {
        val today = LocalDate.of(2026, 3, 15)
        val first = transaction("undo-first", today, 12, -500)
        val second = transaction("undo-second", today, 13, -600)
        val gateway = FakeRangeGateway(listOf(first, second), initialTombstoneCount = 0)
        setApp(gateway, SnackbarHostState(), AtomicInteger(), AtomicInteger())
        openResetConfirmation(gateway, expectedAffectedCount = 2)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()
        composeRule.waitUntil(5_000) { gateway.rows.value.isEmpty() }
        val importedAgain = first.copy(category = "Groceries")
        composeRule.runOnIdle { gateway.rows.value = listOf(importedAgain) }

        composeRule.onNodeWithText("Undo").performClick()

        composeRule.waitUntil(5_000) { gateway.rows.value.toSet() == setOf(importedAgain, second) }
        composeRule.onNodeWithText("Restored March 15, 2026. Kept 1 newer item.").assertIsDisplayed()
    }

    private fun saveOverallBudget(dollars: String) {
        composeRule.onNodeWithTag("budgets_list").performScrollToNode(hasTestTag("budget_overall"))
        composeRule.onNodeWithTag("budget_overall").performClick()
        composeRule.onNodeWithTag("key-$dollars").performScrollTo().performClick()
        composeRule.onNodeWithTag("limit_save").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            runBlocking { FlowMoneyDatabase.get(context).budgetDao().limits() }.singleOrNull()?.limitCents == dollars.toLong() * 100
        }
        composeRule.waitForIdle()
    }

    @Test
    fun explicitUndoDismissalLeavesResetCommittedAndNeverSyncs() {
        val today = LocalDate.of(2026, 3, 15)
        val inRange = transaction("dismissed-undo", today, 12, -500)
        val outside = transaction("dismissed-outside", today.minusDays(1), 23, -100)
        val gateway = FakeRangeGateway(listOf(inRange, outside), initialTombstoneCount = 1)
        val widgetRefreshes = AtomicInteger()
        val manualSyncs = AtomicInteger()
        val snackbarHostState = SnackbarHostState()
        setApp(gateway, snackbarHostState, widgetRefreshes, manualSyncs)

        openResetConfirmation(gateway, expectedAffectedCount = 2)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()
        composeRule.waitUntil(5_000) {
            gateway.rows.value == listOf(outside) && snackbarHostState.currentSnackbarData != null
        }
        composeRule.runOnIdle { requireNotNull(snackbarHostState.currentSnackbarData).dismiss() }
        composeRule.waitUntil(5_000) { snackbarHostState.currentSnackbarData == null }

        assertEquals(listOf(outside), gateway.rows.value)
        assertEquals(0, gateway.restoreCalls)
        assertEquals(1, widgetRefreshes.get())
        assertEquals(0, manualSyncs.get())
    }

    @Test
    fun countMismatchClosesConfirmationAndRecountsWithoutDeleting() {
        val today = LocalDate.of(2026, 3, 15)
        val counted = transaction("counted-before-confirmation", today, 12, -500)
        val inserted = transaction("inserted-before-delete", today, 13, -600)
        val gateway = FakeRangeGateway(listOf(counted), initialTombstoneCount = 0)
        gateway.beforeReset = {
            gateway.rows.value = gateway.rows.value + inserted
            gateway.beforeReset = {}
        }
        val widgetRefreshes = AtomicInteger()
        val manualSyncs = AtomicInteger()
        setApp(gateway, SnackbarHostState(), widgetRefreshes, manualSyncs)

        openResetConfirmation(gateway, expectedAffectedCount = 1)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()

        composeRule.onNodeWithText("Penny data changed. Review the updated count and confirm again.").assertIsDisplayed()
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_reset_days").performScrollTo().performClick()
        composeRule.waitUntil(5_000) { gateway.lastCountResult?.affectedCount == 2L }
        composeRule.onNodeWithTag("simplefin_reset_days_count").performScrollTo()
        composeRule.onNodeWithTag("simplefin_reset_days_count").assertTextContains("2 items affected", substring = true)
        composeRule.onNodeWithTag("simplefin_reset_days_reset_button").performScrollTo()
        composeRule.onNodeWithTag("simplefin_reset_days_reset_button").assertIsEnabled()

        assertEquals(listOf(counted, inserted), gateway.rows.value)
        assertEquals(1, gateway.resetCalls)
        assertEquals(0, widgetRefreshes.get())
        assertEquals(0, manualSyncs.get())
    }

    @Test
    fun currentWindowFailureClosesConfirmationAndClearsStaleSelection() {
        val selectedDay = LocalDate.of(2026, 3, 15)
        val inRange = transaction("aged-out-reset", selectedDay, 12, -500)
        val gateway = FakeRangeGateway(listOf(inRange), initialTombstoneCount = 0)
        val clock = MutableClock(Instant.parse("2026-03-15T23:59:59Z"), ZoneOffset.UTC)
        val widgetRefreshes = AtomicInteger()
        val manualSyncs = AtomicInteger()
        setApp(
            gateway = gateway,
            snackbarHostState = SnackbarHostState(),
            widgetRefreshes = widgetRefreshes,
            manualSyncs = manualSyncs,
            resetDaysClock = clock,
        )

        openResetConfirmation(gateway, expectedAffectedCount = 1)
        clock.currentInstant = Instant.parse("2026-04-29T00:00:00Z")
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()

        composeRule
            .onNodeWithText("These days moved outside SimpleFIN's current 45-day window. Choose the days again.")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_reset_days").performScrollTo().performClick()
        composeRule.onNodeWithTag("simplefin_reset_days_count").performScrollTo()
        composeRule.onNodeWithTag("simplefin_reset_days_count").assertTextContains("Choose a range", substring = true)
        composeRule.onNodeWithTag("simplefin_reset_days_picker_button").performScrollTo()
        composeRule.onNodeWithTag("simplefin_reset_days_picker_button").assertIsEnabled()
        composeRule.onNodeWithTag("simplefin_reset_days_reset_button").assertIsNotEnabled()

        assertEquals(listOf(inRange), gateway.rows.value)
        assertEquals(0, gateway.resetCalls)
        assertEquals(0, widgetRefreshes.get())
        assertEquals(0, manualSyncs.get())
    }

    @Test
    fun resetFailureKeepsConfirmationAndSheetRecoverable() {
        val today = LocalDate.of(2026, 3, 15)
        val inRange = transaction("failed-reset", today, 12, -500)
        val gateway = FakeRangeGateway(listOf(inRange), initialTombstoneCount = 0)
        gateway.beforeReset = { error("synthetic reset failure") }
        val widgetRefreshes = AtomicInteger()
        val manualSyncs = AtomicInteger()
        setApp(gateway, SnackbarHostState(), widgetRefreshes, manualSyncs)

        openResetConfirmation(gateway, expectedAffectedCount = 1)
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").performClick()
        composeRule.onNodeWithTag("simplefin_reset_days_failure").assertIsDisplayed()
        composeRule
            .onNodeWithText("Could not reset these days. Your Penny data was not changed.")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("simplefin_reset_days_confirm_button").assertIsEnabled()
        composeRule.onNodeWithTag("simplefin_reset_days_cancel_button").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("simplefin_reset_days_confirmation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()

        assertEquals(listOf(inRange), gateway.rows.value)
        assertEquals(0, widgetRefreshes.get())
        assertEquals(0, manualSyncs.get())
    }

    private fun setApp(
        gateway: FakeRangeGateway,
        snackbarHostState: SnackbarHostState,
        widgetRefreshes: AtomicInteger,
        manualSyncs: AtomicInteger,
        restoration: StateRestorationTester? = null,
        resetDaysClock: Clock = FixedClock,
    ) {
        val db = FlowMoneyDatabase.get(context)
        runBlocking {
            db.simpleFinDao().upsertProfile(SimpleFinProfileEntity(connectionId = "range-reset-ui"))
        }
        val viewModel =
            ViewModelProvider(
                store,
                MainViewModel.Factory(
                    repository = gateway,
                    simpleFinRepository = SimpleFinSyncRepository(context),
                    simpleFinAccounts = MutableStateFlow(emptyList()),
                    budgetDao = db.budgetDao(),
                ),
            )[MainViewModel::class.java]
        viewModel.reportInitializationComplete()
        val content: @Composable () -> Unit = {
            FlowMoneyTheme {
                FlowMoneyApp(
                    viewModel = viewModel,
                    transactionWidgetRefresh = { widgetRefreshes.incrementAndGet() },
                    coldStartSimpleFinSync = { null },
                    manualSimpleFinSync = {
                        manualSyncs.incrementAndGet()
                        SimpleFinSyncResult.Success(inserted = 0, updated = 0, skipped = 0)
                    },
                    appSnackbarHostState = snackbarHostState,
                    resetDaysClock = resetDaysClock,
                    resetDaysZoneId = ZoneOffset.UTC,
                )
            }
        }
        if (restoration == null) composeRule.setContent(content) else restoration.setContent(content)
        composeRule.waitUntil(5_000) {
            runCatching { composeRule.onNodeWithTag("penny_top_bar").assertIsDisplayed() }.isSuccess
        }
    }

    private fun openResetConfirmation(
        gateway: FakeRangeGateway,
        expectedAffectedCount: Long,
    ) {
        composeRule.onNodeWithTag("open_settings").performClick()
        composeRule.onNodeWithTag("settings_reset_days").performScrollTo().performClick()
        composeRule.onNodeWithTag("simplefin_reset_days_picker_button").performClick()
        composeRule.onNodeWithTag("simplefin_reset_days_picker_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitUntil(5_000) { gateway.lastCountResult != null }
        assertEquals(expectedAffectedCount, requireNotNull(gateway.lastCountResult).affectedCount)
        composeRule.onNodeWithTag("simplefin_reset_days_count").performScrollTo()
        composeRule
            .onNodeWithTag("simplefin_reset_days_count")
            .assertTextContains(
                "$expectedAffectedCount ${if (expectedAffectedCount == 1L) "item" else "items"} affected",
                substring = true,
            )
        composeRule.onNodeWithTag("simplefin_reset_days_reset_button").performScrollTo()
        composeRule.onNodeWithTag("simplefin_reset_days_reset_button").assertIsEnabled().performClick()
    }

    private class FakeRangeGateway(
        initialTransactions: List<Transaction>,
        initialTombstoneCount: Int,
    ) : TransactionGateway {
        val rows = MutableStateFlow(initialTransactions)
        override val transactions: Flow<List<Transaction>> = rows
        var tombstoneCount = initialTombstoneCount
        var resetCalls = 0
        var restoreCalls = 0
        var upsertCalls = 0
        var deleteCalls = 0
        var lastCountResult: TransactionRangeCount? = null
        var beforeReset: suspend () -> Unit = {}
        var beforeRestore: suspend () -> Unit = {}

        override suspend fun load(): List<Transaction> = rows.value

        override suspend fun upsert(transaction: Transaction) {
            upsertCalls += 1
            rows.value = rows.value.filterNot { it.id == transaction.id } + transaction
        }

        override suspend fun importTransactions(transactions: List<Transaction>): Int = transactions.size

        override suspend fun importTrustedLegacyTransactions(transactions: List<Transaction>): Int = transactions.size

        override suspend fun delete(id: String): DeletedTransaction? {
            deleteCalls += 1
            val row = rows.value.singleOrNull { it.id == id }
            rows.value = rows.value.filterNot { it.id == id }
            return row?.let { DeletedTransaction(it.toEntity(), tombstone = null, generation = 0) }
        }

        override suspend fun countRange(
            range: PennyLocalDateRange,
            zoneId: ZoneId,
        ): TransactionRangeCount =
            TransactionRangeCount(
                transactionCount = transactionsInRange(range, zoneId).size.toLong(),
                tombstoneCount = tombstoneCount.toLong(),
            ).also { lastCountResult = it }

        override suspend fun resetRange(
            range: PennyLocalDateRange,
            zoneId: ZoneId,
            expectedCount: TransactionRangeCount,
        ): TransactionRangeResetSnapshot {
            resetCalls += 1
            beforeReset()
            val transactions = transactionsInRange(range, zoneId)
            val actualCount =
                TransactionRangeCount(
                    transactionCount = transactions.size.toLong(),
                    tombstoneCount = tombstoneCount.toLong(),
                )
            if (actualCount != expectedCount) throw TransactionRangeChangedException(expectedCount, actualCount)
            val instantRange = range.toInstantRange(zoneId)
            val tombstones =
                List(tombstoneCount) { index ->
                    SimpleFinIgnoredTransactionEntity(
                        transactionId = "reset-tombstone-$index",
                        ignoredAtEpochMillis = index.toLong(),
                        occurredAtEpochMillis = instantRange.startInclusive.toEpochMilli(),
                    )
                }
            val snapshot =
                TransactionRangeResetSnapshot(
                    transactionRows = transactions.map(Transaction::toEntity),
                    tombstoneRows = tombstones,
                    generation = 0,
                )
            val removedIds = transactions.mapTo(mutableSetOf()) { it.id }
            rows.value = rows.value.filterNot { it.id in removedIds }
            tombstoneCount = 0
            return snapshot
        }

        override suspend fun restoreRange(snapshot: TransactionRangeResetSnapshot): TransactionRangeCount {
            restoreCalls += 1
            beforeRestore()
            val present = rows.value.map { it.id }
            val restored = snapshot.transactionRows.map(TransactionEntity::toTransaction).filterNot { it.id in present }
            rows.value = restored + rows.value
            tombstoneCount = snapshot.tombstoneRows.size
            return TransactionRangeCount(restored.size.toLong(), snapshot.tombstoneRows.size.toLong())
        }

        private fun transactionsInRange(
            range: PennyLocalDateRange,
            zoneId: ZoneId,
        ): List<Transaction> {
            val instantRange = range.toInstantRange(zoneId)
            val start = instantRange.startInclusive.toEpochMilli()
            val end = instantRange.endExclusive.toEpochMilli()
            return rows.value.filter { it.occurredAtEpochMillis in start until end }
        }
    }

    private fun transaction(
        id: String,
        date: LocalDate,
        hour: Int,
        cents: Int,
    ): Transaction =
        Transaction(
            id = id,
            occurredAtEpochMillis =
                date
                    .atTime(hour, 0)
                    .toInstant(ZoneOffset.UTC)
                    .toEpochMilli(),
            merchant = id,
            category = "Other",
            note = "",
            cents = cents,
        )

    private class MutableClock(
        var currentInstant: Instant,
        private val zoneId: ZoneId,
    ) : Clock() {
        override fun getZone(): ZoneId = zoneId

        override fun withZone(zone: ZoneId): Clock =
            object : Clock() {
                override fun getZone(): ZoneId = zone

                override fun withZone(newZone: ZoneId): Clock = this@MutableClock.withZone(newZone)

                override fun instant(): Instant = currentInstant
            }

        override fun instant(): Instant = currentInstant
    }

    private companion object {
        val FixedClock: Clock = Clock.fixed(Instant.parse("2026-03-15T12:00:00Z"), ZoneOffset.UTC)
    }
}

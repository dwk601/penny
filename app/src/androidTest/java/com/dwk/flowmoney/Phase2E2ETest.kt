package com.dwk.flowmoney

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class Phase2E2ETest {
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val cleanPreLaunchState =
        TestRule { base, _: Description ->
            object : Statement() {
                override fun evaluate() {
                    val context = ApplicationProvider.getApplicationContext<Context>()
                    FlowMoneyDatabase.resetForTest()
                    context.deleteDatabase("flow_money.db")
                    File(context.noBackupFilesDir, SimpleFinCredentialStore.CREDENTIAL_FILE_NAME).deleteRecursively()
                    File(context.noBackupFilesDir, SimpleFinCredentialStore.PENDING_FILE_NAME).deleteRecursively()
                    File(context.noBackupFilesDir, SimpleFinCredentialStore.ROLLBACK_FILE_NAME).deleteRecursively()
                    context
                        .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .putBoolean("room_migrated", true)
                        .commit()
                    context
                        .getSharedPreferences(SimpleFinMigrationCleanup.PREFERENCES, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit()
                    base.evaluate()
                }
            }
        }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(cleanPreLaunchState).around(composeRule)

    @Test
    fun existingSimpleFinEditSurvivesRecreationAndPreservesIdentity() {
        val original =
            transaction(
                id = "simplefin:account:phase2",
                merchant = "Original merchant",
                source = "simplefin",
                accountKey = "account-key",
                accountName = "Checking",
            ).copy(
                providerDescription = "RAW PROVIDER DESCRIPTION",
                flowKind = FlowKind.TRANSFER,
            )
        seed(original)
        composeRule.waitUntil(5_000) {
            runCatching { composeRule.onNodeWithTag("tab_home").assertIsSelected() }.isSuccess
        }
        composeRule.onNodeWithTag("tab_home").assertIsSelected()
        composeRule.onNodeWithTag("tab_review").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_activity").performClick()
        waitForMerchant(original.merchant)
        composeRule.onNodeWithTag("transaction_content_${original.id}").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("merchant_override_field").performTextReplacement("Edited merchant")
        closeKeyboard()
        scrollEditorTo("more_details_toggle").performClick()
        scrollEditorTo("synced_provider_description").assertTextContains("RAW PROVIDER DESCRIPTION")
        composeRule.activityRule.scenario.recreate()

        scrollEditorTo("merchant_override_field").assertTextContains("Edited merchant")
        scrollEditorTo("synced_provider_description").assertTextContains("RAW PROVIDER DESCRIPTION")
        composeRule.onNodeWithTag("save_transaction_button").performClick()
        awaitRows { it.singleOrNull()?.merchant == "Edited merchant" }

        val saved = rows().single()
        assertEquals(original.id, saved.id)
        assertEquals("Edited merchant", saved.merchant)
        assertEquals("Edited merchant", saved.merchantOverride)
        assertEquals("Original merchant", saved.providerMerchant)
        assertEquals("RAW PROVIDER DESCRIPTION", saved.providerDescription)
        assertEquals(original.source, saved.source)
        assertEquals(original.accountKey, saved.accountKey)
        assertEquals(original.accountName, saved.accountName)
        assertEquals(original.category, saved.category)
        assertEquals(original.note, saved.note)
        assertEquals(original.cents, saved.cents)
        assertEquals(original.flowKind, saved.flowKind)
        assertEquals(original.flowKindOverride, saved.flowKindOverride)
        assertNotNull(saved.reviewedAtEpochMillis)
    }

    @Test
    fun importedRowShowsItsAccountInTheEditorWithoutGainingAnAccountKey() {
        val original = transaction(id = "csv:imported", merchant = "Imported Cafe", accountName = "Invented Savings").copy(reviewedAtEpochMillis = 1)
        seed(original)
        composeRule.onNodeWithTag("tab_activity").performClick()
        waitForMerchant(original.merchant)
        composeRule.onNodeWithTag("transaction_content_${original.id}").performClick()
        scrollEditorTo("more_details_toggle").assertTextContains("Invented Savings", substring = true)
        composeRule.onNodeWithTag("note_field").performTextReplacement("Edited note")
        closeKeyboard()
        composeRule.onNodeWithTag("save_transaction_button").performClick()
        awaitRows { it.singleOrNull()?.note == "Edited note" }
        assertEquals(original.copy(note = "Edited note"), rows().single())
    }

    @Test
    fun rapidAmountDigitsAccumulateWithoutBeingDropped() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        val one =
            composeRule
                .onNodeWithTag("amount_key_1")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        val two =
            composeRule
                .onNodeWithTag("amount_key_2")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        val three =
            composeRule
                .onNodeWithTag("amount_key_3")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!

        composeRule.runOnIdle {
            one()
            two()
            three()
        }

        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$123.00")
    }

    @Test
    fun changesToEveryFieldWithinOneFrameAllSurvive() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        val five = clickAction("amount_key_5")
        val groceries = clickAction("category_chip_groceries")
        val merchant = setTextAction("merchant_field")
        val note = setTextAction("note_field")

        composeRule.runOnIdle {
            five()
            groceries()
            merchant(AnnotatedString("Pantry Nine"))
            note(AnnotatedString("Shared"))
            five()
        }
        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$55.00")
        composeRule.onNodeWithTag("save_transaction_button").performClick()

        awaitRows { it.size == 1 }
        val saved = rows().single()
        assertEquals(-5_500, saved.cents)
        assertEquals("Groceries", saved.category)
        assertEquals("Pantry Nine", saved.merchant)
        assertEquals("Shared", saved.note)
    }

    @Test
    fun merchantFieldKeepsFocusWhileTypingTransactionRecord() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        val merchantField = composeRule.onNodeWithTag("merchant_field")

        merchantField.performTextInput("A")
        merchantField.assertIsFocused().assertTextContains("A")
        merchantField.performTextInput("B")
        merchantField.assertIsFocused().assertTextContains("AB")
        merchantField.performTextInput("C")
        merchantField.assertIsFocused().assertTextContains("ABC")
        composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
    }

    @Test
    fun newDraftSurvivesRecreationAndRapidSavePersistsOnce() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        val keypad = composeRule.onNodeWithTag("amount_key_1").fetchSemanticsNode()
        assertTrue(keypad.boundsInRoot.height / composeRule.density.density >= 48f)
        composeRule.onNodeWithTag("amount_key_1").performClick()
        composeRule.onNodeWithTag("merchant_field").performTextInput("New draft merchant")
        closeKeyboard()
        val category =
            scrollEditorTo("category_chip_food")
                .assert(
                    SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
                ).fetchSemanticsNode()
        assertTrue(category.boundsInRoot.height / composeRule.density.density >= 48f)

        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithTag("merchant_field").assertTextContains("New draft merchant")
        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$1.00")

        val click =
            composeRule
                .onNodeWithTag("save_transaction_button")
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        composeRule.runOnIdle {
            click()
            click()
        }
        awaitRows { it.size == 1 }
        val saved = rows().single()
        assertEquals("New draft merchant", saved.merchant)
        assertEquals(-100, saved.cents)
        assertEquals("local", saved.source)
    }

    @Test
    fun aRestoredEditorKeepsItsAmountWhenTransactionsLoadLater() {
        val stored = transaction("restored-editor", "Invented Bakery")
        seed(stored)
        composeRule.onNodeWithTag("tab_activity").performClick()
        waitForMerchant(stored.merchant)
        composeRule.onNodeWithTag("transaction_content_${stored.id}").performClick()
        composeRule.onNodeWithTag("amount_key_4").performClick()
        composeRule.onNodeWithTag("amount_key_2").performClick()

        // As after process death: a new ViewModel, whose first load waits for the import held back below.
        context()
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putString("transactions_csv", CsvCodec.encode(listOf(transaction("legacy", "Invented Kiosk"))))
            .commit()
        val database = FlowMoneyDatabase.get(context()).openHelper.writableDatabase
        composeRule.activityRule.scenario.onActivity { it.viewModelStore.clear() }
        database.beginTransaction()
        try {
            composeRule.activityRule.scenario.recreate()
            composeRule.onNodeWithTag("app_loading_state").assertExists()
            composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$42.00")
        } finally {
            database.endTransaction()
        }
        composeRule.waitUntil(5_000) {
            runCatching { composeRule.onNodeWithTag("app_loading_state").assertDoesNotExist() }.isSuccess
        }

        composeRule.onNodeWithTag("amount_key_5").performClick()
        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$425.00")
        composeRule.onNodeWithTag("save_transaction_button").performClick()
        awaitRows { all -> all.any { it.id == stored.id && it.cents == -42_500 } }
    }

    @Test
    fun dirtyCloseSupportsKeepEditingAndDiscard() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        composeRule.onNodeWithTag("amount_key_1").performClick()
        composeRule.onNodeWithTag("editor_close").performClick()
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()

        composeRule.onNodeWithTag("editor_close").performClick()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.onNodeWithTag("transaction_editor").assertDoesNotExist()
        assertTrue(rows().isEmpty())
    }

    @Test
    fun dirtySystemBackShowsSaveableDiscardDialog() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        composeRule.onNodeWithTag("amount_key_2").performClick()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Discard changes?").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.onNodeWithTag("transaction_editor").assertDoesNotExist()
        assertTrue(rows().isEmpty())
    }

    @Test
    fun keepEditingAfterBackPreservesTheTypedAmount() {
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        composeRule.onNodeWithTag("amount_key_3").performClick()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$3.00")
        composeRule.onNodeWithTag("save_transaction_button").assertTextContains("Save \$3.00")
    }

    @Test
    fun labelledDateAndTimePickersPreserveValidDraftOnSave() {
        val expectedDate = LocalDate.now()
        composeRule.onNodeWithTag("add_transaction_fab").performClick()
        composeRule.onNodeWithTag("amount_key_4").performClick()
        composeRule.onNodeWithTag("merchant_field").performTextInput("Picker merchant")
        closeKeyboard()

        composeRule.onNodeWithTag("date_picker_button").performClick()
        composeRule.onNodeWithTag("day-$expectedDate").assertIsSelected().performClick()
        composeRule.onNodeWithTag("calendar_sheet").assertDoesNotExist()
        scrollEditorTo("more_details_toggle").performClick()
        scrollEditorTo("time_picker_button").performClick()
        composeRule.onNodeWithText("Select time").assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()

        composeRule.onNodeWithTag("save_transaction_button").performClick()
        awaitRows { it.singleOrNull()?.merchant == "Picker merchant" }
        val saved = rows().single()
        assertEquals(-400, saved.cents)
        assertEquals(expectedDate, saved.localDate())
        assertTrue(saved.occurredAtEpochMillis > 0)
    }

    @Test
    fun editorDeleteConfirmsThenDeletesAndUndoRestoresExactRow() {
        val dateTime = LocalDateTime.of(LocalDate.of(2026, 7, 10), LocalTime.of(9, 30))
        val original =
            transaction(
                id = "delete-phase2",
                merchant = "Delete Cafe",
                occurredAtEpochMillis = dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                cents = -1_234,
            )
        seed(original)
        composeRule.onNodeWithTag("tab_activity").performClick()
        waitForMerchant(original.merchant)

        composeRule.onNodeWithTag("transaction_content_${original.id}").performClick()
        composeRule.onNodeWithTag("delete_transaction_button").performClick()
        composeRule.onNodeWithText("Delete transaction?").assertIsDisplayed()
        assertEquals(original, rows().single())
        composeRule.onNodeWithTag("confirm_delete_transaction").performClick()
        composeRule.onNodeWithText("Undo").assertIsDisplayed()
        awaitRows { it.isEmpty() }

        composeRule.onNodeWithText("Undo").performClick()
        awaitRows { it.singleOrNull()?.id == original.id }
        assertEquals(original, rows().single())
    }

    @Test
    fun talkBackDeleteActionRequiresConfirmationThenOffersUndo() {
        val dateTime = LocalDateTime.of(LocalDate.of(2026, 7, 11), LocalTime.of(10, 45))
        val original =
            transaction(
                id = "talkback-delete",
                merchant = "Accessible Cafe",
                occurredAtEpochMillis = dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                cents = -2_345,
            )
        seed(original)
        composeRule.onNodeWithTag("tab_activity").performClick()
        waitForMerchant(original.merchant)
        val action =
            composeRule
                .onNodeWithTag("transaction_content_${original.id}")
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .single { it.label == "Delete" }
                .action

        composeRule.runOnIdle { action() }

        composeRule.onNodeWithText("Delete transaction?").assertIsDisplayed()
        assertEquals(original, rows().single())
        composeRule.onNodeWithTag("confirm_delete_transaction").performClick()
        composeRule.onNodeWithText("Undo").assertIsDisplayed()
        awaitRows { it.isEmpty() }
    }

    private fun clickAction(tag: String): () -> Boolean =
        checkNotNull(composeRule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action)

    private fun setTextAction(tag: String): (AnnotatedString) -> Boolean =
        checkNotNull(composeRule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.SetText].action)

    private fun closeKeyboard() {
        composeRule.onNodeWithTag("amount_display").performTouchInput { click() }
        composeRule.waitForIdle()
    }

    private fun scrollEditorTo(tag: String): SemanticsNodeInteraction {
        composeRule.onNodeWithTag("transaction_editor_form").performScrollToNode(hasTestTag(tag))
        return composeRule.onNodeWithTag(tag)
    }

    private fun seed(vararg transactions: Transaction) {
        runBlocking {
            FlowMoneyDatabase.get(context()).transactionDao().upsertAll(transactions.map { it.toEntity() })
        }
    }

    private fun rows(): List<Transaction> =
        runBlocking {
            FlowMoneyDatabase
                .get(context())
                .transactionDao()
                .getAll()
                .map { it.toTransaction() }
        }

    private fun awaitRows(predicate: (List<Transaction>) -> Boolean) {
        composeRule.waitUntil(5_000) { predicate(rows()) }
    }

    private fun waitForMerchant(merchant: String) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(merchant, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText(merchant, useUnmergedTree = true).onFirst().assertIsDisplayed()
    }

    private fun context() = ApplicationProvider.getApplicationContext<Context>()

    private fun transaction(
        id: String,
        merchant: String,
        occurredAtEpochMillis: Long = Instant.now().toEpochMilli(),
        cents: Int = -500,
        source: String = "local",
        accountKey: String? = null,
        accountName: String? = null,
    ) = Transaction(
        id = id,
        occurredAtEpochMillis = occurredAtEpochMillis,
        merchant = merchant,
        category = "Food",
        note = "Phase 2",
        cents = cents,
        source = source,
        accountKey = accountKey,
        accountName = accountName,
    )
}

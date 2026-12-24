package com.dwk.flowmoney

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewWorkflowE2ETest {
    @get:Rule val composeRule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: FlowMoneyDatabase

    @Before
    fun resetDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putBoolean("room_migrated", true)
            .commit()
        database = FlowMoneyDatabase.get(context)
    }

    @After
    fun clearDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun coldStartOptionalCorrectionEntryCategorizesWithOneUndoAndRefreshesReactiveQueue() {
        insertUnreviewed("review-one", "Coffee Shop", 1_800_000_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            openOptionalCorrections()
            composeRule.onNodeWithTag("review_row_review-one").assertIsDisplayed()
            composeRule.onNodeWithTag("review_accept").assertTextContains("Choose a category").assertIsNotEnabled()
            chooseOnCard("Food")
            composeRule.onNodeWithTag("review_accept").assertTextContains("Save as Food").performScrollTo().performClick()

            composeRule.waitUntil(5_000) { row("review-one").reviewedAtEpochMillis != null }
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size == 1 }
            assertEquals("Food", row("review-one").category)
            composeRule.onNodeWithText("Undo").performClick()

            composeRule.waitUntil(5_000) { row("review-one").reviewedAtEpochMillis == null }
            assertEquals("Other", row("review-one").category)
            composeRule.onNodeWithTag("review_row_review-one").assertIsDisplayed()
        }
    }

    @Test
    fun conflictingFutureRuleOnlyOverwritesOnConfirmationAndUndoRestoresOriginAndRule() {
        insertUnreviewed("rule-origin", "Coffee Shop", 1_800_000_000_000L)
        runBlocking {
            database.transactionDao().insertMerchantRule(
                MerchantRuleEntity(
                    normalizedProviderMerchant = "coffee shop",
                    category = "Travel",
                    merchantOverride = "Old display",
                ),
            )
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            openOptionalCorrections()
            chooseOnCard("Food")
            composeRule.onNodeWithTag("review_use_future").performScrollTo().performClick()
            composeRule.onNodeWithTag("review_accept").performScrollTo().performClick()

            composeRule.onNodeWithText("Replace saved rule?").assertIsDisplayed()
            composeRule.onNodeWithText("Travel, display “Old display”", substring = true).assertIsDisplayed()
            assertEquals("Travel", rule("coffee shop")?.category)
            assertNull(row("rule-origin").reviewedAtEpochMillis)

            composeRule.onNodeWithTag("confirm_merchant_rule_overwrite").performClick()
            composeRule.waitUntil(5_000) { rule("coffee shop")?.category == "Food" }
            composeRule.waitUntil(5_000) { row("rule-origin").reviewedAtEpochMillis != null }
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size == 1 }
            composeRule.onNodeWithText("Undo").performClick()

            composeRule.waitUntil(5_000) {
                rule("coffee shop")?.category == "Travel" && row("rule-origin").reviewedAtEpochMillis == null
            }
            assertEquals("Old display", rule("coffee shop")?.merchantOverride)
            assertEquals("Other", row("rule-origin").category)
            assertNull(row("rule-origin").merchantOverride)
        }
    }

    @Test
    fun ruleUndoRefusesOnceTheTransactionWasEditedAgain() {
        insertUnreviewed("edited-later", "Fiction Cafe", 1_800_000_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithTag("tab_activity").performClick() }.isSuccess }
            openEditor("edited-later")
            composeRule.onNodeWithTag("category_chip_food").performClick()
            scrollEditorTo("more_details_toggle").performClick()
            scrollEditorTo("synced_use_future").performClick()
            composeRule.onNodeWithTag("save_transaction_button").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size == 1 }

            openEditor("edited-later")
            composeRule.onNodeWithTag("note_field").performTextInput("Paid back")
            scrollEditorTo("more_details_toggle").performClick()
            scrollEditorTo("transfer_status_control").performClick()
            composeRule.onNodeWithTag("save_transaction_button").performClick()
            composeRule.waitUntil(5_000) { row("edited-later").note == "Paid back" }
            val edited = row("edited-later")
            assertEquals(FlowKind.TRANSFER, edited.effectiveFlowKind)

            composeRule.onNodeWithText("Undo").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Could not undo review.").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(edited, row("edited-later"))
            assertEquals("Food", rule("fiction cafe")?.category)
        }
    }

    @Test
    fun confirmingAReplacementNeverTouchesARuleThatWasNotShown() {
        insertUnreviewed("renamed", "Fiction Cafe", 1_800_000_000_000L)
        val cafe = MerchantRuleEntity("fiction cafe", "Travel", null)
        val bookstore = MerchantRuleEntity("fiction bookstore", "Shopping", null)
        runBlocking { listOf(cafe, bookstore).forEach { database.transactionDao().insertMerchantRule(it) } }

        fun renameAtBank(merchant: String) =
            runBlocking {
                val renamed = row("renamed").copy(merchant = merchant)
                database.transactionDao().upsertSyncedTransactionsIgnoringTombstones(listOf(renamed))
            }

        ActivityScenario.launch(MainActivity::class.java).use {
            openOptionalCorrections()
            chooseOnCard("Food")
            composeRule.onNodeWithTag("review_use_future").performScrollTo().performClick()
            composeRule.onNodeWithTag("review_accept").performScrollTo().performClick()
            composeRule.onNodeWithText("Rule “fiction cafe”", substring = true).assertIsDisplayed()

            renameAtBank("Fiction Bookstore")
            composeRule.onNodeWithTag("confirm_merchant_rule_overwrite").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Rule “fiction bookstore”", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(listOf(bookstore, cafe), rules())
            assertNull(row("renamed").reviewedAtEpochMillis)

            renameAtBank("Fiction Bakery")
            composeRule.onNodeWithTag("confirm_merchant_rule_overwrite").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Could not save future rule.").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(listOf(bookstore, cafe), rules())
            assertNull(row("renamed").reviewedAtEpochMillis)
        }
    }

    @Test
    fun syncedEditorConflictSaveAndOneUndoRestoreTransactionAndRule() {
        insertUnreviewed("editor-rule", "Editor Coffee", 1_800_000_000_000L)
        val original = row("editor-rule")
        val previousRule =
            MerchantRuleEntity(
                normalizedProviderMerchant = "editor coffee",
                category = "Travel",
                merchantOverride = "Old editor display",
            )
        runBlocking { database.transactionDao().insertMerchantRule(previousRule) }

        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(5_000) {
                runCatching { composeRule.onNodeWithTag("tab_home").assertIsSelected() }.isSuccess
            }
            composeRule.onNodeWithTag("tab_activity").performClick()
            composeRule.onNodeWithTag("transaction_content_editor-rule").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("save_transaction_button").assertTextContains("Save changes \$5.00")
            composeRule.onNodeWithTag("category_chip_food").performClick()
            composeRule.onNodeWithTag("merchant_override_field").performTextReplacement("New editor display")
            composeRule.onNodeWithTag("note_field").performTextInput("Editor user note")
            scrollEditorTo("more_details_toggle").performClick()
            scrollEditorTo("synced_use_future").performClick()
            composeRule.onNodeWithTag("save_transaction_button").performClick()

            composeRule.onNodeWithText("Replace saved rule?").assertIsDisplayed()
            assertEquals(original, row("editor-rule"))
            assertEquals(previousRule, rule("editor coffee"))

            composeRule.onNodeWithTag("confirm_merchant_rule_overwrite").performClick()
            composeRule.waitUntil(5_000) {
                row("editor-rule").note == "Editor user note" &&
                    rule("editor coffee")?.category == "Food"
            }
            val saved = row("editor-rule")
            assertEquals("New editor display", saved.merchantOverride)
            assertEquals("RAW Editor Coffee", saved.providerDescription)
            assertEquals("Editor Coffee", saved.merchant)
            assertEquals("checking", saved.accountKey)
            assertEquals("Checking", saved.accountName)
            assertNotNull(saved.reviewedAtEpochMillis)
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size == 1 }
            composeRule.onNodeWithText("Undo").performClick()

            composeRule.waitUntil(5_000) {
                row("editor-rule") == original && rule("editor coffee") == previousRule
            }
        }
    }

    @Test
    fun bulkCategorizeUsesSelectedSemanticsOneTransactionAndOneUndo() {
        insertUnreviewed("bulk-new", "New Merchant", 1_800_000_000_100L)
        insertUnreviewed("bulk-old", "Old Merchant", 1_800_000_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            openOptionalCorrections()
            composeRule.onNodeWithTag("review_select_action").performClick()
            listOf("bulk-new", "bulk-old").forEach { id ->
                composeRule
                    .onNodeWithTag("review_list")
                    .performScrollToNode(hasTestTag("review_row_$id"))
                composeRule
                    .onNodeWithTag("review_row_$id")
                    .performClick()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected"))
            }
            composeRule.onNodeWithTag("review_bulk_actions").performClick()
            composeRule.onNodeWithTag("review_bulk_category_food").performScrollTo().performClick()

            composeRule.waitUntil(5_000) {
                row("bulk-new").reviewedAtEpochMillis != null && row("bulk-old").reviewedAtEpochMillis != null
            }
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size == 1 }
            assertEquals(setOf("Food"), listOf(row("bulk-new"), row("bulk-old")).map { it.category }.toSet())
            composeRule.mainClock.advanceTimeBy(20_000)
            composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()

            composeRule.waitUntil(5_000) {
                row("bulk-new").reviewedAtEpochMillis == null && row("bulk-old").reviewedAtEpochMillis == null
            }
            assertEquals(setOf("Other"), listOf(row("bulk-new"), row("bulk-old")).map { it.category }.toSet())
        }
    }

    @Test
    fun savingAnUnreviewedRowWithoutACategoryKeepsItInReview() {
        insertUnreviewed("keep-review", "Corner Shop", 1_800_000_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            openOptionalCorrections()
            composeRule.onNodeWithTag("review_row_keep-review").performClick()
            composeRule.onNodeWithTag("note_field").performTextInput("Ask about this")
            composeRule.onNodeWithTag("save_transaction_button").performClick()

            composeRule.waitUntil(5_000) { row("keep-review").note == "Ask about this" }
            assertNull(row("keep-review").reviewedAtEpochMillis)
            assertEquals("Other", row("keep-review").category)
            composeRule.onNodeWithTag("review_row_keep-review").assertIsDisplayed()
        }
    }

    @Test
    fun savingAStaleEditorKeepsWhatSyncAndGeminiWroteMeanwhile() {
        insertUnreviewed("stale", "Corner Shop", 1_800_000_000_000L)
        insertUnreviewed("chosen", "Corner Stall", 1_799_999_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithTag("tab_activity").performClick() }.isSuccess }
            openEditor("stale")
            composeRule.onNodeWithTag("note_field").performTextInput("Shared lunch")
            val refreshed = refreshFromBank("stale", cents = -725)
            categorizeAutomatically("stale")
            composeRule.onNodeWithTag("save_transaction_button").performClick()

            composeRule.waitUntil(5_000) { row("stale").note == "Shared lunch" }
            assertEquals(
                refreshed.copy(note = "Shared lunch", category = "Coffee", reviewedAtEpochMillis = AUTO_REVIEWED_AT),
                row("stale"),
            )

            openEditor("chosen")
            composeRule.onNodeWithTag("category_chip_food").performClick()
            categorizeAutomatically("chosen")
            composeRule.onNodeWithTag("save_transaction_button").performClick()
            composeRule.waitUntil(5_000) { row("chosen").category == "Food" }
            assertEquals(AUTO_REVIEWED_AT, row("chosen").reviewedAtEpochMillis)
        }
    }

    @Test
    fun anAmountEditIsRejectedWhenTheBankChangedItAndTheEditorStaysOpen() {
        insertUnreviewed("conflict", "Corner Shop", 1_800_000_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithTag("tab_activity").performClick() }.isSuccess }
            openEditor("conflict")
            scrollEditorTo("more_details_toggle").performClick()
            scrollEditorTo("synced_advanced_toggle").performClick()
            composeRule.onNodeWithTag("amount_key_9").performClick()
            val refreshed = refreshFromBank("conflict", cents = -725)
            composeRule.onNodeWithTag("save_transaction_button").performClick()

            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("editor_message").assertTextContains("Your bank changed", substring = true)
                }.isSuccess
            }
            composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
            assertEquals(refreshed, row("conflict"))

            runBlocking { database.transactionDao().deleteById("conflict") }
            composeRule.onNodeWithTag("save_transaction_button").performClick()
            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("editor_message").assertTextContains("was removed", substring = true)
                }.isSuccess
            }
            assertEquals(emptyList<TransactionEntity>(), runBlocking { database.transactionDao().getAll() })
        }
    }

    @Test
    fun deleteUndoRestoresTheRowAsItWasDeletedAndNeverOverwritesANewerOne() {
        insertUnreviewed("removed", "Corner Shop", 1_800_000_000_000L)

        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithTag("tab_activity").performClick() }.isSuccess }
            openEditor("removed")
            composeRule.onNodeWithTag("delete_transaction_button").performClick()
            val refreshed = refreshFromBank("removed", cents = -725)
            confirmDelete()
            composeRule.onNodeWithText("Undo").performClick()
            composeRule.waitUntil(5_000) { rows().isNotEmpty() }
            assertEquals(refreshed, row("removed"))

            openEditor("removed")
            composeRule.onNodeWithTag("delete_transaction_button").performClick()
            confirmDelete()
            val newer = refreshed.copy(source = "local", accountKey = null, note = "Imported again")
            runBlocking { database.transactionDao().importIgnoringConflicts(listOf(newer)) }
            composeRule.onNodeWithText("Undo").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Could not restore", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(newer, row("removed"))
        }
    }

    private fun openEditor(id: String) {
        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onNodeWithTag("transactions_list").performScrollToNode(hasTestTag("transaction_content_$id"))
                composeRule.onNodeWithTag("transaction_content_$id").performClick()
                composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
            }.isSuccess
        }
    }

    private fun confirmDelete() {
        composeRule.onNodeWithTag("confirm_delete_transaction").performClick()
        composeRule.waitUntil(5_000) {
            rows().isEmpty() && composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().size == 1
        }
    }

    private fun refreshFromBank(
        id: String,
        cents: Int,
    ): TransactionEntity {
        val refreshed = row(id).copy(cents = cents, providerDescription = "RAW REFRESHED", locationCity = "SPRINGFIELD")
        runBlocking { database.transactionDao().upsertSyncedTransactionsIgnoringTombstones(listOf(refreshed)) }
        return refreshed
    }

    private fun categorizeAutomatically(id: String) =
        runBlocking { assertEquals(1, database.transactionDao().applyAutoCategories(mapOf(id to "Coffee"), AUTO_REVIEWED_AT)) }

    private fun rows() = runBlocking { database.transactionDao().getAll() }

    @Test
    fun skipThenAcceptAllAppliesOnlyRealSuggestionsAndTheRestFinishesTheQueue() {
        insertUnreviewed("plain", "Unknown Stall", 1_800_000_000_200L)
        insertUnreviewed("suggested", "Bakery", 1_800_000_000_100L, category = "Food")
        insertUnreviewed("pay", "Example Payroll", 1_800_000_000_000L, category = "Salary", cents = 120_000)

        ActivityScenario.launch(MainActivity::class.java).use {
            openOptionalCorrections()
            composeRule.onNodeWithTag("review_pending_count").assertTextEquals("3 left")
            composeRule.onNodeWithTag("review_skip").performScrollTo().performClick()
            composeRule.onNodeWithTag("review_row_suggested").assertIsDisplayed()
            composeRule.onNodeWithTag("review_accept").assertTextContains("Accept Food")

            composeRule.onNodeWithTag("review_accept_all").performScrollTo().assertTextContains("Accept all 2").performClick()

            composeRule.waitUntil(5_000) { row("suggested").reviewedAtEpochMillis != null }
            assertEquals("Salary", row("pay").category)
            assertNotNull(row("pay").reviewedAtEpochMillis)
            assertNull(row("plain").reviewedAtEpochMillis)

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("review_row_plain").fetchSemanticsNodes().isNotEmpty()
            }
            chooseOnCard("Coffee")
            composeRule.onNodeWithTag("review_accept").performScrollTo().performClick()

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("review_empty_state").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("All caught up").assertIsDisplayed()
            composeRule.onNodeWithTag("review_home").performClick()
            composeRule.onNodeWithTag("tab_home").assertIsSelected()
        }
    }

    private fun chooseOnCard(category: String) {
        composeRule.onNodeWithTag("review_category-$category").performScrollTo().performClick()
    }

    private fun scrollEditorTo(tag: String): SemanticsNodeInteraction {
        composeRule.onNodeWithTag("transaction_editor_form").performScrollToNode(hasTestTag(tag))
        return composeRule.onNodeWithTag(tag)
    }

    private fun openOptionalCorrections() {
        composeRule.waitUntil(5_000) {
            runCatching { composeRule.onNodeWithTag("overview_review_action").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("tab_home").assertIsSelected()
        composeRule.onNodeWithTag("tab_review").assertDoesNotExist()
        composeRule.onNodeWithTag("overview_review_action").performClick()
    }

    private fun insertUnreviewed(
        id: String,
        merchant: String,
        occurredAt: Long,
        category: String = "Other",
        cents: Int = -500,
    ) = runBlocking {
        database.transactionDao().upsert(
            TransactionEntity(
                id = id,
                occurredAtEpochMillis = occurredAt,
                merchant = merchant,
                category = category,
                note = "",
                cents = cents,
                source = "simplefin",
                accountKey = "checking",
                accountName = "Checking",
                reviewedAtEpochMillis = null,
                providerDescription = "RAW $merchant",
                merchantOverride = null,
            ),
        )
    }

    private fun row(id: String): TransactionEntity = runBlocking { database.transactionDao().getAll().single { it.id == id } }

    private fun rules() = runBlocking { database.transactionDao().getMerchantRules() }

    private fun rule(key: String): MerchantRuleEntity? = runBlocking { database.transactionDao().merchantRuleForKey(key) }

    private companion object {
        const val AUTO_REVIEWED_AT = 1_800_000_500_000L
    }
}

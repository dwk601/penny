package com.dwk.flowmoney

import android.content.Context
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class BudgetWorkflowE2ETest {
    @get:Rule val ui = createEmptyComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var database: FlowMoneyDatabase

    private fun at(day: LocalDate) = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun seed() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context.getSharedPreferences("flow_money", Context.MODE_PRIVATE).edit().clear().putBoolean("room_migrated", true).commit()
        database = FlowMoneyDatabase.get(context)
        val today = LocalDate.now()
        val spent = listOf(
            "Dining Out" to -9000,
            "Dining out" to -4000,
            "Pet Care" to -11000,
            "Garden" to -2500,
        ).mapIndexed { index, (category, cents) ->
            Transaction("now$index", at(today) + index, "Invented Shop $index", category, "", cents)
        }
        val earlier = (1L..3L).map { back ->
            Transaction("past$back", at(YearMonth.from(today).minusMonths(back).atDay(3)), "Invented Shop", "Dining Out", "", -12000)
        }
        runBlocking { (spent + earlier).forEach { database.transactionDao().upsert(it.toEntity()) } }
    }

    @After fun cleanup() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    private fun limits() = runBlocking { database.budgetDao().limits() }.associate { it.category to it.limitCents }
    private fun change(target: BudgetTarget, cents: Long) = runBlocking {
        database.budgetDao().changeLimit(target, cents)
        Unit
    }
    private fun tag(name: String) = ui.onNodeWithTag(name)
    private fun await(matcher: SemanticsMatcher) =
        ui.waitUntil(8000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    private fun reveal(name: String): SemanticsNodeInteraction {
        ui.revealAboveDock("budgets_list", hasTestTag(name))
        return tag(name)
    }
    private fun openBudgets() {
        await(hasTestTag("tab_budgets"))
        tag("tab_budgets").performClick()
        await(hasTestTag("budgets_list"))
    }
    private fun press(vararg keys: String) = keys.forEach { tag("key-$it").performScrollTo().performClick() }
    private fun save() {
        tag("limit_save").performScrollTo().performClick()
        tag("limit_sheet").assertDoesNotExist()
    }
    private fun undo() {
        await(hasText("Undo"))
        ui.onNodeWithText("Undo").performClick()
    }
    private fun SemanticsNodeInteraction.assertState(status: String) =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    private fun sheetAmount(expected: String) =
        tag("limit_amount").assertContentDescriptionEquals("Amount $expected")

    @Test fun overallBudgetIsSetFromAnEmptySheetWithHintStepsAndUndo() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openBudgets()
            tag("budgets_headline").assertTextEquals("Set a monthly budget")
            tag("set_budget").assertIsDisplayed()
            ui.onNodeWithTag("hero_amount", useUnmergedTree = true).assertContentDescriptionEquals("\$265.00")
            reveal("budget_category_Dining Out").assertTextContains("\$90.00 spent")
            reveal("budget_overall").performClick()

            sheetAmount("\$0.00")
            tag("limit_save").assertIsNotEnabled().assertTextContains("Enter a limit")
            tag("limit_remove").assertDoesNotExist()
            tag("limit_result").assertTextContains("\$265.00 spent this month")
            tag("limit_hint").assertTextContains("average is \$120.00 a month", substring = true)
            tag("limit_use_hint").performClick()
            sheetAmount("\$120.00")
            assertTrue(limits().isEmpty())
            tag("limit_more").performClick()
            sheetAmount("\$145.00")
            tag("limit_less").performClick()
            tag("limit_less").performClick()
            sheetAmount("\$95.00")
            press("3", "0", "0")
            sheetAmount("\$300.00")
            tag("limit_result").assertTextContains("\$265.00 spent, \$35.00 left")
            save()
            ui.waitUntil(5000) { limits() == mapOf("" to 30_000L) }
            await(hasText("\$35.00 left"))
            tag("budgets_headline").assertTextEquals("Close to your budget")

            undo()
            ui.waitUntil(5000) { limits().isEmpty() }
        }
    }

    @Test fun categoryLimitsAcceptAnyCategoryAndAHardwareKeyboard() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openBudgets()
            reveal("add_category_limit").performClick()
            tag("limit_category-search").performTextInput("Trav")
            tag("limit_category-option-Travel").performClick()
            await(hasText("Travel limit"))
            await(isFocused() and hasAnyDescendant(hasTestTag("limit_amount")))
            instrumentation.sendStringSync("150.5")
            sheetAmount("\$150.50")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
            sheetAmount("\$150.00")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            ui.waitUntil(5000) { limits() == mapOf("Travel" to 15_000L) }
            reveal("budget_category_Travel").assertTextContains("\$150.00 left")

            tag("budget_category_Travel").performClick()
            sheetAmount("\$150.00")
            tag("limit_remove").performScrollTo().performClick()
            ui.waitUntil(5000) { limits().isEmpty() }
            undo()
            ui.waitUntil(5000) { limits() == mapOf("Travel" to 15_000L) }
        }
    }

    @Test fun groupsOrderByUseAndKeepNearDuplicatesApartAcrossRestart() {
        change(BudgetTarget.Overall, 100_000)
        change(BudgetTarget.Category("Dining Out"), 9_500)
        change(BudgetTarget.Category("Dining out"), 90_000)
        change(BudgetTarget.Category("Pet Care"), 10_000)
        repeat(2) {
            ActivityScenario.launch(MainActivity::class.java).use {
                openBudgets()
                tag("budgets_headline").assertTextEquals("1\u00a0over, 1\u00a0near\u00a0the\u00a0limit")
                ui.onNodeWithText("Needs attention").assertExists()
                val over = reveal("budget_category_Pet Care").assertState("Over limit")
                    .assertTextContains("\$10.00 over").fetchSemanticsNode().boundsInRoot
                val near = tag("budget_category_Dining Out").assertState("Near limit").fetchSemanticsNode().boundsInRoot
                assertTrue(over.top < near.top)
                reveal("budget_category_Dining out").assertState("On track")
                reveal("budget_category_Garden").assertState("No limit")
                reveal("budgets_sum_note").assertTextContains("\$95 more than your overall budget", substring = true)
            }
        }
    }

    @Test fun seeTransactionsOpensTheCategory() {
        change(BudgetTarget.Category("Pet Care"), 10_000)
        ActivityScenario.launch(MainActivity::class.java).use {
            openBudgets()
            reveal("budget_category_Pet Care").performClick()
            tag("limit_transactions").performScrollTo().performClick()
            tag("category_detail_list").assertExists()
            ui.onNodeWithContentDescription("Invented Shop 2", substring = true).assertExists()
        }
    }

    @Test fun staleUndoCannotOverwriteANewerLimit() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openBudgets()
            tag("budget_overall").performClick()
            press("4", "0", "0")
            save()
            ui.waitUntil(5000) { limits() == mapOf("" to 40_000L) }
            await(hasText("Undo"))
            change(BudgetTarget.Overall, 55_000)
            undo()
            await(hasText("Could not change the budget."))
            assertEquals(mapOf("" to 55_000L), limits())
        }
    }

    @Test fun limitSheetStaysUsableAndSpokenAtLargeText() {
        change(BudgetTarget.Category("Dining Out"), 9_500)
        shell("settings put system font_scale 2.0")
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                openBudgets()
                reveal("budget_category_Dining Out").performClick()
                ui.onNodeWithContentDescription("\$25 less").assertHasClickAction()
                ui.onNodeWithContentDescription("\$25 more").assertHasClickAction()
                listOf("limit_less", "limit_more", "key-1", "key-back", "limit_use_hint", "limit_save", "limit_remove", "limit_transactions")
                    .forEach { tag(it).performScrollTo().assertIsDisplayed() }
                val save = tag("limit_save").performScrollTo().fetchSemanticsNode().boundsInRoot
                val remove = tag("limit_remove").fetchSemanticsNode().boundsInRoot
                assertTrue("save=$save remove=$remove", remove.top >= save.bottom)
                assertEquals(
                    LiveRegionMode.Polite,
                    tag("limit_result").fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
                )
            }
        } finally {
            shell("settings put system font_scale 1.0")
        }
    }
}

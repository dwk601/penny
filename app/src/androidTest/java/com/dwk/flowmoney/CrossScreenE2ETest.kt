package com.dwk.flowmoney

import android.content.Context
import android.widget.TextView
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** One change made on one screen, followed to every other surface that shows it. */
class CrossScreenE2ETest {
    @get:Rule val ui = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val store = ViewModelStore()
    private lateinit var database: FlowMoneyDatabase

    /** What the widget last drew, taken when the app asks it to refresh. */
    @Volatile private var widget: DrawnWidget? = null

    private data class DrawnWidget(
        val label: String,
        val amount: String,
        val reviewCount: Int,
        val textColor: Int,
    )

    @Before fun seed() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        resetPreferences()
        database = FlowMoneyDatabase.get(context)
        val now = System.currentTimeMillis()
        val synced =
            Transaction("lunch", now, "Invented Noodle Bar", "Food", "", -2_000, source = "simplefin", accountKey = "main", accountName = "Checking", reviewedAtEpochMillis = 1)
        val rows =
            listOf(
                synced,
                synced.copy(id = "new", occurredAtEpochMillis = now - 1, cents = -3_000, reviewedAtEpochMillis = null),
                synced.copy(id = "other", occurredAtEpochMillis = now - 2, merchant = "Invented Bus Line", category = "Transit", cents = -1_000),
                synced.copy(id = "move", occurredAtEpochMillis = now - 3, merchant = "Card payment", cents = -90_000, flowKind = FlowKind.TRANSFER),
            )
        runBlocking { rows.forEach { database.transactionDao().upsert(it.toEntity()) } }
        val viewModel =
            ViewModelProvider(
                store,
                MainViewModel.Factory(
                    TransactionRepository(database.transactionDao()),
                    SimpleFinSyncRepository(context),
                    database.simpleFinDao().observeAccounts(),
                    budgetDao = database.budgetDao(),
                    refreshWidgets = { drawWidget() },
                ),
            )[MainViewModel::class.java]
        viewModel.reportInitializationComplete()
        ui.setContent {
            FlowMoneyTheme {
                FlowMoneyApp(viewModel, transactionWidgetRefresh = { drawWidget() }, coldStartSimpleFinSync = { null })
            }
        }
        ui.waitUntil(8_000) { ui.onAllNodes(hasTestTag("hero_amount")).fetchSemanticsNodes().isNotEmpty() }
    }

    @After fun cleanup() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(store::clear)
        resetPreferences()
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    private fun resetPreferences() {
        PennyPreferences.get(context).setThemeMode(PennyThemeMode.Light)
        PennyPreferences.get(context).setHideWidgetAmounts(false)
    }

    private suspend fun drawWidget() {
        val snapshot = PennyWidgetSnapshot.load(context)
        val views = PennyWidgetViews(context, snapshot, PennyPreferences.get(context).settings.value).render(WidgetVariant.Medium)
        val root = views.apply(context, null)
        val amount = root.findViewById<TextView>(R.id.widget_amount)
        widget =
            DrawnWidget(
                label = root.findViewById<TextView>(R.id.widget_spent_label).text.toString(),
                amount = amount.text.toString(),
                reviewCount = snapshot.reviewCount,
                textColor = amount.currentTextColor,
            )
    }

    private fun awaitWidget(matches: (DrawnWidget) -> Boolean) = ui.waitUntil(5_000) { widget?.let(matches) == true }

    private fun tag(name: String) = ui.onNodeWithTag(name)

    private fun reveal(
        list: String,
        name: String,
    ) = tag(list).performScrollToNode(hasTestTag(name)).let { tag(name) }

    @Test fun aNewBudgetReadsTheSameOnHomeBudgetsAndTheWidget() {
        tag("hero_amount").assertContentDescriptionEquals("$60.00")
        tag("set_budget").performClick()
        listOf("1", "0", "0").forEach { tag("key-$it").performScrollTo().performClick() }
        tag("limit_save").performScrollTo().performClick()

        awaitWidget { it.label == "Left to spend" }
        assertEquals("$40.00", widget?.amount)
        tag("hero_amount").assertContentDescriptionEquals("$40.00")
        tag("monthly_spent").assertTextContains("$60.00 spent")
        tag("monthly_limit").assertTextContains("of $100")
        tag("tab_budgets").performClick()
        tag("budget_overall").assertTextContains("$40.00 left").assertTextContains("$60.00 of $100")
    }

    @Test fun reviewingAPurchaseMovesItBetweenCategoriesWithoutChangingTheTotal() {
        tag("tab_insights").performClick()
        tag("insights_total_amount").assertContentDescriptionEquals("$60.00")
        reveal("insights_list", "insight_category_uncategorized").assertTextContains("$30.00")
        reveal("insights_list", "insight_category_food").assertTextContains("$20.00")

        tag("tab_budgets").performClick()
        reveal("budgets_list", "budgets_review").assertTextContains("$30.00 has no category").performClick()
        tag("review_accept").performScrollTo().assertTextContains("Accept Food").performClick()
        ui.waitUntil(5_000) { ui.onAllNodes(hasTestTag("review_empty_state")).fetchSemanticsNodes().isNotEmpty() }
        awaitWidget { it.reviewCount == 0 }
        assertEquals("$60.00", widget?.amount)

        tag("review_see_budgets").performClick()
        tag("budgets_review").assertDoesNotExist()
        reveal("budgets_list", "budget_category_Food").assertTextContains("$50.00 spent")
        tag("tab_insights").performClick()
        tag("insights_total_amount").assertContentDescriptionEquals("$60.00")
        reveal("insights_list", "insight_category_food").assertTextContains("$50.00")
        tag("insight_category_uncategorized").assertDoesNotExist()
        tag("tab_home").performClick()
        tag("hero_amount").assertContentDescriptionEquals("$60.00")
        tag("overview_review_action").assertDoesNotExist()
    }

    @Test fun themeAndPrivacyChangesRedrawTheWidget() {
        tag("open_settings").performClick()
        tag("settings_theme-1").performClick().assertIsSelected()
        awaitWidget { it.amount == "$60.00" }
        val light = widget?.textColor

        tag("settings_theme-2").performClick().assertIsSelected()
        awaitWidget { it.textColor != light }
        assertNotEquals(light, widget?.textColor)

        tag("settings_hide_amounts").performClick().assertIsOn()
        awaitWidget { it.amount == "••••" }
        tag("settings_hide_amounts").performClick()
        awaitWidget { it.amount == "$60.00" }
    }
}

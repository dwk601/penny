package com.dwk.flowmoney

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.TimeZone

/** Totals, lists and labels that must describe the same days, whatever the period, date or time zone. */
class ReportingPeriodE2ETest {
    @get:Rule val ui = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val store = ViewModelStore()
    private val deviceZone = TimeZone.getDefault()
    private lateinit var viewModel: MainViewModel

    @Before fun resetDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @After fun cleanup() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(store::clear)
        TimeZone.setDefault(deviceZone)
        resetDatabase()
    }

    @Test fun rangeCategoriesReconcileAndOpenOverTheWholeRange() {
        val month = YearMonth.now()
        launchApp(
            expense("now", LocalDate.now(), 1_000),
            expense("recent", month.minusMonths(1).atDay(15), 2_000),
            expense("trip", month.minusMonths(1).atDay(15), 500, "Travel"),
            expense("old", month.minusMonths(4).atDay(15), 4_000),
            expense("transfer", month.minusMonths(1).atDay(15), 9_000).copy(flowKind = FlowKind.TRANSFER),
        )
        tag("tab_insights").performClick()

        insight("insight_range_category_food").assertTextContains("$10.00")
        tag("insight_range_category_travel").assertDoesNotExist()

        insight("range_quarter").performClick()
        insight("insights_total_caption").assertTextContains("$35.00 spent", substring = true)
        insight("insight_range_category_food").assertTextContains("$30.00")
        insight("insight_range_category_travel").assertTextContains("$5.00")
        insight("insight_range_category_food").performClick()
        tag("category_detail_spent").assertContentDescriptionEquals("$30.00")
        tag("category_detail_comparison").assertDoesNotExist()
        detailRow("now").assertExists()
        detailRow("recent").assertExists()
        listOf("trip", "old", "transfer").forEach { tag("transaction_content_$it").assertDoesNotExist() }

        tag("screen_back").performClick()
        insight("range_halfyear").performClick()
        insight("insight_range_category_food").assertTextContains("$70.00").performClick()
        tag("category_detail_spent").assertContentDescriptionEquals("$70.00")
        detailRow("old").assertExists()

        tag("screen_back").performClick()
        insight("insight_bucket_${month.minusMonths(1)}").performClick()
        insight("insight_bucket_category_food").assertTextContains("Food $20.00").performClick().assertIsSelected()
        insight("insight_transaction_recent").assertExists()
        tag("insight_transaction_trip").assertDoesNotExist()
        tag("insight_range_category_food").assertDoesNotExist()
    }

    @Test fun theCurrentMonthRangeListsItsOwnCategoriesWhenItHoldsLaterDays() {
        val day = ReportingDay(LocalDate.of(2026, 7, 10), ZoneId.systemDefault())
        val month = YearMonth.of(2026, 7)
        val counted = expense("today", day.today, 1_000)
        var rows by mutableStateOf(listOf(expense("tomorrow", day.today.plusDays(1), 700), counted))
        var opened: Triple<CategoryKey, YearMonth, ChartRangeMode?>? = null
        ui.setContent {
            FlowMoneyTheme {
                TabScreen(
                    MainUiState(
                        isLoading = false,
                        day = day,
                        sortedTransactions = rows,
                        rangeTransactions = rows,
                        metrics = DashboardAnalytics.metrics(rows),
                        dateRange = DashboardAnalytics.rangeFor(ChartRangeMode.Month, month, day.today),
                        chartRangeMode = ChartRangeMode.Month,
                        selectedMonth = month,
                    ),
                    DashboardTab.Insights,
                    onOpenCategory = { category, openedMonth, range -> opened = Triple(category, openedMonth, range) },
                )
            }
        }

        insight("insight_category_food").assertTextContains("$10.00")
        insight("insight_range_category_food").assertTextContains("$17.00").performClick()
        ui.runOnIdle { assertEquals(Triple(CategoryKey.Named("Food"), month, ChartRangeMode.Month), opened) }

        ui.runOnIdle { rows = listOf(counted) }
        insight("insight_category_food").assertTextContains("$10.00")
        tag("insight_range_category_food").assertDoesNotExist()
    }

    @Test fun aFutureMonthShowsTheSameTotalInInsightsAndItsDetail() {
        val future = YearMonth.now().plusMonths(2)
        launchApp(expense("now", LocalDate.now(), 1_000), expense("planned", future.atDay(15), 300))
        tag("tab_insights").performClick()

        tag("insights_choose_month").performClick()
        tag("sheet_month_chip_${future.toString().replace('-', '_')}").performScrollTo().performClick()
        tag("insights_total_amount").assertContentDescriptionEquals("$3.00")
        insight("insight_category_food").assertTextContains("$3.00").performClick()
        tag("category_detail_spent").assertContentDescriptionEquals("$3.00")
        detailRow("planned").assertExists()
    }

    @Test fun aCurrentMonthDetailListsExactlyTheDaysItCounts() {
        val rows = listOf(expense("tomorrow", LocalDate.of(2026, 7, 11), 700), expense("today", LocalDate.of(2026, 7, 10), 1_000))
        var today by mutableStateOf(LocalDate.of(2026, 7, 10))
        ui.setContent {
            FlowMoneyTheme {
                val state = MainUiState(isLoading = false, day = ReportingDay(today, ZoneId.systemDefault()), sortedTransactions = rows)
                CategoryDetailScreen(
                    CategoryDetailState(state.day, CategoryKey.Named("Food"), YearMonth.of(2026, 7), null, rows, state.budget),
                    CategoryDetailActions(),
                )
            }
        }
        val interval = hasAnyAncestor(hasTestTag("category_detail_interval"))

        ui.onNodeWithText("Spent in July").assertExists()
        ui.onNode(hasText("Jul 1–10") and interval).assertExists()
        tag("category_detail_spent").assertContentDescriptionEquals("$10.00")
        detailRow("today").assertExists()
        ui.onNode(hasText("Today, Food"), useUnmergedTree = true).assertExists()
        tag("transaction_content_tomorrow").assertDoesNotExist()

        ui.runOnIdle { today = today.plusDays(1) }
        ui.onNode(hasText("Jul 1–11") and interval).assertExists()
        tag("category_detail_spent").assertContentDescriptionEquals("$17.00")
        detailRow("tomorrow").assertExists()
        ui.onNode(hasText("Yesterday, Food"), useUnmergedTree = true).assertExists()
    }

    @Test fun activityFollowsMidnightWhileAPeriodFilterStaysOpen() {
        val rows = listOf(expense("august", LocalDate.of(2026, 8, 1), 700), expense("july", LocalDate.of(2026, 7, 31), 1_000))
        var today by mutableStateOf(LocalDate.of(2026, 7, 31))
        ui.setContent {
            FlowMoneyTheme {
                TabScreen(
                    MainUiState(isLoading = false, day = ReportingDay(today, ZoneId.systemDefault()), sortedTransactions = rows),
                    DashboardTab.Activity,
                )
            }
        }
        tag("transaction_filter_toggle").performClick()
        tag("transaction_filter_month").performScrollTo().performClick()
        tag("transaction_filter_show").performClick()
        tag("transaction_content_july").assertExists()
        tag("transaction_content_august").assertDoesNotExist()
        ui.onNodeWithText("Today").assertExists()

        ui.runOnIdle { today = today.plusDays(1) }
        tag("transaction_content_august").assertExists()
        tag("transaction_content_july").assertDoesNotExist()
        tag("transaction_filter_summary").assertTextEquals("1 found, $7.00 spent")
        ui.onNodeWithText("Today").assertExists()
    }

    @Test fun activityRegroupsWhenTheTimeZoneChanges() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        val late = LocalDateTime.of(2026, 7, 10, 23, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        launchApp(expense("late", LocalDate.of(2026, 7, 10), 1_000).copy(occurredAtEpochMillis = late))
        tag("tab_activity").performClick()
        tag("transaction_where_filter").performTextInput("Invented")
        tag("transaction_day_header_2026-07-10").assertExists()
        ui.onNode(hasText("Food, 11:30 PM"), useUnmergedTree = true).assertExists()

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        ui.runOnIdle { viewModel.refreshDate() }
        ui.waitUntil(5_000) { ui.onAllNodes(hasTestTag("transaction_day_header_2026-07-11")).fetchSemanticsNodes().isNotEmpty() }
        tag("transaction_day_header_2026-07-10").assertDoesNotExist()
        ui.onNode(hasText("Food, 12:30 PM"), useUnmergedTree = true).assertExists()
    }

    private fun launchApp(vararg rows: Transaction) {
        val database = FlowMoneyDatabase.get(context)
        runBlocking { database.transactionDao().upsertAll(rows.map { it.toEntity() }) }
        viewModel =
            ViewModelProvider(
                store,
                MainViewModel.Factory(
                    TransactionRepository(database.transactionDao()),
                    SimpleFinSyncRepository(context),
                    database.simpleFinDao().observeAccounts(),
                    budgetDao = database.budgetDao(),
                ),
            )[MainViewModel::class.java]
        viewModel.reportInitializationComplete()
        ui.setContent {
            FlowMoneyTheme { FlowMoneyApp(viewModel, transactionWidgetRefresh = {}, coldStartSimpleFinSync = { null }) }
        }
        ui.waitUntil(8_000) { ui.onAllNodes(hasTestTag("hero_amount")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tag(name: String) = ui.onNodeWithTag(name)

    private fun insight(name: String) = ui.revealAboveDock("insights_list", hasTestTag(name)).let { tag(name) }

    private fun detailRow(id: String) =
        tag("category_detail_list").performScrollToNode(hasTestTag("transaction_content_$id")).let { tag("transaction_content_$id") }

    private fun expense(
        id: String,
        date: LocalDate,
        cents: Int,
        category: String = "Food",
    ) = Transaction(
        id = id,
        occurredAtEpochMillis = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        merchant = "Invented $id",
        category = category,
        note = "",
        cents = -cents,
    )
}

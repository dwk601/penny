package com.dwk.flowmoney

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class Phase5FinancialLegibilityUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun compactLargeTextKeepsOverviewAmountsExactAndContained() {
        val today = LocalDate.of(2026, 7, 10)
        val spending = transaction(id = "overview", cents = -123_456_789).copy(
            occurredAtEpochMillis = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )
        setScreen(
            tab = DashboardTab.Home,
            state = MainUiState(
                isLoading = false,
                sortedTransactions = listOf(spending),
                budget = BudgetAnalytics.snapshot(
                    limits = listOf(BudgetLimitEntity(BudgetScope.OVERALL, "", 987_654_321)),
                    transactions = listOf(spending),
                    earliestEpochMillis = null,
                    today = today,
                ),
            ),
        )

        composeRule.onNodeWithTag("hero_amount").assertContentDescriptionEquals("\$8,641,975.32")
        listOf("\$1,234,567.89 spent", "of \$9,876,543.21").forEach { amount ->
            assertTextContained(amount, "overview_list")
        }
    }

    @Test
    fun compactLargeTextKeepsSignedTransactionAmountExactAndContained() {
        val transaction = transaction(
            id = "long-amount",
            cents = -1_234_567_890,
            merchant = "A merchant name that is allowed to yield before the amount",
        )
        setScreen(
            tab = DashboardTab.Activity,
            state = MainUiState(isLoading = false, sortedTransactions = listOf(transaction)),
        )

        assertTextContained("-\$12,345,678.90", "transaction_content_long-amount")
    }

    @Test
    fun compactLargeTextKeepsFourInsightLegendAmountsExactAndContained() {
        val totals = listOf(
            CategoryTotal(CategoryKey.Named("Automotive Maintenance and Emergency Repairs"), 1_234_567_890),
            CategoryTotal(CategoryKey.Named("Housing"), 987_654_321),
            CategoryTotal(CategoryKey.Named("Travel"), 765_432_109),
            CategoryTotal(CategoryKey.Named("Food"), 543_210_987),
        )
        setScreen(
            tab = DashboardTab.Insights,
            state = MainUiState(
                isLoading = false,
                metrics = DashboardMetrics(totals.sumOf { it.cents }, 0, totals.size),
                dailySpending = listOf(DailySpend(LocalDate.of(2026, 7, 10), totals.sumOf { it.cents })),
                categoryTotals = totals,
            ),
        )

        listOf(
            "\$12,345,678.90" to "insight_category_automotivemaintenanceandemergencyrepairs",
            "\$9,876,543.21" to "insight_category_housing",
            "\$7,654,321.09" to "insight_category_travel",
            "\$5,432,109.87" to "insight_category_food",
        ).forEach { (amount, itemTag) -> assertTextContained(amount, itemTag) }
    }

    @Test fun expandedInsightLegendAmountsHaveNoTextOverflow() {
        val totals = listOf(
            CategoryTotal(CategoryKey.Named("Food"), 123_456_789), CategoryTotal(CategoryKey.Named("Housing"), 98_765_432),
            CategoryTotal(CategoryKey.Named("Travel"), 76_543_210), CategoryTotal(CategoryKey.Named("Bills"), 54_321_098),
            CategoryTotal(CategoryKey.Named("Other"), 12_345_678), CategoryTotal(CategoryKey.Named("Coffee"), 1_234_567),
        )
        setScreen(DashboardTab.Insights, MainUiState(isLoading = false, metrics = DashboardMetrics(totals.sumOf { it.cents }, 0, totals.size), dailySpending = listOf(DailySpend(LocalDate.of(2026, 7, 10), totals.sumOf { it.cents })), categoryTotals = totals))
        composeRule.onNodeWithTag("insight_categories_expand").performScrollTo().performClick()
        totals.forEach { total ->
            val tag = "insight_category_${total.category.label.lowercase()}"
            val amount = MoneyFormatter.formatUsd(total.cents)
            assertTextContained(amount, tag)
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNode(hasText(amount) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertFalse("$amount overflow: ${layouts.single()}", layouts.single().hasVisualOverflow)
            assertFalse(layouts.single().isLineEllipsized(0))
        }
    }

    private fun setScreen(tab: DashboardTab, state: MainUiState) {
        composeRule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.Companion.ForcedSize(DpSize(360.dp, 800.dp)),
            ) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.FontScale(1.5f)) {
                    FlowMoneyTheme {
                        TabScreen(
                            uiState = state,
                            selectedTab = tab,
                            onChartRangeModeSelected = {},
                            onSelectedMonthChange = {},
                            onEdit = {},
                            onViewAllTransactions = {},
                            onDelete = {},
                            onAddTransaction = {},
                            onData = {},
                            modifier = Modifier,
                        )
                    }
                }
            }
        }
    }

    private fun assertTextContained(text: String, parentTag: String) {
        val textNode = composeRule.onNode(
            hasText(text) and hasAnyAncestor(hasTestTag(parentTag)),
            useUnmergedTree = true,
        )
            .performScrollTo()
            .assertIsDisplayed()
        val parent = composeRule.onNodeWithTag(parentTag, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val child = textNode.fetchSemanticsNode().boundsInRoot
        assertContained(text, child, parentTag, parent)
    }

    private fun assertContained(text: String, child: Rect, parentTag: String, parent: Rect) {
        assertTrue(
            "$text bounds=$child escaped $parentTag bounds=$parent",
            child.left >= parent.left && child.top >= parent.top &&
                child.right <= parent.right && child.bottom <= parent.bottom,
        )
    }

    private fun transaction(
        id: String,
        cents: Int,
        merchant: String = "Merchant",
    ) = Transaction(
        id = id,
        occurredAtEpochMillis = 1L,
        merchant = merchant,
        category = "Other",
        note = "Secondary text that may yield",
        cents = cents,
    )
}

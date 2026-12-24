package com.dwk.flowmoney

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class InsightsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loadingDoesNotShowEmptyOrInsightContent() {
        setScreen(uiState = MainUiState(isLoading = true))

        composeRule.onNodeWithTag("app_loading_state").assertIsDisplayed()
        composeRule.onNodeWithText("Loading your spending").assertIsDisplayed()
        composeRule.onNodeWithTag("spending_timeline_chart").assertDoesNotExist()
    }

    @Test
    fun historicalMonthIsNamedWithoutClaimingThisMonth() {
        setScreen(uiState = reportingState())

        composeRule.onNodeWithText("Spent in July").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_total_amount").assertContentDescriptionEquals("\$17.50")
        composeRule.onNodeWithText("No earlier month to compare").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_comparison_bars").assertDoesNotExist()
    }

    @Test
    fun monthComparisonSetsSpendingIncomeAndNetAgainstTheWholePriorMonth() {
        val rows =
            listOf(
                transaction("now", DAY, -1_250),
                transaction("pay", DAY, 5_000),
                transaction("before", DAY.minusMonths(1), -2_000),
            )
        setScreen(uiState = MainUiState(isLoading = false, day = REPORTING_DAY, sortedTransactions = rows, selectedMonth = YearMonth.of(2026, 7)))

        composeRule.onNodeWithText("\$7.50 less than June").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_comparison_bars").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_income").assert(hasText("\$50.00"))
        composeRule.onNodeWithTag("insights_net").assert(hasText("+\$37.50"))
    }

    @Test
    fun emptyMonthShowsAddActionInsteadOfFigures() {
        var addCount = 0
        setScreen(
            uiState = MainUiState(isLoading = false, day = REPORTING_DAY, selectedMonth = YearMonth.of(2026, 7)),
            onAddTransaction = { addCount++ },
        )

        composeRule.onNodeWithText("No data for July").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_empty_add").performClick()
        composeRule.onNodeWithTag("spending_timeline_chart").assertDoesNotExist()
        composeRule.onNodeWithTag("insights_total_amount").assertDoesNotExist()
        assertEquals(1, addCount)
    }

    @Test
    fun uncategorizedSpendingInTheRangeLinksToReview() {
        var reviewClicks = 0
        setScreen(
            uiState = reportingState().copy(pendingReviewSummary = UnreviewedSpendingSummary(spentCents = 1_250, transactionCount = 2)),
            onReview = { reviewClicks++ },
        )

        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("insights_pending_review_action"))
        composeRule.onNodeWithText("\$12.50 has no category").assertIsDisplayed()
        composeRule.onNodeWithText("2 in this range, counted as Uncategorized.").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_pending_review_action").performClick()
        composeRule.runOnIdle { assertEquals(1, reviewClicks) }
    }

    @Test fun undoSnackbarDoesNotCoverLastInsightsReviewAction() {
        var show: () -> Unit = {}
        val state = populatedState().copy(pendingReviewSummary = UnreviewedSpendingSummary(1250, 1))
        composeRule.setContent {
            val host = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            show = { scope.launch { host.showSnackbar("Deleted", actionLabel = "Undo", duration = SnackbarDuration.Indefinite) } }
            FlowMoneyTheme {
                AdaptiveFlowMoneyShell(selectedTab = DashboardTab.Insights, snackbarHostState = host, onTabSelected = {}, onAddTransaction = {}, modifier = Modifier.fillMaxSize()) { padding ->
                    TabScreen(uiState = state, selectedTab = DashboardTab.Insights, onChartRangeModeSelected = {}, onSelectedMonthChange = {}, onEdit = {}, onViewAllTransactions = {}, onDelete = {}, onAddTransaction = {}, onData = {}, modifier = Modifier.fillMaxSize().padding(padding))
                }
            }
        }
        composeRule.runOnIdle { show() }
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("insights_pending_review_action"))
        val action = composeRule.onNodeWithTag("insights_pending_review_action").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val snack = composeRule.onNodeWithTag("app_snackbar_host").fetchSemanticsNode().boundsInRoot
        assertTrue("last action $action covered by snackbar $snack", action.bottom <= snack.top + 1f)
    }

    @Test fun everyCategoryReconcilesAndOpensItsDetail() {
        val categories = listOf("Food", "Housing", "Travel", "Other", "Bills", "Coffee")
        val rows =
            categories.mapIndexed { index, category -> transaction("cat-$index", DAY, -(600 - index * 100), category) } +
                transaction("unreviewed", DAY, -50, "Food").copy(source = "simplefin") +
                transaction("transfer", DAY, -9000, "Food").copy(flowKind = FlowKind.TRANSFER)
        var opened: Triple<CategoryKey, YearMonth, ChartRangeMode?>? = null
        setScreen(
            uiState = MainUiState(isLoading = false, day = REPORTING_DAY, sortedTransactions = rows, selectedMonth = YearMonth.of(2026, 7)),
            onOpenCategory = { key, month, range -> opened = Triple(key, month, range) },
        )

        composeRule.onNodeWithTag("insights_total_amount").assertContentDescriptionEquals("\$21.50")
        composeRule.onNodeWithText("Transfers are not counted as spending or income.").assertExists()
        val amounts = categories.mapIndexed { index, category -> category.lowercase() to "\$${6 - index}.00" } + ("uncategorized" to "\$0.50")
        val edges = amounts.map { (tag, amount) ->
            composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("insight_category_$tag"))
            composeRule.onNode(hasText(amount) and hasAnyAncestor(hasTestTag("insight_category_$tag")), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.right
        }
        assertTrue("amount columns must align", edges.max() - edges.min() <= 1f)
        composeRule.onNodeWithText("2%", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("insight_category_uncategorized").performClick()
        composeRule.runOnIdle { assertEquals(Triple(CategoryKey.Uncategorized, YearMonth.of(2026, 7), null), opened) }
    }

    @Test fun bucketDrilldownNarrowsByCategoryAndResetsWithTheRange() {
        val rows =
            listOf(
                transaction("lunch", DAY, -1_250),
                transaction("trip", DAY, -500, "Travel").copy(
                    source = "simplefin",
                    reviewedAtEpochMillis = 1,
                    transactedAtEpochMillis = millis(DAY) - 2 * 86_400_000L,
                    recurringInterval = RecurrenceInterval.Monthly,
                ),
            )
        var state by mutableStateOf(populatedState().copy(sortedTransactions = rows, rangeTransactions = rows, dailySpending = monthDailySpending(DAY to 1_750L)))
        composeRule.setContent {
            FlowMoneyTheme { TabScreen(uiState = state, selectedTab = DashboardTab.Insights) }
        }
        val list = composeRule.onNodeWithTag("insights_list")
        list.performScrollToNode(hasTestTag(SELECTED_BUCKET))
        composeRule.onNodeWithTag(SELECTED_BUCKET).performClick()
        list.performScrollToNode(hasTestTag("insight_transaction_trip"))
        composeRule.onNode(hasText("Jul 8, posted Jul 10", substring = true) and hasAnyAncestor(hasTestTag("insight_transaction_trip")), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("transaction_repeat_trip", useUnmergedTree = true).assertExists()
        list.performScrollToNode(hasTestTag("insight_bucket_category_travel"))
        composeRule.onNodeWithTag("insight_bucket_category_travel").performClick().assertIsSelected()
        composeRule.onNodeWithText("Jul 8–14, Travel").assertExists()
        composeRule.onNodeWithTag("insight_transaction_lunch").assertDoesNotExist()
        list.performScrollToNode(hasTestTag("insight_transaction_trip"))
        composeRule.onNodeWithTag("insight_transaction_trip").assertIsDisplayed()
        composeRule.runOnIdle { state = state.copy(dateRange = RANGE.copy(label = "Changed range")) }
        composeRule.onNodeWithTag("insight_transaction_trip").assertDoesNotExist()
    }

    @Test fun pastMonthsAreReachableFromChipsAndTheMonthSheet() {
        val selected = mutableListOf<YearMonth>()
        val months = (1..7).map { YearMonth.of(2026, it) } + YearMonth.of(2024, 3)
        composeRule.setContent {
            FlowMoneyTheme {
                TabScreen(
                    uiState = populatedState().copy(availableMonths = months),
                    selectedTab = DashboardTab.Insights,
                    onSelectedMonthChange = { selected += it },
                )
            }
        }
        composeRule.onNodeWithTag("month_chip_2026_07").assertIsSelected()
        composeRule.onNodeWithTag("month_chip_2026_02").assertDoesNotExist()
        composeRule.onNodeWithTag("month_chip_2026_06").performClick()
        composeRule.onNodeWithTag("insights_choose_month").performClick()
        composeRule.onNodeWithTag("sheet_month_chip_2024_03").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf(YearMonth.of(2026, 6), YearMonth.of(2024, 3)), selected) }
    }

    @Test
    fun insightTextOptionsExposeSelectionAndChartSummary() {
        setScreen(uiState = populatedState())

        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("spending_comparison"))
        composeRule
            .onNodeWithContentDescription("1 transaction. Cumulative spending through Jul 31: \$12.50. No comparison history.")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag(SELECTED_BUCKET))
        composeRule
            .onNodeWithContentDescription("Spending timeline for July 2026. Total \$12.50. Peak \$12.50.")
            .assertExists()
        composeRule
            .onNodeWithTag(SELECTED_BUCKET)
            .performClick()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected"))
        composeRule
            .onNodeWithTag(OTHER_BUCKET)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected"))
    }

    @Test fun chartBarContrastAgainstLightBackground() = assertChartContrast(false)
    @Test fun chartBarContrastAgainstDarkBackground() = assertChartContrast(true)

    private fun assertChartContrast(dark: Boolean) {
        var background = Color.Unspecified
        var outline = Color.Unspecified
        var primary = Color.Unspecified
        val state = populatedState().copy(metrics = DashboardMetrics(1950, 0, 2), dailySpending = monthDailySpending(DAY to 1250L, LocalDate.of(2026, 7, 20) to 700L))
        composeRule.setContent {
            FlowMoneyTheme(darkTheme = dark) {
                background = MaterialTheme.colorScheme.background
                outline = MaterialTheme.colorScheme.outline
                primary = MaterialTheme.colorScheme.primary
                Surface(color = background) {
                    TabScreen(uiState = state, selectedTab = DashboardTab.Insights, onChartRangeModeSelected = {}, onSelectedMonthChange = {}, onEdit = {}, onViewAllTransactions = {}, onDelete = {}, onAddTransaction = {}, onData = {})
                }
            }
        }
        assertTrue("outline token contrast", financeContrastRatio(outline, background) >= 3f)
        assertTrue("primary token contrast", financeContrastRatio(primary, background) >= 3f)
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("spending_timeline_chart"))
        composeRule.onNodeWithTag(SELECTED_BUCKET).performClick()
        val chart = composeRule.onNodeWithTag("spending_timeline_chart")
        val chartBounds = chart.fetchSemanticsNode().boundsInRoot
        val selected = composeRule.onNodeWithTag(SELECTED_BUCKET).fetchSemanticsNode().boundsInRoot
        val unselected = composeRule.onNodeWithTag(OTHER_BUCKET).fetchSemanticsNode().boundsInRoot
        val pixels = chart.captureToImage().toPixelMap()
        val selectedX = ((selected.left + selected.right) / 2 - chartBounds.left).toInt()
        val unselectedX = ((unselected.left + unselected.right) / 2 - chartBounds.left).toInt()
        val bottomY = (pixels.height * 0.85f).toInt()
        val actualBackground = pixels[unselectedX, (pixels.height * 0.1f).toInt()]
        val selectedPixel = pixels[selectedX, bottomY]
        val unselectedPixel = pixels[unselectedX, bottomY]
        assertTrue("selected pixels dark=$dark $selectedPixel / $actualBackground", financeContrastRatio(selectedPixel, actualBackground) >= 3f)
        assertTrue("unselected pixels dark=$dark $unselectedPixel / $actualBackground", financeContrastRatio(unselectedPixel, actualBackground) >= 3f)
    }

    @Test
    fun tappingABarSelectsThatBucket() {
        setScreen(uiState = populatedState())

        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag(OTHER_BUCKET))
        composeRule.onNodeWithTag(OTHER_BUCKET).performClick()

        composeRule
            .onNodeWithTag(OTHER_BUCKET)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected"))
        composeRule
            .onNodeWithTag(SELECTED_BUCKET)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected"))
    }

    @Test
    fun verticalSwipeOverTimelineScrollsInsightsWithoutScrubbingSelection() {
        setScreen(uiState = scrollingState())
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag(SELECTED_BUCKET))
        composeRule.onNodeWithTag(SELECTED_BUCKET).performClick()
        val chart = composeRule.onNodeWithTag("spending_timeline_chart")
        val topBeforeSwipe = chart.fetchSemanticsNode().boundsInRoot.top

        chart.performTouchInput { swipeUp() }

        assertTrue("Insights list should scroll from a swipe over the chart", chart.fetchSemanticsNode().boundsInRoot.top < topBeforeSwipe)
        composeRule
            .onNodeWithTag(SELECTED_BUCKET)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected"))
        composeRule
            .onNodeWithTag(OTHER_BUCKET)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected"))
    }

    @Test
    fun selectedInsightTransactionOpensEditor() {
        var edited: Transaction? = null
        setScreen(
            uiState = populatedState(),
            onEdit = { edited = it },
        )

        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag(SELECTED_BUCKET))
        composeRule.onNodeWithTag(SELECTED_BUCKET).performClick()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("insight_transaction_tx-food"))
        composeRule.onNodeWithTag("insight_transaction_tx-food").performClick()

        assertEquals("tx-food", edited?.id)
    }

    @Test
    fun drillDownExcludesSameDayTransfersAndGroupsUnreviewedNormalSpendingAsUncategorized() {
        setScreen(uiState = reportingState())
        val list = composeRule.onNodeWithTag("insights_list")

        list.performScrollToNode(hasTestTag(SELECTED_BUCKET))
        composeRule.onNodeWithTag(SELECTED_BUCKET).performClick()
        list.performScrollToNode(hasTestTag("insight_transaction_tx-food"))
        list.performScrollToNode(hasTestTag("insight_transaction_tx-unreviewed"))
        composeRule.onNodeWithTag("insight_transaction_tx-transfer").assertDoesNotExist()

        list.performScrollToNode(hasTestTag("insight_bucket_category_uncategorized"))
        composeRule.onNodeWithTag("insight_bucket_category_uncategorized").performClick()
        composeRule.onNodeWithText("Jul 8–14, Uncategorized").assertExists()
        list.performScrollToNode(hasTestTag("insight_transaction_tx-unreviewed"))
        composeRule.onNodeWithTag("insight_transaction_tx-food").assertDoesNotExist()
        composeRule.onNodeWithTag("insight_transaction_tx-transfer").assertDoesNotExist()
    }

    @Test fun insightsDisclosesExcludedTransfers() {
        setScreen(uiState = reportingState())
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("insights_transfer_note"))
        composeRule.onNodeWithText("Transfers are not counted as spending or income.").assertIsDisplayed()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("insights_total_caption"))
        composeRule.onNodeWithText("Transfers excluded", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("insights_list").performScrollToNode(hasTestTag("spending_comparison"))
        composeRule.onNodeWithContentDescription("2 transactions, transfers excluded. Cumulative spending", substring = true).assertIsDisplayed()
    }

    @Test fun activityKeepsTransfersVisibleAndOutOfTotals() {
        setScreen(uiState = reportingState(), selectedTab = DashboardTab.Activity)
        composeRule.onNodeWithTag("transaction_filter_summary").assertTextEquals("2 transactions, \$17.50 spent, 1 transfer not counted")
        composeRule.onNodeWithTag("transaction_day_spent_$DAY").assert(hasText("\$17.50 spent"))
        composeRule.onNodeWithTag("transactions_list").performScrollToNode(hasTestTag("transaction_content_tx-transfer"))
        composeRule.onNodeWithTag("transaction_content_tx-transfer")
            .assert(hasContentDescription("Account transfer, transfer out \$20.00", substring = true))
    }

    private fun setScreen(
        uiState: MainUiState,
        selectedTab: DashboardTab = DashboardTab.Insights,
        onEdit: (Transaction) -> Unit = {},
        onAddTransaction: () -> Unit = {},
        onReview: () -> Unit = {},
        onOpenCategory: (CategoryKey, YearMonth, ChartRangeMode?) -> Unit = { _, _, _ -> },
    ) {
        composeRule.setContent {
            FlowMoneyTheme {
              Surface(color = MaterialTheme.colorScheme.background) {
                TabScreen(
                    uiState = uiState,
                    selectedTab = selectedTab,
                    onChartRangeModeSelected = {},
                    onSelectedMonthChange = {},
                    onEdit = onEdit,
                    onViewAllTransactions = {},
                    onDelete = {},
                    onAddTransaction = onAddTransaction,
                    onData = {},
                    modifier = Modifier.fillMaxSize(),
                    onReview = onReview,
                    onOpenCategory = onOpenCategory,
                )
              }
            }
        }
    }

    private fun millis(date: LocalDate): Long = date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun transaction(id: String, date: LocalDate, cents: Int, category: String = "Food") =
        Transaction(id = id, occurredAtEpochMillis = millis(date), merchant = id, category = category, note = "", cents = cents)

    private fun populatedState(): MainUiState {
        val transaction =
            Transaction(
                id = "tx-food",
                occurredAtEpochMillis = DAY.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                merchant = "Lunch",
                category = "Food",
                note = "",
                cents = -1_250,
            )
        return MainUiState(
            isLoading = false,
            day = REPORTING_DAY,
            sortedTransactions = listOf(transaction),
            rangeTransactions = listOf(transaction),
            metrics = DashboardMetrics(spentCents = 1_250, incomeCents = 0, transactionCount = 1),
            dateRange = RANGE,
            chartRangeMode = ChartRangeMode.Month,
            selectedMonth = YearMonth.of(2026, 7),
            availableMonths = listOf(YearMonth.of(2026, 7)),
            dailySpending = monthDailySpending(DAY to 1_250L),
        )
    }

    private fun reportingState(): MainUiState {
        val occurredAt = DAY.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val transactions =
            listOf(
                Transaction(
                    id = "tx-food",
                    occurredAtEpochMillis = occurredAt,
                    merchant = "Lunch",
                    category = "Food",
                    note = "",
                    cents = -1_250,
                    source = "simplefin",
                    reviewedAtEpochMillis = 1,
                ),
                Transaction(
                    id = "tx-unreviewed",
                    occurredAtEpochMillis = occurredAt,
                    merchant = "Pending trip",
                    category = "Travel",
                    note = "",
                    cents = -500,
                    source = "simplefin",
                ),
                Transaction(
                    id = "tx-transfer",
                    occurredAtEpochMillis = occurredAt,
                    merchant = "Account transfer",
                    category = "Food",
                    note = "",
                    cents = -2_000,
                    source = "simplefin",
                    flowKind = FlowKind.TRANSFER,
                ),
            )
        return MainUiState(
            isLoading = false,
            day = REPORTING_DAY,
            sortedTransactions = transactions,
            rangeTransactions = transactions,
            metrics = DashboardAnalytics.metrics(transactions),
            dateRange = RANGE,
            chartRangeMode = ChartRangeMode.Month,
            selectedMonth = YearMonth.of(2026, 7),
            availableMonths = listOf(YearMonth.of(2026, 7)),
            dailySpending = monthDailySpending(DAY to 1_750L),
            pendingReviewSummary = DashboardAnalytics.unreviewedSpendingSummary(transactions),
        )
    }

    private fun scrollingState(): MainUiState {
        val transactions =
            List(30) { index ->
                Transaction(
                    id = "tx-$index",
                    occurredAtEpochMillis = DAY.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    merchant = "Lunch $index",
                    category = "Food",
                    note = "",
                    cents = -100,
                )
            }
        return MainUiState(
            isLoading = false,
            day = REPORTING_DAY,
            sortedTransactions = transactions,
            rangeTransactions = transactions,
            metrics = DashboardMetrics(spentCents = 3_000, incomeCents = 0, transactionCount = transactions.size),
            dateRange = RANGE,
            chartRangeMode = ChartRangeMode.Month,
            selectedMonth = YearMonth.of(2026, 7),
            availableMonths = listOf(YearMonth.of(2026, 7)),
            dailySpending = monthDailySpending(DAY to 3_000L),
        )
    }

    /**
     * Month mode charts a full day-per-day list for the range, exactly like
     * [DashboardAnalytics.dailySpending] builds it, so [DashboardAnalytics.spendBuckets] chunks it
     * into the same weeks production shows.
     */
    private fun monthDailySpending(vararg spend: Pair<LocalDate, Long>): List<DailySpend> {
        val byDate = spend.toMap()
        return generateSequence(RANGE.startInclusive) { date ->
            date.plusDays(1).takeIf { it.isBefore(RANGE.endExclusive) }
        }.map { date -> DailySpend(date, byDate[date] ?: 0L) }.toList()
    }

    private companion object {
        val DAY: LocalDate = LocalDate.of(2026, 7, 10)

        /** A later month of the same year, so that July is over and shown without its year. */
        val REPORTING_DAY = ReportingDay(LocalDate.of(2026, 9, 15), java.time.ZoneId.systemDefault())
        val RANGE =
            DashboardDateRange(
                startInclusive = LocalDate.of(2026, 7, 1),
                endExclusive = LocalDate.of(2026, 8, 1),
                label = "July 2026",
            )

        /** July 10 falls in the Jul 8-14 chunk of a month-mode timeline. */
        const val SELECTED_BUCKET = "insight_bucket_2026-07-08"
        const val OTHER_BUCKET = "insight_bucket_2026-07-15"
    }
}

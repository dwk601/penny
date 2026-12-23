package com.dwk.flowmoney

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import java.time.YearMonth

/** Renders one tab from a [MainUiState], for tests that drive a screen without the app around it. */
@Composable
internal fun TabScreen(
    uiState: MainUiState,
    selectedTab: DashboardTab,
    onChartRangeModeSelected: (ChartRangeMode) -> Unit = {},
    onSelectedMonthChange: (YearMonth) -> Unit = {},
    onEdit: (Transaction) -> Unit = {},
    onViewAllTransactions: () -> Unit = {},
    onDelete: (Transaction) -> Unit = {},
    onAddTransaction: (() -> Unit)? = null,
    onData: () -> Unit = {},
    modifier: Modifier = Modifier,
    onReview: () -> Unit = {},
    onOpenCategory: (CategoryKey, YearMonth, ChartRangeMode?) -> Unit = { _, _, _ -> },
) {
    var filter by rememberSaveable(stateSaver = TransactionFilter.Saver) { mutableStateOf(TransactionFilter()) }
    if (uiState.isLoading) {
        LoadingState(modifier)
        return
    }
    when (selectedTab) {
        DashboardTab.Home ->
            HomeScreen(
                HomeState(
                    day = uiState.day,
                    overview = uiState.overview,
                    budget = uiState.budget,
                    simpleFin = uiState.simpleFin,
                    syncHealth = syncHealthUiState(uiState.simpleFin, null, System.currentTimeMillis()),
                    syncBusy = false,
                ),
                HomeActions(
                    openSettings = onData,
                    openReview = onReview,
                    addTransaction = onAddTransaction,
                    openActivity = { onViewAllTransactions() },
                    editTransaction = onEdit,
                    deleteTransaction = onDelete,
                ),
                modifier = modifier,
            )
        DashboardTab.Activity ->
            ActivityScreen(
                ActivityState(
                    uiState.sortedTransactions,
                    uiState.simpleFin.accounts,
                    filter,
                    uiState.overview.suggestions,
                    remember(uiState.sortedTransactions, uiState.day) { ActivityIndex(uiState.sortedTransactions, uiState.day) },
                ),
                ActivityActions({ filter = it }, onEdit, onDelete, onAddTransaction, onData),
                modifier = modifier,
            )
        DashboardTab.Budgets -> BudgetsScreen(BudgetsState(uiState.budget), BudgetsActions(), modifier = modifier)
        DashboardTab.Insights ->
            InsightsScreen(
                InsightsState(
                    day = uiState.day,
                    transactions = uiState.sortedTransactions,
                    rangeTransactions = uiState.rangeTransactions,
                    metrics = uiState.metrics,
                    dailySpending = uiState.dailySpending,
                    rangeCategories = uiState.rangeCategories,
                    dateRange = uiState.dateRange,
                    chartRangeMode = uiState.chartRangeMode,
                    selectedMonth = uiState.selectedMonth,
                    availableMonths = uiState.availableMonths,
                    overview = uiState.overview,
                    pendingReviewSummary = uiState.pendingReviewSummary,
                ),
                InsightsActions(
                    selectRange = onChartRangeModeSelected,
                    selectMonth = onSelectedMonthChange,
                    editTransaction = onEdit,
                    addTransaction = onAddTransaction,
                    openReview = onReview,
                    openCategory = onOpenCategory,
                ),
                modifier = modifier,
            )
    }
}

/** Scrolls [list] until [node] is visible and not behind the dock, as a person would before tapping it. */
internal fun SemanticsNodeInteractionsProvider.revealAboveDock(
    list: String,
    node: SemanticsMatcher,
) {
    onNodeWithTag(list).performScrollToNode(node)
    val dock = onAllNodesWithTag("compact_navigation").fetchSemanticsNodes().singleOrNull() ?: return
    val shown = onAllNodes(node).fetchSemanticsNodes().first()
    val covered = shown.positionInRoot.y + shown.size.height - dock.boundsInRoot.top
    if (covered > 0f) onNodeWithTag(list).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, covered + shown.size.height) }
}

/** Home's title row with its sync status, derived as the app derives it. */
@Composable
internal fun SyncHeader(
    onData: () -> Unit,
    simpleFin: SimpleFinUiState = SimpleFinUiState(),
    operation: DataOperation? = null,
    syncHealthNowEpochMillis: Long = System.currentTimeMillis(),
    onManualSync: () -> Unit = {},
) {
    HomeHeader(
        title = "July",
        syncHealth = syncHealthUiState(simpleFin, operation, syncHealthNowEpochMillis),
        syncEnabled = operation == null,
        onSync = onManualSync,
        onSettings = onData,
    )
}

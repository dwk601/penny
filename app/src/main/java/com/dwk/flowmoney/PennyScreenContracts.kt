package com.dwk.flowmoney

import java.time.Clock
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/*
 * What each screen reads and what it can ask the app to do. Screens own their presentation and
 * transient UI state; persistence, snackbars, undo and navigation stay in FlowMoneyApp.
 */

internal data class HomeState(
    val day: ReportingDay,
    val overview: OverviewSnapshot,
    /** Always the current month. */
    val budget: BudgetSnapshot,
    val simpleFin: SimpleFinUiState,
    val syncHealth: SyncHealthUiState,
    /** A bank sync or another data operation is running. */
    val syncBusy: Boolean,
)

internal data class HomeActions(
    val openSettings: () -> Unit = {},
    val openReview: () -> Unit = {},
    val openActivity: (TransactionFilter) -> Unit = {},
    val openLimit: (BudgetTarget) -> Unit = {},
    val addTransaction: (() -> Unit)? = null,
    val editTransaction: (Transaction) -> Unit = {},
    val deleteTransaction: (Transaction) -> Unit = {},
    val retrySync: () -> Unit = {},
)

internal data class ActivityState(
    val transactions: List<Transaction>,
    val accounts: List<SimpleFinAccountEntity>,
    val filter: TransactionFilter,
    /** Proposed categories of unreviewed rows by transaction ID. */
    val suggestions: Map<String, String> = emptyMap(),
    /** Pass one that outlives the screen, so that opening it does not index the history again. */
    val index: ActivityIndex = ActivityIndex(transactions, ReportingDay.now()),
)

internal data class ActivityActions(
    val changeFilter: (TransactionFilter) -> Unit = {},
    val editTransaction: (Transaction) -> Unit = {},
    val deleteTransaction: (Transaction) -> Unit = {},
    val addTransaction: (() -> Unit)? = null,
    val openSettings: () -> Unit = {},
)

internal data class BudgetsState(
    val budget: BudgetSnapshot,
    /** Every expense category a limit can be set on, most used first. */
    val categories: List<String> = emptyList(),
)

internal data class BudgetsActions(
    val openLimit: (BudgetTarget) -> Unit = {},
    val openReview: () -> Unit = {},
)

/** The limit sheet, hosted above whichever screen asked for it. */
internal data class LimitState(
    val target: BudgetTarget,
    val budget: BudgetSnapshot,
    val busy: Boolean,
)

internal data class LimitActions(
    /** Saves or removes, closes the sheet and offers Undo. */
    val setLimit: (cents: Long) -> Unit = {},
    val removeLimit: () -> Unit = {},
    val openTransactions: () -> Unit = {},
    val dismiss: () -> Unit = {},
)

internal data class InsightsState(
    val day: ReportingDay,
    val transactions: List<Transaction>,
    val rangeTransactions: List<Transaction>,
    val metrics: DashboardMetrics,
    val dailySpending: List<DailySpend>,
    /** Spending by category over [dateRange], largest first. */
    val rangeCategories: List<CategoryTotal>,
    val dateRange: DashboardDateRange,
    val chartRangeMode: ChartRangeMode,
    val selectedMonth: YearMonth,
    val availableMonths: List<YearMonth>,
    val overview: OverviewSnapshot,
    val pendingReviewSummary: UnreviewedSpendingSummary,
)

internal data class InsightsActions(
    val selectRange: (ChartRangeMode) -> Unit = {},
    val selectMonth: (YearMonth) -> Unit = {},
    val editTransaction: (Transaction) -> Unit = {},
    val addTransaction: (() -> Unit)? = null,
    val openReview: () -> Unit = {},
    /** Opens the category in the month, or over the range that ends with it. */
    val openCategory: (CategoryKey, YearMonth, ChartRangeMode?) -> Unit = { _, _, _ -> },
)

internal data class CategoryDetailState(
    val day: ReportingDay,
    val category: CategoryKey,
    val month: YearMonth,
    /** Null for the month alone. */
    val range: ChartRangeMode?,
    /** All transactions, newest first. */
    val transactions: List<Transaction>,
    val budget: BudgetSnapshot,
    /** Proposed categories of unreviewed rows by transaction ID. */
    val suggestions: Map<String, String> = emptyMap(),
)

internal data class CategoryDetailActions(
    val back: () -> Unit = {},
    val editTransaction: (Transaction) -> Unit = {},
    val deleteTransaction: (Transaction) -> Unit = {},
    val openReview: () -> Unit = {},
    val openLimit: (BudgetTarget) -> Unit = {},
)

internal data class ReviewState(
    val day: ReportingDay,
    /** Newest first. */
    val queue: List<Transaction>,
    /** Learned or provider categories by transaction ID; absent when there is no real suggestion. */
    val suggestions: Map<String, String>,
    val history: TransactionSuggestionHistory,
    val busy: Boolean,
)

internal data class ReviewActions(
    val back: () -> Unit = {},
    val editTransaction: (Transaction) -> Unit = {},
    val categorize: (Transaction, category: String, useForFuture: Boolean) -> Unit = { _, _, _ -> },
    val bulkCategorize: (ids: List<String>, category: String) -> Unit = { _, _ -> },
    val acceptAsOther: (ids: List<String>) -> Unit = {},
    /** Accepts each ID's own category as one change with one Undo; rejects all if any row changed. */
    val acceptSuggestions: (suggestionsById: Map<String, SeenSuggestion>) -> Unit = {},
    val openBudgets: () -> Unit = {},
    val openHome: () -> Unit = {},
)

internal data class EditorState(
    /** Null for a new entry. */
    val transaction: Transaction?,
    /** Reads the live draft, which can be newer than this state while the user types. */
    val draft: () -> EditorDraft,
    val history: TransactionSuggestionHistory,
    val busy: Boolean,
    /** A save or delete that failed while the editor covers the app. */
    val failure: String? = null,
)

internal data class EditorActions(
    /** Applies the update to the draft as it is by then, so that quick edits never undo each other. */
    val changeDraft: ((EditorDraft) -> EditorDraft) -> Unit = {},
    val save: (Transaction) -> Unit = {},
    val saveWithFutureRule: (Transaction) -> Unit = {},
    val delete: (() -> Unit)? = null,
    /** Closes the editor, asking first if the draft is dirty. */
    val dismiss: () -> Unit = {},
)

internal data class SettingsState(
    val simpleFin: SimpleFinUiState,
    val operation: DataOperation?,
    /** Null while loading. */
    val merchantRules: List<MerchantRuleEntity>?,
    val rangeResetPending: Boolean,
    val resetDaysRecountRequest: Int,
    val resetDaysReselectRequest: Int,
    val resetDaysClock: Clock,
    val resetDaysZoneId: ZoneId,
    val themeMode: PennyThemeMode,
    val hideWidgetAmounts: Boolean,
    val canAddWidget: Boolean,
    val gemini: GeminiSettingsState,
)

internal data class SettingsActions(
    val back: () -> Unit = {},
    val openSetup: () -> Unit = {},
    val connect: (setupToken: String) -> Unit = {},
    val retryConnection: () -> Unit = {},
    val cancelPendingConnection: () -> Unit = {},
    val disconnect: () -> Unit = {},
    val syncNow: () -> Unit = {},
    val changeSyncsPerDay: (Int) -> Unit = {},
    val changeSyncTime: (LocalTime?) -> Unit = {},
    val deleteMerchantRule: (normalizedKey: String) -> Unit = {},
    val countResetDays: suspend (PennyLocalDateRange, ZoneId) -> TransactionRangeCount = { _, _ ->
        TransactionRangeCount(transactionCount = 0, tombstoneCount = 0)
    },
    val resetDays: (PennyLocalDateRange, ZoneId, TransactionRangeCount) -> Unit = { _, _, _ -> },
    val importCsv: () -> Unit = {},
    val exportCsv: () -> Unit = {},
    val chooseTheme: (PennyThemeMode) -> Unit = {},
    val setHideWidgetAmounts: (Boolean) -> Unit = {},
    val addWidget: () -> Unit = {},
    val gemini: GeminiCardActions = GeminiCardActions(),
)

internal data class GeminiCardActions(
    val saveKey: (String) -> Unit = {},
    val removeKey: () -> Unit = {},
    val loadModels: () -> Unit = {},
    /** Persists the model only if a test request succeeds. */
    val selectModel: (GeminiModel) -> Unit = {},
    val switchBack: (GeminiModel) -> Unit = {},
)

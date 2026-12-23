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
    val selectedMonth: YearMonth,
    val availableMonths: List<YearMonth>,
    val overview: OverviewSnapshot,
    /** Always the current month. */
    val budget: BudgetSnapshot,
    val simpleFin: SimpleFinUiState,
    val syncHealth: SyncHealthUiState,
    /** A bank sync or another data operation is running. */
    val syncBusy: Boolean,
    /** A transaction write is running; review controls should be disabled. */
    val busy: Boolean,
)

internal data class HomeActions(
    val openSettings: () -> Unit = {},
    val openReview: () -> Unit = {},
    val openActivity: (TransactionFilter) -> Unit = {},
    val openBudgets: () -> Unit = {},
    val openCategory: (CategoryKey, YearMonth) -> Unit = { _, _ -> },
    val openLimit: (BudgetTarget) -> Unit = {},
    val addTransaction: (() -> Unit)? = null,
    val editTransaction: (Transaction) -> Unit = {},
    val deleteTransaction: (Transaction) -> Unit = {},
    /** Offers a timed Undo. */
    val acceptSuggestion: (Transaction, String) -> Unit = { _, _ -> },
    val selectMonth: (YearMonth) -> Unit = {},
    val retrySync: () -> Unit = {},
)

internal data class ActivityState(
    val transactions: List<Transaction>,
    val accounts: List<SimpleFinAccountEntity>,
    val filter: TransactionFilter,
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
)

internal data class BudgetsActions(
    val openLimit: (BudgetTarget) -> Unit = {},
    val openCategory: (CategoryKey, YearMonth) -> Unit = { _, _ -> },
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
    val transactions: List<Transaction>,
    val rangeTransactions: List<Transaction>,
    val metrics: DashboardMetrics,
    val dailySpending: List<DailySpend>,
    val categoryTotals: List<CategoryTotal>,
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
    val openCategory: (CategoryKey, YearMonth) -> Unit = { _, _ -> },
    val openActivity: (TransactionFilter) -> Unit = {},
)

internal data class CategoryDetailState(
    val category: CategoryKey,
    val month: YearMonth,
    /** All transactions, newest first. */
    val transactions: List<Transaction>,
    val budget: BudgetSnapshot,
)

internal data class CategoryDetailActions(
    val back: () -> Unit = {},
    val editTransaction: (Transaction) -> Unit = {},
    val deleteTransaction: (Transaction) -> Unit = {},
    val openReview: () -> Unit = {},
    val openLimit: (BudgetTarget) -> Unit = {},
)

internal data class ReviewState(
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
    /** Accepts each ID's own category as one change with one Undo. */
    val acceptSuggestions: (categoriesById: Map<String, String>) -> Unit = {},
    val openBudgets: () -> Unit = {},
    val openHome: () -> Unit = {},
)

internal data class EditorState(
    /** Null for a new entry. */
    val transaction: Transaction?,
    val draft: EditorDraft,
    val history: TransactionSuggestionHistory,
    val dirty: Boolean,
    val busy: Boolean,
)

internal data class EditorActions(
    val changeDraft: (EditorDraft) -> Unit = {},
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
    val gemini: GeminiCardState,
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

internal data class GeminiCardState(
    /** Null while the key store is being read. */
    val keySaved: Boolean? = null,
    val status: GeminiRunStatus = GeminiRunStatus(),
    val selectedModel: String? = null,
    val previousModel: String? = null,
    val models: List<String> = emptyList(),
    val loadingModels: Boolean = false,
    val testingModel: String? = null,
    val modelError: String? = null,
)

internal data class GeminiCardActions(
    val saveKey: (String) -> Unit = {},
    val clearKey: () -> Unit = {},
    val refreshModels: () -> Unit = {},
    /** Tests the model and persists it only if the test succeeds; also used to switch back. */
    val selectModel: (String) -> Unit = {},
)

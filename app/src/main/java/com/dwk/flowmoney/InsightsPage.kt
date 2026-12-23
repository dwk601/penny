package com.dwk.flowmoney

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val CollapsedCategoryCount = 4

internal fun collapsedInsightCategories(totals: List<CategoryTotal>, keepUncategorized: Boolean): List<CategoryTotal> {
    val first = totals.take(CollapsedCategoryCount)
    val uncategorized = totals.firstOrNull { it.category == CategoryKey.Uncategorized }
    return if (keepUncategorized && uncategorized != null && uncategorized !in first) {
        first.take(CollapsedCategoryCount - 1) + uncategorized
    } else {
        first
    }
}

@Composable
internal fun InsightsScreen(
    state: InsightsState,
    actions: InsightsActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    InsightsPage(
        metrics = state.metrics,
        dailySpending = state.dailySpending,
        categoryTotals = state.categoryTotals,
        rangeTransactions = state.rangeTransactions,
        dateRange = state.dateRange,
        chartRangeMode = state.chartRangeMode,
        selectedMonth = state.selectedMonth,
        availableMonths = state.availableMonths,
        onChartRangeModeSelected = actions.selectRange,
        onSelectedMonthChange = actions.selectMonth,
        onEdit = actions.editTransaction,
        onAddTransaction = actions.addTransaction,
        pendingReviewSummary = state.pendingReviewSummary,
        onReview = actions.openReview,
        modifier = modifier.padding(contentPadding),
    )
}

@Composable
internal fun InsightsPage(
    metrics: DashboardMetrics,
    dailySpending: List<DailySpend>,
    categoryTotals: List<CategoryTotal>,
    rangeTransactions: List<Transaction>,
    dateRange: DashboardDateRange,
    chartRangeMode: ChartRangeMode,
    selectedMonth: YearMonth,
    availableMonths: List<YearMonth>,
    onChartRangeModeSelected: (ChartRangeMode) -> Unit,
    onSelectedMonthChange: (YearMonth) -> Unit,
    onEdit: (Transaction) -> Unit,
    onAddTransaction: (() -> Unit)?,
    pendingReviewSummary: UnreviewedSpendingSummary,
    onReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedBucketKey by remember { mutableStateOf<String?>(null) }
    var selectedCategory by remember { mutableStateOf<CategoryKey?>(null) }
    var categoriesExpanded by remember(dateRange, chartRangeMode, selectedBucketKey) { mutableStateOf(false) }
    val buckets =
        remember(dailySpending, chartRangeMode, dateRange) {
            DashboardAnalytics.spendBuckets(dailySpending, chartRangeMode, dateRange)
        }
    val totalSpentCents = metrics.spentCents

    val selectedBucket =
        remember(buckets, selectedBucketKey) {
            selectedBucketKey?.let { key -> buckets.firstOrNull { it.key == key } }
        }
    val bucketTransactions =
        remember(rangeTransactions, selectedBucket) {
            val bucket = selectedBucket ?: return@remember emptyList()
            rangeTransactions.filter {
                it.reportingSpendingCategory() != null &&
                    !it.localDate().isBefore(bucket.startInclusive) &&
                    it.localDate().isBefore(bucket.endExclusive)
            }
        }
    val visibleCategoryTotals =
        remember(selectedBucket, bucketTransactions, categoryTotals) {
            if (selectedBucket == null) {
                categoryTotals
            } else {
                DashboardAnalytics.categoryTotals(bucketTransactions, limit = Int.MAX_VALUE)
            }
        }
    val visibleTotalSpentCents = selectedBucket?.cents ?: totalSpentCents

    val keepUncategorized = pendingReviewSummary.transactionCount > 0
    LaunchedEffect(buckets, visibleCategoryTotals, categoriesExpanded, keepUncategorized) {
        if (selectedBucketKey != null && buckets.none { it.key == selectedBucketKey }) selectedBucketKey = null
        val available = if (categoriesExpanded) visibleCategoryTotals else collapsedInsightCategories(visibleCategoryTotals, keepUncategorized)
        if (selectedCategory != null && available.none { it.category == selectedCategory }) {
            selectedCategory = null
        }
    }

    val selectedCategoryTotal =
        remember(visibleCategoryTotals, selectedCategory) {
            selectedCategory?.let { category -> visibleCategoryTotals.firstOrNull { it.category == category } }
        }
    val selectedTransactions =
        remember(rangeTransactions, selectedBucket, selectedCategoryTotal, bucketTransactions) {
            when {
                selectedBucket != null && selectedCategoryTotal != null -> {
                    bucketTransactions.filter {
                        it.reportingSpendingCategory() == selectedCategoryTotal.category
                    }
                }

                selectedBucket != null -> bucketTransactions

                selectedCategoryTotal != null -> {
                    rangeTransactions.filter {
                        it.reportingSpendingCategory() == selectedCategoryTotal.category
                    }
                }

                else -> {
                    emptyList()
                }
            }
        }
    val amountWidth = rememberTransactionAmountWidth(selectedTransactions)
    val insightTitle =
        selectedCategoryTotal?.let { category ->
            "${category.category.label} spending" + (selectedBucket?.let { " · ${it.label}" } ?: "")
        } ?: selectedBucket?.label
    val insightAmount =
        selectedCategoryTotal?.let { MoneyFormatter.formatUsd(it.cents) }
            ?: selectedBucket?.let { MoneyFormatter.formatUsd(it.cents) }

    BoxWithConstraints(modifier = modifier) {
        val margin = (maxWidth * .0445f).coerceIn(14.dp, 21.dp)
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .testTag("insights_list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = margin, vertical = 8.dp),
        ) {
            item {
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), shadowElevation = 1.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        InsightsHeroSummary(totalCents = totalSpentCents, range = dateRange, dayCount = dailySpending.size, hasTransfers = metrics.transferCents > 0)
                        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Income ${MoneyFormatter.formatUsd(metrics.incomeCents)}", style = MaterialTheme.typography.labelLarge)
                            Text("Net ${formatNet(metrics.netCents)}", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            item {
                DateRangeControls(
                    mode = chartRangeMode,
                    selectedMonth = selectedMonth,
                    dateRange = dateRange,
                    availableMonths = availableMonths,
                    onModeSelected = onChartRangeModeSelected,
                    onSelectedMonthChange = onSelectedMonthChange,
                    showRangeLabel = false,
                )
            }
            if (categoryTotals.isEmpty()) {
                item { InsightsEmptyState(onAddTransaction = onAddTransaction) }
            } else {
                item {
                    SpendingBucketsChart(
                        buckets = buckets,
                        selectedKey = selectedBucketKey,
                        onSelect = { bucket ->
                            selectedBucketKey = if (selectedBucketKey == bucket.key) null else bucket.key
                        },
                        range = dateRange,
                    )
                }
                item {
                    CategoryRankList(
                        totals = visibleCategoryTotals,
                        totalSpentCents = visibleTotalSpentCents,
                        selectedCategory = selectedCategory,
                        expanded = categoriesExpanded,
                        keepUncategorized = keepUncategorized,
                        onExpandedChange = { categoriesExpanded = it },
                        onSelect = { category ->
                            selectedCategory = if (selectedCategory == category) null else category
                        },
                    )
                }
                if (insightTitle != null && insightAmount != null) {
                    item {
                        InsightsSelectionHeader(
                            title = insightTitle,
                            amount = insightAmount,
                            isEmpty = selectedTransactions.isEmpty(),
                        )
                    }
                    items(selectedTransactions, key = { "insight_${it.id}" }) { transaction ->
                        TransactionRow(
                            transaction = transaction,
                            onClick = { onEdit(transaction) },
                            modifier = Modifier.testTag("insight_transaction_${transaction.id}"),
                            showDate = true,
                            amountWidth = amountWidth,
                        )
                    }
                }
            }
            if (pendingReviewSummary.transactionCount > 0) {
                item { PendingReviewInsightsCard(summary = pendingReviewSummary, onReview = onReview) }
            }
        }
    }
}

@Composable
private fun PendingReviewInsightsCard(
    summary: UnreviewedSpendingSummary,
    onReview: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().testTag("insights_pending_review_card")) {
        val noun = if (summary.transactionCount == 1) "correction" else "corrections"
        Text("${summary.transactionCount} optional $noun · ${MoneyFormatter.formatUsd(summary.spentCents)} · included under Uncategorized", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("insights_pending_review_note"))
        TextButton(onClick = onReview, modifier = Modifier.heightIn(min = 50.dp).testTag("insights_pending_review_action")) { Text("Check & correct") }
    }
}

@Composable
private fun InsightsEmptyState(onAddTransaction: (() -> Unit)?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("No spending in this range", fontWeight = FontWeight.SemiBold)
            Text(
                "Add an expense to see your timeline and categories.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (onAddTransaction != null) Button(
                onClick = onAddTransaction,
                colors = ButtonDefaults.buttonColors(),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.testTag("insights_empty_add"),
            ) { Text("Add transaction") }
        }
    }
}

@Composable
private fun DateRangeControls(
    mode: ChartRangeMode,
    selectedMonth: YearMonth,
    dateRange: DashboardDateRange,
    availableMonths: List<YearMonth>,
    onModeSelected: (ChartRangeMode) -> Unit,
    onSelectedMonthChange: (YearMonth) -> Unit,
    showRangeLabel: Boolean = true,
) {
    var monthPickerExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(mode) {
        if (mode == ChartRangeMode.Week) {
            monthPickerExpanded = false
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("date_range_controls"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (showRangeLabel) {
                Text(dateRange.label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            FlowRow(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.extraLarge).padding(3.dp).selectableGroup().testTag("range_mode_group"), maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.2f) 2 else 4) {
                ChartRangeMode.entries.forEach { option ->
                    val selected = option == mode
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                        .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) {
                            monthPickerExpanded = option != ChartRangeMode.Week && (option != mode || !monthPickerExpanded)
                            onModeSelected(option)
                        }.testTag("range_${option.name.lowercase(Locale.US)}"), contentAlignment = Alignment.Center) {
                        Text(option.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = mode != ChartRangeMode.Week && monthPickerExpanded,
            enter =
                fadeIn(
                    tween(
                        durationMillis = PennyMotion.DurationShort,
                        easing = PennyMotion.StandardDecelerateEasing,
                    ),
                ) +
                    expandVertically(
                        tween(
                            durationMillis = PennyMotion.DurationMedium,
                            easing = PennyMotion.StandardEasing,
                        ),
                    ),
            exit =
                fadeOut(
                    tween(
                        durationMillis = PennyMotion.DurationShort,
                        easing = PennyMotion.StandardAccelerateEasing,
                    ),
                ) +
                    shrinkVertically(
                        tween(
                            durationMillis = PennyMotion.DurationMedium,
                            easing = PennyMotion.StandardEasing,
                        ),
                    ),
        ) {
            MonthYearPicker(
                selectedMonth = selectedMonth,
                availableMonths = availableMonths,
                onSelectedMonthChange = { month ->
                    onSelectedMonthChange(month)
                    monthPickerExpanded = false
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthYearPicker(
    selectedMonth: YearMonth,
    availableMonths: List<YearMonth>,
    onSelectedMonthChange: (YearMonth) -> Unit,
) {
    val pickerMonths = remember(availableMonths) { availableMonths.toSet() }
    val availableYears =
        remember(availableMonths) {
            availableMonths.map { it.year }.distinct().sortedDescending()
        }
    var visibleYear by rememberSaveable { mutableStateOf(selectedMonth.year) }
    LaunchedEffect(selectedMonth, availableYears) {
        visibleYear =
            when {
                selectedMonth.year in availableYears -> selectedMonth.year
                visibleYear in availableYears -> visibleYear
                else -> availableYears.first()
            }
    }
    val olderYear =
        remember(visibleYear, availableYears) {
            availableYears.filter { it < visibleYear }.maxOrNull()
        }
    val newerYear =
        remember(visibleYear, availableYears) {
            availableYears.filter { it > visibleYear }.minOrNull()
        }
    val visibleMonths =
        remember(visibleYear, pickerMonths) {
            pickerMonths.filter { it.year == visibleYear }.sortedBy { it.monthValue }
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("month_year_picker"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PickerNavButton(
                text = "<",
                contentDescription = "Previous year",
                enabled = olderYear != null,
                onClick = { olderYear?.let { visibleYear = it } },
                modifier = Modifier.testTag("month_year_previous"),
            )
            Text(
                text = visibleYear.toString(),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            )
            PickerNavButton(
                text = ">",
                contentDescription = "Next year",
                enabled = newerYear != null,
                onClick = { newerYear?.let { visibleYear = it } },
                modifier = Modifier.testTag("month_year_next"),
            )
        }
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            visibleMonths.forEach { option ->
                MonthChip(
                    month = option,
                    selected = selectedMonth == option,
                    onClick = { onSelectedMonthChange(option) },
                )
            }
        }
    }
}

@Composable
private fun MonthChip(
    month: YearMonth,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.large)
                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .testTag("month_chip_${month.year}_${month.monthValue.toString().padStart(2, '0')}")
                .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = month.format(MonthLabelFormatter),
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun PickerNavButton(
    text: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clip(MaterialTheme.shapes.large)
                .background(if (enabled) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color =
                if (enabled) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(
                        alpha = 0.35f,
                    )
                },
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InsightsHeroSummary(
    totalCents: Long,
    range: DashboardDateRange,
    dayCount: Int,
    hasTransfers: Boolean,
) {
    val averageCents = if (dayCount <= 0) 0L else totalCents / dayCount
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = "Spent", style = MaterialTheme.typography.titleMedium)
        Text(
            text = MoneyFormatter.formatUsd(totalCents),
            style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.testTag("insights_total_amount"),
        )
        Text(
            text = "${range.label} · avg ${MoneyFormatter.formatUsd(averageCents)}/day" +
                if (hasTransfers) " · Transfers excluded" else "",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("insights_total_caption"),
        )
    }
}

/** Seven 48 dp cells fit at 360 dp. On narrower windows start at the latest bucket. */
@Composable
private fun SpendingBucketsChart(
    buckets: List<SpendBucket>,
    selectedKey: String?,
    onSelect: (SpendBucket) -> Unit,
    range: DashboardDateRange,
) {
    val total = remember(buckets) { buckets.sumOf { it.cents } }
    val peak = remember(buckets) { buckets.maxOfOrNull { it.cents } ?: 0L }
    val selectionColor = LocalFinanceColors.current.expense
    val unselectedColor = MaterialTheme.colorScheme.outline
    val chartSummary =
        buildString {
            append("Spending timeline for ${range.label}. Total ${MoneyFormatter.formatUsd(total)}. ")
            append("Peak ${MoneyFormatter.formatUsd(peak)}.")
        }
    val firstIndex = 0
    val lastIndex = buckets.lastIndex
    val middleIndex = if (buckets.isEmpty()) 0 else buckets.size / 2

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("When you spent", fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(86.dp)
                    .semantics { contentDescription = chartSummary }
                    .testTag("spending_timeline_chart"),
        ) {
            val chartWidth = maxOf(maxWidth, (buckets.size * 48).dp)
            Row(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .horizontalScroll(rememberScrollState(), reverseScrolling = true)
                        .width(chartWidth)
                        .selectableGroup(),
            ) {
                buckets.forEach { bucket ->
                    val selected = selectedKey == bucket.key
                    val amount = MoneyFormatter.formatUsd(bucket.cents)
                    val fraction =
                        when {
                            bucket.cents <= 0L || peak <= 0L -> 0f
                            else -> (bucket.cents.toFloat() / peak.toFloat()).coerceIn(0f, 1f)
                        }
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("insight_bucket_${bucket.key}")
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(bucket) },
                                ).semantics(mergeDescendants = true) {
                                    contentDescription = "${bucket.label}, $amount"
                                    stateDescription = if (selected) "Selected" else "Not selected"
                                },
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 2.dp)
                                    .fillMaxWidth()
                                    .then(
                                        if (bucket.cents <= 0L) {
                                            Modifier.height(2.dp)
                                        } else {
                                            Modifier.fillMaxHeight(fraction)
                                        },
                                    ).clip(MaterialTheme.shapes.extraSmall)
                                    .background(if (selected) selectionColor else unselectedColor),
                        )
                    }
                }
            }
        }
        if (buckets.isNotEmpty() && LocalDensity.current.fontScale >= 1.3f) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(buckets.first().startInclusive.format(ShortDateFormatter), style = MaterialTheme.typography.labelSmall)
                Text(buckets.last().endExclusive.minusDays(1).format(ShortDateFormatter), style = MaterialTheme.typography.labelSmall)
            }
        } else if (buckets.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                buckets.forEachIndexed { index, bucket ->
                    val showLabel =
                        index == firstIndex ||
                            index == lastIndex ||
                            (index == middleIndex && middleIndex != firstIndex && middleIndex != lastIndex)
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        if (showLabel) {
                            Text(
                                text = bucket.label,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRankList(
    totals: List<CategoryTotal>,
    totalSpentCents: Long,
    selectedCategory: CategoryKey?,
    expanded: Boolean,
    keepUncategorized: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (CategoryKey) -> Unit,
) {
    val amountStyle = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val chartColors =
        listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.secondary,
            LocalFinanceColors.current.expense,
        )
    val collapsed = remember(totals, keepUncategorized) { collapsedInsightCategories(totals, keepUncategorized) }
    val shown = if (expanded) totals else collapsed
    val omitted = remember(totals, collapsed) { totals.filterNot { it in collapsed } }
    val amountWidth = remember(totals, amountStyle, measurer, density) {
        totals.maxOfOrNull { measurer.measure(MoneyFormatter.formatUsd(it.cents), style = amountStyle, softWrap = false).size.width } ?: 0
    }
    val percentStyle = MaterialTheme.typography.labelSmall
    val percentWidth = remember(percentStyle, measurer, density) {
        listOf("100%", "<1%").maxOf { measurer.measure(it, style = percentStyle, softWrap = false).size.width }
    }
    val chartSummary = shown.joinToString(prefix = "Top categories. ", separator = ". ") { "${it.category.label} ${MoneyFormatter.formatUsd(it.cents)}" } +
        if (!expanded && omitted.isNotEmpty()) ". ${omitted.size} more" else ""

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = chartSummary }
                .testTag("category_breakdown_chart"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Top categories", fontWeight = FontWeight.SemiBold)
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            shown.forEachIndexed { index, entry ->
                val selected = selectedCategory == entry.category
                val amount = MoneyFormatter.formatUsd(entry.cents)
                val fraction =
                    if (totalSpentCents <= 0L) {
                        0f
                    } else {
                        (entry.cents.toFloat() / totalSpentCents.toFloat()).coerceIn(0f, 1f)
                    }
                val sharePercent =
                    if (totalSpentCents <= 0L) {
                        0
                    } else {
                        ((entry.cents * 100.0) / totalSpentCents).roundToInt()
                    }
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                } else {
                                    Color.Transparent
                                },
                            ).testTag("insight_category_${entry.category.label.toCategoryChipTagSuffix()}")
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onSelect(entry.category) },
                            ).semantics(mergeDescendants = true) {
                                contentDescription = "${entry.category.label}, $amount"
                                stateDescription = if (selected) "Selected" else "Not selected"
                            }.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = entry.category.label,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = amount,
                            style = amountStyle,
                            modifier = Modifier.width(with(density) { amountWidth.toDp() } + 2.dp),
                            textAlign = TextAlign.End,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (entry.cents > 0 && totalSpentCents > 0 && entry.cents.toDouble() * 100 < totalSpentCents) "<1%" else "$sharePercent%",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = percentStyle,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(with(density) { percentWidth.toDp() } + 2.dp),
                        )
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(fraction)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(chartColors[index % chartColors.size]),
                        )
                    }
                }
            }
        }
        if (omitted.isNotEmpty()) {
            val label = if (expanded) "Show less" else {
                val noun = if (omitted.size == 1) "category" else "categories"
                "${omitted.size} more $noun · ${MoneyFormatter.formatUsd(omitted.sumOf { it.cents })}"
            }
            TextButton(onClick = { onExpandedChange(!expanded) }, modifier = Modifier.testTag("insight_categories_expand").semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) { Text(label) }
        }
    }
}

@Composable
private fun InsightsSelectionHeader(
    title: String,
    amount: String,
    isEmpty: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                amount,
                color = LocalFinanceColors.current.expense,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            )
        }
        if (isEmpty) {
            Text(
                "No matching expense transactions.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
internal fun TransactionsHeader(
    metrics: DashboardMetrics,
    hasTransfers: Boolean,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Transactions",
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "Spent ${MoneyFormatter.formatUsd(metrics.spentCents)} · ${metrics.transactionCount} ${if (metrics.transactionCount == 1) "transaction" else "transactions"}" +
                if (hasTransfers) " · Transfers excluded" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val MonthLabelFormatter = DateTimeFormatter.ofPattern("MMM", Locale.US)

package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val RecentMonthCount = 5

@Composable
internal fun InsightsScreen(
    state: InsightsState,
    actions: InsightsActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val month = state.selectedMonth
    val today = LocalDate.now()
    val categoryTotals =
        remember(state.transactions, month, today) {
            DashboardAnalytics.categoryTotals(
                state.transactions.filter { it.localDate().let { date -> YearMonth.from(date) == month && date <= today } },
                limit = Int.MAX_VALUE,
            )
        }
    var bucketKey by remember(state.dateRange, state.chartRangeMode) { mutableStateOf<String?>(null) }
    var bucketCategory by remember(bucketKey) { mutableStateOf<CategoryKey?>(null) }
    val buckets =
        remember(state.dailySpending, state.chartRangeMode, state.dateRange) {
            DashboardAnalytics.spendBuckets(state.dailySpending, state.chartRangeMode, state.dateRange)
        }
    val bucket = buckets.firstOrNull { it.key == bucketKey }
    val bucketRows =
        remember(state.rangeTransactions, bucket) {
            if (bucket == null) {
                emptyList()
            } else {
                state.rangeTransactions.filter {
                    it.reportingSpendingCategory() != null &&
                        it.localDate() >= bucket.startInclusive &&
                        it.localDate() < bucket.endExclusive
                }
            }
        }
    val shownRows = bucketRows.filter { bucketCategory == null || it.reportingSpendingCategory() == bucketCategory }
    val amountWidth = rememberTransactionAmountWidth(shownRows)

    Box(modifier = modifier.padding(contentPadding)) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = 632.dp)
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .testTag("insights_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item { PennyPageTitle("Insights") }
            item { MonthSelector(month, state.availableMonths, actions.selectMonth) }
            monthReport(state, actions, categoryTotals, today)
            if (state.transactions.isNotEmpty()) {
                if (state.overview.spentCents > 0 || state.overview.previous.isNotEmpty()) {
                    item { PennySectionHeader("Day by day") }
                    item { ComparisonChart(state.overview, month) }
                }
                item { PennySectionHeader("Over time") }
                item { RangeSummary(state, actions.selectRange) }
                if (buckets.isNotEmpty()) {
                    item {
                        SpendingBucketsChart(
                            buckets = buckets,
                            selectedKey = bucketKey,
                            onSelect = { bucketKey = if (bucketKey == it.key) null else it.key },
                            range = state.dateRange,
                        )
                    }
                }
                if (bucket != null) {
                    item { BucketSelection(bucket, bucketRows, bucketCategory) { bucketCategory = it } }
                    itemsIndexed(shownRows, key = { _, row -> "insight_${row.id}" }) { index, transaction ->
                        TransactionRow(
                            transaction = transaction,
                            amountWidth = amountWidth,
                            onClick = { actions.editTransaction(transaction) },
                            modifier =
                                Modifier
                                    .pennyGroupedRow(index == 0, index == shownRows.lastIndex)
                                    .testTag("insight_transaction_${transaction.id}"),
                            showDate = true,
                            badge = true,
                        )
                    }
                }
                val pending = state.pendingReviewSummary
                if (pending.transactionCount > 0) {
                    item {
                        PennyStrip(
                            title = "${MoneyFormatter.formatUsd(pending.spentCents)} has no category",
                            supporting = "${pending.transactionCount} in this range, counted as Uncategorized.",
                            onClick = actions.openReview,
                            modifier = Modifier.padding(top = 16.dp),
                            testTag = "insights_pending_review_action",
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.monthReport(
    state: InsightsState,
    actions: InsightsActions,
    categoryTotals: List<CategoryTotal>,
    today: LocalDate,
) {
    val month = state.selectedMonth
    val overview = state.overview
    val name = month.format(if (month.year == today.year) MonthNameFormatter else MonthYearFormatter)
    if (overview.spentCents == 0L && overview.incomeCents == 0L) {
        item {
            PennyEmptyState(
                PennyIcons.Insights,
                "No data for $name",
                "Add a transaction, or pick another month.",
            ) {
                actions.addTransaction?.let { add ->
                    PennyButton(
                        "Add transaction",
                        add,
                        style = PennyButtonStyle.Primary,
                        icon = PennyIcons.Add,
                        testTag = "insights_empty_add",
                    )
                }
            }
        }
        return
    }
    item { MonthSpending(overview, month, name, today) }
    item { IncomeNetPair(overview.incomeCents, overview.netCents) }
    if (overview.hasTransfers) {
        item {
            Text(
                "Transfers are not counted as spending or income.",
                Modifier.padding(start = 4.dp, top = 8.dp).testTag("insights_transfer_note"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    if (categoryTotals.isNotEmpty()) {
        item { PennySectionHeader("By category") }
        itemsIndexed(categoryTotals, key = { _, total -> "category_${total.category}" }) { index, total ->
            CategoryShareRow(
                total = total,
                spentCents = overview.spentCents,
                first = index == 0,
                last = index == categoryTotals.lastIndex,
                onClick = { actions.openCategory(total.category, month) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthSelector(
    selected: YearMonth,
    availableMonths: List<YearMonth>,
    onSelect: (YearMonth) -> Unit,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val months =
        remember(availableMonths, selected) {
            val recent = availableMonths.sortedDescending().take(RecentMonthCount)
            (if (selected in recent) recent else recent.take(RecentMonthCount - 1) + selected).sorted()
        }
    val thisYear = LocalDate.now().year
    val labels =
        months.map { month ->
            month.format(ShortMonthFormatter) + if (month.year == thisYear) "" else "\n${month.year}"
        }
    val tags = months.map { it.chipTag() }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pennyLargeText()) {
            FlowRow(
                Modifier.weight(1f).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                months.forEachIndexed { index, month ->
                    PennyChip(labels[index], { onSelect(month) }, selected = month == selected, testTag = tags[index])
                }
            }
        } else {
            PennySegmentedControl(
                options = labels,
                selectedIndex = months.indexOf(selected),
                onSelect = { onSelect(months[it]) },
                modifier = Modifier.weight(1f),
                testTag = "insights_months",
                optionTags = tags,
            )
        }
        PennyIconButton(
            PennyIcons.Calendar,
            "Choose month",
            { choosing = true },
            tonal = true,
            testTag = "insights_choose_month",
        )
    }
    if (choosing) {
        MonthSheet(
            selected = selected,
            availableMonths = availableMonths,
            onSelect = {
                choosing = false
                onSelect(it)
            },
            onDismiss = { choosing = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthSheet(
    selected: YearMonth,
    availableMonths: List<YearMonth>,
    onSelect: (YearMonth) -> Unit,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Choose month", testTag = "month_year_picker") {
        availableMonths.sortedDescending().groupBy { it.year }.forEach { (year, months) ->
            Text(
                year.toString(),
                Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall,
            )
            FlowRow(
                Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                months.sorted().forEach { month ->
                    PennyChip(
                        month.format(ShortMonthFormatter),
                        { onSelect(month) },
                        selected = month == selected,
                        testTag = "sheet_${month.chipTag()}",
                    )
                }
            }
        }
    }
}

private fun YearMonth.chipTag(): String = "month_chip_${year}_${monthValue.toString().padStart(2, '0')}"

@Composable
private fun MonthSpending(
    overview: OverviewSnapshot,
    month: YearMonth,
    name: String,
    today: LocalDate,
) {
    val spent = overview.spentCents
    val previous = overview.previous.lastOrNull()
    val previousLabel = DashboardAnalytics.comparisonLabel(month, today)
    val currentLabel =
        if (month == YearMonth.from(today)) "${month.format(ShortMonthFormatter)} 1–${today.dayOfMonth}" else name
    Column(Modifier.padding(top = 24.dp).testTag("insights_spending")) {
        Text("Spent in $name", style = MaterialTheme.typography.titleMedium, fontSize = 18.sp)
        PennyBigAmount(spent, Modifier.fillMaxWidth().padding(top = 4.dp), maxSize = 80.dp, testTag = "insights_total_amount")
        Text(
            text =
                when {
                    previous == null -> "No earlier month to compare"
                    spent == previous -> "Same as $previousLabel"
                    else ->
                        "${MoneyFormatter.formatUsd(abs(spent - previous))} " +
                            "${if (spent < previous) "less" else "more"} than $previousLabel"
                },
            modifier = Modifier.padding(top = 10.dp).testTag("insights_comparison"),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (previous != null) {
            val max = maxOf(spent, previous, 1L).toFloat()
            Column(
                Modifier.padding(top = 16.dp).testTag("insights_comparison_bars"),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                ComparisonBar(currentLabel, spent, spent / max, MaterialTheme.colorScheme.primaryContainer)
                ComparisonBar(previousLabel, previous, previous / max, MaterialTheme.colorScheme.surfaceContainerHigh)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComparisonBar(
    label: String,
    cents: Long,
    fraction: Float,
    fill: Color,
) {
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .drawBehind {
                    drawRoundRect(fill, size = Size(size.width * fraction, size.height), cornerRadius = CornerRadius(14.dp.toPx()))
                }.padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(MoneyFormatter.formatUsd(cents), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun IncomeNetPair(
    incomeCents: Long,
    netCents: Long,
) {
    val net = (if (netCents > 0) "+" else "") + MoneyFormatter.formatUsd(netCents)
    val outer = 24.dp
    val inner = 6.dp

    @Composable
    fun Metric(
        label: String,
        amount: String,
        shape: RoundedCornerShape,
        tag: String,
        modifier: Modifier,
    ) {
        Column(
            modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag(tag)
                .semantics(mergeDescendants = true) {},
        ) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(amount, style = if (amount.length > 11) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
        }
    }

    val top = Modifier.padding(top = 20.dp)
    if (pennyLargeText()) {
        Column(top, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Metric("Income", MoneyFormatter.formatUsd(incomeCents), RoundedCornerShape(outer, outer, inner, inner), "insights_income", Modifier.fillMaxWidth())
            Metric("Net", net, RoundedCornerShape(inner, inner, outer, outer), "insights_net", Modifier.fillMaxWidth())
        }
    } else {
        Row(top.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val half = Modifier.weight(1f).fillMaxHeight()
            Metric("Income", MoneyFormatter.formatUsd(incomeCents), RoundedCornerShape(outer, inner, inner, outer), "insights_income", half)
            Metric("Net", net, RoundedCornerShape(inner, outer, outer, inner), "insights_net", half)
        }
    }
}

@Composable
private fun CategoryShareRow(
    total: CategoryTotal,
    spentCents: Long,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val uncategorized = total.category == CategoryKey.Uncategorized
    val fraction = if (spentCents <= 0L) 0f else (total.cents.toDouble() / spentCents).toFloat()
    val percent = if (total.cents > 0 && fraction < 0.01f) "<1%" else "${(fraction * 100).roundToInt()}%"
    val amount = MoneyFormatter.formatUsd(total.cents)
    val large = pennyLargeText()
    val interactionSource = remember { MutableInteractionSource() }

    @Composable
    fun Figures(alignment: Alignment.Horizontal) {
        Column(horizontalAlignment = alignment) {
            Text(amount, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight(650))
            Text(percent, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Row(
        modifier =
            Modifier
                .padding(top = if (first) 0.dp else 3.dp)
                .fillMaxWidth()
                .testTag("insight_category_${total.category.label.toCategoryChipTagSuffix()}")
                .clip(pennyRowShape(interactionSource, first, last))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .clickable(interactionSource, ripple(), role = Role.Button, onClick = onClick)
                .heightIn(min = 68.dp)
                .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PennyIconBadge(
            icon = if (uncategorized) PennyIcons.Uncategorized else categoryIcon(total.category.label),
            tone = if (uncategorized) PennyBadgeTone.Review else PennyBadgeTone.Standard,
        )
        Column(Modifier.weight(1f)) {
            Text(
                total.category.label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight(620),
                maxLines = if (large) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            PennyShareBar(fraction, Modifier.padding(top = 8.dp))
            if (large) Figures(Alignment.Start)
        }
        if (!large) Figures(Alignment.End)
    }
}

/** Cumulative spending in [month] against the month before it. */
@Composable
private fun ComparisonChart(
    data: OverviewSnapshot,
    month: YearMonth,
) {
    val current = data.spending
    val previous = data.previous
    if (current.isEmpty()) return
    val last = current.size
    val previousName = month.minusMonths(1).format(ShortMonthFormatter)
    val summary =
        "Cumulative spending through ${month.format(ShortMonthFormatter)} $last: ${MoneyFormatter.formatUsd(current.last())}. " +
            (previous.lastOrNull()?.let { "Dashed line: $previousName ${previous.size}, ${MoneyFormatter.formatUsd(it)}." }
                ?: "No comparison history.")
    val line = MaterialTheme.colorScheme.primary
    val dashed = MaterialTheme.colorScheme.outline
    val drawing =
        Modifier.drawWithCache {
            val min = minOf(current.first(), previous.firstOrNull() ?: current.first())
            val span = (maxOf(current.last(), previous.lastOrNull() ?: 0L) - min).coerceAtLeast(1L)
            val inset = 6.dp.toPx()
            fun y(value: Long) = size.height - inset - (size.height - 2 * inset) * ((value - min).toFloat() / span)
            fun curve(series: List<Long>) =
                Path().apply {
                    moveTo(inset, y(series.first()))
                    if (series.size == 1) lineTo(size.width - inset, y(series.first()))
                    val dx = (size.width - 2 * inset) / series.lastIndex.coerceAtLeast(1)
                    for (i in 1..series.lastIndex) {
                        val mid = inset + dx * (i - .5f)
                        cubicTo(mid, y(series[i - 1]), mid, y(series[i]), inset + dx * i, y(series[i]))
                    }
                }
            val solid = curve(current)
            val prior = previous.takeIf { it.isNotEmpty() }?.let(::curve)
            val area =
                Path().apply {
                    addPath(solid)
                    lineTo(size.width - inset, size.height)
                    lineTo(inset, size.height)
                    close()
                }
            val fade = Brush.verticalGradient(listOf(line.copy(alpha = .23f), Color.Transparent))
            val dots = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            val end = Offset(size.width - inset, y(current.last()))
            onDrawBehind {
                drawPath(area, fade)
                prior?.let { drawPath(it, dashed, style = dots) }
                drawPath(solid, line, style = stroke)
                drawCircle(line, 4.dp.toPx(), end)
            }
        }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (previous.isNotEmpty()) {
            Text(
                "Solid: ${month.format(ShortMonthFormatter)}. Dashed: $previousName.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .then(drawing)
                .semantics { contentDescription = summary }
                .testTag("spending_comparison"),
        )
        val labels = minOf(if (pennyLargeText()) 3 else 5, last)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            repeat(labels) { i ->
                val day = 1 + (i.toFloat() * (last - 1) / maxOf(1, labels - 1)).roundToInt()
                Text(
                    text =
                        when {
                            day == last && month == YearMonth.now() -> "Today"
                            day == 1 -> "${month.format(ShortMonthFormatter)} 1"
                            else -> "$day"
                        },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RangeSummary(
    state: InsightsState,
    onSelectRange: (ChartRangeMode) -> Unit,
) {
    val modes = ChartRangeMode.entries
    val labels = modes.map { it.rangeLabel }
    val tags = modes.map { "range_${it.name.lowercase(Locale.US)}" }
    val metrics = state.metrics
    val days = state.dailySpending.size
    val average = if (days == 0) 0L else metrics.spentCents / days
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (pennyLargeText()) {
            FlowRow(
                Modifier.selectableGroup().testTag("range_mode_group"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                modes.forEachIndexed { index, mode ->
                    PennyChip(labels[index], { onSelectRange(mode) }, selected = mode == state.chartRangeMode, testTag = tags[index])
                }
            }
        } else {
            PennySegmentedControl(
                options = labels,
                selectedIndex = modes.indexOf(state.chartRangeMode),
                onSelect = { onSelectRange(modes[it]) },
                testTag = "range_mode_group",
                optionTags = tags,
            )
        }
        Text(
            "${state.dateRange.label}: ${MoneyFormatter.formatUsd(metrics.spentCents)} spent, ${MoneyFormatter.formatUsd(average)} a day" +
                if (metrics.transferCents > 0) ". Transfers excluded" else "",
            Modifier.padding(start = 4.dp, top = 8.dp).testTag("insights_total_caption"),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            "Income ${MoneyFormatter.formatUsd(metrics.incomeCents)}, net " +
                (if (metrics.netCents > 0) "+" else "") + MoneyFormatter.formatUsd(metrics.netCents),
            Modifier.padding(start = 4.dp).testTag("insights_range_net"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private val ChartRangeMode.rangeLabel: String
    get() =
        when (this) {
            ChartRangeMode.Week -> "7 days"
            ChartRangeMode.Month -> "1 month"
            ChartRangeMode.Quarter -> "3 months"
            ChartRangeMode.HalfYear -> "6 months"
        }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BucketSelection(
    bucket: SpendBucket,
    rows: List<Transaction>,
    selected: CategoryKey?,
    onSelect: (CategoryKey?) -> Unit,
) {
    val totals = remember(rows) { DashboardAnalytics.categoryTotals(rows, limit = Int.MAX_VALUE) }
    val shownCents = totals.firstOrNull { it.category == selected }?.cents ?: bucket.cents
    LaunchedEffect(totals, selected) {
        if (selected != null && totals.none { it.category == selected }) onSelect(null)
    }
    Column(Modifier.testTag("insights_bucket_selection")) {
        PennySectionHeader(
            title = bucket.label + (selected?.let { ", ${it.label}" } ?: ""),
            trailing = MoneyFormatter.formatUsd(shownCents),
        )
        if (totals.isEmpty()) {
            Text(
                "No spending in this period.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            FlowRow(
                Modifier.padding(bottom = 8.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                totals.forEach { total ->
                    PennyChip(
                        "${total.category.label} ${MoneyFormatter.formatUsd(total.cents)}",
                        { onSelect(total.category.takeIf { it != selected }) },
                        selected = total.category == selected,
                        testTag = "insight_bucket_category_${total.category.label.toCategoryChipTagSuffix()}",
                    )
                }
            }
        }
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
    val peak = remember(buckets) { buckets.maxOfOrNull { it.cents } ?: 0L }
    val selectedColor = MaterialTheme.colorScheme.primary
    val unselectedColor = MaterialTheme.colorScheme.outline
    val summary =
        "Spending timeline for ${range.label}. Total ${MoneyFormatter.formatUsd(buckets.sumOf { it.cents })}. " +
            "Peak ${MoneyFormatter.formatUsd(peak)}."
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(104.dp)
                .semantics { contentDescription = summary }
                .testTag("spending_timeline_chart"),
        ) {
            val chartWidth = maxOf(maxWidth, (buckets.size * 48).dp)
            Row(
                Modifier
                    .fillMaxSize()
                    .horizontalScroll(rememberScrollState(), reverseScrolling = true)
                    .width(chartWidth)
                    .selectableGroup(),
            ) {
                buckets.forEach { bucket ->
                    val selected = selectedKey == bucket.key
                    val amount = MoneyFormatter.formatUsd(bucket.cents)
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("insight_bucket_${bucket.key}")
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(bucket) })
                            .semantics(mergeDescendants = true) {
                                contentDescription = "${bucket.label}, $amount"
                                stateDescription = if (selected) "Selected" else "Not selected"
                            },
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 2.dp)
                                .fillMaxWidth()
                                .then(
                                    if (bucket.cents <= 0L || peak <= 0L) {
                                        Modifier.height(2.dp)
                                    } else {
                                        Modifier.fillMaxHeight((bucket.cents.toFloat() / peak).coerceIn(0f, 1f))
                                    },
                                ).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                                .background(if (selected) selectedColor else unselectedColor),
                        )
                    }
                }
            }
        }
        val labelStyle = MaterialTheme.typography.labelSmall
        val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
        if (LocalDensity.current.fontScale >= 1.3f) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(buckets.first().startInclusive.format(ShortDateFormatter), color = labelColor, style = labelStyle)
                Text(buckets.last().endExclusive.minusDays(1).format(ShortDateFormatter), color = labelColor, style = labelStyle)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val labelled = setOf(0, buckets.size / 2, buckets.lastIndex)
                buckets.forEachIndexed { index, bucket ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        if (index in labelled) {
                            Text(
                                bucket.label,
                                color = labelColor,
                                style = labelStyle,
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

private val ShortMonthFormatter = DateTimeFormatter.ofPattern("MMM", Locale.US)
private val MonthNameFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.US)
private val MonthYearFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

package com.dwk.flowmoney

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.abs

@Composable
internal fun CategoryDetailScreen(
    state: CategoryDetailState,
    actions: CategoryDetailActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val category = state.category
    val month = state.month
    val (today, zone) = state.day
    val interval =
        remember(month, state.range, today) {
            state.range?.let { DashboardAnalytics.rangeFor(it, month, today) } ?: DashboardAnalytics.monthRange(month, today)
        }
    val rows =
        remember(state.transactions, category, interval, zone) {
            state.transactions.within(interval, zone).filter { it.reportingSpendingCategory() == category }
        }
    val spent = remember(rows) { rows.sumOf { -it.cents.toLong() } }
    val compared =
        remember(month, today, state.range, category) {
            DashboardAnalytics.comparedRange(month, today).takeIf { state.range == null && category != CategoryKey.Uncategorized }
        }
    val previousSpent =
        remember(state.transactions, category, compared, zone) {
            compared
                ?.let { state.transactions.within(it, zone) }
                ?.takeIf { it.isNotEmpty() }
                ?.sumOf { if (it.reportingSpendingCategory() == category) -it.cents.toLong() else 0L }
        }
    val period = if (state.range == ChartRangeMode.Week) "the last 7 days" else interval.label

    Column(
        modifier.fillMaxSize().padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PennyScreenHeader(category.label, Modifier.widthIn(max = 632.dp), onBack = actions.back)
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = 632.dp)
                    .fillMaxSize()
                    .testTag("category_detail_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item {
                Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp)) {
                    Text("Spent in $period", style = MaterialTheme.typography.titleMedium)
                    PennyBigAmount(spent, Modifier.fillMaxWidth(), maxSize = 72.dp, testTag = "category_detail_spent")
                    if (compared != null && previousSpent != null) {
                        val label = compared.label
                        Text(
                            text =
                                if (spent == previousSpent) {
                                    "Same as $label"
                                } else {
                                    "${MoneyFormatter.formatUsd(abs(spent - previousSpent))} " +
                                        "${if (spent < previousSpent) "less" else "more"} than $label"
                                },
                            modifier = Modifier.padding(top = 8.dp).testTag("category_detail_comparison"),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (category is CategoryKey.Named && state.range == null && month == state.budget.month) {
                item {
                    BudgetRow(
                        title = category.label,
                        progress = state.budget.category(category.label).progress,
                        onClick = { actions.openLimit(BudgetTarget.Category(category.label)) },
                        first = true,
                        last = true,
                        testTag = "category_detail_budget",
                    )
                }
            }
            if (category == CategoryKey.Uncategorized && rows.isNotEmpty()) {
                item {
                    PennyButton(
                        "Review these",
                        actions.openReview,
                        modifier = Modifier.fillMaxWidth(),
                        style = PennyButtonStyle.Primary,
                        testTag = "category_detail_review",
                    )
                }
            }
            item { PennySectionHeader("Transactions", trailing = interval.daysLabel, testTag = "category_detail_interval") }
            if (rows.isEmpty()) {
                item {
                    if (category == CategoryKey.Uncategorized) {
                        PennyEmptyState(PennyIcons.Check, "All categorized", "Every transaction has a category.")
                    } else {
                        PennyEmptyState(
                            categoryIcon(category.label),
                            if (state.range == null) "None this month" else "None in this period",
                            "No ${category.label} spending in $period.",
                        )
                    }
                }
            }
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                SwipeTransactionRow(
                    transaction = row,
                    day = state.day,
                    onEdit = { actions.editTransaction(row) },
                    onDelete = { actions.deleteTransaction(row) },
                    first = index == 0,
                    last = index == rows.lastIndex,
                    showDate = true,
                    suggestion = state.suggestions[row.id],
                )
            }
        }
    }
}

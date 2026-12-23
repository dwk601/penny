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
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val detailMonthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)
private val detailMonthYearLabel = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

@Composable
internal fun CategoryDetailScreen(
    state: CategoryDetailState,
    actions: CategoryDetailActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val category = state.category
    val month = state.month
    val today = state.budget.today
    val rows =
        remember(state.transactions, category, month) {
            state.transactions.filter {
                it.reportingSpendingCategory() == category && YearMonth.from(it.localDate()) == month
            }
        }
    val spent = remember(rows, today) { rows.filter { it.localDate() <= today }.sumOf { -it.cents.toLong() } }
    val previousSpent =
        remember(state.transactions, category, month, today) { previousSpent(state.transactions, category, month, today) }
    val monthName = month.format(if (month.year == today.year) detailMonthLabel else detailMonthYearLabel)
    val amountWidth = rememberTransactionAmountWidth(rows)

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
                    Text("Spent in $monthName", style = MaterialTheme.typography.titleMedium)
                    PennyBigAmount(spent, Modifier.fillMaxWidth(), maxSize = 72.dp, testTag = "category_detail_spent")
                    if (previousSpent != null) {
                        val label = DashboardAnalytics.comparisonLabel(month, today)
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
            if (category is CategoryKey.Named && month == state.budget.month) {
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
            item { PennySectionHeader("Transactions") }
            if (rows.isEmpty()) {
                item {
                    if (category == CategoryKey.Uncategorized) {
                        PennyEmptyState(PennyIcons.Check, "All categorized", "Every transaction has a category.")
                    } else {
                        PennyEmptyState(
                            categoryIcon(category.label),
                            "None this month",
                            "No ${category.label} spending in $monthName.",
                        )
                    }
                }
            }
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                SwipeTransactionRow(
                    transaction = row,
                    onEdit = { actions.editTransaction(row) },
                    onDelete = { actions.deleteTransaction(row) },
                    amountWidth = amountWidth,
                    showDate = true,
                    modifier = Modifier.pennyGroupedRow(index == 0, index == rows.lastIndex),
                    badge = true,
                )
            }
        }
    }
}

/** The same days of the month before; null for Uncategorized or without history that month. */
private fun previousSpent(
    transactions: List<Transaction>,
    category: CategoryKey,
    month: YearMonth,
    today: LocalDate,
): Long? {
    if (category == CategoryKey.Uncategorized) return null
    val previous = month.minusMonths(1)
    val rows = transactions.filter { YearMonth.from(it.localDate()) == previous }
    if (rows.isEmpty()) return null
    val lastDay = if (month == YearMonth.from(today)) today.dayOfMonth else previous.lengthOfMonth()
    return rows
        .filter { it.reportingSpendingCategory() == category && it.localDate().dayOfMonth <= lastDay }
        .sumOf { -it.cents.toLong() }
}

package com.dwk.flowmoney

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val detailMonthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)

@Composable
internal fun CategoryDetailScreen(
    state: CategoryDetailState,
    actions: CategoryDetailActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val rows =
        remember(state.transactions, state.category, state.month) {
            state.transactions.filter {
                it.reportingSpendingCategory() == state.category && YearMonth.from(it.localDate()) == state.month
            }
        }
    val spent =
        remember(rows, state.budget.today) {
            rows.filter { it.localDate() <= state.budget.today }.sumOf { -it.cents.toLong() }
        }
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(contentPadding).testTag("category_detail_list"),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item { PennyScreenHeader(state.category.label, onBack = actions.back) }
        item {
            Text(
                "${MoneyFormatter.formatUsd(spent)} spent in ${detailMonthLabel.format(state.month)}",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("category_detail_spent"),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        val category = state.category
        if (category is CategoryKey.Named && state.month == state.budget.month) {
            item {
                BudgetRow(
                    title = category.label,
                    progress = state.budget.category(category.label).progress,
                    onClick = { actions.openLimit(BudgetTarget.Category(category.label)) },
                    modifier = Modifier.padding(horizontal = 16.dp),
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
                    modifier = Modifier.padding(horizontal = 16.dp),
                    testTag = "category_detail_review",
                )
            }
        }
        if (rows.isEmpty()) {
            item { PennyEmptyState(PennyIcons.Check, "None this month", "No spending in ${detailMonthLabel.format(state.month)}.") }
        }
        items(rows, key = { it.id }) { row ->
            SwipeTransactionRow(row, { actions.editTransaction(row) }, { actions.deleteTransaction(row) }, amountWidth = 0, showDate = true)
        }
    }
}

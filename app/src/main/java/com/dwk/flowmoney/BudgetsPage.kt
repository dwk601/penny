package com.dwk.flowmoney

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.format.DateTimeFormatter
import java.util.Locale

private val budgetMonthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)

@Composable
internal fun BudgetsScreen(
    state: BudgetsState,
    actions: BudgetsActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val budget = state.budget
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(contentPadding).testTag("budgets_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item { PennyScreenHeader("${budgetMonthLabel.format(budget.month)} budgets") }
        item {
            BudgetRow(
                title = "Overall",
                progress = budget.overall,
                onClick = { actions.openLimit(BudgetTarget.Overall) },
                prominent = true,
                testTag = "budget_overall",
            )
        }
        if (budget.uncategorizedCents > 0) {
            item {
                PennyStrip(
                    title = "${MoneyFormatter.formatUsd(budget.uncategorizedCents)} has no category",
                    supporting = "Counted overall. Review to add it below.",
                    onClick = actions.openReview,
                    testTag = "budgets_review",
                )
            }
        }
        itemsIndexed(budget.categories, key = { _, row -> row.category }) { index, row ->
            BudgetRow(
                title = row.category,
                progress = row.progress,
                onClick = { actions.openLimit(BudgetTarget.Category(row.category)) },
                first = index == 0,
                last = index == budget.categories.lastIndex,
                testTag = "budget_category_${row.category}",
            )
        }
    }
}

@Composable
internal fun BudgetRow(
    title: String,
    progress: BudgetProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    first: Boolean = false,
    last: Boolean = false,
    testTag: String? = null,
) {
    val limit = progress.limitCents
    val remaining = progress.remainingCents
    PennyBudgetBar(
        title = title,
        amount =
            when {
                remaining == null -> MoneyFormatter.formatUsd(progress.spentCents)
                remaining < 0 -> "${MoneyFormatter.formatUsd(-remaining)} over"
                else -> "${MoneyFormatter.formatUsd(remaining)} left"
            },
        amountSupporting = if (limit == null) "Set a limit" else "of ${MoneyFormatter.formatUsd(limit)}",
        status =
            when (progress.status) {
                BudgetStatus.None -> "No limit"
                BudgetStatus.OnTrack -> "On track"
                BudgetStatus.Near -> "Near limit"
                BudgetStatus.Over -> "Over"
            },
        tone =
            when (progress.status) {
                BudgetStatus.None -> PennyTone.Neutral
                BudgetStatus.OnTrack -> PennyTone.OnTrack
                BudgetStatus.Near -> PennyTone.Near
                BudgetStatus.Over -> PennyTone.Over
            },
        progress = (progress.percent ?: 0) / 100f,
        onClick = onClick,
        modifier = modifier,
        icon = categoryIcon(title),
        prominent = prominent,
        first = first,
        last = last,
        testTag = testTag,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LimitSheet(
    state: LimitState,
    actions: LimitActions,
) {
    val progress =
        when (val target = state.target) {
            BudgetTarget.Overall -> state.budget.overall
            is BudgetTarget.Category -> state.budget.category(target.name).progress
        }
    val title = (state.target as? BudgetTarget.Category)?.name ?: "Monthly budget"
    var text by rememberSaveable(state.target) {
        mutableStateOf(progress.limitCents?.let { pennyAmountEntry(it).text }.orEmpty())
    }
    var fresh by rememberSaveable(state.target) { mutableStateOf(true) }
    val entry = PennyAmountEntry(text, fresh)
    ModalBottomSheet(
        onDismissRequest = actions.dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.testTag("limit_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            progress.hint?.let { Text("${it.label}: ${MoneyFormatter.formatUsd(it.averageCents)}") }
            PennyAmountDisplay(entry)
            PennyNumberPad(
                onKey = { key ->
                    val next = entry.press(key)
                    text = next.text
                    fresh = next.fresh
                },
            )
            PennyButton(
                "Save",
                onClick = { actions.setLimit(entry.cents) },
                modifier = Modifier.fillMaxWidth(),
                style = PennyButtonStyle.Primary,
                enabled = !state.busy && entry.cents > 0,
                testTag = "limit_save",
            )
            if (progress.limitCents != null) {
                PennyButton("Remove limit", actions.removeLimit, style = PennyButtonStyle.Danger, enabled = !state.busy, testTag = "limit_remove")
            }
            PennyButton("See transactions", actions.openTransactions, style = PennyButtonStyle.Text, testTag = "limit_transactions")
        }
    }
}

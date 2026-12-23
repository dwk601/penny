package com.dwk.flowmoney

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue

private val ReviewDayFormatter = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)

@Composable
internal fun ReviewScreen(
    state: ReviewState,
    actions: ReviewActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    ReviewPage(
        unreviewedTransactions = state.queue,
        onEdit = actions.editTransaction,
        onCategorize = actions.categorize,
        onBulkCategorize = actions.bulkCategorize,
        onBulkAcceptOther = actions.acceptAsOther,
        operationBusy = state.busy,
        modifier = modifier.fillMaxSize().padding(contentPadding),
        suggestions = state.suggestions,
        history = state.history,
        onAcceptSuggestions = actions.acceptSuggestions,
        onBack = actions.back,
        onSeeBudgets = actions.openBudgets,
        onHome = actions.openHome,
    )
}

/** One card at a time, newest first; Select lists the whole queue for bulk changes. */
@Composable
internal fun ReviewPage(
    unreviewedTransactions: List<Transaction>,
    onEdit: (Transaction) -> Unit,
    onCategorize: (Transaction, String, Boolean) -> Unit,
    onBulkCategorize: (List<String>, String) -> Unit,
    onBulkAcceptOther: (List<String>) -> Unit,
    operationBusy: Boolean,
    modifier: Modifier = Modifier,
    suggestions: Map<String, String> = emptyMap(),
    history: TransactionSuggestionHistory = TransactionSuggestionHistory.Empty,
    onAcceptSuggestions: (Map<String, SeenSuggestion>) -> Unit = {},
    onBack: () -> Unit = {},
    onSeeBudgets: () -> Unit = {},
    onHome: () -> Unit = {},
) {
    val queue =
        remember(unreviewedTransactions) {
            unreviewedTransactions
                .filter(Transaction::isUnreviewed)
                .sortedByDescending(Transaction::occurredAtEpochMillis)
        }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var skippedIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }

    fun stopSelecting() {
        selecting = false
        selectedIds = emptyList()
    }
    BackHandler(enabled = selecting) { stopSelecting() }
    LaunchedEffect(queue) {
        val available = queue.mapTo(mutableSetOf(), Transaction::id)
        selectedIds = selectedIds.filter(available::contains)
        if (queue.isEmpty()) stopSelecting()
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
            ReviewHeader(
                left = queue.size,
                selecting = selecting,
                canSelect = queue.isNotEmpty() && !operationBusy,
                onSelect = { selecting = true },
                onBack = onBack,
            )
        }
        if (selecting) {
            ReviewSelection(
                queue = queue,
                history = history,
                selectedIds = selectedIds,
                onSelectedChange = { selectedIds = it },
                onDone = ::stopSelecting,
                onCategorize = { category ->
                    val ids = selectedIds
                    stopSelecting()
                    onBulkCategorize(ids, category)
                },
                onAcceptOther = {
                    val ids = selectedIds
                    stopSelecting()
                    onBulkAcceptOther(ids)
                },
                busy = operationBusy,
                modifier = Modifier.weight(1f).widthIn(max = 600.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).widthIn(max = 600.dp).fillMaxWidth().testTag("review_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            ) {
                val current = queue.firstOrNull { it.id !in skippedIds } ?: queue.firstOrNull()
                if (current == null) {
                    item(key = "done") { ReviewDone(onSeeBudgets, onHome) }
                } else {
                    item(key = current.id) {
                        ReviewCard(
                            transaction = current,
                            suggestion = suggestions[current.id],
                            history = history,
                            queue = queue,
                            suggestions = suggestions,
                            busy = operationBusy,
                            onEdit = { onEdit(current) },
                            onCategorize = { category, useForFuture -> onCategorize(current, category, useForFuture) },
                            onSkip = {
                                // Once every card has been passed over, start again from the newest.
                                val skipped = skippedIds + current.id
                                skippedIds = if (queue.all { it.id in skipped }) emptyList() else skipped
                            },
                            onAcceptSuggestions = onAcceptSuggestions,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewHeader(
    left: Int,
    selecting: Boolean,
    canSelect: Boolean,
    onSelect: () -> Unit,
    onBack: () -> Unit,
) {
    val actions: @Composable () -> Unit = {
        if (left > 0 && !selecting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$left left",
                    Modifier.testTag("review_pending_count").semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleSmall,
                )
                PennyButton(
                    "Select",
                    onSelect,
                    Modifier.padding(horizontal = 4.dp),
                    style = PennyButtonStyle.Text,
                    small = true,
                    enabled = canSelect,
                    testTag = "review_select_action",
                )
            }
        }
    }
    // Large text moves the count and Select under the title, so that neither is broken.
    if (pennyLargeText()) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            PennyScreenHeader("Review", onBack = onBack)
            actions()
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PennyScreenHeader("Review", Modifier.weight(1f), onBack = onBack)
            actions()
        }
    }
}

private fun Transaction.reviewDay(): String {
    val date = occurredAtDateTime().toLocalDate()
    val today = LocalDate.now()
    return when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(ReviewDayFormatter)
    }
}

private fun Transaction.reviewAmount(): String {
    val amount = MoneyFormatter.formatUsd(cents.toLong().absoluteValue)
    return if (cents > 0) "+$amount" else amount
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewCard(
    transaction: Transaction,
    suggestion: String?,
    history: TransactionSuggestionHistory,
    queue: List<Transaction>,
    suggestions: Map<String, String>,
    busy: Boolean,
    onEdit: () -> Unit,
    onCategorize: (String, Boolean) -> Unit,
    onSkip: () -> Unit,
    onAcceptSuggestions: (Map<String, SeenSuggestion>) -> Unit,
) {
    var pick by rememberSaveable(transaction.id) { mutableStateOf<String?>(null) }
    var useForFuture by rememberSaveable(transaction.id) { mutableStateOf(false) }
    val chosen = pick ?: suggestion
    val isExpense = transaction.cents < 0
    val merchant = transaction.merchant.ifBlank { "Untitled" }
    Column {
        val interactionSource = remember { MutableInteractionSource() }
        val radius = pennyPressRadius(interactionSource, 40.dp, 26.dp)
        val colors = MaterialTheme.colorScheme
        val kind =
            when {
                transaction.effectiveFlowKind == FlowKind.TRANSFER -> "Transfer. "
                !isExpense -> "Income. "
                else -> ""
            }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(radius))
                .background(colors.tertiaryContainer)
                .clickable(
                    interactionSource,
                    ripple(),
                    enabled = !busy,
                    onClickLabel = "Open details",
                    role = Role.Button,
                    onClick = onEdit,
                ).testTag("review_row_${transaction.id}")
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            val content = colors.onTertiaryContainer
            Text(
                merchant,
                color = content,
                style = MaterialTheme.typography.titleLarge,
                fontSize = 20.sp,
                maxLines = if (pennyLargeText()) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            PennyBigAmount(
                transaction.cents.toLong().absoluteValue,
                Modifier.padding(vertical = 4.dp),
                maxSize = 72.dp,
                color = content,
                contentDescription = transaction.reviewAmount(),
            )
            Text(
                "${transaction.reviewDay()}. $kind" + (suggestion?.let { "Looks like $it." } ?: "No suggestion."),
                color = content,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight(550),
            )
        }
        Text(
            "Category",
            Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        val categories = remember(history, isExpense) { history.categories(isExpense).map { it.label } }
        PennyCategoryGrid(
            categories = categories,
            selected = chosen,
            suggested = suggestion,
            onSelect = { if (!busy) pick = it },
            testTag = "review_category",
        )
        Spacer(Modifier.height(8.dp))
        PennyGroup {
            PennySwitchRow(
                title = "Use for this merchant from now on",
                checked = useForFuture,
                onCheckedChange = { useForFuture = it },
                testTag = "review_use_future",
            )
        }
        Spacer(Modifier.height(12.dp))
        PennyButton(
            text =
                when (chosen) {
                    null -> "Choose a category"
                    suggestion -> "Accept $chosen"
                    else -> "Save as $chosen"
                },
            onClick = { chosen?.let { onCategorize(it, useForFuture) } },
            modifier = Modifier.fillMaxWidth(),
            style = PennyButtonStyle.Primary,
            enabled = chosen != null && !busy,
            icon = PennyIcons.Check.takeIf { chosen != null },
            testTag = "review_accept",
        )
        if (queue.size > 1) {
            val suggested =
                remember(queue, suggestions) {
                    queue.mapNotNull { row ->
                        suggestions[row.id]?.let { row.id to SeenSuggestion(it, row.cents) }
                    }.toMap()
                }
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                PennyButton("Skip", onSkip, style = PennyButtonStyle.Text, enabled = !busy, testTag = "review_skip")
                if (suggested.isNotEmpty()) {
                    PennyButton(
                        "Accept all ${suggested.size}",
                        { onAcceptSuggestions(suggested) },
                        style = PennyButtonStyle.Text,
                        enabled = !busy,
                        testTag = "review_accept_all",
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewDone(
    onSeeBudgets: () -> Unit,
    onHome: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = 64.dp).testTag("review_empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PennyCompletionSeal(Modifier.padding(bottom = 16.dp))
        Text(
            "All caught up",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.displaySmall,
            textAlign = TextAlign.Center,
        )
        Text(
            "Every transaction has a category.",
            Modifier.padding(bottom = 20.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        PennyButton("See budgets", onSeeBudgets, style = PennyButtonStyle.Primary, testTag = "review_see_budgets")
        PennyButton("Back to Home", onHome, style = PennyButtonStyle.Text, testTag = "review_home")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewSelection(
    queue: List<Transaction>,
    history: TransactionSuggestionHistory,
    selectedIds: List<String>,
    onSelectedChange: (List<String>) -> Unit,
    onDone: () -> Unit,
    onCategorize: (String) -> Unit,
    onAcceptOther: () -> Unit,
    busy: Boolean,
    modifier: Modifier = Modifier,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var confirmingOther by rememberSaveable { mutableStateOf(false) }
    val enabled = selectedIds.isNotEmpty() && !busy
    LaunchedEffect(enabled) {
        if (!enabled) {
            choosing = false
            confirmingOther = false
        }
    }
    val days = remember(queue) { queue.groupBy { it.occurredAtDateTime().toLocalDate() }.toList() }

    Column(modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("review_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            days.forEach { (date, rows) ->
                item(key = "day_$date") { PennySectionHeader(rows.first().reviewDay()) }
                itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                    val selected = row.id in selectedIds
                    ReviewSelectionRow(
                        transaction = row,
                        selected = selected,
                        enabled = !busy,
                        first = index == 0,
                        last = index == rows.lastIndex,
                        onToggle = {
                            onSelectedChange(if (selected) selectedIds - row.id else selectedIds + row.id)
                        },
                    )
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("review_bulk_controls"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PennyIconButton(
                PennyIcons.Close,
                "Done selecting",
                onDone,
                Modifier.align(Alignment.CenterVertically),
                testTag = "review_done_selecting",
            )
            Text(
                "${selectedIds.size} selected",
                Modifier.weight(1f).align(Alignment.CenterVertically).testTag("review_selected_count"),
                style = MaterialTheme.typography.titleSmall,
            )
            PennyButton(
                "Set category",
                { choosing = true },
                style = PennyButtonStyle.Primary,
                enabled = enabled,
                testTag = "review_bulk_actions",
            )
        }
    }

    if (choosing && enabled) {
        val categories =
            remember(history) {
                (history.categories(isExpense = true) + history.categories(isExpense = false)).map { it.label }.distinct()
            }
        PennyBottomSheet(onDismiss = { choosing = false }, title = "Set category", testTag = "review_bulk_sheet") {
            PennyButton(
                "Accept as Other…",
                {
                    choosing = false
                    confirmingOther = true
                },
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                testTag = "review_accept_other_action",
            )
            PennyGroup {
                categories.forEach { category ->
                    PennyRow(
                        title = category,
                        leading = { PennyIconBadge(categoryIcon(category)) },
                        onClick = {
                            choosing = false
                            onCategorize(category)
                        },
                        testTag = "review_bulk_category_${category.toCategoryChipTagSuffix()}",
                    )
                }
            }
        }
    }

    if (confirmingOther) {
        val noun = if (selectedIds.size == 1) "transaction" else "transactions"
        AlertDialog(
            onDismissRequest = { confirmingOther = false },
            title = { Text("Accept as Other?") },
            text = { Text("Mark ${selectedIds.size} selected $noun reviewed with category Other?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingOther = false
                        onAcceptOther()
                    },
                    enabled = enabled,
                    modifier = Modifier.testTag("review_confirm_accept_other"),
                ) { Text("Accept as Other") }
            },
            dismissButton = { TextButton(onClick = { confirmingOther = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ReviewSelectionRow(
    transaction: Transaction,
    selected: Boolean,
    enabled: Boolean,
    first: Boolean,
    last: Boolean,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val merchant = transaction.merchant.ifBlank { "Untitled" }
    val stacked = pennyLargeText()
    val amount: @Composable () -> Unit = {
        Text(
            transaction.reviewAmount(),
            style = MaterialTheme.typography.titleMedium,
            color = if (transaction.cents > 0) LocalFinanceColors.current.income else colors.onSurface,
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(pennyRowShape(interactionSource, first, last))
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainerLow)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                role = Role.Checkbox,
                onClick = onToggle,
            ).testTag("review_row_${transaction.id}")
            .semantics { stateDescription = if (selected) "Selected" else "Not selected" }
            .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = selected, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(8.dp))
        Column(
            Modifier.weight(1f).clearAndSetSemantics { contentDescription = transaction.rowAccessibility() },
        ) {
            Text(
                merchant,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight(620),
                maxLines = if (stacked) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            transaction.accountName?.let {
                Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (stacked) amount()
        }
        if (!stacked) amount()
    }
}

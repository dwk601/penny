package com.dwk.flowmoney

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ReviewScreen(
    state: ReviewState,
    actions: ReviewActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(contentPadding)) {
        PennyScreenHeader("Review", onBack = actions.back)
        ReviewPage(
            unreviewedTransactions = state.queue,
            onEdit = actions.editTransaction,
            onCategorize = actions.categorize,
            onBulkCategorize = actions.bulkCategorize,
            onBulkAcceptOther = actions.acceptAsOther,
            operationBusy = state.busy,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
internal fun ReviewPage(
    unreviewedTransactions: List<Transaction>,
    onEdit: (Transaction) -> Unit,
    onCategorize: (Transaction, String, Boolean) -> Unit,
    onBulkCategorize: (List<String>, String) -> Unit,
    onBulkAcceptOther: (List<String>) -> Unit,
    operationBusy: Boolean,
    modifier: Modifier = Modifier,
) {
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    BackHandler(enabled = selectionMode) {
        selectedIds = emptyList()
        selectionMode = false
    }
    var confirmAcceptOther by rememberSaveable { mutableStateOf(false) }
    val orderedTransactions =
        remember(unreviewedTransactions) {
            unreviewedTransactions
                .filter(Transaction::isUnreviewed)
                .sortedByDescending(Transaction::occurredAtEpochMillis)
        }
    val groups = remember(orderedTransactions) { transactionDayGroups(orderedTransactions) }
    val amountWidth = rememberTransactionAmountWidth(orderedTransactions)

    LaunchedEffect(orderedTransactions) {
        val availableIds = orderedTransactions.mapTo(mutableSetOf(), Transaction::id)
        selectedIds = selectedIds.filter(availableIds::contains)
        if (orderedTransactions.isEmpty()) selectionMode = false
    }

    Box(modifier = modifier) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .testTag("review_list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PagePadding,
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Review", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${orderedTransactions.size} synced ${if (orderedTransactions.size == 1) "transaction" else "transactions"} available",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("review_pending_count"),
                        )
                    }
                    if (orderedTransactions.isNotEmpty() && !selectionMode) {
                        TextButton(
                            onClick = {
                                selectionMode = !selectionMode
                                selectedIds = emptyList()
                            },
                            enabled = !operationBusy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("review_select_action"),
                        ) { Text("Select") }
                    }
                }
            }
            if (selectionMode) {
                stickyHeader(key = "review_bulk_header") {
                    ReviewBulkControls(
                        selectedCount = selectedIds.size,
                        enabled = selectedIds.isNotEmpty() && !operationBusy,
                        onDone = { selectionMode = false; selectedIds = emptyList() },
                        onCategorize = { category ->
                            val ids = selectedIds
                            selectionMode = false
                            selectedIds = emptyList()
                            onBulkCategorize(ids, category)
                        },
                        onAcceptOther = { confirmAcceptOther = true },
                    )
                }
                item(key = "review_quick_categories") {
                    CategoryChoiceBar(
                        categories = (CategoryCatalog.expenseCategories + CategoryCatalog.incomeCategories).distinct(),
                        enabled = selectedIds.isNotEmpty() && !operationBusy,
                        moreContentDescription = "More quick bulk categories",
                        testTagPrefix = "review_quick_category",
                        onCategory = { category ->
                            val ids = selectedIds
                            selectionMode = false
                            selectedIds = emptyList()
                            onBulkCategorize(ids, category)
                        },
                    )
                }
            }
            if (orderedTransactions.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth().testTag("review_empty_state"),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("All caught up", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Synced transactions that are not auto-confirmed will appear here for optional corrections.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                groups.forEach { group ->
                    if (selectionMode) {
                        item(key = "review_day_${group.date}") { TransactionDayHeader(group) }
                    } else {
                        stickyHeader(key = "review_day_${group.date}") { TransactionDayHeader(group) }
                    }
                    item(key = "review_rows_${group.date}") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.transactions.forEach { transaction ->
                                key(transaction.id) {
                                    ReviewTransactionCard(
                                        transaction = transaction,
                                        selectionMode = selectionMode,
                                        amountWidth = amountWidth,
                                        selected = transaction.id in selectedIds,
                                        enabled = !operationBusy,
                                        onSelectionChange = { selected ->
                                            selectedIds =
                                                if (selected) {
                                                    (selectedIds + transaction.id).distinct()
                                                } else {
                                                    selectedIds - transaction.id
                                                }
                                        },
                                        onEdit = { onEdit(transaction) },
                                        onCategorize = { category, useForFuture ->
                                            onCategorize(transaction, category, useForFuture)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmAcceptOther) {
        AlertDialog(
            onDismissRequest = { if (!operationBusy) confirmAcceptOther = false },
            title = { Text("Accept as Other?") },
            text = {
                Text(
                    "Mark ${selectedIds.size} selected ${if (selectedIds.size == 1) "transaction" else "transactions"} " +
                        "reviewed with category Other?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ids = selectedIds
                        confirmAcceptOther = false
                        selectionMode = false
                        selectedIds = emptyList()
                        onBulkAcceptOther(ids)
                    },
                    enabled = selectedIds.isNotEmpty() && !operationBusy,
                    modifier = Modifier.testTag("review_confirm_accept_other"),
                ) { Text("Accept as Other") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAcceptOther = false }, enabled = !operationBusy) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ReviewBulkControls(
    selectedCount: Int,
    enabled: Boolean,
    onDone: () -> Unit,
    onCategorize: (String) -> Unit,
    onAcceptOther: () -> Unit,
) {
    val categories = remember { (CategoryCatalog.expenseCategories + CategoryCatalog.incomeCategories).distinct() }
    var menuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) menuExpanded = false }
    val backdrop = MaterialTheme.colorScheme.background
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().drawBehind {
            val horizontalPadding = 20.dp.toPx()
            drawRect(
                color = backdrop,
                topLeft = androidx.compose.ui.geometry.Offset(-horizontalPadding, 0f),
                size = androidx.compose.ui.geometry.Size(size.width + horizontalPadding * 2, size.height + 8.dp.toPx()),
            )
        }.height(56.dp).testTag("review_bulk_controls"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDone, modifier = Modifier.size(48.dp).testTag("review_done_selecting").semantics { contentDescription = "Done selecting" }) {
                Text("×", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics {})
            }
            BasicText(
                "$selectedCount selected",
                modifier = Modifier.weight(1f).testTag("review_selected_count"),
                style = MaterialTheme.typography.labelLarge.copy(color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.SemiBold),
                maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
            )
            Box {
                IconButton(onClick = { menuExpanded = true }, enabled = enabled, modifier = Modifier.size(48.dp).testTag("review_bulk_actions").semantics { contentDescription = "Bulk actions" }) {
                    Text("⋮", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics {})
                }
                DropdownMenu(expanded = menuExpanded && enabled, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(text = { Text("Accept as Other…") }, onClick = { menuExpanded = false; onAcceptOther() }, modifier = Modifier.testTag("review_accept_other_action"))
                    categories.forEach { category ->
                        DropdownMenuItem(text = { Text(category) }, onClick = { menuExpanded = false; onCategorize(category) }, modifier = Modifier.testTag("review_bulk_category_${category.toCategoryChipTagSuffix()}"))
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ReviewTransactionCard(
    transaction: Transaction,
    selectionMode: Boolean,
    amountWidth: Int,
    selected: Boolean,
    enabled: Boolean,
    onSelectionChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onCategorize: (String, Boolean) -> Unit,
) {
    var useForFuture by rememberSaveable(transaction.id) { mutableStateOf(false) }
    val selectionModifier =
        if (selectionMode) {
            Modifier
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onClick = { onSelectionChange(!selected) },
                ).semantics { stateDescription = if (selected) "Selected" else "Not selected" }
        } else {
            Modifier
        }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("review_row_${transaction.id}")
                .then(selectionModifier),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .then(
                            if (selectionMode) {
                                Modifier
                            } else {
                                Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onEdit)
                            },
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionMode) {
                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                        Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                TransactionPresentation(
                    transaction,
                    amountWidth = amountWidth,
                    decisionWidthInset = if (selectionMode) 0.dp else 56.dp,
                    modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = transaction.rowAccessibility() },
                )
            }
            if (!selectionMode) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(enabled = enabled, role = Role.Checkbox) { useForFuture = !useForFuture }
                            .semantics { stateDescription = if (useForFuture) "Selected" else "Not selected" }
                            .padding(horizontal = 4.dp)
                            .testTag("review_use_future_${transaction.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = useForFuture, onCheckedChange = null, enabled = enabled)
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text("Use for future", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Apply this category to future transactions from the same normalized merchant.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                CategoryChoiceBar(
                    categories = CategoryCatalog.categoriesFor(transaction.cents < 0),
                    enabled = enabled,
                    moreContentDescription = "More categories for ${transaction.merchant}",
                    testTagPrefix = "review_category_${transaction.id}",
                    onCategory = { category -> onCategorize(category, useForFuture) },
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun CategoryChoiceBar(
    categories: List<String>,
    enabled: Boolean,
    moreContentDescription: String,
    testTagPrefix: String,
    onCategory: (String) -> Unit,
) {
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) moreExpanded = false }
    val visible = categories.take(4)
    val remaining = categories.drop(4)
    FlowRow(modifier = Modifier.fillMaxWidth().testTag("${testTagPrefix}_choices"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        visible.forEach { category ->
            SuggestionChip(
                label = category,
                isSelection = false,
                enabled = enabled,
                testTag = "${testTagPrefix}_${category.toCategoryChipTagSuffix()}",
                onClick = { onCategory(category) },
            )
        }
        if (remaining.isNotEmpty()) {
            Box {
                SuggestionChip(
                    label = "More (${remaining.size})",
                    isSelection = false,
                    enabled = enabled,
                    accessibilityLabel = moreContentDescription,
                    testTag = "${testTagPrefix}_more",
                    onClick = { moreExpanded = true },
                )
                DropdownMenu(
                    expanded = moreExpanded && enabled,
                    onDismissRequest = { moreExpanded = false },
                    modifier = Modifier.testTag("${testTagPrefix}_menu"),
                ) {
                    remaining.forEach { category ->
                        DropdownMenuItem(
                            text = { Text(category) },
                            onClick = {
                                moreExpanded = false
                                onCategory(category)
                            },
                            enabled = enabled,
                            modifier =
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = "$category. $moreContentDescription" }
                                    .testTag("${testTagPrefix}_more_${category.toCategoryChipTagSuffix()}"),
                        )
                    }
                }
            }
        }
    }
}

package com.dwk.flowmoney

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.AlertDialog
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.absoluteValue

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionEditorSheet(
    state: EditorState,
    actions: EditorActions,
) {
    val latestState by rememberUpdatedState(state)
    val latestActions by rememberUpdatedState(actions)
    val sheetState =
        rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { target ->
                if (target == SheetValue.Hidden && latestState.dirty && !latestState.busy) {
                    latestActions.dismiss()
                    false
                } else {
                    !latestState.busy
                }
            },
        )
    ModalBottomSheet(
        onDismissRequest = actions.dismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).testTag("editor_sheet"),
    ) {
        TransactionEditor(
            transaction = state.transaction,
            draft = state.draft,
            suggestionHistory = state.history,
            onDraftChange = actions.changeDraft,
            onSave = actions.save,
            onSaveWithFutureRule = actions.saveWithFutureRule,
            onDelete = actions.delete,
            onCancel = actions.dismiss,
            persistenceBusy = state.busy,
            modifier = Modifier,
        )
    }
}

@Composable
internal fun DeleteTransactionDialog(
    transaction: Transaction,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Delete transaction?") },
        text = {
            Text("Delete ${transaction.deleteDescription()}? You can restore it with Undo after deletion.")
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !busy,
                modifier = Modifier.testTag("confirm_delete_transaction"),
            ) { Text("Delete", color = LocalFinanceColors.current.expense) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.testTag("cancel_delete_transaction"),
            ) { Text("Cancel") }
        },
        modifier = Modifier.testTag("delete_transaction_dialog"),
    )
}

@Composable
internal fun DiscardChangesDialog(
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text("Discard changes?") },
        text = { Text("Your transaction edits have not been saved.") },
        confirmButton = {
            TextButton(onClick = onDiscard) { Text("Discard", color = LocalFinanceColors.current.expense) }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text("Keep editing") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionEditor(
    transaction: Transaction?,
    draft: EditorDraft,
    suggestionHistory: TransactionSuggestionHistory,
    onDraftChange: (EditorDraft) -> Unit,
    onSave: (Transaction) -> Unit,
    onDelete: (() -> Unit)?,
    onCancel: () -> Unit,
    persistenceBusy: Boolean,
    modifier: Modifier = Modifier,
    onSaveWithFutureRule: ((Transaction) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateTime = remember(draft.occurredAtEpochMillis) { draft.occurredAtDateTime() }
    var showAllCategories by rememberSaveable { mutableStateOf(false) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var locationStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var locationSuggestion by rememberSaveable { mutableStateOf<String?>(null) }
    var amountInput by rememberSaveable(transaction?.id) { mutableStateOf(draft.amount) }
    val isSynced = draft.source == "simplefin"
    var details by rememberSaveable(transaction?.id) { mutableStateOf(false) }
    val quick = !isSynced && transaction == null && !details
    var useForFuture by rememberSaveable(transaction?.id) { mutableStateOf(false) }
    var syncedAdvancedExpanded by rememberSaveable(transaction?.id) { mutableStateOf(false) }
    val editorStateKey = transaction?.id ?: draft.id ?: "new"
    var moreDetailsExpanded by rememberSaveable(editorStateKey) {
        mutableStateOf(draft.note.isNotBlank() || draft.recurringIntervalName.isNotBlank())
    }
    var previousNote by remember(editorStateKey) { mutableStateOf(draft.note) }
    val latestDraft by rememberUpdatedState(draft)
    val latestOnDraftChange by rememberUpdatedState(onDraftChange)

    LaunchedEffect(draft.amount) {
        amountInput = draft.amount
    }

    LaunchedEffect(draft.note) {
        if (previousNote.isBlank() && draft.note.isNotBlank()) moreDetailsExpanded = true
        previousNote = draft.note
    }

    val merchantSuggestions =
        remember(suggestionHistory, draft.merchant, draft.category, draft.isExpense) {
            TransactionSuggestions.merchantSuggestions(
                history = suggestionHistory,
                query = draft.merchant,
                category = draft.category,
                isExpense = draft.isExpense,
            )
        }
    val rankedCategories =
        remember(suggestionHistory, draft.isExpense) {
            suggestionHistory.categories(draft.isExpense)
        }
    val categoryPickerOptions =
        remember(rankedCategories, draft.category, showAllCategories) {
            CategoryCatalog.pickerOptions(
                ranked = rankedCategories,
                selectedCategory = draft.category,
                expanded = showAllCategories,
            )
        }
    LaunchedEffect(draft.amount, draft.merchant, draft.category, draft.isExpense, draft.occurredAtEpochMillis) {
        error = null
    }

    fun applyAmountKey(key: String) {
        val amount =
            when (key) {
                "back" -> {
                    amountInput.dropLast(1)
                }

                "." -> {
                    if (amountInput.contains(".")) amountInput else amountInput.ifBlank { "0" } + "."
                }

                else -> {
                    val candidate = if (amountInput == "0") key else amountInput + key
                    if (candidate.substringAfter('.', "").length > 2 || candidate.substringBefore('.').length > 8) return
                    val cents = candidate.substringBefore('.').toLong() * 100 + candidate.substringAfter('.', "").padEnd(2, '0').toLong()
                    if (cents > Int.MAX_VALUE) return
                    candidate
                }
            }
        amountInput = amount
        onDraftChange(draft.copy(amount = amount))
    }

    fun updateTransferStatus(treatAsTransfer: Boolean) {
        val selectedFlowKind = if (treatAsTransfer) FlowKind.TRANSFER else FlowKind.NORMAL
        val updatedOverride = selectedFlowKind.takeUnless { it == draft.flowKind }
        if (updatedOverride != draft.flowKindOverride) {
            onDraftChange(draft.copy(flowKindOverride = updatedOverride))
        }
    }

    fun loadNearbySuggestion() {
        scope.launch {
            locationStatus = "Finding nearby address..."
            val suggestion =
                withContext(Dispatchers.IO) {
                    resolveLocationSuggestion(context)
                }
            if (suggestion == null) {
                locationStatus = "No recent location available"
            } else {
                locationSuggestion = suggestion.displayName
                locationStatus = "Nearby address ready"
                latestOnDraftChange(
                    latestDraft.copy(
                        merchant = latestDraft.merchant.ifBlank { suggestion.displayName },
                        note = latestDraft.note.ifBlank { suggestion.addressLine.orEmpty() },
                    ),
                )
            }
        }
    }

    val locationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                loadNearbySuggestion()
            } else {
                locationStatus = "Location permission not granted"
            }
        }

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .imePadding(),
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .align(Alignment.TopCenter)
                    .testTag("transaction_editor")
                    .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (transaction == null) "Add transaction" else "Edit transaction",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel, enabled = !persistenceBusy) {
                    Text("Close")
                }
            }

            if (quick) {
                QuickEntry(
                    draft, amountInput, rankedCategories, dateTime.toLocalDate(), this@BoxWithConstraints.maxHeight,
                    onKey = ::applyAmountKey,
                    onChange = onDraftChange,
                    onType = { expense ->
                        if (expense != draft.isExpense) {
                            val category = suggestionHistory.categories(expense).firstOrNull()?.label ?: CategoryCatalog.categoriesFor(expense).first()
                            onDraftChange(draft.copy(isExpense = expense, category = category))
                        }
                    },
                    details = { details = true },
                    modifier = Modifier.weight(1f, fill = false),
                )
            } else LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("transaction_editor_form"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(top = 10.dp, bottom = 12.dp),
            ) {
                if (isSynced) {
                    item {
                        SyncedProviderSummary(draft = draft, dateTime = dateTime)
                    }
                    item {
                        TransferStatusToggle(
                            isTransfer = draft.effectiveFlowKind == FlowKind.TRANSFER,
                            onTransferChange = ::updateTransferStatus,
                        )
                    }
                    item {
                        Column(
                            modifier =
                                Modifier.animateContentSize(
                                    animationSpec =
                                        tween(
                                            durationMillis = PennyMotion.DurationMedium,
                                            easing = PennyMotion.StandardEasing,
                                        ),
                                ),
                        ) {
                            SectionLabel("Category")
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                categoryPickerOptions.visible.forEach { option ->
                                    SuggestionChip(
                                        label = option.label,
                                        selected = draft.category == option.label,
                                        testTag = "category_chip_${option.label.toCategoryChipTagSuffix()}",
                                        onClick = { onDraftChange(draft.copy(category = option.label)) },
                                    )
                                }
                            }
                            if (categoryPickerOptions.hiddenCount > 0 || showAllCategories) {
                                Spacer(Modifier.height(8.dp))
                                SuggestionChip(
                                    label = if (showAllCategories) "Less" else "More (${categoryPickerOptions.hiddenCount})",
                                    testTag = "category_more_button",
                                    isSelection = false,
                                    onClick = { showAllCategories = !showAllCategories },
                                )
                            }
                        }
                    }
                    item {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .clickable(role = Role.Checkbox) { useForFuture = !useForFuture }
                                    .semantics { stateDescription = if (useForFuture) "Selected" else "Not selected" }
                                    .padding(horizontal = 10.dp)
                                    .testTag("synced_use_future"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = useForFuture, onCheckedChange = null)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Use for future", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Save a rule for this normalized provider merchant.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = draft.merchantOverride.orEmpty(),
                            onValueChange = { value ->
                                val override = value.takeIf { it.isNotBlank() }
                                onDraftChange(
                                    draft.copy(
                                        merchantOverride = override,
                                        merchant = override ?: draft.providerMerchant ?: draft.merchant,
                                    ),
                                )
                            },
                            label = { Text("Merchant display override (optional)") },
                            placeholder = { Text(draft.providerMerchant ?: "Provider merchant") },
                            singleLine = true,
                            keyboardOptions =
                                KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Words,
                                    imeAction = ImeAction.Next,
                                ),
                            colors = flowTextFieldColors(),
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth().testTag("merchant_override_field"),
                        )
                    }
                    item {
                        OutlinedTextField(
                            value = draft.note,
                            onValueChange = { onDraftChange(draft.copy(note = it)) },
                            label = { Text("Note") },
                            minLines = 2,
                            keyboardOptions =
                                KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    imeAction = ImeAction.Done,
                                ),
                            colors = flowTextFieldColors(),
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth().testTag("note_field"),
                        )
                    }
                    item {
                        SyncedAdvancedDisclosure(
                            expanded = syncedAdvancedExpanded,
                            onExpandedChange = { syncedAdvancedExpanded = it },
                        )
                    }
                    if (syncedAdvancedExpanded) {
                        item {
                            Text(
                                "Amount, date, and transaction type come from your bank and may refresh on the next sync.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("synced_advanced_warning"),
                            )
                        }
                        item {
                            TransactionTypeToggle(
                                isExpense = draft.isExpense,
                                onExpenseChange = {
                                    val updatedCategories = CategoryCatalog.categoriesFor(it)
                                    showAllCategories = false
                                    onDraftChange(
                                        draft.copy(
                                            isExpense = it,
                                            category =
                                                draft.category.takeIf { category -> category in updatedCategories }
                                                    ?: updatedCategories.first(),
                                        ),
                                    )
                                },
                            )
                        }
                        item {
                            AmountPad(
                                amount = amountInput,
                                isExpense = draft.isExpense,
                                onKey = ::applyAmountKey,
                            )
                        }
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                DateTimeField(
                                    "Date",
                                    dateTime.toLocalDate().format(DateFormatter),
                                    Modifier.widthIn(min = 150.dp).weight(1f).testTag("date_picker_button"),
                                ) { showDatePicker = true }
                                DateTimeField(
                                    "Time",
                                    dateTime.toLocalTime().format(TimeFormatter),
                                    Modifier.widthIn(min = 150.dp).weight(1f).testTag("time_picker_button"),
                                ) { showTimePicker = true }
                            }
                        }
                    }
                } else {
                    item {
                        AmountPad(amount = amountInput, isExpense = draft.isExpense, onKey = ::applyAmountKey)
                    }
                    item {
                        TransactionTypeToggle(
                            isExpense = draft.isExpense,
                            onExpenseChange = {
                                val updatedCategories = CategoryCatalog.categoriesFor(it)
                                showAllCategories = false
                                onDraftChange(
                                    draft.copy(
                                        isExpense = it,
                                        category =
                                            draft.category.takeIf { category -> category in updatedCategories }
                                                ?: updatedCategories.first(),
                                    ),
                                )
                            },
                        )
                    }
                    item {
                        TransferStatusToggle(
                            isTransfer = draft.effectiveFlowKind == FlowKind.TRANSFER,
                            onTransferChange = ::updateTransferStatus,
                        )
                    }

                    item {
                        SectionLabel("Where")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = draft.merchant,
                            onValueChange = { onDraftChange(draft.copy(merchant = it)) },
                            placeholder = { Text("Merchant or place") },
                            singleLine = true,
                            keyboardOptions =
                                KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Words,
                                    imeAction = ImeAction.Next,
                                ),
                            colors = flowTextFieldColors(),
                            shape = MaterialTheme.shapes.large,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("merchant_field"),
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SuggestionChip(
                                label = "Near me",
                                selected = locationStatus == "Finding nearby address...",
                                isSelection = false,
                                onClick = {
                                    if (hasLocationPermission(context)) {
                                        loadNearbySuggestion()
                                    } else {
                                        locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    }
                                },
                            )
                            locationSuggestion?.let { suggestion ->
                                SuggestionChip(
                                    label = suggestion,
                                    selected = draft.merchant == suggestion,
                                    onClick = {
                                        onDraftChange(draft.copy(merchant = suggestion))
                                    },
                                )
                            }
                            merchantSuggestions.forEach { suggestion ->
                                SuggestionChip(
                                    label = suggestion,
                                    selected = draft.merchant == suggestion,
                                    onClick = {
                                        onDraftChange(draft.copy(merchant = suggestion))
                                    },
                                )
                            }
                        }
                        locationStatus?.let { status ->
                            Spacer(Modifier.height(6.dp))
                            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(14.dp))
                        Column(
                            modifier =
                                Modifier.animateContentSize(
                                    animationSpec =
                                        tween(
                                            durationMillis = PennyMotion.DurationMedium,
                                            easing = PennyMotion.StandardEasing,
                                        ),
                                ),
                        ) {
                            SectionLabel("Category")
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                categoryPickerOptions.visible.forEach { option ->
                                    SuggestionChip(
                                        label = option.label,
                                        selected = draft.category == option.label,
                                        testTag = "category_chip_${option.label.toCategoryChipTagSuffix()}",
                                        onClick = {
                                            onDraftChange(draft.copy(category = option.label))
                                        },
                                    )
                                }
                            }
                            if (categoryPickerOptions.hiddenCount > 0 || showAllCategories) {
                                Spacer(Modifier.height(8.dp))
                                SuggestionChip(
                                    label = if (showAllCategories) "Less" else "More (${categoryPickerOptions.hiddenCount})",
                                    testTag = "category_more_button",
                                    isSelection = false,
                                    onClick = { showAllCategories = !showAllCategories },
                                )
                            }
                        }
                    }

                    item {
                        MoreDetailsDisclosure(
                            dateTime = dateTime,
                            recurringInterval = draft.recurringIntervalName.toRecurrenceIntervalOrNull(),
                            expanded = moreDetailsExpanded,
                            onExpandedChange = { moreDetailsExpanded = it },
                        )
                    }

                    if (moreDetailsExpanded) {
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                DateTimeField(
                                    "Date",
                                    dateTime.toLocalDate().format(DateFormatter),
                                    Modifier.widthIn(min = 150.dp).weight(1f).testTag("date_picker_button"),
                                ) { showDatePicker = true }
                                DateTimeField(
                                    "Time",
                                    dateTime.toLocalTime().format(TimeFormatter),
                                    Modifier.widthIn(min = 150.dp).weight(1f).testTag("time_picker_button"),
                                ) { showTimePicker = true }
                            }
                        }

                        item {
                            SuggestionSection(title = "Recurring") {
                                SuggestionChip(
                                    label = "Off",
                                    selected = draft.recurringIntervalName.isBlank(),
                                    testTag = "recurring_chip_off",
                                    onClick = {
                                        onDraftChange(draft.copy(recurringIntervalName = ""))
                                    },
                                )
                                RecurrenceInterval.entries.forEach { interval ->
                                    SuggestionChip(
                                        label = interval.label,
                                        selected = draft.recurringIntervalName == interval.name,
                                        testTag = "recurring_chip_${interval.name.lowercase(Locale.US)}",
                                        onClick = {
                                            onDraftChange(draft.copy(recurringIntervalName = interval.name))
                                        },
                                    )
                                }
                            }
                        }

                        item {
                            OutlinedTextField(
                                value = draft.note,
                                onValueChange = { onDraftChange(draft.copy(note = it)) },
                                label = { Text("Note") },
                                minLines = 2,
                                keyboardOptions =
                                    KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Sentences,
                                        imeAction = ImeAction.Done,
                                    ),
                                colors = flowTextFieldColors(),
                                shape = MaterialTheme.shapes.large,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .testTag("note_field"),
                            )
                        }
                    }
                }
            }

            if (error != null) {
                Text(error.orEmpty(), color = LocalFinanceColors.current.expense, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        enabled = !persistenceBusy,
                        colors = IconButtonDefaults.iconButtonColors(
                            contentColor = LocalFinanceColors.current.expense,
                            disabledContentColor = IconButtonDefaults.iconButtonColors().disabledContentColor,
                        ),
                        modifier = Modifier.size(48.dp).testTag("delete_transaction_button").semantics { contentDescription = "Delete transaction" },
                    ) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = null)
                    }
                }
                Button(
                    onClick = {
                        if (MoneyFormatter.parseAmountToCents(draft.amount).absoluteValue == 0) {
                            error = "Enter an amount"
                        } else {
                            val transactionToSave = draft.toTransaction()
                            if (isSynced && useForFuture && onSaveWithFutureRule != null) {
                                onSaveWithFutureRule(transactionToSave)
                            } else {
                                onSave(transactionToSave)
                            }
                        }
                    },
                    enabled = !persistenceBusy,
                    colors = ButtonDefaults.buttonColors(),
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .testTag("save_transaction_button"),
                ) {
                    BasicText(
                        text = when {
                            draft.effectiveFlowKind == FlowKind.TRANSFER -> "Save transfer"
                            draft.isExpense -> "Save expense"
                            else -> "Save income"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.labelLarge.copy(color = LocalContentColor.current, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = draft.localDateAtUtcStartOfDay())
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        val date = Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate()
                        onDraftChange(draft.copy(occurredAtEpochMillis = LocalDateTime.of(date, dateTime.toLocalTime()).toEpochMillis()))
                    }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } },
        ) { DatePicker(state = pickerState) }
    }
    if (showTimePicker) {
        PennyRichTimePickerDialog(
            initialHour = dateTime.hour,
            initialMinute = dateTime.minute,
            is24Hour = true,
            onDismiss = { showTimePicker = false },
            onConfirm = { hour, minute ->
                onDraftChange(
                    draft.copy(
                        occurredAtEpochMillis =
                            LocalDateTime
                                .of(
                                    dateTime.toLocalDate(),
                                    LocalTime.of(hour, minute),
                                ).toEpochMillis(),
                    ),
                )
                showTimePicker = false
            },
        )
    }
}

@Composable
private fun SyncedProviderSummary(
    draft: EditorDraft,
    dateTime: LocalDateTime,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth().testTag("synced_provider_summary"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Bank details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            StatusLine("Account", draft.accountName ?: draft.accountKey ?: "Unknown account")
            StatusLine("Posted", dateTime.format(ListDateFormatter))
            if (draft.transactedAtEpochMillis != null &&
                draft.transactedAtEpochMillis != draft.occurredAtEpochMillis
            ) {
                StatusLine(
                    "Transacted",
                    Instant
                        .ofEpochMilli(draft.transactedAtEpochMillis)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDateTime()
                        .format(ListDateFormatter),
                    Modifier.testTag("synced_transacted_at"),
                )
            }
            StatusLine(
                "Amount",
                MoneyFormatter.formatUsd(
                    TransactionSuggestions.signedCents(
                        MoneyFormatter.parseAmountToCents(draft.amount).absoluteValue,
                        draft.isExpense,
                    ),
                ),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                "Raw provider description",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                draft.providerDescription ?: draft.providerMerchant ?: "Unavailable",
                modifier = Modifier.testTag("synced_provider_description"),
            )
        }
    }
}

@Composable
private fun SyncedAdvancedDisclosure(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(role = Role.Button) { onExpandedChange(!expanded) }
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("synced_advanced_toggle"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(if (expanded) "Hide advanced" else "Advanced", fontWeight = FontWeight.SemiBold)
            Text(
                "Edit provider-owned amount, date, or type",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(if (expanded) "−" else "+", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun MoreDetailsDisclosure(
    dateTime: LocalDateTime,
    recurringInterval: RecurrenceInterval?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .animateContentSize(
                    animationSpec =
                        tween(
                            durationMillis = PennyMotion.DurationMedium,
                            easing = PennyMotion.StandardEasing,
                        ),
                ).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(role = Role.Button) { onExpandedChange(!expanded) }
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("more_details_toggle"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (expanded) "Hide details" else "More details",
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${dateTime.format(ListDateFormatter)} · ${recurringInterval?.label ?: "Does not repeat"}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (expanded) "−" else "+",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleLarge,
        )
    }
}

@Composable
private fun DateTimeField(
    label: String,
    value: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun TransferStatusToggle(
    isTransfer: Boolean,
    onTransferChange: (Boolean) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("transfer_status_control")
                .semantics {
                    stateDescription = if (isTransfer) "Treat as transfer" else "Not a transfer"
                },
    ) {
        SectionLabel("Transfer status")
        Spacer(Modifier.height(8.dp))
        PennyBinaryChoice(
            firstLabel = "Not a transfer",
            firstSelected = !isTransfer,
            onFirstClick = { onTransferChange(false) },
            firstModifier = Modifier.testTag("transfer_status_not_transfer"),
            secondLabel = "Treat as transfer",
            secondSelected = isTransfer,
            onSecondClick = { onTransferChange(true) },
            secondModifier = Modifier.testTag("transfer_status_transfer"),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(52.dp),
        )
    }
}

@Composable
private fun TransactionTypeToggle(
    isExpense: Boolean,
    onExpenseChange: (Boolean) -> Unit,
) {
    PennyBinaryChoice(
        firstLabel = "Expense",
        firstSelected = isExpense,
        onFirstClick = { onExpenseChange(true) },
        firstModifier = Modifier,
        secondLabel = "Income",
        secondSelected = !isExpense,
        onSecondClick = { onExpenseChange(false) },
        secondModifier = Modifier,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(52.dp),
    )
}

@Composable
private fun QuickEntry(
    draft: EditorDraft,
    amount: String,
    categories: List<CategoryOption>,
    date: LocalDate,
    height: androidx.compose.ui.unit.Dp,
    onKey: (String) -> Unit,
    onChange: (EditorDraft) -> Unit,
    onType: (Boolean) -> Unit,
    details: () -> Unit,
    modifier: Modifier,
) {
    val available = height - 130.dp
    val keyHeight = (available * .108f).coerceIn(48.dp, 72.dp)
    val readout = (available * .17f).coerceIn(76.dp, 119.dp)
    val formatted = MoneyFormatter.formatUsd(MoneyFormatter.parseAmountToCents(amount))
    val text = (if (draft.isExpense) "-" else "+") + formatted
    val options = remember(categories, draft.category) {
        CategoryCatalog.pickerOptions(categories, draft.category, expanded = false, collapsedLimit = 6).visible
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("quick_entry"), horizontalAlignment = Alignment.CenterHorizontally) {
        TransactionTypeToggle(draft.isExpense, onType)
        Box(Modifier.fillMaxWidth().heightIn(min = readout), contentAlignment = Alignment.Center) {
            BasicText(text, Modifier.fillMaxWidth().testTag("amount_display"), style = MaterialTheme.typography.displayMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFeatureSettings = "tnum", textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(14.sp, 56.sp))
        }
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
            val scroll = rememberScrollState()
            val chipBackground = MaterialTheme.colorScheme.surface
            Row(Modifier.weight(1f).drawWithContent {
                drawContent()
                val fade = 32.dp.toPx().coerceAtMost(size.width / 2)
                if (scroll.canScrollForward) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, chipBackground), size.width - fade, size.width))
                }
                if (scroll.canScrollBackward) {
                    drawRect(Brush.horizontalGradient(listOf(chipBackground, Color.Transparent), 0f, fade))
                }
            }.horizontalScroll(scroll).selectableGroup()) {
                options.forEach { option ->
                    val selected = draft.category == option.label
                    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).selectable(selected, role = Role.RadioButton) { onChange(draft.copy(category = option.label)) }.testTag("category_chip_${option.label.toCategoryChipTagSuffix()}").padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        Text(option.label, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp)
                    }
                }
            }
            TextButton(details, Modifier.heightIn(min = 48.dp).testTag("quick_details")) {
                Text(if (date == LocalDate.now()) "Today · Details ›" else "$date · Details ›", fontSize = 13.sp)
            }
        }
        AmountKeys(keyHeight, onKey, Modifier.padding(vertical = 12.dp))
    }
}

@Composable
private fun AmountPad(
    amount: String,
    isExpense: Boolean,
    onKey: (String) -> Unit,
) {
    val parsedAmount = MoneyFormatter.parseAmountToCents(amount).absoluteValue
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (isExpense) "Amount paid" else "Income received", style = MaterialTheme.typography.bodyMedium)
        Text(
            text = "${if (isExpense) "-" else "+"}${MoneyFormatter.formatUsd(parsedAmount)}",
            style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.fillMaxWidth().testTag("amount_display"),
            textAlign = TextAlign.Center,
        )
        AmountKeys(50.dp, onKey)
    }
}

@Composable
private fun AmountKeys(keyHeight: Dp, onKey: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(".", "0", "back")).forEach { keys ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                keys.forEach { key ->
                    KeypadButton(key, { onKey(key) }, Modifier.weight(1f).heightIn(min = keyHeight))
                }
            }
        }
    }
}

@Composable
private fun KeypadButton(
    key: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    Box(
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .testTag("amount_key_${key.toAmountKeyTagSuffix()}")
                .pennyPressScale(interactionSource)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surface)
                .clickable(
                    interactionSource = interactionSource,
                    indication = indication,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics {
                    if (key == "back") contentDescription = "Delete last digit"
                },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (key == "back") "⌫" else key, color = MaterialTheme.colorScheme.onSurface, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Modifier.pennyPressScale(interactionSource: MutableInteractionSource): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scaleFactor by
        animateFloatAsState(
            targetValue = if (isPressed) 0.97f else 1f,
            animationSpec = tween(durationMillis = PennyMotion.DurationShort, easing = PennyMotion.StandardEasing),
            label = "Penny press scale",
        )
    return scale(scaleFactor)
}

private fun String.toAmountKeyTagSuffix(): String =
    when (this) {
        "." -> "decimal"
        "back" -> "back"
        else -> this
    }

internal fun String.toCategoryChipTagSuffix(): String = lowercase(Locale.US).filter { it.isLetterOrDigit() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionSection(
    title: String,
    content: @Composable FlowRowScope.() -> Unit,
) {
    SectionLabel(title)
    Spacer(Modifier.height(8.dp))
    FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
internal fun SuggestionChip(
    label: String,
    selected: Boolean = false,
    testTag: String? = null,
    isSelection: Boolean = true,
    enabled: Boolean = true,
    accessibilityLabel: String? = null,
    onClick: () -> Unit,
) {
    val tagModifier = if (testTag == null) Modifier else Modifier.testTag(testTag)
    if (!isSelection) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = MaterialTheme.shapes.large,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = tagModifier.heightIn(min = 48.dp).widthIn(max = 220.dp).then(
                if (accessibilityLabel == null) Modifier else Modifier.semantics { contentDescription = accessibilityLabel },
            ),
        ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        return
    }
    val interactionModifier = Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    Box(
        modifier =
            tagModifier
                .heightIn(min = 48.dp)
                .widthIn(max = 220.dp)
                .clip(MaterialTheme.shapes.large)
                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer)
                .then(interactionModifier)
                .then(
                    if (accessibilityLabel == null) {
                        Modifier
                    } else {
                        Modifier.semantics { contentDescription = accessibilityLabel }
                    },
                ).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun flowTextFieldColors() =
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        cursorColor = MaterialTheme.colorScheme.primary,
    )

private data class LocationSuggestion(
    val displayName: String,
    val addressLine: String?,
)

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

private fun resolveLocationSuggestion(context: Context): LocationSuggestion? {
    if (!hasLocationPermission(context)) return null
    val location = lastKnownLocation(context) ?: return null
    val address = reverseGeocode(context, location)
    val addressLine = address?.getAddressLine(0)
    val displayName =
        address?.bestDisplayName()
            ?: "Near ${"%.4f".format(Locale.US, location.latitude)}, ${"%.4f".format(Locale.US, location.longitude)}"

    return LocationSuggestion(
        displayName = displayName,
        addressLine = addressLine,
    )
}

@SuppressLint("MissingPermission")
private fun lastKnownLocation(context: Context): Location? {
    val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

    return locationManager
        .getProviders(true)
        .mapNotNull { provider ->
            runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
}

@Suppress("DEPRECATION")
private fun reverseGeocode(
    context: Context,
    location: Location,
): Address? {
    if (!Geocoder.isPresent()) return null
    return runCatching {
        Geocoder(context, Locale.getDefault())
            .getFromLocation(location.latitude, location.longitude, 1)
            ?.firstOrNull()
    }.getOrNull()
}

private fun Address.bestDisplayName(): String? {
    val feature =
        featureName
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
    val street =
        listOfNotNull(
            subThoroughfare?.trim()?.takeIf { it.isNotBlank() },
            thoroughfare?.trim()?.takeIf { it.isNotBlank() },
        ).joinToString(" ").takeIf { it.isNotBlank() }
    val localityLabel =
        listOfNotNull(
            locality?.trim()?.takeIf { it.isNotBlank() },
            adminArea?.trim()?.takeIf { it.isNotBlank() },
        ).joinToString(", ").takeIf { it.isNotBlank() }

    return feature ?: street ?: localityLabel ?: getAddressLine(0)?.trim()?.takeIf { it.isNotBlank() }
}

internal fun localDateAtUtcStartOfDay(date: LocalDate): Long = date.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()

private fun EditorDraft.localDateAtUtcStartOfDay(): Long = localDateAtUtcStartOfDay(occurredAtDateTime().toLocalDate())

private fun parseDateTime(
    date: String,
    time: String,
): LocalDateTime? =
    try {
        LocalDateTime.of(LocalDate.parse(date, DateFormatter), LocalTime.parse(time, TimeFormatter))
    } catch (_: DateTimeParseException) {
        null
    }

private val DateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

internal val TimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal val ListDateFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")

internal val ShortDateFormatter = DateTimeFormatter.ofPattern("MMM d")

internal val RowTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

internal val AccessibilityDateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")

internal val AccessibilityDateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a")

internal val PagePadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)

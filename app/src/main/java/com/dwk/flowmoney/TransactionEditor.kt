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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue

@Composable
internal fun TransactionEditorSheet(
    state: EditorState,
    actions: EditorActions,
) {
    PennyFullScreenSheet(onDismiss = actions.dismiss, testTag = "editor_sheet") {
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
            failure = state.failure,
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

/** Below this height the amount and the number pad cannot stay above and below the form. */
private val PinnedKeypadMinHeight = 620.dp

/** A short window this large, such as a phone in landscape, puts them beside the form instead. */
private val SideKeypadMinHeight = 280.dp
private val SideKeypadMinWidth = 560.dp

/** [draft] reads the live draft, and [onDraftChange] applies an update to whatever it holds by then. */

@Composable
internal fun TransactionEditor(
    transaction: Transaction?,
    draft: () -> EditorDraft,
    suggestionHistory: TransactionSuggestionHistory,
    onDraftChange: ((EditorDraft) -> EditorDraft) -> Unit,
    onSave: (Transaction) -> Unit,
    onDelete: (() -> Unit)?,
    onCancel: () -> Unit,
    persistenceBusy: Boolean,
    modifier: Modifier = Modifier,
    onSaveWithFutureRule: ((Transaction) -> Unit)? = null,
    failure: String? = null,
) {
    val shown = draft()
    val isSynced = shown.source == "simplefin"
    val dateTime = remember(shown.occurredAtEpochMillis) { shown.occurredAtDateTime() }
    // Kept by draft, because [transaction] can still be loading when a restored editor opens.
    // The first key typed over a stored amount replaces it.
    var freshAmount by rememberSaveable(shown.id) { mutableStateOf(shown.id != null) }
    var detailsExpanded by rememberSaveable(shown.id) {
        mutableStateOf(shown.recurringIntervalName.isNotBlank())
    }
    var advancedExpanded by rememberSaveable(shown.id) { mutableStateOf(false) }
    var useForFuture by rememberSaveable(shown.id) { mutableStateOf(false) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var rejections by remember { mutableIntStateOf(0) }
    val shake = remember { Animatable(0f) }
    val reducedMotion = rememberPennyReducedMotion()
    val focusManager = LocalFocusManager.current
    val providerEditable = !isSynced || advancedExpanded

    LaunchedEffect(rejections) {
        if (rejections > 0 && !reducedMotion) {
            shake.animateTo(
                0f,
                keyframes {
                    durationMillis = 400
                    -8f at 80
                    8f at 160
                    -8f at 240
                    8f at 320
                },
            )
        }
    }

    fun change(update: (EditorDraft) -> EditorDraft) {
        error = null
        onDraftChange(update)
    }

    fun pressKey(key: PennyKey) {
        val replace = freshAmount && key != PennyKey.Delete
        freshAmount = false
        change { it.copy(amount = editorAmountAfter(if (replace) "" else it.amount, key)) }
    }

    fun savesRule() = isSynced && useForFuture && onSaveWithFutureRule != null

    fun missing(entry: EditorDraft): MissingEntry? =
        when {
            entry.amountCents == 0 -> MissingEntry.Amount
            entry.category.isBlank() && entry.effectiveFlowKind != FlowKind.TRANSFER &&
                (entry.pendingCategory == null || savesRule()) -> MissingEntry.Category
            else -> null
        }

    val missing = missing(shown)
    val saveLabel =
        when {
            missing != null -> missing.label
            transaction != null -> "Save changes ${MoneyFormatter.formatUsd(shown.amountCents)}"
            else -> "Save ${MoneyFormatter.formatUsd(shown.amountCents)}"
        }

    fun save() {
        val entry = draft()
        val rejection = missing(entry)
        if (rejection != null) {
            error = rejection.message
            rejections++
            return
        }
        val saved = entry.toTransaction()
        if (savesRule()) onSaveWithFutureRule?.invoke(saved) else onSave(saved)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val imeHeight = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
        // Sized without the keyboard, so that opening it does not rearrange the form.
        val fullHeight = maxHeight + imeHeight
        val pinned = fullHeight >= PinnedKeypadMinHeight
        val beside = !pinned && fullHeight >= SideKeypadMinHeight && maxWidth >= SideKeypadMinWidth
        val showKeys = providerEditable && imeHeight == 0.dp
        val keyHeight = (fullHeight * 0.064f).coerceIn(48.dp, 62.dp)
        val amountHeight = (fullHeight * 0.1f).coerceIn(64.dp, 130.dp)
        val amount: @Composable (Modifier) -> Unit = { size ->
            Box(
                size
                    .fillMaxWidth()
                    .graphicsLayer { translationX = shake.value.dp.toPx() }
                    // Tapping the amount leaves a text field, which brings the number pad back.
                    .pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
                contentAlignment = Alignment.Center,
            ) {
                PennyAmountDisplay(PennyAmountEntry(draft().amount), maxSize = if (beside) 64.dp else minOf(amountHeight, 88.dp))
            }
        }
        val keys: @Composable () -> Unit = {
            PennyNumberPad(
                onKey = ::pressKey,
                keyHeight = keyHeight,
                testTag = "amount_key",
                keyTag = { "amount_key_" + if (it == "dot") "decimal" else it },
            )
        }
        val header: @Composable () -> Unit = {
            EditorHeader(
                title = if (transaction == null) "Add transaction" else "Edit transaction",
                isExpense = shown.isExpense,
                typeEditable = providerEditable,
                onTypeChange = { expense ->
                    change { if (expense == it.isExpense) it else it.copy(isExpense = expense, category = "", pendingCategory = null) }
                },
                onClose = onCancel,
                onDelete = onDelete,
                busy = persistenceBusy,
            )
        }
        val message: @Composable () -> Unit = {
            (error ?: failure)?.let { text ->
                Text(
                    text,
                    Modifier.fillMaxWidth().testTag("editor_message").semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
        val form: @Composable (Modifier) -> Unit = { size ->
            val listState = rememberLazyListState()
            val scope = rememberCoroutineScope()

            // What a disclosure row reveals can start below the visible part of the form.
            fun reveal(key: String) {
                val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
                scope.launch {
                    withFrameNanos {}
                    listState.animateScrollToItem(row.index)
                }
            }
            LazyColumn(
                size.fillMaxWidth().testTag("transaction_editor_form"),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!pinned && !beside) {
                    item(key = "amount") { amount(Modifier.height(amountHeight)) }
                    if (showKeys) item(key = "keys") { keys() }
                }
                item(key = "category") {
                    val categories =
                        remember(suggestionHistory, shown.isExpense) {
                            suggestionHistory.categories(shown.isExpense).map { it.label }
                        }
                    PennyCategoryGrid(
                        categories = categories,
                        selected = shown.category.ifBlank { null },
                        suggested = shown.pendingCategory?.takeIf { it != "Other" },
                        onSelect = { category -> change { it.copy(category = category) } },
                        testTag = "editor_category",
                        tileTag = { "category_chip_${it.toCategoryChipTagSuffix()}" },
                    )
                }
                item(key = "merchant") {
                    if (isSynced) {
                        SyncedMerchantField(shown, onDraftChange)
                    } else {
                        MerchantField(draft, suggestionHistory, onDraftChange)
                    }
                }
                item(key = "date_note") {
                    DateAndNote(
                        date = dateTime.toLocalDate(),
                        note = { draft().note },
                        dateEnabled = providerEditable,
                        onPickDate = { showDatePicker = true },
                        onNoteChange = { note -> onDraftChange { it.copy(note = note) } },
                    )
                }
                item(key = "details_toggle") {
                    DisclosureRow(
                        title = "More details",
                        supporting = detailsSummary(shown, dateTime),
                        expanded = detailsExpanded,
                        onExpandedChange = {
                            detailsExpanded = it
                            if (it) reveal("details_toggle")
                        },
                        testTag = "more_details_toggle",
                    )
                }
                if (detailsExpanded) {
                    if (isSynced) {
                        item(key = "bank") { SyncedProviderSummary(shown, dateTime) }
                    }
                    item(key = "transfer") {
                        PennyGroup {
                            PennySwitchRow(
                                title = "Treat as transfer",
                                supporting = "Left out of spending and income",
                                checked = shown.effectiveFlowKind == FlowKind.TRANSFER,
                                onCheckedChange = { transfer ->
                                    val kind = if (transfer) FlowKind.TRANSFER else FlowKind.NORMAL
                                    change { it.copy(flowKindOverride = if (kind == it.flowKind) null else kind) }
                                },
                                testTag = "transfer_status_control",
                            )
                            if (isSynced) {
                                PennySwitchRow(
                                    title = "Use for this merchant from now on",
                                    checked = useForFuture,
                                    onCheckedChange = { useForFuture = it },
                                    testTag = "synced_use_future",
                                )
                            }
                        }
                    }
                    if (providerEditable) {
                        item(key = "time") {
                            EditorButtonField(
                                icon = PennyIcons.Clock,
                                text = dateTime.toLocalTime().format(TimeFormatter),
                                description = "Time, ${dateTime.toLocalTime().format(TimeFormatter)}",
                                onClick = { showTimePicker = true },
                                modifier = Modifier.fillMaxWidth().testTag("time_picker_button"),
                            )
                        }
                    }
                    if (!isSynced) {
                        item(key = "repeat") { RepeatChoice(shown.recurringIntervalName, onDraftChange) }
                        item(key = "location") { LocationChoice(shown.merchant, onDraftChange) }
                    }
                    if (isSynced) {
                        item(key = "advanced_toggle") {
                            DisclosureRow(
                                title = "Edit bank details",
                                supporting = "Amount, date and type",
                                expanded = advancedExpanded,
                                onExpandedChange = {
                                    advancedExpanded = it
                                    if (it) reveal("advanced_toggle")
                                },
                                testTag = "synced_advanced_toggle",
                            )
                        }
                        if (advancedExpanded) {
                            item(key = "advanced_warning") {
                                Text(
                                    "Amount, date and type come from your bank and may change on the next sync.",
                                    Modifier.padding(horizontal = 4.dp).testTag("synced_advanced_warning"),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
        val saveButton: @Composable () -> Unit = {
            PennyButton(
                text = saveLabel,
                onClick = ::save,
                style = PennyButtonStyle.Primary,
                enabled = !persistenceBusy,
                dimmed = missing != null,
                testTag = "save_transaction_button",
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            )
        }

        if (beside) {
            Row(
                Modifier.widthIn(max = 960.dp).fillMaxSize().align(Alignment.TopCenter).testTag("transaction_editor"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f).fillMaxHeight().padding(bottom = 4.dp)) {
                    amount(Modifier.weight(1f))
                    if (showKeys) keys()
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    header()
                    message()
                    form(Modifier.weight(1f).pennySheetRise())
                    saveButton()
                }
            }
        } else {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxSize().align(Alignment.TopCenter).testTag("transaction_editor"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                header()
                if (pinned) amount(Modifier.height(amountHeight))
                message()
                // A window too short to pin the keys has them inside the form.
                form(Modifier.weight(1f).then(if (pinned) Modifier.pennySheetRise() else Modifier))
                if (pinned && showKeys) keys()
                saveButton()
            }
        }
    }

    if (showDatePicker) {
        PennyMonthCalendarSheet(
            selected = dateTime.toLocalDate(),
            today = LocalDate.now(),
            onSelect = { date ->
                onDraftChange { it.copy(occurredAtEpochMillis = it.occurredAtDateTime().with(date).toEpochMillis()) }
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false },
        )
    }
    if (showTimePicker) {
        PennyRichTimePickerDialog(
            initialHour = dateTime.hour,
            initialMinute = dateTime.minute,
            onDismiss = { showTimePicker = false },
            onConfirm = { hour, minute ->
                val time = LocalTime.of(hour, minute)
                onDraftChange { it.copy(occurredAtEpochMillis = it.occurredAtDateTime().with(time).toEpochMillis()) }
                showTimePicker = false
            },
        )
    }
}

private enum class MissingEntry(
    val label: String,
    val message: String,
) {
    Amount("Enter an amount", "Enter an amount above $0"),
    Category("Choose a category", "Choose a category to save"),
}

private val EditorDraft.amountCents: Int
    get() = MoneyFormatter.parseAmountToCents(amount).absoluteValue

/** The amount text after [key], unchanged when the key would exceed two decimals or the storable range. */
private fun editorAmountAfter(
    amount: String,
    key: PennyKey,
): String =
    when (key) {
        PennyKey.Delete -> amount.dropLast(1)
        PennyKey.Decimal -> if ('.' in amount) amount else amount.ifBlank { "0" } + "."
        is PennyKey.Digit -> {
            val candidate = if (amount == "0") key.value.toString() else amount + key.value
            val whole = candidate.substringBefore('.')
            val fraction = candidate.substringAfter('.', "")
            candidate.takeIf {
                fraction.length <= 2 && whole.length <= 8 &&
                    whole.toLong() * 100 + fraction.padEnd(2, '0').toLong() <= Int.MAX_VALUE
            } ?: amount
        }
    }

@Composable
private fun EditorHeader(
    title: String,
    isExpense: Boolean,
    typeEditable: Boolean,
    onTypeChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    onDelete: (() -> Unit)?,
    busy: Boolean,
) {
    val close: @Composable () -> Unit = {
        PennyIconButton(PennyIcons.Close, "Close", onClose, enabled = !busy, testTag = "editor_close")
    }
    val delete: @Composable () -> Unit = {
        if (onDelete != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.error) {
                PennyIconButton(
                    PennyIcons.Delete,
                    "Delete transaction",
                    onDelete,
                    enabled = !busy,
                    testTag = "delete_transaction_button",
                )
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
    val type: @Composable (Modifier) -> Unit = { modifier ->
        if (typeEditable) {
            PennySegmentedControl(
                options = listOf("Expense", "Income"),
                selectedIndex = if (isExpense) 0 else 1,
                onSelect = { onTypeChange(it == 0) },
                modifier = modifier,
                testTag = "editor_type",
            )
        } else {
            Text(
                title,
                modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
    // Large text gives the type choice a row of its own, so that its labels are not broken.
    if (pennyLargeText()) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                close()
                delete()
            }
            type(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            close()
            type(Modifier.weight(1f))
            delete()
        }
    }
}

@Composable
private fun EditorField(
    value: String,
    onValueChange: (String) -> Unit,
    icon: ImageVector,
    placeholder: String,
    capitalization: KeyboardCapitalization,
    testTag: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier =
            modifier
                .onFocusChanged {
                    focused = it.isFocused
                    onFocusChanged(it.isFocused)
                }.testTag(testTag)
                .semantics { contentDescription = placeholder },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 3,
        keyboardOptions = KeyboardOptions(capitalization = capitalization, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        decorationBox = { field ->
            Row(
                Modifier
                    .heightIn(min = 52.dp)
                    .background(colors.surfaceContainer, shape)
                    .border(3.dp, if (focused) colors.primary else Color.Transparent, shape)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    }
                    field()
                }
            }
        },
    )
}

@Composable
private fun EditorButtonField(
    icon: ImageVector,
    text: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MerchantField(
    readDraft: () -> EditorDraft,
    history: TransactionSuggestionHistory,
    onDraftChange: ((EditorDraft) -> EditorDraft) -> Unit,
) {
    val draft = readDraft()
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorField(
            value = draft.merchant,
            onValueChange = { merchant -> onDraftChange { it.copy(merchant = merchant) } },
            icon = PennyIcons.Store,
            placeholder = if (draft.isExpense) "Merchant (optional)" else "From (optional)",
            capitalization = KeyboardCapitalization.Words,
            testTag = "merchant_field",
            modifier = Modifier.fillMaxWidth(),
            onFocusChanged = { focused = it },
        )
        if (focused) {
            val suggestions =
                remember(history, draft.merchant, draft.category, draft.isExpense) {
                    TransactionSuggestions.merchantSuggestions(history, draft.merchant, draft.category, draft.isExpense)
                        .filter { it != draft.merchant }
                }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { suggestion ->
                    PennyChip(suggestion, { onDraftChange { it.copy(merchant = suggestion) } }, testTag = "merchant_suggestion")
                }
            }
        }
    }
}

/** Edits the display name of a bank row; clearing it returns to the bank's own name. */
@Composable
private fun SyncedMerchantField(
    draft: EditorDraft,
    onDraftChange: ((EditorDraft) -> EditorDraft) -> Unit,
) {
    val provider = rememberSaveable(draft.id) { draft.providerMerchant ?: draft.merchant }
    var text by rememberSaveable(draft.id) { mutableStateOf(draft.merchantOverride ?: draft.merchant) }
    EditorField(
        value = text,
        onValueChange = { value ->
            text = value
            val override = value.takeIf { it.isNotBlank() && it != provider }
            onDraftChange { it.copy(merchantOverride = override, merchant = override ?: provider) }
        },
        icon = PennyIcons.Store,
        placeholder = provider.ifBlank { "Merchant" },
        capitalization = KeyboardCapitalization.Words,
        testTag = "merchant_override_field",
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DateAndNote(
    date: LocalDate,
    note: () -> String,
    dateEnabled: Boolean,
    onPickDate: () -> Unit,
    onNoteChange: (String) -> Unit,
) {
    val label = editorDateLabel(date, LocalDate.now())
    val dateField: @Composable (Modifier) -> Unit = { modifier ->
        EditorButtonField(
            icon = PennyIcons.Calendar,
            text = label,
            description = "Date, $label",
            onClick = onPickDate,
            enabled = dateEnabled,
            modifier = modifier.testTag("date_picker_button"),
        )
    }
    val noteField: @Composable (Modifier) -> Unit = { modifier ->
        EditorField(
            value = note(),
            onValueChange = onNoteChange,
            icon = PennyIcons.Note,
            placeholder = "Note",
            capitalization = KeyboardCapitalization.Sentences,
            testTag = "note_field",
            modifier = modifier,
            singleLine = false,
        )
    }
    if (pennyLargeText()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            dateField(Modifier.fillMaxWidth())
            noteField(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            dateField(Modifier)
            noteField(Modifier.weight(1f))
        }
    }
}

private fun editorDateLabel(
    date: LocalDate,
    today: LocalDate,
): String =
    when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        date.year == today.year -> date.format(ShortDateFormatter)
        else -> date.format(AccessibilityDateFormatter)
    }

private fun detailsSummary(
    draft: EditorDraft,
    dateTime: LocalDateTime,
): String =
    if (draft.source == "simplefin") {
        draft.accountName ?: "Bank details"
    } else {
        val repeat = draft.recurringIntervalName.toRecurrenceIntervalOrNull()?.label ?: "Does not repeat"
        listOfNotNull(draft.accountName?.ifBlank { null }, dateTime.toLocalTime().format(TimeFormatter), repeat).joinToString(", ")
    }

@Composable
private fun DisclosureRow(
    title: String,
    supporting: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    testTag: String,
) {
    PennyRow(
        title = title,
        supporting = supporting,
        onClick = { onExpandedChange(!expanded) },
        trailing = {
            Icon(PennyIcons.Next, contentDescription = null, Modifier.rotate(if (expanded) 90f else 0f))
        },
        stackTrailing = false,
        first = true,
        last = true,
        testTag = testTag,
        modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatChoice(
    intervalName: String,
    onDraftChange: ((EditorDraft) -> EditorDraft) -> Unit,
) {
    Column {
        SectionLabel("Repeats")
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (listOf(null) + RecurrenceInterval.entries).forEach { interval ->
                val name = interval?.name.orEmpty()
                PennyChip(
                    label = interval?.label ?: "Off",
                    onClick = { onDraftChange { it.copy(recurringIntervalName = name) } },
                    selected = intervalName == name,
                    testTag = "recurring_chip_${interval?.name?.lowercase(Locale.US) ?: "off"}",
                )
            }
        }
    }
}

/** Fills an empty merchant and note from the last known position. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocationChoice(
    merchant: String,
    onDraftChange: ((EditorDraft) -> EditorDraft) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var suggestion by rememberSaveable { mutableStateOf<String?>(null) }
    val latestOnDraftChange by rememberUpdatedState(onDraftChange)

    fun loadNearbySuggestion() {
        scope.launch {
            status = "Finding nearby address..."
            val nearby = withContext(Dispatchers.IO) { resolveLocationSuggestion(context) }
            if (nearby == null) {
                status = "No recent location available"
            } else {
                suggestion = nearby.displayName
                status = "Nearby address ready"
                latestOnDraftChange {
                    it.copy(
                        merchant = it.merchant.ifBlank { nearby.displayName },
                        note = it.note.ifBlank { nearby.addressLine.orEmpty() },
                    )
                }
            }
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) loadNearbySuggestion() else status = "Location permission not granted"
        }
    Column {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PennyChip(
                label = "Near me",
                icon = PennyIcons.Place,
                onClick = {
                    if (hasLocationPermission(context)) {
                        loadNearbySuggestion()
                    } else {
                        permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                },
            )
            suggestion?.let { place ->
                PennyChip(place, { onDraftChange { it.copy(merchant = place) } }, selected = merchant == place)
            }
        }
        status?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SyncedProviderSummary(
    draft: EditorDraft,
    dateTime: LocalDateTime,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(24.dp))
            .padding(20.dp)
            .testTag("synced_provider_summary"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Bank details", style = MaterialTheme.typography.titleMedium)
        BankDetail("Account", draft.accountName ?: draft.accountKey ?: "Unknown account")
        BankDetail("Posted", dateTime.format(ListDateFormatter))
        if (draft.transactedAtEpochMillis != null && draft.transactedAtEpochMillis != draft.occurredAtEpochMillis) {
            BankDetail(
                "Transacted",
                Instant
                    .ofEpochMilli(draft.transactedAtEpochMillis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDateTime()
                    .format(ListDateFormatter),
                Modifier.testTag("synced_transacted_at"),
            )
        }
        BankDetail(
            "Amount",
            (if (draft.isExpense) "" else "+") +
                MoneyFormatter.formatUsd(MoneyFormatter.parseAmountToCents(draft.amount).absoluteValue),
        )
        Text(
            "Bank description",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            draft.providerDescription ?: draft.providerMerchant ?: "Unavailable",
            modifier = Modifier.testTag("synced_provider_description"),
        )
    }
}

internal fun String.toCategoryChipTagSuffix(): String = lowercase(Locale.US).filter { it.isLetterOrDigit() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BankDetail(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
    )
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

internal val ListDateFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")

internal val ShortDateFormatter = DateTimeFormatter.ofPattern("MMM d")

internal val TimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

internal val AccessibilityDateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")

internal val AccessibilityDateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a")

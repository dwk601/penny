package com.dwk.flowmoney

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateHolder
import android.content.ComponentName
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

internal fun csvAdvertisedLength(probe: () -> Long): Long = runCatching(probe).getOrDefault(-1L)

internal suspend fun refreshPennyWidgets(context: Context) {
    PennyWidgetProvider.refreshAll(context)
}

internal suspend fun bestEffortWidgetRefresh(refresh: suspend () -> Unit) {
    try {
        refresh()
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Throwable) {
        // Widget updates are best-effort after transaction persistence has committed.
    }
}

internal enum class DataOperation(
    val label: String,
) {
    Import("Importing CSV"),
    Export("Exporting CSV"),
    Connect("Connecting bank"),
    StartOver("Starting over"),
    Sync("Syncing bank"),
    UpdateAutomaticSyncs("Saving sync schedule"),
    DeleteMerchantRule("Deleting merchant rule"),
    Disconnect("Disconnecting bank"),
    ResetDays("Resetting days"),
    RestoreDays("Restoring reset days"),
}

internal fun pickerResultOperation(
    uri: Uri?,
    operation: DataOperation,
): DataOperation? = uri?.let { operation }

private data class PendingMerchantRuleConflictRequest(
    val originatingTransactionId: String,
    val category: String,
    val merchantOverride: String?,
    val existingRule: MerchantRuleEntity,
    val proposedRule: MerchantRuleEntity,
    val edit: TransactionEdit? = null,
)

private data class PendingDeleteRequest(
    val transaction: Transaction,
    val closeEditor: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlowMoneyApp(
    viewModel: MainViewModel,
    destination: PennyDestination? = null,
    onDestinationHandled: () -> Unit = {},
    transactionWidgetRefresh: suspend (Context) -> Unit = ::refreshPennyWidgets,
    coldStartSimpleFinSync: suspend () -> SimpleFinSyncResult? = viewModel::syncSimpleFinIfStale,
    connectSimpleFin: suspend (String) -> SimpleFinSyncResult = viewModel::connectSimpleFin,
    retryPendingSimpleFinConnection: suspend () -> SimpleFinSyncResult = viewModel::retryPendingSimpleFinConnection,
    cancelPendingSimpleFinConnection: suspend () -> Unit = viewModel::cancelPendingSimpleFinConnection,
    manualSimpleFinSync: suspend () -> SimpleFinSyncResult = viewModel::syncSimpleFinNow,
    appSnackbarHostState: SnackbarHostState? = null,
    resetDaysClock: Clock = Clock.systemDefaultZone(),
    resetDaysZoneId: ZoneId = ZoneId.systemDefault(),
    syncHealthClock: Clock = Clock.systemDefaultZone(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rememberedAppSnackbarHostState = remember { SnackbarHostState() }
    val snackbarHostState = appSnackbarHostState ?: rememberedAppSnackbarHostState
    val dataSnackbarHostState = remember { SnackbarHostState() }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DateChangeEffect(viewModel)
    var merchantRules by remember(viewModel) { mutableStateOf<List<MerchantRuleEntity>?>(null) }
    val viewModelMutationBusy by viewModel.mutationBusy.collectAsStateWithLifecycle()
    val pendingRangeReset by viewModel.pendingRangeReset.collectAsStateWithLifecycle()
    val syncHealthNow = rememberSyncHealthNow(syncHealthClock, uiState.simpleFin.profile)
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var editorSessionId by rememberSaveable { mutableStateOf(0) }
    var navigationState by rememberSaveable(stateSaver = DashboardNavigationStateSaver) {
        mutableStateOf(DashboardNavigationState())
    }
    var editorDraft by rememberSaveable(stateSaver = EditorDraftSaver) { mutableStateOf(newEditorDraft()) }
    var originalEditorDraft by rememberSaveable(stateSaver = EditorDraftSaver) { mutableStateOf(newEditorDraft()) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorFailure by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewUndoJob by remember { mutableStateOf<Job?>(null) }
    var limitUndoJob by remember { mutableStateOf<Job?>(null) }
    var persistenceBusy by remember { mutableStateOf(false) }
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    var pendingWidgetQuickAddAfterDiscard by rememberSaveable { mutableStateOf(false) }
    var pendingQuickAddCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var activityFilter by rememberSaveable(stateSaver = TransactionFilter.Saver) { mutableStateOf(TransactionFilter()) }
    var limitTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val preferences = remember(context) { PennyPreferences.get(context) }
    val gemini = remember(context) { GeminiSettingsController(context, scope) }
    val geminiState by gemini.state.collectAsStateWithLifecycle()
    val settings by preferences.settings.collectAsStateWithLifecycle()
    var dataOperation by remember { mutableStateOf<DataOperation?>(null) }
    var showDisconnectConfirmation by rememberSaveable { mutableStateOf(false) }
    var resetDaysConfirmation by remember { mutableStateOf<ResetDaysRequest?>(null) }
    var resetDaysFailure by rememberSaveable { mutableStateOf<String?>(null) }
    var resetDaysRecountRequest by rememberSaveable { mutableStateOf(0) }
    var resetDaysReselectRequest by rememberSaveable { mutableStateOf(0) }
    var pendingMerchantRuleConflict by remember { mutableStateOf<PendingMerchantRuleConflictRequest?>(null) }
    var pendingDeleteRequest by remember { mutableStateOf<PendingDeleteRequest?>(null) }
    val selectedTab = navigationState.selectedTab
    val route = navigationState.route
    val showSettings = route == PennyRoute.Settings
    val editorDirty = editorDraft != originalEditorDraft
    val editorMutationBusy = persistenceBusy || viewModelMutationBusy

    // Loads again when a data operation ends, because a sync records a new categorization run.
    LaunchedEffect(showSettings, dataOperation == null) {
        if (showSettings && dataOperation == null) gemini.load()
    }

    LaunchedEffect(viewModel, uiState.isLoading, showSettings) {
        merchantRules = null
        if (!uiState.isLoading && showSettings) {
            viewModel.merchantRules.collect { rules -> merchantRules = rules }
        }
    }

    LaunchedEffect(uiState.isLoading) {
        navigationState =
            completeColdStartNavigation(
                state = navigationState,
                isLoading = uiState.isLoading,
            )
    }

    LaunchedEffect(viewModel) {
        viewModel.initializationErrorEvents.collect { snackbarHostState.showSnackbar(it) }
    }

    LaunchedEffect(viewModel, snackbarHostState) {
        while (true) {
            val pending = viewModel.pendingRangeReset.first { it != null } ?: continue
            val id = pending.id
            val rangeLabel = resetDaysRangeLabel(pending.range)
            viewModel.refreshWidgetsAfterRangeReset(id) {
                bestEffortWidgetRefresh { transactionWidgetRefresh(context.applicationContext) }
            }
            var retryMessage: String? = null
            while (true) {
                val current = viewModel.pendingRangeReset.value
                if (current == null || current.id != id) break
                when (current.status) {
                    PendingRangeResetStatus.Restoring -> {
                        viewModel.pendingRangeReset.first {
                            it == null || it.id != id || it.status != PendingRangeResetStatus.Restoring
                        }
                        continue
                    }

                    PendingRangeResetStatus.Restored -> {
                        val completed =
                            viewModel.completePendingRangeResetRestore(id) {
                                bestEffortWidgetRefresh { transactionWidgetRefresh(context.applicationContext) }
                            }
                        if (completed) snackbarHostState.showSnackbar(rangeRestoredMessage(rangeLabel, current))
                        break
                    }

                    PendingRangeResetStatus.RestoreFailed -> {
                        retryMessage = "Could not restore $rangeLabel."
                    }

                    PendingRangeResetStatus.Available -> {
                        Unit
                    }
                }
                val itemLabel = if (current.count.affectedCount == 1L) "item" else "items"
                val result =
                    snackbarHostState.showSnackbar(
                        message = retryMessage ?: "Reset $rangeLabel: ${current.count.affectedCount} $itemLabel removed",
                        actionLabel = if (retryMessage == null) "Undo" else "Retry",
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                if (result != SnackbarResult.ActionPerformed) {
                    if (viewModel.dismissPendingRangeReset(id)) break
                    continue
                }
                retryMessage =
                    when (viewModel.restorePendingRangeReset(id)) {
                        PendingRangeResetRestoreResult.Restored -> {
                            null
                        }

                        PendingRangeResetRestoreResult.Failed -> {
                            "Could not restore $rangeLabel."
                        }

                        PendingRangeResetRestoreResult.Busy -> {
                            "Could not restore $rangeLabel while another transaction change is running."
                        }

                        PendingRangeResetRestoreResult.AlreadyHandled -> {
                            break
                        }
                    }
            }
        }
    }

    fun openQuickAdd(category: String?) {
        editorId = null
        editorFailure = null
        val draft = widgetQuickAddDraft(uiState.suggestionHistory)
        editorDraft = category?.let { draft.copy(category = it) } ?: draft
        originalEditorDraft = editorDraft
        editorSessionId += 1
        showSheet = true
    }

    LaunchedEffect(destination, uiState.isLoading) {
        val requested = destination ?: return@LaunchedEffect
        navigationState = navigationState.open(requested, YearMonth.from(uiState.budget.today))
        if (requested is PennyDestination.AddTransaction) {
            // Suggestions need the loaded history.
            if (uiState.isLoading) return@LaunchedEffect
            limitTarget = null
            if (showSheet && editorDirty) {
                pendingQuickAddCategory = requested.category
                pendingWidgetQuickAddAfterDiscard = true
                showDiscardDialog = true
            } else {
                openQuickAdd(requested.category)
            }
        } else {
            limitTarget = null
            if (showSheet && !editorDirty) showSheet = false
        }
        onDestinationHandled()
    }

    LaunchedEffect(Unit) {
        try {
            val result = coldStartSimpleFinSync()
            if (result is SimpleFinSyncResult.Success && (result.inserted > 0 || result.updated > 0)) {
                bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Throwable) {
            // Automatic startup sync is best-effort; do not expose failure details from bank data paths.
        }
    }

    fun deleteWithUndo(request: PendingDeleteRequest) {
        val transaction = request.transaction
        val description = transaction.deleteDescription()
        scope.launch {
            try {
                val deleted =
                    try {
                        viewModel.delete(transaction.id)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Throwable) {
                        pendingDeleteRequest = null
                        persistenceBusy = false
                        val message = "Could not delete $description"
                        if (request.closeEditor) editorFailure = message else snackbarHostState.showSnackbar(message)
                        return@launch
                    }

                pendingDeleteRequest = null
                if (request.closeEditor) showSheet = false
                persistenceBusy = false
                if (deleted == null) {
                    snackbarHostState.showSnackbar("Already deleted: $description")
                    return@launch
                }
                bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                val result =
                    snackbarHostState.showSnackbar(
                        message = "Deleted $description",
                        actionLabel = "Undo",
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                if (result == SnackbarResult.ActionPerformed) {
                    val restored =
                        try {
                            persistenceBusy = true
                            viewModel.restoreDeletedTransaction(deleted)
                            true
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (_: Throwable) {
                            false
                        } finally {
                            persistenceBusy = false
                        }
                    if (!restored) {
                        snackbarHostState.showSnackbar("Could not restore $description.")
                        return@launch
                    }
                    bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                }
            } finally {
                persistenceBusy = false
            }
        }
    }

    fun openTransactionEditor(transaction: Transaction) {
        editorId = transaction.id
        editorFailure = null
        editorDraft = transaction.toEditorDraft().awaitingCategory()
        originalEditorDraft = editorDraft
        editorSessionId += 1
        showSheet = true
    }

    fun requestEditorDismissal() {
        if (persistenceBusy || viewModel.mutationBusy.value) return
        // Read live: the sheet can hold an earlier composition's reference to this function.
        if (editorDraft != originalEditorDraft) showDiscardDialog = true else showSheet = false
    }

    fun requestDelete(
        transaction: Transaction,
        closeEditor: Boolean = false,
    ) {
        if (pendingDeleteRequest != null || persistenceBusy || viewModel.mutationBusy.value) return
        pendingDeleteRequest = PendingDeleteRequest(transaction, closeEditor)
    }

    fun confirmDelete() {
        val request = pendingDeleteRequest ?: return
        if (persistenceBusy || viewModel.mutationBusy.value) return
        persistenceBusy = true
        deleteWithUndo(request)
    }

    suspend fun offerReviewUndo(
        message: String,
        undo: suspend () -> Unit,
    ) {
        bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
        // Only the latest review can be undone; an older Undo must not hide it.
        reviewUndoJob?.cancel()
        reviewUndoJob = currentCoroutineContext().job
        val result =
            snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
        reviewUndoJob = null
        if (result == SnackbarResult.ActionPerformed) {
            try {
                undo()
                bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar("Could not undo review.")
            }
        }
    }

    suspend fun completeMerchantRuleSave(
        request: PendingMerchantRuleConflictRequest,
        applied: MerchantRuleSaveResult.Applied,
    ) {
        if (request.edit == null) {
            offerReviewUndo(
                message = "Reviewed as ${request.category} and saved future rule",
                undo = { viewModel.undoMerchantRuleSave(applied.undoToken) },
            )
            return
        }

        originalEditorDraft = editorDraft
        showSheet = false
        persistenceBusy = false
        offerReviewUndo(
            message = "Saved transaction and future rule",
            undo = { viewModel.undoMerchantRuleSave(applied.undoToken) },
        )
    }

    fun saveMerchantRule(
        originatingTransactionId: String,
        category: String,
        merchantOverride: String?,
        confirmedRule: MerchantRuleEntity? = null,
        edit: TransactionEdit? = null,
    ) {
        if (persistenceBusy || viewModel.mutationBusy.value) return
        val isEditorSave = edit != null
        if (isEditorSave) persistenceBusy = true
        scope.launch {
            try {
                val result =
                    viewModel.saveAndApplyMerchantRule(
                        originatingTransactionId = originatingTransactionId,
                        category = category,
                        merchantOverride = merchantOverride,
                        confirmedRule = confirmedRule,
                        edit = edit,
                    )
                when (result) {
                    is MerchantRuleSaveResult.Applied -> {
                        pendingMerchantRuleConflict = null
                        completeMerchantRuleSave(
                            request =
                                PendingMerchantRuleConflictRequest(
                                    originatingTransactionId = originatingTransactionId,
                                    category = category,
                                    merchantOverride = merchantOverride,
                                    existingRule = result.rule,
                                    proposedRule = result.rule,
                                    edit = edit,
                                ),
                            applied = result,
                        )
                    }

                    is MerchantRuleSaveResult.Conflict -> {
                        pendingMerchantRuleConflict =
                            PendingMerchantRuleConflictRequest(
                                originatingTransactionId = originatingTransactionId,
                                category = category,
                                merchantOverride = merchantOverride,
                                existingRule = result.existingRule,
                                proposedRule = result.proposedRule,
                                edit = edit,
                            )
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                if (isEditorSave && showSheet) {
                    editorFailure =
                        (failure as? TransactionEditRejectedException)?.message
                            ?: "Could not save transaction and future rule."
                } else {
                    snackbarHostState.showSnackbar("Could not save future rule.")
                }
            } finally {
                if (isEditorSave) persistenceBusy = false
            }
        }
    }

    fun categorizeAndReview(
        transaction: Transaction,
        category: String,
        useForFuture: Boolean,
    ) {
        if (persistenceBusy || viewModel.mutationBusy.value) return
        if (useForFuture) {
            saveMerchantRule(
                originatingTransactionId = transaction.id,
                category = category,
                merchantOverride = transaction.merchantOverride,
            )
            return
        }
        scope.launch {
            try {
                val token = viewModel.categorizeAndReview(listOf(transaction.id), category)
                check(token.transactionStates.singleOrNull()?.id == transaction.id) { "Review queue changed" }
                offerReviewUndo("${transaction.merchant.ifBlank { "Transaction" }} saved as $category") {
                    viewModel.restoreReview(token)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar("Could not review transaction.")
            }
        }
    }

    fun bulkCategorizeAndReview(
        ids: List<String>,
        category: String,
    ) {
        if (ids.isEmpty() || persistenceBusy || viewModel.mutationBusy.value) return
        scope.launch {
            try {
                val token = viewModel.categorizeAndReview(ids, category)
                offerReviewUndo("${ids.size} ${if (ids.size == 1) "transaction" else "transactions"} saved as $category") {
                    viewModel.restoreReview(token)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar("Could not review selected transactions.")
            }
        }
    }

    fun bulkAcceptAsOther(ids: List<String>) {
        if (ids.isEmpty() || persistenceBusy || viewModel.mutationBusy.value) return
        scope.launch {
            try {
                val token = viewModel.acceptAsOther(ids)
                offerReviewUndo(reviewAcceptedMessage(ids.size)) {
                    viewModel.restoreReview(token)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar("Could not accept selected transactions.")
            }
        }
    }

    fun changeLimit(
        target: BudgetTarget,
        limitCents: Long?,
    ) {
        limitTarget = null
        val name = (target as? BudgetTarget.Category)?.name
        scope.launch {
            try {
                val token =
                    if (limitCents == null) viewModel.removeLimit(target) else viewModel.setLimit(target, limitCents)
                val subject = name?.let { "$it limit" } ?: "Monthly budget"
                val message =
                    if (limitCents == null) "$subject removed" else "$subject set to ${MoneyFormatter.formatUsd(limitCents)}"
                // Only the latest limit change can be undone, so its older offer is withdrawn. Other offers stay.
                limitUndoJob?.cancel()
                limitUndoJob = currentCoroutineContext().job
                val result =
                    snackbarHostState.showSnackbar(message = message, actionLabel = "Undo", duration = SnackbarDuration.Long)
                limitUndoJob = null
                if (result == SnackbarResult.ActionPerformed) viewModel.undoLimit(token)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar("Could not change the budget.")
            }
        }
    }

    fun acceptSuggestions(suggestionsById: Map<String, SeenSuggestion>) {
        if (suggestionsById.isEmpty() || persistenceBusy || viewModel.mutationBusy.value) return
        scope.launch {
            try {
                val token = viewModel.acceptSuggestions(suggestionsById)
                val count = suggestionsById.size
                offerReviewUndo("$count ${if (count == 1) "suggestion" else "suggestions"} accepted") {
                    viewModel.restoreReview(token)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: SuggestionsChangedException) {
                snackbarHostState.showSnackbar("Suggestions changed. Review them and accept again.")
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar("Could not accept suggestions.")
            }
        }
    }

    fun requestManualSimpleFinSync(hostState: SnackbarHostState = snackbarHostState) {
        if (dataOperation != null) return
        dataOperation = DataOperation.Sync
        scope.launch {
            var message = "Bank sync failed"
            try {
                val result = manualSimpleFinSync()
                if (result is SimpleFinSyncResult.Success && (result.inserted > 0 || result.updated > 0)) {
                    bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                }
                message = result.snackbarMessage()
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                message = "Bank sync failed"
            } finally {
                dataOperation = null
            }
            hostState.showSnackbar(message)
        }
    }

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val callbackOperation = pickerResultOperation(uri, DataOperation.Import)
            if (callbackOperation == null) {
                dataOperation = null
                return@rememberLauncherForActivityResult
            }
            val resultUri = uri ?: return@rememberLauncherForActivityResult
            dataOperation = callbackOperation
            scope.launch {
                var message = "Import failed"
                try {
                    val csv =
                        withContext(Dispatchers.IO) {
                            val resolver = context.contentResolver
                            val advertisedLength =
                                csvAdvertisedLength {
                                    resolver.openAssetFileDescriptor(resultUri, "r")?.use { it.length } ?: -1L
                                }
                            StrictUtf8Reader.read(
                                resolver.openInputStream(resultUri) ?: error("Could not open CSV"),
                                5 * 1024 * 1024,
                                advertisedLength,
                            )
                        }
                    val importedCount = viewModel.importCsv(csv)
                    if (importedCount > 0) {
                        bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                    }
                    message = "Imported $importedCount transactions"
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Throwable) {
                    message = "Import failed"
                } finally {
                    dataOperation = null
                }
                dataSnackbarHostState.showSnackbar(message)
            }
        }

    val exportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("text/csv"),
        ) { uri ->
            val callbackOperation = pickerResultOperation(uri, DataOperation.Export)
            if (callbackOperation == null) {
                dataOperation = null
                return@rememberLauncherForActivityResult
            }
            val resultUri = uri ?: return@rememberLauncherForActivityResult
            dataOperation = callbackOperation
            scope.launch {
                var message = "Export failed"
                try {
                    val csv = viewModel.exportCsv()
                    withContext(Dispatchers.IO) {
                        context.contentResolver
                            .openOutputStream(resultUri)
                            ?.bufferedWriter()
                            ?.use { writer -> writer.write(csv) }
                            ?: error("Could not create CSV")
                    }
                    message = "CSV exported"
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Throwable) {
                    message = "Export failed"
                } finally {
                    dataOperation = null
                }
                dataSnackbarHostState.showSnackbar(message)
            }
        }

    fun openRoute(pushed: PennyRoute) {
        navigationState = navigationState.push(pushed).copy(coldStartRoutingHandled = true)
    }

    fun openActivity(filter: TransactionFilter) {
        activityFilter = filter
        navigationState = navigationState.selectTab(DashboardTab.Activity)
    }

    fun goBack() {
        navigationState = navigationState.back()
    }

    val openSettings = { openRoute(PennyRoute.Settings) }
    val openReview = { openRoute(PennyRoute.Review) }
    val openCategory = { category: CategoryKey, month: YearMonth, range: ChartRangeMode? -> openRoute(PennyRoute.CategoryDetail(category, month, range)) }
    val openLimit = { target: BudgetTarget -> limitTarget = (target as? BudgetTarget.Category)?.name.orEmpty() }
    val syncHealth = syncHealthUiState(uiState.simpleFin, dataOperation, syncHealthNow)
    val settingsActions =
        SettingsActions(
            deleteMerchantRule = deleteMerchantRule@{ normalizedKey ->
                if (dataOperation != null) return@deleteMerchantRule
                dataOperation = DataOperation.DeleteMerchantRule
                scope.launch {
                    val message =
                        try {
                            if (viewModel.deleteMerchantRule(normalizedKey) == null) {
                                "Merchant rule was already removed"
                            } else {
                                "Merchant rule deleted"
                            }
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (_: Throwable) {
                            "Could not delete merchant rule"
                        } finally {
                            dataOperation = null
                        }
                    dataSnackbarHostState.showSnackbar(message)
                }
            },
            openSetup = openSetup@{
                if (dataOperation != null) return@openSetup
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SimpleFinCreateUrl))
                runCatching { context.startActivity(intent) }
                    .onFailure { scope.launch { dataSnackbarHostState.showSnackbar("Could not open SimpleFIN") } }
            },
            connect = connect@{ token ->
                if (dataOperation != null) return@connect
                dataOperation = DataOperation.Connect
                scope.launch {
                    var message = "Bank connection failed"
                    try {
                        val result = connectSimpleFin(token)
                        if (result is SimpleFinSyncResult.Success && (result.inserted > 0 || result.updated > 0)) {
                            bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                        }
                        message = result.connectionSnackbarMessage()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Throwable) {
                        message = "Bank connection failed"
                    } finally {
                        dataOperation = null
                    }
                    dataSnackbarHostState.showSnackbar(message)
                }
            },
            retryConnection = retryConnection@{
                if (dataOperation != null) return@retryConnection
                dataOperation = DataOperation.Connect
                scope.launch {
                    var message = "Bank connection failed"
                    try {
                        val result = retryPendingSimpleFinConnection()
                        if (result is SimpleFinSyncResult.Success && (result.inserted > 0 || result.updated > 0)) {
                            bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                        }
                        message = result.connectionSnackbarMessage()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Throwable) {
                        message = "Bank connection failed"
                    } finally {
                        dataOperation = null
                    }
                    dataSnackbarHostState.showSnackbar(message)
                }
            },
            cancelPendingConnection = cancelPendingConnection@{
                if (dataOperation != null) return@cancelPendingConnection
                dataOperation = DataOperation.StartOver
                scope.launch {
                    var message = "Could not start over SimpleFIN"
                    try {
                        cancelPendingSimpleFinConnection()
                        message = "SimpleFIN connection canceled"
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Throwable) {
                        message = "Could not start over SimpleFIN"
                    } finally {
                        dataOperation = null
                    }
                    dataSnackbarHostState.showSnackbar(message)
                }
            },
            syncNow = { requestManualSimpleFinSync(dataSnackbarHostState) },
            changeSyncsPerDay = changeSyncsPerDay@{ count ->
                if (dataOperation != null) return@changeSyncsPerDay
                dataOperation = DataOperation.UpdateAutomaticSyncs
                scope.launch {
                    var message = "Could not update automatic sync schedule"
                    try {
                        viewModel.updateAutomaticSyncsPerDay(count)
                        message = "Automatic syncs set to $count per day"
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Throwable) {
                        message = automaticSyncScheduleUpdateFailureMessage(failure)
                    } finally {
                        dataOperation = null
                    }
                    dataSnackbarHostState.showSnackbar(message)
                }
            },
            changeSyncTime = changeSyncTime@{ time ->
                if (dataOperation != null) return@changeSyncTime
                dataOperation = DataOperation.UpdateAutomaticSyncs
                scope.launch {
                    var message = "Could not update automatic sync schedule"
                    try {
                        viewModel.updateAutomaticSyncTime(time)
                        message =
                            if (time == null) {
                                "Automatic sync time cleared"
                            } else {
                                "Automatic sync time set to ${time.format(TimeFormatter)}"
                            }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Throwable) {
                        message = automaticSyncScheduleUpdateFailureMessage(failure)
                    } finally {
                        dataOperation = null
                    }
                    dataSnackbarHostState.showSnackbar(message)
                }
            },
            countResetDays = viewModel::countRange,
            resetDays = { range, zoneId, count ->
                if (dataOperation == null && pendingRangeReset == null) {
                    resetDaysFailure = null
                    resetDaysConfirmation = ResetDaysRequest(range, zoneId, count)
                }
            },
            importCsv = {
                if (dataOperation == null) {
                    dataOperation = DataOperation.Import
                    runCatching {
                        importLauncher.launch(arrayOf("text/*", "text/csv", "application/csv"))
                    }.onFailure {
                        dataOperation = null
                        scope.launch { dataSnackbarHostState.showSnackbar("Import failed") }
                    }
                }
            },
            exportCsv = {
                if (dataOperation == null) {
                    dataOperation = DataOperation.Export
                    runCatching {
                        exportLauncher.launch("penny-${LocalDate.now()}.csv")
                    }.onFailure {
                        dataOperation = null
                        scope.launch { dataSnackbarHostState.showSnackbar("Export failed") }
                    }
                }
            },
            disconnect = {
                if (dataOperation == null) showDisconnectConfirmation = true
            },
            back = {
                if (dataOperation == null) goBack()
            },
            chooseTheme = { mode ->
                preferences.setThemeMode(mode)
                scope.launch { bestEffortWidgetRefresh { transactionWidgetRefresh(context) } }
            },
            setHideWidgetAmounts = { hidden ->
                scope.launch {
                    bestEffortWidgetRefresh { PennyWidgetProvider.setAmountsHidden(context, hidden) }
                    bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                }
            },
            addWidget = {
                val provider = ComponentName(context, PennyWidgetProvider::class.java)
                if (!AppWidgetManager.getInstance(context).requestPinAppWidget(provider, null, null)) {
                    scope.launch { dataSnackbarHostState.showSnackbar("Could not add the widget") }
                }
            },
            gemini =
                GeminiCardActions(
                    saveKey = gemini::saveKey,
                    removeKey = gemini::removeKey,
                    loadModels = gemini::loadModels,
                    selectModel = gemini::selectModel,
                    switchBack = gemini::switchBack,
                ),
        )

    val canAddWidget = remember(context) { AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported }
    val openNewTransaction = { openQuickAdd(null) }
    val searchTexts = remember(uiState.sortedTransactions) { TransactionSearchTexts(uiState.sortedTransactions) }
    val activityIndex = remember(searchTexts, uiState.day) { ActivityIndex(uiState.sortedTransactions, uiState.day, searchTexts) }
    LaunchedEffect(activityIndex) { activityIndex.prepare() }
    val stateHolder = rememberSaveableStateHolder()
    val liveStateKeys = navigationState.stack.map(PennyRoute::encode)
    var savedStateKeys by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(liveStateKeys) {
        (savedStateKeys - liveStateKeys.toSet()).forEach(stateHolder::removeState)
        savedStateKeys = liveStateKeys
    }

    // Declared before the screens so that their own back handling takes priority.
    BackHandler(enabled = navigationState.canGoBack) { goBack() }

    AdaptiveFlowMoneyShell(
        selectedTab = selectedTab,
        pushed = route != null,
        snackbarHostState = if (showSettings) dataSnackbarHostState else snackbarHostState,
        onTabSelected = { tab -> navigationState = navigationState.selectTab(tab) },
        onAddTransaction = openNewTransaction,
        modifier =
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) { padding ->
        if (uiState.isLoading) {
            LoadingState(Modifier.fillMaxSize().padding(padding))
            return@AdaptiveFlowMoneyShell
        }
        PennyDestinationContent(route?.encode() ?: selectedTab.name, stateHolder) { key ->
            val modifier = Modifier.fillMaxSize().consumeWindowInsets(padding)
            when (val pushed = PennyRoute.decode(key)) {
                null ->
                    when (DashboardTab.valueOf(key)) {
                        DashboardTab.Home ->
                            HomeScreen(
                                state =
                                    HomeState(
                                        day = uiState.day,
                                        overview = uiState.overview,
                                        budget = uiState.budget,
                                        simpleFin = uiState.simpleFin,
                                        syncHealth = syncHealth,
                                        syncBusy = dataOperation != null,
                                    ),
                                actions =
                                    HomeActions(
                                        openSettings = openSettings,
                                        openReview = openReview,
                                        openActivity = ::openActivity,
                                        openLimit = openLimit,
                                        addTransaction = openNewTransaction,
                                        editTransaction = ::openTransactionEditor,
                                        deleteTransaction = ::requestDelete,
                                        retrySync = { requestManualSimpleFinSync() },
                                    ),
                                contentPadding = padding,
                                modifier = modifier,
                            )
                        DashboardTab.Activity ->
                            ActivityScreen(
                                state = ActivityState(
                                        uiState.sortedTransactions,
                                        uiState.simpleFin.accounts,
                                        activityFilter,
                                        uiState.overview.suggestions,
                                        activityIndex,
                                    ),
                                actions =
                                    ActivityActions(
                                        changeFilter = { activityFilter = it },
                                        editTransaction = ::openTransactionEditor,
                                        deleteTransaction = ::requestDelete,
                                        addTransaction = openNewTransaction,
                                        openSettings = openSettings,
                                    ),
                                contentPadding = padding,
                                modifier = modifier,
                            )
                        DashboardTab.Budgets ->
                            BudgetsScreen(
                                state =
                                    BudgetsState(
                                        uiState.budget,
                                        uiState.suggestionHistory.expenseCategories.map { it.label },
                                    ),
                                actions = BudgetsActions(openLimit, openReview),
                                contentPadding = padding,
                                modifier = modifier,
                            )
                        DashboardTab.Insights ->
                            InsightsScreen(
                                state =
                                    InsightsState(
                                        day = uiState.day,
                                        transactions = uiState.sortedTransactions,
                                        rangeTransactions = uiState.rangeTransactions,
                                        metrics = uiState.metrics,
                                        dailySpending = uiState.dailySpending,
                                        rangeCategories = uiState.rangeCategories,
                                        dateRange = uiState.dateRange,
                                        chartRangeMode = uiState.chartRangeMode,
                                        selectedMonth = uiState.selectedMonth,
                                        availableMonths = uiState.availableMonths,
                                        overview = uiState.overview,
                                        pendingReviewSummary = uiState.pendingReviewSummary,
                                    ),
                                actions =
                                    InsightsActions(
                                        selectRange = viewModel::setChartRangeMode,
                                        selectMonth = viewModel::setSelectedMonth,
                                        editTransaction = ::openTransactionEditor,
                                        addTransaction = openNewTransaction,
                                        openReview = openReview,
                                        openCategory = openCategory,
                                    ),
                                contentPadding = padding,
                                modifier = modifier,
                            )
                    }
                PennyRoute.Review ->
                    ReviewScreen(
                        state =
                            ReviewState(
                                day = uiState.day,
                                queue = uiState.overview.review,
                                suggestions = uiState.overview.suggestions,
                                history = uiState.suggestionHistory,
                                busy = editorMutationBusy,
                            ),
                        actions =
                            ReviewActions(
                                back = ::goBack,
                                editTransaction = ::openTransactionEditor,
                                categorize = ::categorizeAndReview,
                                bulkCategorize = ::bulkCategorizeAndReview,
                                acceptAsOther = ::bulkAcceptAsOther,
                                acceptSuggestions = ::acceptSuggestions,
                                openBudgets = { navigationState = navigationState.selectTab(DashboardTab.Budgets) },
                                openHome = { navigationState = navigationState.selectTab(DashboardTab.Home) },
                            ),
                        contentPadding = padding,
                        modifier = modifier,
                    )
                PennyRoute.Settings ->
                    SettingsScreen(
                        state =
                            SettingsState(
                                simpleFin = uiState.simpleFin,
                                operation = dataOperation,
                                merchantRules = merchantRules,
                                rangeResetPending = pendingRangeReset != null,
                                resetDaysRecountRequest = resetDaysRecountRequest,
                                resetDaysReselectRequest = resetDaysReselectRequest,
                                resetDaysClock = resetDaysClock,
                                resetDaysZoneId = resetDaysZoneId,
                                themeMode = settings.themeMode,
                                hideWidgetAmounts = settings.hideWidgetAmounts,
                                canAddWidget = canAddWidget,
                                gemini = geminiState,
                            ),
                        actions = settingsActions,
                        contentPadding = padding,
                        modifier = modifier,
                    )
                is PennyRoute.CategoryDetail ->
                    CategoryDetailScreen(
                        state = CategoryDetailState(uiState.day, pushed.category, pushed.month, pushed.range, uiState.sortedTransactions, uiState.budget, uiState.overview.suggestions),
                        actions =
                            CategoryDetailActions(
                                back = ::goBack,
                                editTransaction = ::openTransactionEditor,
                                deleteTransaction = ::requestDelete,
                                openReview = openReview,
                                openLimit = openLimit,
                            ),
                        contentPadding = padding,
                        modifier = modifier,
                    )
            }
        }
    }

    limitTarget?.let { name ->
        val target = if (name.isEmpty()) BudgetTarget.Overall else BudgetTarget.Category(name)
        LimitSheet(
            state = LimitState(target, uiState.budget, editorMutationBusy),
            actions =
                LimitActions(
                    setLimit = { cents -> changeLimit(target, cents) },
                    removeLimit = { changeLimit(target, null) },
                    openTransactions = {
                        limitTarget = null
                        if (target is BudgetTarget.Category) {
                            openCategory(CategoryKey.Named(target.name), uiState.budget.month, null)
                        } else {
                            openActivity(TransactionFilter(time = TransactionTimeFilter.Month, type = TransactionTypeFilter.Expense))
                        }
                    },
                    dismiss = { limitTarget = null },
                ),
        )
    }

    if (showSheet) {
        key(editorSessionId) {
            val edited = editorId?.let { id -> uiState.sortedTransactions.firstOrNull { it.id == id } }
            TransactionEditorSheet(
                state =
                    EditorState(
                        transaction = edited,
                        draft = { editorDraft },
                        history = uiState.suggestionHistory,
                        busy = editorMutationBusy,
                        failure = editorFailure,
                    ),
                actions =
                    EditorActions(
                        changeDraft = { update ->
                            editorFailure = null
                            editorDraft = update(editorDraft)
                        },
                    save = { transaction ->
                        if (!persistenceBusy && !viewModel.mutationBusy.value) {
                            val candidateId = editorDraft.id ?: transaction.id
                            val candidateDraft = editorDraft.prepareForEditorSave(candidateId)
                            persistenceBusy = true
                            editorFailure = null
                            scope.launch {
                                try {
                                    try {
                                        if (originalEditorDraft.id == null) {
                                            viewModel.upsert(candidateDraft.toTransaction())
                                        } else {
                                            viewModel.saveEdit(candidateDraft.editOf(originalEditorDraft))
                                        }
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (rejected: TransactionEditRejectedException) {
                                        editorFailure = rejected.message
                                    } catch (_: Throwable) {
                                        editorFailure = "Could not save transaction."
                                    }
                                    if (editorFailure == null) {
                                        editorId = candidateId
                                        editorDraft = candidateDraft
                                        originalEditorDraft = candidateDraft
                                        showSheet = false
                                        bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                                    }
                                } finally {
                                    persistenceBusy = false
                                }
                            }
                        }
                    },
                    saveWithFutureRule = { transaction ->
                        val candidateId = editorDraft.id ?: transaction.id
                        val candidateDraft = editorDraft.prepareForEditorSave(candidateId)
                        val edit = candidateDraft.editOf(originalEditorDraft)
                        saveMerchantRule(
                            originatingTransactionId = candidateId,
                            category = edit.edited.category,
                            merchantOverride = edit.edited.merchantOverride,
                            edit = edit,
                        )
                    },
                    delete = edited?.let { transaction -> { requestDelete(transaction, closeEditor = true) } },
                    dismiss = ::requestEditorDismissal,
                    ),
            )
        }
    }

    pendingDeleteRequest?.let { request ->
        DeleteTransactionDialog(
            transaction = request.transaction,
            busy = editorMutationBusy,
            onConfirm = ::confirmDelete,
            onDismiss = { pendingDeleteRequest = null },
        )
    }

    if (showDiscardDialog) {
        DiscardChangesDialog(
            onDiscard = {
                showDiscardDialog = false
                if (pendingWidgetQuickAddAfterDiscard) {
                    pendingWidgetQuickAddAfterDiscard = false
                    openQuickAdd(pendingQuickAddCategory)
                } else {
                    showSheet = false
                }
            },
            onKeepEditing = {
                showDiscardDialog = false
                pendingWidgetQuickAddAfterDiscard = false
            },
        )
    }

    resetDaysConfirmation?.let { request ->
        ResetDaysConfirmationDialog(
            request = request,
            operation = dataOperation,
            failureMessage = resetDaysFailure,
            onConfirm = {
                if (dataOperation != null) return@ResetDaysConfirmationDialog
                if (!isSimpleFinResetRangeCurrent(request.range, resetDaysClock, request.zoneId)) {
                    resetDaysConfirmation = null
                    resetDaysFailure = null
                    resetDaysReselectRequest += 1
                    scope.launch {
                        dataSnackbarHostState.showSnackbar(
                            "These days moved outside SimpleFIN's current 45-day window. Choose the days again.",
                        )
                    }
                    return@ResetDaysConfirmationDialog
                }
                resetDaysFailure = null
                dataOperation = DataOperation.ResetDays
                scope.launch {
                    var recoveryMessage: String? = null
                    var recount = false
                    var reselect = false
                    val committed =
                        try {
                            viewModel.resetRange(
                                range = request.range,
                                zoneId = request.zoneId,
                                expectedCount = request.count,
                                clock = resetDaysClock,
                            )
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (_: TransactionRangeChangedException) {
                            recount = true
                            recoveryMessage = "Penny data changed. Review the updated count and confirm again."
                            null
                        } catch (_: SimpleFinResetRangeOutOfWindowException) {
                            reselect = true
                            recoveryMessage =
                                "These days moved outside SimpleFIN's current 45-day window. Choose the days again."
                            null
                        } catch (_: Throwable) {
                            resetDaysFailure = "Could not reset these days. Your Penny data was not changed."
                            null
                        } finally {
                            dataOperation = null
                        }
                    if (committed != null) {
                        resetDaysConfirmation = null
                        resetDaysFailure = null
                        navigationState = navigationState.copy(stack = navigationState.stack - PennyRoute.Settings)
                    } else if (recoveryMessage != null) {
                        resetDaysConfirmation = null
                        resetDaysFailure = null
                        if (recount) resetDaysRecountRequest += 1
                        if (reselect) resetDaysReselectRequest += 1
                        dataSnackbarHostState.showSnackbar(recoveryMessage!!)
                    }
                }
            },
            onDismiss = {
                if (dataOperation == null) {
                    resetDaysConfirmation = null
                    resetDaysFailure = null
                }
            },
        )
    }

    pendingMerchantRuleConflict?.let { conflict ->
        val existingDisplay =
            conflict.existingRule.merchantOverride
                ?.let { ", display “$it”" }
                .orEmpty()
        val proposedDisplay =
            conflict.proposedRule.merchantOverride
                ?.let { ", display “$it”" }
                .orEmpty()
        AlertDialog(
            onDismissRequest = {
                if (!persistenceBusy && !viewModelMutationBusy) pendingMerchantRuleConflict = null
            },
            title = { Text("Replace saved rule?") },
            text = {
                Text(
                    "Rule “${conflict.existingRule.normalizedProviderMerchant}” currently uses " +
                        "${conflict.existingRule.category}$existingDisplay. Replace it with " +
                        "${conflict.proposedRule.category}$proposedDisplay?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingMerchantRuleConflict = null
                        saveMerchantRule(
                            originatingTransactionId = conflict.originatingTransactionId,
                            category = conflict.category,
                            merchantOverride = conflict.merchantOverride,
                            confirmedRule = conflict.existingRule,
                            edit = conflict.edit,
                        )
                    },
                    enabled = !persistenceBusy && !viewModelMutationBusy,
                    modifier = Modifier.testTag("confirm_merchant_rule_overwrite"),
                ) { Text("Replace rule") }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingMerchantRuleConflict = null },
                    enabled = !persistenceBusy && !viewModelMutationBusy,
                ) { Text("Keep existing") }
            },
        )
    }

    if (showDisconnectConfirmation) {
        AlertDialog(
            onDismissRequest = {
                if (dataOperation == null) showDisconnectConfirmation = false
            },
            title = { Text("Disconnect bank?") },
            text = { Text("Bank syncing will stop. Imported and local transactions will remain in Penny.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (dataOperation != null) return@TextButton
                        showDisconnectConfirmation = false
                        dataOperation = DataOperation.Disconnect
                        scope.launch {
                            var message = "Could not disconnect bank"
                            try {
                                viewModel.disconnectSimpleFin()
                                message = "Bank disconnected"
                            } catch (failure: CancellationException) {
                                throw failure
                            } catch (_: Throwable) {
                                message = "Could not disconnect bank"
                            } finally {
                                dataOperation = null
                            }
                            dataSnackbarHostState.showSnackbar(message)
                        }
                    },
                    enabled = dataOperation == null,
                    modifier = Modifier.testTag("confirm_disconnect_button"),
                ) { Text("Disconnect", color = LocalFinanceColors.current.expense) }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDisconnectConfirmation = false },
                    enabled = dataOperation == null,
                ) { Text("Cancel") }
            },
        )
    }
}

/** Screens rise into place; each keeps its saveable state while another is on top. */
@Composable
private fun PennyDestinationContent(
    key: String,
    stateHolder: SaveableStateHolder,
    content: @Composable (String) -> Unit,
) {
    val rise = with(LocalDensity.current) { 18.dp.roundToPx() }
    val move = pennyMotionSpec<IntOffset>()
    val fade = pennyMotionSpec<Float>(fast = true)
    // The old screen leaves at once, so that the two never show through each other.
    AnimatedContent(
        targetState = key,
        transitionSpec = {
            (fadeIn(fade) + slideInVertically(move) { rise }).togetherWith(fadeOut(snap()))
        },
        label = "destination",
    ) { destination ->
        stateHolder.SaveableStateProvider(destination) { content(destination) }
    }
}

@Composable
internal fun LoadingState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.testTag("app_loading_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(14.dp))
            Text("Loading your spending", fontWeight = FontWeight.SemiBold)
            Text(
                "Getting transactions ready",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun rangeRestoredMessage(
    rangeLabel: String,
    reset: PendingRangeResetState,
): String {
    val kept = "${reset.keptNewerCount} newer ${if (reset.keptNewerCount == 1L) "item" else "items"}"
    return when (reset.keptNewerCount) {
        0L -> "Restored $rangeLabel"
        reset.count.affectedCount -> "Nothing to restore for $rangeLabel. Kept $kept."
        else -> "Restored $rangeLabel. Kept $kept."
    }
}

internal fun reviewAcceptedMessage(count: Int): String =
    "Accepted $count ${if (count == 1) "transaction" else "transactions"} as Other"

internal fun automaticSyncScheduleUpdateFailureMessage(failure: Throwable): String =
    if (failure is SimpleFinAutomaticSchedulingException) {
        "Schedule saved, but automatic scheduling could not be updated. Try again."
    } else {
        "Could not update automatic sync schedule"
    }

internal fun SimpleFinSyncResult.connectionSnackbarMessage(): String =
    if (this is SimpleFinSyncResult.Success) "SimpleFIN connected" else snackbarMessage()

private fun SimpleFinSyncResult.snackbarMessage(): String =
    when (this) {
        is SimpleFinSyncResult.Success -> {
            "Synced $inserted new ${if (inserted == 1) "transaction" else "transactions"}, " +
                "$updated updated ${if (updated == 1) "transaction" else "transactions"}"
        }

        is SimpleFinSyncResult.Failure -> {
            message
        }

        SimpleFinSyncResult.Throttled -> {
            "Sync recently run. Try again later."
        }
    }

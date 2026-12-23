package com.dwk.flowmoney

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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

internal fun canDismissDataSheet(
    isHiding: Boolean,
    operation: DataOperation?,
): Boolean = !isHiding || operation == null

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
    val editorTransaction: Transaction? = null,
    val editorDraft: EditorDraft? = null,
)

private data class PendingDeleteRequest(
    val transaction: Transaction,
    val closeEditor: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowMoneyApp(
    viewModel: MainViewModel,
    openAddSheetRequest: Int = 0,
    openOverviewRequest: Int = 0,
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
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshDate()
        onPauseOrDispose {}
    }
    var merchantRules by remember(viewModel) { mutableStateOf<List<MerchantRuleEntity>?>(null) }
    val viewModelMutationBusy by viewModel.mutationBusy.collectAsStateWithLifecycle()
    val pendingRangeReset by viewModel.pendingRangeReset.collectAsStateWithLifecycle()
    val syncHealthNow = rememberSyncHealthNow(syncHealthClock, uiState.simpleFin.profile)
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var editorSessionId by rememberSaveable { mutableStateOf(0) }
    var showDataSheet by rememberSaveable { mutableStateOf(false) }
    var geminiKeySaved by remember { mutableStateOf<Boolean?>(null) }
    var geminiStatus by remember { mutableStateOf(GeminiRunStatus()) }
    var navigationState by rememberSaveable(stateSaver = DashboardNavigationStateSaver) {
        mutableStateOf(DashboardNavigationState())
    }
    var editorDraft by rememberSaveable(stateSaver = EditorDraftSaver) { mutableStateOf(newEditorDraft()) }
    var originalEditorDraft by rememberSaveable(stateSaver = EditorDraftSaver) { mutableStateOf(newEditorDraft()) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var persistenceBusy by remember { mutableStateOf(false) }
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    var pendingWidgetQuickAddAfterDiscard by rememberSaveable { mutableStateOf(false) }
    var lastHandledOpenAddSheetRequest by remember { mutableStateOf(0) }
    var dataOperation by remember { mutableStateOf<DataOperation?>(null) }
    var showDisconnectConfirmation by rememberSaveable { mutableStateOf(false) }
    var resetDaysConfirmation by remember { mutableStateOf<ResetDaysRequest?>(null) }
    var resetDaysFailure by rememberSaveable { mutableStateOf<String?>(null) }
    var resetDaysRecountRequest by rememberSaveable { mutableStateOf(0) }
    var resetDaysReselectRequest by rememberSaveable { mutableStateOf(0) }
    var pendingMerchantRuleConflict by remember { mutableStateOf<PendingMerchantRuleConflictRequest?>(null) }
    var pendingDeleteRequest by remember { mutableStateOf<PendingDeleteRequest?>(null) }
    val selectedTab = navigationState.selectedTab
    val editorDirty = editorDraft != originalEditorDraft
    val editorMutationBusy = persistenceBusy || viewModelMutationBusy
    val latestEditorDirty by rememberUpdatedState(editorDirty)
    val latestEditorMutationBusy by rememberUpdatedState(editorMutationBusy)

    LaunchedEffect(openOverviewRequest) {
        if (openOverviewRequest > 0) {
            navigationState =
                navigationState.copy(
                    selectedTab = DashboardTab.Overview,
                    coldStartRoutingHandled = true,
                    externalRouteHandled = true,
                )
        }
    }

    LaunchedEffect(openAddSheetRequest) {
        if (openAddSheetRequest > 0) {
            navigationState =
                navigationState.copy(
                    coldStartRoutingHandled = true,
                    externalRouteHandled = true,
                )
        }
    }

    LaunchedEffect(viewModel, uiState.isLoading, showDataSheet) {
        merchantRules = null
        if (!uiState.isLoading && showDataSheet) {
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
                        if (completed) snackbarHostState.showSnackbar("Restored $rangeLabel")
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

    LaunchedEffect(openAddSheetRequest, uiState.isLoading) {
        if (!uiState.isLoading && openAddSheetRequest > lastHandledOpenAddSheetRequest) {
            while (lastHandledOpenAddSheetRequest < openAddSheetRequest) {
                lastHandledOpenAddSheetRequest += 1
                if (showSheet && editorDirty) {
                    pendingWidgetQuickAddAfterDiscard = true
                    showDiscardDialog = true
                } else {
                    editorId = null
                    editorDraft = widgetQuickAddDraft(uiState.suggestionHistory)
                    originalEditorDraft = editorDraft
                    editorSessionId += 1
                    showSheet = true
                }
            }
        }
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
                try {
                    viewModel.delete(transaction.id)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Throwable) {
                    pendingDeleteRequest = null
                    persistenceBusy = false
                    snackbarHostState.showSnackbar("Could not delete $description")
                    return@launch
                }

                pendingDeleteRequest = null
                if (request.closeEditor) showSheet = false
                persistenceBusy = false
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
                            viewModel.restoreDeletedTransaction(transaction)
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

    fun openNewTransactionEditor() {
        editorId = null
        editorDraft = widgetQuickAddDraft(uiState.suggestionHistory)
        originalEditorDraft = editorDraft
        editorSessionId += 1
        showSheet = true
    }

    fun openTransactionEditor(transaction: Transaction) {
        editorId = transaction.id
        editorDraft = transaction.toEditorDraft()
        originalEditorDraft = editorDraft
        editorSessionId += 1
        showSheet = true
    }

    fun requestEditorDismissal() {
        if (persistenceBusy || viewModel.mutationBusy.value) return
        if (editorDirty) showDiscardDialog = true else showSheet = false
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
        duration: SnackbarDuration = SnackbarDuration.Indefinite,
        undo: suspend () -> Unit,
    ) {
        bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
        val result =
            snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = duration,
            )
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
        val editorTransaction = request.editorTransaction
        if (editorTransaction == null) {
            offerReviewUndo(
                message = "Reviewed as ${request.category} and saved future rule",
                undo = { viewModel.undoMerchantRuleSave(applied.undoToken) },
            )
            return
        }

        val savedDraft = request.editorDraft ?: editorTransaction.toEditorDraft()
        editorId = editorTransaction.id
        editorDraft = savedDraft
        originalEditorDraft = savedDraft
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
        overwriteConflict: Boolean = false,
        editorTransaction: Transaction? = null,
        candidateEditorDraft: EditorDraft? = null,
    ) {
        if (persistenceBusy || viewModel.mutationBusy.value) return
        val isEditorSave = editorTransaction != null
        val reviewedEditorTransaction =
            editorTransaction?.let { transaction ->
                if (transaction.source == "simplefin") {
                    transaction.copy(
                        reviewedAtEpochMillis = transaction.reviewedAtEpochMillis ?: System.currentTimeMillis(),
                    )
                } else {
                    transaction
                }
            }
        val reviewedEditorDraft =
            candidateEditorDraft?.copy(
                reviewedAtEpochMillis = reviewedEditorTransaction?.reviewedAtEpochMillis,
            )
        if (isEditorSave) persistenceBusy = true
        scope.launch {
            try {
                val result =
                    viewModel.saveAndApplyMerchantRule(
                        originatingTransactionId = originatingTransactionId,
                        category = category,
                        merchantOverride = merchantOverride,
                        overwriteConflict = overwriteConflict,
                        editorTransaction = reviewedEditorTransaction,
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
                                    editorTransaction = reviewedEditorTransaction,
                                    editorDraft = reviewedEditorDraft,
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
                                editorTransaction = reviewedEditorTransaction,
                                editorDraft = reviewedEditorDraft,
                            )
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                snackbarHostState.showSnackbar(
                    if (isEditorSave) "Could not save transaction and future rule." else "Could not save future rule.",
                )
            } finally {
                if (isEditorSave) persistenceBusy = false
            }
        }
    }

    fun categorizeAndReview(
        transaction: Transaction,
        category: String,
        useForFuture: Boolean,
        undoDuration: SnackbarDuration = SnackbarDuration.Indefinite,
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
                offerReviewUndo("Reviewed ${transaction.merchant.ifBlank { "transaction" }} as $category", undoDuration) {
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
                offerReviewUndo("Categorized ${ids.size} transactions as $category") {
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
                if (showDataSheet) {
                    geminiStatus = withContext(Dispatchers.IO) { GeminiRunStatusStore(context).load() }
                }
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

    BackHandler(enabled = selectedTab == DashboardTab.Review) {
        navigationState = navigationState.copy(selectedTab = navigationState.reviewOriginTab)
    }

    AdaptiveFlowMoneyShell(
        selectedTab = selectedTab,
        reviewOriginTab = navigationState.reviewOriginTab,
        snackbarHostState = snackbarHostState,
        onTabSelected = { tab ->
            navigationState =
                navigationState.copy(
                    selectedTab = tab,
                    userSelectedBeforeLoading =
                        navigationState.userSelectedBeforeLoading || !navigationState.coldStartRoutingHandled,
                )
        },
        onAddTransaction = ::openNewTransactionEditor,
        onData = { showDataSheet = true },
        simpleFin = uiState.simpleFin,
        operation = dataOperation,
        syncHealthNowEpochMillis = syncHealthNow,
        onManualSync = ::requestManualSimpleFinSync,
        modifier =
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) { padding ->
        FlowMoneyScreen(
            uiState = uiState,
            selectedTab = selectedTab,
            onChartRangeModeSelected = viewModel::setChartRangeMode,
            onSelectedMonthChange = viewModel::setSelectedMonth,
            onEdit = ::openTransactionEditor,
            onViewAllTransactions = {
                navigationState = navigationState.copy(selectedTab = DashboardTab.Transactions)
            },
            onDelete = ::requestDelete,
            onAddTransaction = null, // The shell owns Add, including on empty screens.
            onData = { showDataSheet = true },
            onReview = {
                navigationState =
                    navigationState.copy(
                        selectedTab = DashboardTab.Review,
                        reviewOriginTab = selectedTab.takeUnless { it == DashboardTab.Review } ?: DashboardTab.Overview,
                        coldStartRoutingHandled = true,
                    )
            },
            onCategorizeReview = ::categorizeAndReview,
            onOverviewReview = { row, category ->
                categorizeAndReview(row, category, useForFuture = false, undoDuration = SnackbarDuration.Long)
            },
            onBulkCategorizeReview = ::bulkCategorizeAndReview,
            onBulkAcceptOther = ::bulkAcceptAsOther,
            reviewOperationBusy = editorMutationBusy,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        )
    }

    if (showSheet) {
        key(editorSessionId) {
            val editorSheetState =
                rememberModalBottomSheetState(
                    skipPartiallyExpanded = true,
                    confirmValueChange = { target ->
                        if (
                            target == androidx.compose.material3.SheetValue.Hidden &&
                            latestEditorDirty &&
                            !latestEditorMutationBusy
                        ) {
                            showDiscardDialog = true
                            false
                        } else {
                            !latestEditorMutationBusy
                        }
                    },
                )
            ModalBottomSheet(
                onDismissRequest = ::requestEditorDismissal,
                sheetState = editorSheetState,
                containerColor = MaterialTheme.colorScheme.background,
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).testTag("editor_sheet"),
            ) {
                TransactionEditor(
                    transaction = editorId?.let { id -> uiState.sortedTransactions.firstOrNull { it.id == id } },
                    draft = editorDraft,
                    suggestionHistory = uiState.suggestionHistory,
                    onDraftChange = { editorDraft = it },
                    onSave = { transaction ->
                        if (!persistenceBusy && !viewModel.mutationBusy.value) {
                            val candidateId = editorDraft.id ?: transaction.id
                            val candidateDraft = editorDraft.prepareForEditorSave(candidateId)
                            persistenceBusy = true
                            scope.launch {
                                var saveFailureMessage: String? = null
                                try {
                                    try {
                                        viewModel.upsert(candidateDraft.toTransaction())
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (_: Throwable) {
                                        saveFailureMessage = "Could not save transaction."
                                    }
                                    if (saveFailureMessage == null) {
                                        editorId = candidateId
                                        editorDraft = candidateDraft
                                        originalEditorDraft = candidateDraft
                                        showSheet = false
                                        bestEffortWidgetRefresh { transactionWidgetRefresh(context) }
                                    }
                                } finally {
                                    persistenceBusy = false
                                }
                                saveFailureMessage?.let { snackbarHostState.showSnackbar(it) }
                            }
                        }
                    },
                    onSaveWithFutureRule = { transaction ->
                        val candidateId = editorDraft.id ?: transaction.id
                        val candidateDraft = editorDraft.prepareForEditorSave(candidateId)
                        val candidateTransaction = candidateDraft.toTransaction()
                        saveMerchantRule(
                            originatingTransactionId = candidateId,
                            category = candidateTransaction.category,
                            merchantOverride = candidateTransaction.merchantOverride,
                            editorTransaction = candidateTransaction,
                            candidateEditorDraft = candidateDraft,
                        )
                    },
                    onDelete =
                        editorId?.let { id ->
                            uiState.sortedTransactions.firstOrNull { it.id == id }?.let { transaction ->
                                { requestDelete(transaction, closeEditor = true) }
                            }
                        },
                    onCancel = ::requestEditorDismissal,
                    persistenceBusy = editorMutationBusy,
                    modifier = Modifier,
                )
            }
        }
    }

    pendingDeleteRequest?.let { request ->
        AlertDialog(
            onDismissRequest = {
                if (!editorMutationBusy) pendingDeleteRequest = null
            },
            title = { Text("Delete transaction?") },
            text = {
                Text(
                    "Delete ${request.transaction.deleteDescription()}? " +
                        "You can restore it with Undo after deletion.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = ::confirmDelete,
                    enabled = !editorMutationBusy,
                    modifier = Modifier.testTag("confirm_delete_transaction"),
                ) { Text("Delete", color = LocalFinanceColors.current.expense) }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteRequest = null },
                    enabled = !editorMutationBusy,
                    modifier = Modifier.testTag("cancel_delete_transaction"),
                ) { Text("Cancel") }
            },
            modifier = Modifier.testTag("delete_transaction_dialog"),
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = {
                showDiscardDialog = false
                pendingWidgetQuickAddAfterDiscard = false
            },
            title = { Text("Discard changes?") },
            text = { Text("Your transaction edits have not been saved.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        if (pendingWidgetQuickAddAfterDiscard) {
                            pendingWidgetQuickAddAfterDiscard = false
                            editorId = null
                            editorDraft = widgetQuickAddDraft(uiState.suggestionHistory)
                            originalEditorDraft = editorDraft
                            editorSessionId += 1
                            showSheet = true
                        } else {
                            showSheet = false
                        }
                    },
                ) { Text("Discard", color = LocalFinanceColors.current.expense) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    pendingWidgetQuickAddAfterDiscard = false
                }) { Text("Keep editing") }
            },
        )
    }

    LaunchedEffect(showDataSheet) {
        geminiKeySaved = null
        if (showDataSheet) {
            val (hasKey, status) =
                withContext(Dispatchers.IO) {
                    GeminiApiKeyStore(context).hasKey() to GeminiRunStatusStore(context).load()
                }
            geminiKeySaved = hasKey
            geminiStatus = status
        }
    }

    if (showDataSheet) {
        DataSheetModal(
            operation = dataOperation,
            snackbarHostState = dataSnackbarHostState,
            onDismissRequest = { showDataSheet = false },
        ) {
            DataSheet(
                simpleFin = uiState.simpleFin,
                operation = dataOperation,
                merchantRules = merchantRules.orEmpty(),
                merchantRulesLoading = merchantRules == null,
                onDeleteMerchantRule = { normalizedKey ->
                    if (dataOperation != null) return@DataSheet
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
                onOpenSetup = {
                    if (dataOperation != null) return@DataSheet
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SimpleFinCreateUrl))
                    runCatching { context.startActivity(intent) }
                        .onFailure { scope.launch { dataSnackbarHostState.showSnackbar("Could not open SimpleFIN") } }
                },
                onConnect = { token ->
                    if (dataOperation != null) return@DataSheet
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
                onRetryConnection = {
                    if (dataOperation != null) return@DataSheet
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
                onCancelPendingConnection = {
                    if (dataOperation != null) return@DataSheet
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
                onSync = { requestManualSimpleFinSync(dataSnackbarHostState) },
                onAutomaticSyncsPerDayChange = { count ->
                    if (dataOperation != null) return@DataSheet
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
                onAutomaticSyncTimeChange = { time ->
                    if (dataOperation != null) return@DataSheet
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
                onCountResetDays = viewModel::countRange,
                onResetDays = { range, zoneId, count ->
                    if (dataOperation == null && pendingRangeReset == null) {
                        resetDaysFailure = null
                        resetDaysConfirmation = ResetDaysRequest(range, zoneId, count)
                    }
                },
                resetDaysClock = resetDaysClock,
                resetDaysZoneId = resetDaysZoneId,
                rangeResetPending = pendingRangeReset != null,
                resetDaysRecountRequest = resetDaysRecountRequest,
                resetDaysReselectRequest = resetDaysReselectRequest,
                onImport = {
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
                onExport = {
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
                onDisconnect = {
                    if (dataOperation == null) showDisconnectConfirmation = true
                },
                onClose = {
                    if (dataOperation == null) showDataSheet = false
                },
                geminiKeySaved = { geminiKeySaved },
                geminiStatus = { geminiStatus },
                onSaveGeminiKey = { key ->
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                GeminiApiKeyStore(context).save(key.trim())
                                GeminiRunStatusStore(context).clear()
                            }
                            geminiKeySaved = true
                            geminiStatus = GeminiRunStatus()
                            dataSnackbarHostState.showSnackbar(
                                "Gemini key saved. Auto-categorize runs after each sync.",
                            )
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            dataSnackbarHostState.showSnackbar("Could not save Gemini key")
                        }
                    }
                },
                onClearGeminiKey = {
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                GeminiApiKeyStore(context).delete()
                                GeminiRunStatusStore(context).clear()
                            }
                            geminiKeySaved = false
                            geminiStatus = GeminiRunStatus()
                            dataSnackbarHostState.showSnackbar("Gemini key removed. Auto-categorize off.")
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            dataSnackbarHostState.showSnackbar("Could not remove Gemini key")
                        }
                    }
                },
                modifier = Modifier.imePadding(),
            )
        }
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
                        showDataSheet = false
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
                            overwriteConflict = true,
                            editorTransaction = conflict.editorTransaction,
                            candidateEditorDraft = conflict.editorDraft,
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

@Composable
internal fun FlowMoneyScreen(
    uiState: MainUiState,
    selectedTab: DashboardTab,
    onChartRangeModeSelected: (ChartRangeMode) -> Unit,
    onSelectedMonthChange: (YearMonth) -> Unit,
    onEdit: (Transaction) -> Unit,
    onViewAllTransactions: () -> Unit,
    onDelete: (Transaction) -> Unit,
    onAddTransaction: (() -> Unit)?,
    onData: () -> Unit,
    modifier: Modifier = Modifier,
    onReview: () -> Unit = {},
    onCategorizeReview: (Transaction, String, Boolean) -> Unit = { _, _, _ -> },
    onOverviewReview: (Transaction, String) -> Unit = { row, category -> onCategorizeReview(row, category, false) },
    onBulkCategorizeReview: (List<String>, String) -> Unit = { _, _ -> },
    onBulkAcceptOther: (List<String>) -> Unit = {},
    reviewOperationBusy: Boolean = false,
) {
    if (uiState.isLoading) {
        LoadingState(modifier)
        return
    }

    AnimatedContent(
        targetState = selectedTab,
        modifier = modifier,
        transitionSpec = {
            (
                fadeIn(
                    animationSpec =
                        tween(
                            durationMillis = PennyMotion.DurationMedium,
                            easing = PennyMotion.StandardDecelerateEasing,
                        ),
                ) +
                    slideInVertically(
                        animationSpec =
                            tween(
                                durationMillis = PennyMotion.DurationMedium,
                                easing = PennyMotion.StandardEasing,
                            ),
                        initialOffsetY = { fullHeight -> fullHeight / 24 },
                    )
            ).togetherWith(
                fadeOut(
                    animationSpec =
                        tween(
                            durationMillis = PennyMotion.DurationShort,
                            easing = PennyMotion.StandardAccelerateEasing,
                        ),
                ),
            )
        },
        label = "dashboard_tab",
    ) { tab ->
        when (tab) {
            DashboardTab.Overview -> {
                OverviewPage(uiState, onSelectedMonthChange, onViewAllTransactions, onReview, reviewOperationBusy,
                    onAccept = onOverviewReview,
                    empty = { EmptyState(onAddTransaction = onAddTransaction, onData = onData, disconnected = uiState.simpleFin.profile == null && !uiState.simpleFin.isConnectionPending) },
                ) { row ->
                    SwipeTransactionRow(row, { onEdit(row) }, { onDelete(row) }, amountWidth = 0, showDate = true, compact = true)
                }
            }

            DashboardTab.Transactions -> {
                TransactionsPage(
                    sortedTransactions = uiState.sortedTransactions,
                    simpleFinAccounts = uiState.simpleFin.accounts,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    onAddTransaction = onAddTransaction,
                    onData = onData,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            DashboardTab.Insights -> {
                InsightsPage(
                    metrics = uiState.metrics,
                    dailySpending = uiState.dailySpending,
                    categoryTotals = uiState.categoryTotals,
                    rangeTransactions = uiState.rangeTransactions,
                    dateRange = uiState.dateRange,
                    chartRangeMode = uiState.chartRangeMode,
                    selectedMonth = uiState.selectedMonth,
                    availableMonths = uiState.availableMonths,
                    onChartRangeModeSelected = onChartRangeModeSelected,
                    onSelectedMonthChange = onSelectedMonthChange,
                    onEdit = onEdit,
                    onAddTransaction = onAddTransaction,
                    pendingReviewSummary = uiState.pendingReviewSummary,
                    onReview = onReview,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            DashboardTab.Review -> {
                ReviewPage(
                    unreviewedTransactions = uiState.overview.review,
                    onEdit = onEdit,
                    onCategorize = onCategorizeReview,
                    onBulkCategorize = onBulkCategorizeReview,
                    onBulkAcceptOther = onBulkAcceptOther,
                    operationBusy = reviewOperationBusy,
                    isActive = selectedTab == DashboardTab.Review,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun LoadingState(modifier: Modifier = Modifier) {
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

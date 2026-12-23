package com.dwk.flowmoney

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ResetDaysRequest(
    val range: PennyLocalDateRange,
    val zoneId: ZoneId,
    val count: TransactionRangeCount,
)

internal fun resetDaysRangeLabel(range: PennyLocalDateRange): String {
    val start = range.startInclusive
    val end = range.lastInclusive
    val month = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
    return when {
        start == end -> {
            "${start.format(month)} ${start.dayOfMonth}, ${start.year}"
        }

        start.year == end.year && start.month == end.month -> {
            "${start.format(month)} ${start.dayOfMonth}–${end.dayOfMonth}, ${start.year}"
        }

        start.year == end.year -> {
            "${start.format(month)} ${start.dayOfMonth}–${end.format(month)} ${end.dayOfMonth}, ${start.year}"
        }

        else -> {
            "${start.format(month)} ${start.dayOfMonth}, ${start.year}–" +
                "${end.format(month)} ${end.dayOfMonth}, ${end.year}"
        }
    }
}

internal fun resetDaysCountLabel(count: TransactionRangeCount): String {
    val affected = count.affectedCount
    val itemLabel = if (affected == 1L) "item" else "items"
    val transactionLabel = if (count.transactionCount == 1L) "transaction" else "transactions"
    val deletionLabel = if (count.tombstoneCount == 1L) "deleted SimpleFIN record" else "deleted SimpleFIN records"
    return "$affected $itemLabel affected: ${count.transactionCount} $transactionLabel + " +
        "${count.tombstoneCount} $deletionLabel"
}

private data class ResetDaysCountKey(
    val range: PennyLocalDateRange,
    val zoneId: ZoneId,
    val localRequest: Int,
    val externalRequest: Int,
)

private sealed interface ResetDaysCountState {
    data object Idle : ResetDaysCountState

    data class Loading(
        val key: ResetDaysCountKey,
    ) : ResetDaysCountState

    data class Loaded(
        val key: ResetDaysCountKey,
        val count: TransactionRangeCount,
    ) : ResetDaysCountState

    data class Failed(
        val key: ResetDaysCountKey,
        val message: String,
    ) : ResetDaysCountState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SimpleFinResetDaysCard(
    operation: DataOperation?,
    onCountResetDays: suspend (PennyLocalDateRange, ZoneId) -> TransactionRangeCount,
    onResetDays: (PennyLocalDateRange, ZoneId, TransactionRangeCount) -> Unit,
    clock: Clock,
    zoneId: ZoneId,
    rangeResetPending: Boolean,
    externalRecountRequest: Int,
    selectionGeneration: Int,
) {
    var selectedStartEpochDay by rememberSaveable(selectionGeneration) { mutableStateOf<Long?>(null) }
    var selectedEndEpochDay by rememberSaveable(selectionGeneration) { mutableStateOf<Long?>(null) }
    var showPicker by rememberSaveable(selectionGeneration) { mutableStateOf(false) }
    var countRequest by remember(selectionGeneration) { mutableStateOf(0) }
    var countState by remember(selectionGeneration) { mutableStateOf<ResetDaysCountState>(ResetDaysCountState.Idle) }
    val latestCountResetDays by rememberUpdatedState(onCountResetDays)
    val selectedRange =
        remember(selectedStartEpochDay, selectedEndEpochDay) {
            val startEpochDay = selectedStartEpochDay
            val endEpochDay = selectedEndEpochDay
            if (startEpochDay == null || endEpochDay == null) {
                null
            } else {
                runCatching {
                    PennyLocalDateRange(
                        startInclusive = LocalDate.ofEpochDay(startEpochDay),
                        endExclusive = LocalDate.ofEpochDay(endEpochDay),
                    )
                }.getOrNull()
            }
        }
    val countKey =
        selectedRange?.let { range ->
            ResetDaysCountKey(
                range = range,
                zoneId = zoneId,
                localRequest = countRequest,
                externalRequest = externalRecountRequest,
            )
        }
    val visibleCountState =
        when (val state = countState) {
            ResetDaysCountState.Idle -> countKey?.let { ResetDaysCountState.Loading(it) } ?: ResetDaysCountState.Idle
            is ResetDaysCountState.Loading -> if (state.key == countKey) state else countKey?.let { ResetDaysCountState.Loading(it) }
            is ResetDaysCountState.Loaded -> if (state.key == countKey) state else countKey?.let { ResetDaysCountState.Loading(it) }
            is ResetDaysCountState.Failed -> if (state.key == countKey) state else countKey?.let { ResetDaysCountState.Loading(it) }
        } ?: ResetDaysCountState.Idle
    val isBusy = operation != null || rangeResetPending
    val isCounting = visibleCountState is ResetDaysCountState.Loading

    LaunchedEffect(countKey) {
        val key = countKey
        if (key == null) {
            countState = ResetDaysCountState.Idle
            return@LaunchedEffect
        }
        countState = ResetDaysCountState.Loading(key)
        countState =
            try {
                ResetDaysCountState.Loaded(key, latestCountResetDays(key.range, key.zoneId))
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                ResetDaysCountState.Failed(key, "Could not count affected data. Try again.")
            }
    }

    DataCard(
        modifier = Modifier.testTag("simplefin_reset_days_card"),
        backgroundColor = MaterialTheme.colorScheme.errorContainer,
    ) {
        Text(
            "Reset days",
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Remove selected days from Penny, including transactions and SimpleFIN deletion history. " +
                "A later bank sync can re-download SimpleFIN data only while those days remain in its 45-day window. " +
                "Manually added and CSV-imported rows cannot be downloaded.",
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (rangeResetPending) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Undo or dismiss the current reset before resetting more days.",
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("simplefin_reset_days_pending_message"),
            )
        }
        Spacer(Modifier.height(12.dp))
        selectedRange?.let { range ->
            Text(
                resetDaysRangeLabel(range),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("simplefin_reset_days_range"),
            )
            Spacer(Modifier.height(6.dp))
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            when (val state = visibleCountState) {
                ResetDaysCountState.Idle -> {
                    Text(
                        "Choose a range to see how many items are affected.",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier =
                            Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("simplefin_reset_days_count"),
                    )
                }

                is ResetDaysCountState.Loading -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("simplefin_reset_days_count"),
                    ) {
                        CircularProgressIndicator(
                            modifier =
                                Modifier
                                    .size(18.dp)
                                    .testTag("simplefin_reset_days_count_busy"),
                        )
                        Text(
                            "Counting affected data…",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                is ResetDaysCountState.Loaded -> {
                    Text(
                        resetDaysCountLabel(state.count),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier =
                            Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("simplefin_reset_days_count"),
                    )
                }

                is ResetDaysCountState.Failed -> {
                    Text(
                        state.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier =
                            Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("simplefin_reset_days_count"),
                    )
                    TextButton(
                        onClick = { countRequest += 1 },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("simplefin_reset_days_count_retry_button"),
                    ) { Text("Retry count") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Button(
                onClick = { showPicker = true },
                enabled = !isBusy && !isCounting,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                shape = MaterialTheme.shapes.large,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("simplefin_reset_days_picker_button"),
            ) { Text(if (selectedRange == null) "Choose days" else "Change days") }
            val loadedCount = (visibleCountState as? ResetDaysCountState.Loaded)?.count
            Button(
                onClick = {
                    val range = selectedRange ?: return@Button
                    val count = loadedCount ?: return@Button
                    val key = countKey ?: return@Button
                    if (!isSimpleFinResetRangeCurrent(range, clock, zoneId)) {
                        countState =
                            ResetDaysCountState.Failed(
                                key,
                                "These days are outside SimpleFIN's current 45-day window. Choose again.",
                            )
                        return@Button
                    }
                    onResetDays(range, zoneId, count)
                },
                enabled = !isBusy && selectedRange != null && loadedCount != null,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                shape = MaterialTheme.shapes.large,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("simplefin_reset_days_reset_button"),
            ) { Text("Reset…") }
        }
    }

    if (showPicker) {
        val initialRange =
            selectedRange ?: simpleFinResyncPickerRange(clock, zoneId).let { selectableRange ->
                PennyLocalDateRange(selectableRange.lastInclusive, selectableRange.endExclusive)
            }
        PennySimpleFinDateRangePickerDialog(
            initialRange = initialRange,
            onDismiss = {
                if (!isBusy) showPicker = false
            },
            onConfirm = { range ->
                if (!isBusy) {
                    selectedStartEpochDay = range.startInclusive.toEpochDay()
                    selectedEndEpochDay = range.endExclusive.toEpochDay()
                    countRequest += 1
                    showPicker = false
                }
            },
            modifier = Modifier.testTag("simplefin_reset_days_picker_dialog"),
            clock = clock.withZone(zoneId),
        )
    }
}

@Composable
internal fun ResetDaysConfirmationDialog(
    request: ResetDaysRequest,
    operation: DataOperation?,
    failureMessage: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isBusy = operation != null
    AlertDialog(
        onDismissRequest = {
            if (!isBusy) onDismiss()
        },
        title = { Text("Reset these days?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    resetDaysRangeLabel(request.range),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("simplefin_reset_days_confirmation_range"),
                )
                Text(
                    resetDaysCountLabel(request.count),
                    modifier = Modifier.testTag("simplefin_reset_days_confirmation_count"),
                )
                Text(
                    "This removes these days from Penny, including manually added and CSV-imported transactions " +
                        "and SimpleFIN deletion records. Only SimpleFIN data can be re-downloaded by a later bank sync, " +
                        "and only within its 45-day window.",
                )
                failureMessage?.let { message ->
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        modifier =
                            Modifier
                                .semantics { liveRegion = LiveRegionMode.Assertive }
                                .testTag("simplefin_reset_days_failure"),
                    )
                }
                if (isBusy) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.testTag("simplefin_reset_days_busy"),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Text(operation?.label.orEmpty() + "…")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !isBusy,
                modifier = Modifier.testTag("simplefin_reset_days_confirm_button"),
            ) { Text("Reset", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
                modifier = Modifier.testTag("simplefin_reset_days_cancel_button"),
            ) { Text("Cancel") }
        },
        modifier = Modifier.testTag("simplefin_reset_days_confirmation_dialog"),
    )
}

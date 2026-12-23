package com.dwk.flowmoney

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
    val request: Int,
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
internal fun ResetDays(
    selectedRange: PennyLocalDateRange?,
    onSelectRange: (PennyLocalDateRange) -> Unit,
    operation: DataOperation?,
    onCountResetDays: suspend (PennyLocalDateRange, ZoneId) -> TransactionRangeCount,
    onResetDays: (PennyLocalDateRange, ZoneId, TransactionRangeCount) -> Unit,
    clock: Clock,
    zoneId: ZoneId,
    rangeResetPending: Boolean,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var countRequest by remember { mutableStateOf(0) }
    var countState by remember { mutableStateOf<ResetDaysCountState>(ResetDaysCountState.Idle) }
    val latestCountResetDays by rememberUpdatedState(onCountResetDays)
    val countKey =
        selectedRange?.let { range ->
            ResetDaysCountKey(
                range = range,
                zoneId = zoneId,
                request = countRequest,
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

    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag("simplefin_reset_days_card"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Remove selected days from Penny, including transactions and SimpleFIN deletion history. " +
                "A later bank sync can re-download SimpleFIN data only while those days remain in its 45-day window. " +
                "Manually added and CSV-imported rows cannot be downloaded.",
            color = secondary,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (rangeResetPending) {
            Text(
                "Undo or dismiss the current reset before resetting more days.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("simplefin_reset_days_pending_message"),
            )
        }
        selectedRange?.let { range ->
            Text(
                resetDaysRangeLabel(range),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag("simplefin_reset_days_range"),
            )
        }
        val countModifier =
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("simplefin_reset_days_count")
        when (val state = visibleCountState) {
            ResetDaysCountState.Idle -> {
                Text(
                    "Choose a range to see how many items are affected.",
                    color = secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = countModifier,
                )
            }

            is ResetDaysCountState.Loading -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = countModifier,
                ) {
                    CircularProgressIndicator(
                        modifier =
                            Modifier
                                .size(18.dp)
                                .testTag("simplefin_reset_days_count_busy"),
                    )
                    Text("Counting affected data…", color = secondary, style = MaterialTheme.typography.bodyMedium)
                }
            }

            is ResetDaysCountState.Loaded -> {
                Text(resetDaysCountLabel(state.count), style = MaterialTheme.typography.bodyLarge, modifier = countModifier)
            }

            is ResetDaysCountState.Failed -> {
                Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = countModifier,
                )
                PennyButton(
                    "Retry count",
                    { countRequest += 1 },
                    style = PennyButtonStyle.Text,
                    small = true,
                    enabled = !isBusy,
                    testTag = "simplefin_reset_days_count_retry_button",
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PennyButton(
                if (selectedRange == null) "Choose days" else "Change days",
                { showPicker = true },
                Modifier.weight(1f),
                enabled = !isBusy && !isCounting,
                testTag = "simplefin_reset_days_picker_button",
            )
            val loadedCount = (visibleCountState as? ResetDaysCountState.Loaded)?.count
            PennyButton(
                "Reset…",
                onClick@{
                    val range = selectedRange ?: return@onClick
                    val count = loadedCount ?: return@onClick
                    val key = countKey ?: return@onClick
                    if (!isSimpleFinResetRangeCurrent(range, clock, zoneId)) {
                        countState =
                            ResetDaysCountState.Failed(
                                key,
                                "These days are outside SimpleFIN's current 45-day window. Choose again.",
                            )
                        return@onClick
                    }
                    onResetDays(range, zoneId, count)
                },
                Modifier.weight(1f),
                style = PennyButtonStyle.Danger,
                enabled = !isBusy && selectedRange != null && loadedCount != null,
                testTag = "simplefin_reset_days_reset_button",
            )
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
                    onSelectRange(range)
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

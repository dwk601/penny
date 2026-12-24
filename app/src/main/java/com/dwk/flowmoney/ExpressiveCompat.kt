package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTimePickerDialog
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Clock

@Composable
internal fun PennyRichTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pickerState = rememberTimePickerState(initialHour, initialMinute, is24Hour = false)
    RichTimePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onConfirm(pickerState.hour, pickerState.minute) }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        modifier = modifier,
    ) {
        Text("Select time", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp))
        TimePicker(state = pickerState, shapes = TimePickerDefaults.shapes())
    }
}

/**
 * Selects a bounded SimpleFIN resync range using Penny's half-open local-date contract.
 * Cancel, back, and outside dismissal call [onDismiss]; confirmation calls only [onConfirm].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PennySimpleFinDateRangePickerDialog(
    initialRange: PennyLocalDateRange? = null,
    onDismiss: () -> Unit,
    onConfirm: (PennyLocalDateRange) -> Unit,
    modifier: Modifier = Modifier,
    clock: Clock = Clock.systemDefaultZone(),
) {
    val selectableRange = simpleFinResyncPickerRange(clock)
    key(selectableRange, initialRange) {
        val boundedInitialRange = initialRange?.takeIf(selectableRange::contains)
        val selectableDates = remember(selectableRange) { SimpleFinResyncSelectableDates(selectableRange) }
        val pickerState =
            rememberDateRangePickerState(
                initialSelectedStartDateMillis = boundedInitialRange?.startInclusive?.let(::localDateToPickerMillis),
                initialSelectedEndDateMillis = boundedInitialRange?.lastInclusive?.let(::localDateToPickerMillis),
                initialDisplayedMonthMillis =
                    localDateToPickerMillis(boundedInitialRange?.startInclusive ?: selectableRange.lastInclusive),
                yearRange = selectableRange.startInclusive.year..selectableRange.lastInclusive.year,
                selectableDates = selectableDates,
            )
        val selectedRange =
            pickerSelectionToLocalDateRange(
                pickerState.selectedStartDateMillis,
                pickerState.selectedEndDateMillis,
                selectableRange,
            )

        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerSelectionToLocalDateRange(
                            pickerState.selectedStartDateMillis,
                            pickerState.selectedEndDateMillis,
                            selectableRange,
                        )?.let(onConfirm)
                    },
                    enabled = selectedRange != null,
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            modifier = modifier,
        ) {
            DateRangePicker(
                state = pickerState,
                modifier = Modifier.weight(1f),
                title = {
                    Text(
                        text = "Select dates to resync",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                showModeToggle = false,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private class SimpleFinResyncSelectableDates(
    private val selectableRange: PennyLocalDateRange,
) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long): Boolean = isPickerDateSelectable(utcTimeMillis, selectableRange)

    override fun isSelectableYear(year: Int): Boolean = year in selectableRange.startInclusive.year..selectableRange.lastInclusive.year
}

/** Modal sheet with the drag handle; [scrollable] is false when [content] scrolls itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PennyBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    scrollable: Boolean = true,
    horizontalPadding: Dp = 16.dp,
    testTag: String = "bottom_sheet",
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.statusBarsPadding().padding(top = 8.dp).pennyTag(testTag),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 640.dp,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        containerColor = MaterialTheme.colorScheme.background,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f),
        dragHandle = {
            Box(
                Modifier
                    // Tapping the handle closes the sheet, so it is named and full size.
                    .semantics { contentDescription = "Close" }
                    .padding(vertical = 22.dp)
                    .size(width = 32.dp, height = 4.dp)
                    .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(start = horizontalPadding, end = horizontalPadding, bottom = 16.dp),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    modifier = Modifier.padding(start = 4.dp, bottom = 12.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            content()
        }
    }
}

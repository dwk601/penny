package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import java.time.Clock

@Composable
internal fun PennyTopAppBar(
    status: @Composable () -> Unit,
    onData: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .testTag("penny_top_bar").padding(start = 16.dp),
        content = {
            Row(Modifier.testTag("penny_brand"), verticalAlignment = Alignment.CenterVertically) {
                val ink = MaterialTheme.colorScheme.onPrimary
                val accent = MaterialTheme.colorScheme.primary
                Canvas(Modifier.size(31.dp).background(accent, RoundedCornerShape(11.dp))) {
                    val unit = size.width / 32
                    val center = Offset(17 * unit, 14 * unit)
                    drawLine(ink, Offset(10 * unit, 24 * unit), Offset(10 * unit, center.y), 3.5f * unit, StrokeCap.Round)
                    drawCircle(ink, 7 * unit, center, style = Stroke(3.5f * unit))
                    drawCircle(Color(0xFF80DACB), 2.8f * unit, center)
                }
                Text("Penny", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Box(modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp), contentAlignment = Alignment.Center) { status() }
            TextButton(onClick = onData, modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).testTag("top_bar_data"), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 4.dp, end = 17.dp)) { Text("Data") }
        },
    ) { measurables, constraints ->
        val natural = constraints.copy(minWidth = 0, minHeight = 0)
        val title = measurables[0].measure(natural)
        val statusPlaceable = measurables[1].measure(natural)
        val data = measurables[2].measure(natural)
        val gap = 4.dp.roundToPx()
        val width = constraints.maxWidth
        val fits = title.width + gap + statusPlaceable.width + data.width <= width
        val firstHeight = maxOf(58.dp.roundToPx(), title.height, data.height, if (fits) statusPlaceable.height else 0)
        val secondHeight = if (fits) 0 else statusPlaceable.height
        layout(width, constraints.constrainHeight(firstHeight + secondHeight)) {
            title.placeRelative(0, (firstHeight - title.height) / 2)
            data.placeRelative(width - data.width, (firstHeight - data.height) / 2)
            if (fits) {
                statusPlaceable.placeRelative(width - data.width - statusPlaceable.width, (firstHeight - statusPlaceable.height) / 2)
            } else {
                statusPlaceable.placeRelative((width - statusPlaceable.width - 16.dp.roundToPx()).coerceAtLeast(0), firstHeight)
            }
        }
    }
}

@Composable
internal fun PennyBinaryChoice(
    firstLabel: String,
    firstSelected: Boolean,
    onFirstClick: () -> Unit,
    firstModifier: Modifier,
    secondLabel: String,
    secondSelected: Boolean,
    onSecondClick: () -> Unit,
    secondModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.selectableGroup(),
        expandedRatio = 0f,
    ) {
        val firstItemModifier = firstModifier.weight(1f)
        val secondItemModifier = secondModifier.weight(1f)
        customItem(
            buttonGroupContent = {
                PennyBinaryChoiceItem(
                    label = firstLabel,
                    selected = firstSelected,
                    onClick = onFirstClick,
                    modifier = firstItemModifier,
                )
            },
            menuContent = {},
        )
        customItem(
            buttonGroupContent = {
                PennyBinaryChoiceItem(
                    label = secondLabel,
                    selected = secondSelected,
                    onClick = onSecondClick,
                    modifier = secondItemModifier,
                )
            },
            menuContent = {},
        )
    }
}

@Composable
private fun PennyBinaryChoiceItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.large)
                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
internal fun PennyRichTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    is24Hour: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pickerState = rememberTimePickerState(initialHour, initialMinute, is24Hour)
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
        modifier = modifier.pennyTag(testTag),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 640.dp,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        containerColor = MaterialTheme.colorScheme.background,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f),
        dragHandle = {
            Box(
                Modifier
                    .padding(vertical = 14.dp)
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

package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MonthTitle = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
private val DayDescription = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)

/** Days are tagged `day-<ISO date>`; days outside [minDate]..[maxDate] are disabled. */
@Composable
internal fun PennyMonthCalendarSheet(
    selected: LocalDate,
    today: LocalDate,
    onSelect: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null,
) {
    var month by rememberSaveable { mutableStateOf(YearMonth.from(selected).toString()) }
    PennyBottomSheet(onDismiss = onDismiss, horizontalPadding = 8.dp, testTag = "calendar_sheet") {
        PennyMonthCalendar(
            month = YearMonth.parse(month),
            selected = selected,
            today = today,
            onMonthChange = { month = it.toString() },
            onSelect = onSelect,
            minDate = minDate,
            maxDate = maxDate,
        )
    }
}

@Composable
private fun PennyMonthCalendar(
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    onMonthChange: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
    minDate: LocalDate?,
    maxDate: LocalDate?,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PennyIconButton(
                icon = PennyIcons.Previous,
                contentDescription = "Previous month",
                onClick = { onMonthChange(month.minusMonths(1)) },
                enabled = minDate == null || month > YearMonth.from(minDate),
                testTag = "calendar_previous",
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = month.format(MonthTitle),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            PennyIconButton(
                icon = PennyIcons.Next,
                contentDescription = "Next month",
                onClick = { onMonthChange(month.plusMonths(1)) },
                enabled = maxDate == null || month < YearMonth.from(maxDate),
                testTag = "calendar_next",
            )
        }
        Row(Modifier.clearAndSetSemantics {}) {
            "SMTWTFS".forEach { letter ->
                Box(Modifier.weight(1f).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = letter.toString(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        val leading = month.atDay(1).dayOfWeek.value % 7
        val cells = List(leading) { null } + (1..month.lengthOfMonth()).map(month::atDay)
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.Start) {
                repeat(7) { index ->
                    Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.Center) {
                        week.getOrNull(index)?.let { date ->
                            val enabled = (minDate == null || date >= minDate) && (maxDate == null || date <= maxDate)
                            CalendarDay(date, date == selected, date == today, enabled, onSelect)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDay(
    date: LocalDate,
    selected: Boolean,
    today: Boolean,
    enabled: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (selected) 16.dp else 24.dp)
    Box(
        modifier =
            Modifier
                .pennyTag("day-$date")
                .size(48.dp)
                .clip(shape)
                .background(if (selected) colors.primary else Color.Transparent)
                .border(2.dp, if (today && !selected) colors.primary else Color.Transparent, shape)
                .selectable(selected = selected, enabled = enabled, role = Role.Button) { onSelect(date) }
                .semantics {
                    contentDescription = date.format(DayDescription)
                    if (today) stateDescription = "Today"
                },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = date.dayOfMonth.toString(),
            modifier = Modifier.clearAndSetSemantics {},
            color =
                when {
                    selected -> colors.onPrimary
                    enabled -> colors.onSurface
                    else -> colors.outline
                },
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

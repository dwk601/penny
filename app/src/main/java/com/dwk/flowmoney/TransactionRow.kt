package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue

/** Amounts longer than this use smaller type so the merchant keeps its room. */
private const val LONG_AMOUNT_LENGTH = 11

/** A shorter piece of an account name says nothing, so the row leaves it out. */
private const val MIN_ACCOUNT_LENGTH = 3

/**
 * A [TransactionRow] that edits or deletes on a swipe. [first] and [last] mark the ends of its group.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeTransactionRow(
    transaction: Transaction,
    day: ReportingDay,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    showDate: Boolean = false,
    suggestion: String? = null,
) {
    val haptic = LocalHapticFeedback.current
    val latestOnEdit by rememberUpdatedState(onEdit)
    val latestOnDelete by rememberUpdatedState(onDelete)
    val interactionSource = remember { MutableInteractionSource() }
    var gestureGeneration by remember(transaction.id) { mutableStateOf(0) }

    key(gestureGeneration) {
        val dismissState = rememberSwipeToDismissBoxState()
        LaunchedEffect(dismissState.currentValue) {
            when (dismissState.currentValue) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    gestureGeneration += 1
                    latestOnEdit()
                }

                SwipeToDismissBoxValue.EndToStart -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    gestureGeneration += 1
                    latestOnDelete()
                }

                SwipeToDismissBoxValue.Settled -> Unit
            }
        }

        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = { SwipeActionBackground(dismissState.dismissDirection) },
            modifier =
                modifier
                    .padding(top = if (first) 0.dp else 3.dp)
                    .clip(pennyRowShape(interactionSource, first, last))
                    .fillMaxWidth()
                    .testTag("transaction_row"),
        ) {
            TransactionRowContent(transaction, day, onEdit, interactionSource, onDelete, showDate, suggestion)
        }
    }
}

@Composable
private fun SwipeActionBackground(dismissDirection: SwipeToDismissBoxValue) {
    val colors = MaterialTheme.colorScheme
    val deleting = dismissDirection == SwipeToDismissBoxValue.EndToStart
    Box(
        Modifier
            .fillMaxSize()
            .background(if (deleting) colors.errorContainer else colors.primaryContainer)
            .padding(horizontal = 20.dp),
        contentAlignment = if (deleting) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (dismissDirection != SwipeToDismissBoxValue.Settled) {
            Text(
                if (deleting) "Delete" else "Edit",
                color = if (deleting) colors.onErrorContainer else colors.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** A transaction in a grouped list. [suggestion] is what Review would propose for an unreviewed row. */
@Composable
internal fun TransactionRow(
    transaction: Transaction,
    day: ReportingDay,
    onClick: () -> Unit,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    showDate: Boolean = false,
    suggestion: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(modifier.padding(top = if (first) 0.dp else 3.dp).clip(pennyRowShape(interactionSource, first, last))) {
        TransactionRowContent(transaction, day, onClick, interactionSource, null, showDate, suggestion)
    }
}

@Composable
private fun TransactionRowContent(
    transaction: Transaction,
    day: ReportingDay,
    onClick: () -> Unit,
    interactionSource: MutableInteractionSource,
    onDelete: (() -> Unit)?,
    showDate: Boolean,
    suggestion: String?,
) {
    val needsReview = transaction.needsReview
    val large = pennyLargeText()
    val colors = MaterialTheme.colorScheme
    val spoken = remember(transaction, suggestion, day) { transaction.rowAccessibility(suggestion) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerLow)
            .testTag("transaction_content_${transaction.id}")
            .clickable(interactionSource, ripple(), onClickLabel = "Edit", onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                customActions =
                    listOfNotNull(
                        CustomAccessibilityAction("Edit") {
                            onClick()
                            true
                        },
                        onDelete?.let { delete ->
                            CustomAccessibilityAction("Delete") {
                                delete()
                                true
                            }
                        },
                    )
            }.heightIn(min = 68.dp)
            .padding(start = if (large) 16.dp else 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Large text takes the badge's room; the text says the same.
        if (!large) TransactionBadge(transaction, needsReview)
        Column(Modifier.weight(1f)) {
            Text(
                transaction.rowTitle(),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight(620),
                maxLines = if (large) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            TransactionSubtitle(transaction, day, showDate, needsReview, suggestion)
            if (large) TransactionAmount(transaction, Modifier.fillMaxWidth())
        }
        if (!large) TransactionAmount(transaction)
    }
}

@Composable
private fun TransactionBadge(
    transaction: Transaction,
    needsReview: Boolean,
) {
    PennyIconBadge(
        icon =
            when {
                transaction.isTransfer -> PennyIcons.Sync
                needsReview -> PennyIcons.Uncategorized
                else -> categoryIcon(transaction.storedCategoryLabel())
            },
        tone =
            when {
                needsReview -> PennyBadgeTone.Review
                transaction.cents > 0 && !transaction.isTransfer -> PennyBadgeTone.Income
                else -> PennyBadgeTone.Standard
            },
    )
}

@Composable
private fun TransactionAmount(
    transaction: Transaction,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val text = transaction.displayAmount()
    val style = MaterialTheme.typography.bodyLarge
    val size = if (text.length > LONG_AMOUNT_LENGTH) 14.sp else style.fontSize
    BasicText(
        text,
        modifier,
        style =
            style.copy(
                color =
                    when {
                        transaction.isTransfer -> colors.onSurfaceVariant
                        transaction.cents > 0 -> colors.primary
                        else -> colors.onSurface
                    },
                fontSize = size,
                fontWeight = FontWeight(650),
                textAlign = TextAlign.End,
            ),
        maxLines = 1,
        softWrap = false,
        autoSize = if (pennyLargeText()) TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = size) else null,
    )
}

@Composable
private fun TransactionSubtitle(
    transaction: Transaction,
    day: ReportingDay,
    showDate: Boolean,
    needsReview: Boolean,
    suggestion: String?,
) {
    val colors = MaterialTheme.colorScheme
    val large = pennyLargeText()
    val details =
        remember(transaction, showDate, day) {
            transaction.rowDetails(if (showDate) transaction.dayLabel(day.today) else null)
        }

    fun line(
        account: String?,
        extras: List<String> = details.extras,
    ): AnnotatedString =
        buildAnnotatedString {
            val rest = (details.beforeAccount + listOfNotNull(account, details.time) + extras).joinToString(", ")
            if (needsReview) {
                withStyle(SpanStyle(color = colors.tertiary, fontWeight = FontWeight.SemiBold)) {
                    append("Review: ${suggestion?.let { "$it?" } ?: "choose category"}")
                }
                if (rest.isNotEmpty()) append(", ")
            }
            append(rest)
        }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (transaction.recurringInterval != null) {
            Icon(
                painterResource(R.drawable.ic_repeat),
                contentDescription = null,
                Modifier.size(14.dp).testTag("transaction_repeat_${transaction.id}"),
                tint = colors.onSurfaceVariant,
            )
        }
        val style = MaterialTheme.typography.bodyMedium
        val text: @Composable (AnnotatedString) -> Unit = { shown ->
            Text(
                shown,
                color = colors.onSurfaceVariant,
                style = style,
                maxLines =
                    when {
                        large -> Int.MAX_VALUE
                        // A purchase that posted later needs room for its own date.
                        transaction.purchaseDate() != null -> 2
                        else -> 1
                    },
                overflow = TextOverflow.Ellipsis,
            )
        }
        val account = details.account
        if (account == null || large || transaction.purchaseDate() != null) {
            text(line(account))
        } else {
            BoxWithConstraints {
                val measurer = rememberTextMeasurer()
                val shown =
                    remember(transaction, suggestion, details, constraints.maxWidth, style, colors) {
                        // The place and the note end the line, so they are cut before the account is.
                        val cutExtras = if (details.extras.isEmpty()) emptyList() else listOf("…")
                        line(
                            fittingAccount(account) {
                                measurer.measure(line(it, cutExtras), style, softWrap = false).size.width <= constraints.maxWidth
                            },
                        )
                    }
                text(shown)
            }
        }
    }
}

/** As much of [account] as fits, so that a long name never hides the category or the time. */
private fun fittingAccount(
    account: String,
    fits: (String) -> Boolean,
): String? {
    if (fits(account)) return account
    var shortest = 0
    var tooLong = account.length
    while (tooLong - shortest > 1) {
        val length = (shortest + tooLong) / 2
        if (fits(account.shortened(length))) shortest = length else tooLong = length
    }
    return account.shortened(shortest).takeIf { shortest >= MIN_ACCOUNT_LENGTH }
}

private fun String.shortened(length: Int) = take(length).trimEnd() + "…"

internal val Transaction.isTransfer: Boolean get() = effectiveFlowKind == FlowKind.TRANSFER

private val Transaction.needsReview: Boolean get() = isUnreviewed && !isTransfer

private val DayFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val DayWithYearFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)

/** "Today", "Yesterday" or "Wed, Dec 23", with the year when it is not this one. */
internal fun dayName(
    date: LocalDate,
    today: LocalDate,
): String =
    when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(if (date.year == today.year) DayFormatter else DayWithYearFormatter)
    }

internal fun Transaction.occurredAtDateTime(): LocalDateTime = occurredAtEpochMillis.toLocalDateTime()

internal fun Long.toLocalDateTime(): LocalDateTime =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime()

/** An expense as "$12.34" and money in as "+$12.34"; transfers follow the same direction. */
internal fun Transaction.displayAmount(): String =
    (if (cents > 0) "+" else "") + MoneyFormatter.formatUsd(cents.toLong().absoluteValue)

internal fun Transaction.spokenAmount(): String {
    val amount = MoneyFormatter.formatUsd(cents.toLong().absoluteValue)
    return when {
        isTransfer -> if (cents > 0) "transfer in $amount" else "transfer out $amount"
        cents > 0 -> "received $amount"
        else -> "spent $amount"
    }
}

internal fun Transaction.rowTitle(): String =
    merchant.ifBlank {
        val category = storedCategoryLabel()
        when {
            isTransfer -> "Transfer"
            needsReview -> "Uncategorized"
            category != "Other" -> category
            cents < 0 -> "Other expense"
            else -> "Other income"
        }
    }

/** When the purchase was made, if it posted on a different day. */
private fun Transaction.purchaseDate(): LocalDate? =
    transactedAtEpochMillis?.toLocalDateTime()?.toLocalDate()?.takeIf {
        source == "simplefin" && it != occurredAtDateTime().toLocalDate()
    }

private fun Transaction.dayLabel(today: LocalDate): String {
    val posted = occurredAtDateTime().toLocalDate()
    val purchase = purchaseDate() ?: return dayName(posted, today)
    return "${purchase.format(ShortDateFormatter)}, posted ${posted.format(ShortDateFormatter)}"
}

/** The time of day, or null when only the day is known. */
private fun Transaction.timeLabel(): String? {
    val timestamp = transactedAtEpochMillis ?: occurredAtEpochMillis.takeIf { source != "simplefin" }
    val dateTime = timestamp?.toLocalDateTime()?.takeIf { it.toLocalTime() != LocalTime.MIDNIGHT } ?: return null
    val time = dateTime.format(TimeFormatter)
    val sameDay = dateTime.toLocalDate() == occurredAtDateTime().toLocalDate()
    return if (sameDay) time else "${dateTime.format(ShortDateFormatter)}, $time"
}

private data class RowDetails(
    val beforeAccount: List<String>,
    /** Stands in for a missing place in lists without dates, and tells the two ends of a transfer apart. */
    val account: String?,
    val time: String?,
    val extras: List<String>,
)

private fun Transaction.rowDetails(day: String?): RowDetails {
    val category =
        when {
            isTransfer -> "Transfer"
            needsReview || merchant.isBlank() -> null
            else -> storedCategoryLabel()
        }
    val place = placeLabel()
    return RowDetails(
        beforeAccount = listOfNotNull(day, category),
        account = accountName?.trim()?.ifEmpty { null }.takeIf { isTransfer || (day == null && place == null) },
        time = if (day == null) timeLabel() else null,
        extras = listOfNotNull(place, note.trim().ifEmpty { null }),
    )
}

private fun Transaction.placeLabel(): String? =
    listOf(locationCity, locationState).mapNotNull { it?.trim()?.ifEmpty { null } }.joinToString(", ").ifEmpty { null }

internal fun Transaction.rowAccessibility(suggestion: String? = null): String {
    val posted = occurredAtDateTime()
    val purchase = transactedAtEpochMillis?.toLocalDateTime()
    val date =
        when {
            purchase != null ->
                "Purchase ${purchase.format(AccessibilityDateTimeFormatter)}" +
                    if (purchase.toLocalDate() != posted.toLocalDate()) ", Posted ${posted.format(AccessibilityDateFormatter)}" else ""
            source == "simplefin" -> "Posted ${posted.format(AccessibilityDateFormatter)}"
            else -> "Occurred ${posted.format(AccessibilityDateTimeFormatter)}"
        }
    val category =
        when {
            isTransfer -> null
            needsReview -> "needs review" + suggestion?.let { ", suggested $it" }.orEmpty()
            else -> storedCategoryLabel()
        }
    return listOfNotNull(
        rowTitle(),
        spokenAmount(),
        category,
        placeLabel(),
        accountName?.trim()?.ifEmpty { null },
        note.trim().ifEmpty { null },
        date,
        recurringInterval?.let { "Recurring ${it.label}" },
    ).joinToString(", ")
}

internal fun Transaction.deleteDescription(): String {
    val direction = if (cents < 0) "expense" else "income"
    val place =
        merchant.takeIf { it.isNotBlank() }?.let { name ->
            category.takeIf { it.isNotBlank() }?.let { "$name, $it" } ?: name
        } ?: category.ifBlank { "Untitled" }
    return "$direction of ${MoneyFormatter.formatUsd(cents.toLong().absoluteValue)} at $place on ${occurredAtDateTime().format(ListDateFormatter)}"
}

package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.absoluteValue

@Composable
internal fun EmptyState(
    onAddTransaction: (() -> Unit)?,
    onData: () -> Unit,
    modifier: Modifier = Modifier,
    disconnected: Boolean = false,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text("$", color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text("Start tracking", fontWeight = FontWeight.SemiBold)
            Text(
                if (disconnected) {
                    "Connect your bank to track synced spending, or add a transaction manually."
                } else {
                    "Add your first transaction, or import a CSV from Settings."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(16.dp))
            if (onAddTransaction == null) {
                Button(onData, Modifier.heightIn(min = 48.dp).testTag("empty_data_action")) {
                    Text(if (disconnected) "Connect your bank" else "Open Settings")
                }
            } else BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val addButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                    Button(
                        onClick = onAddTransaction,
                        colors =
                            if (disconnected) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                        shape = MaterialTheme.shapes.large,
                        modifier = buttonModifier.heightIn(min = 48.dp).testTag("empty_add_transaction"),
                    ) { Text("Add transaction") }
                }
                val dataButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                    Button(
                        onClick = onData,
                        colors =
                            if (disconnected) {
                                ButtonDefaults.buttonColors()
                            } else {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            },
                        shape = MaterialTheme.shapes.large,
                        modifier = buttonModifier.heightIn(min = 48.dp).testTag("empty_data_action"),
                    ) { Text(if (disconnected) "Connect your bank" else "Import from Settings") }
                }
                val primary = if (disconnected) dataButton else addButton
                val secondary = if (disconnected) addButton else dataButton
                if (maxWidth < 480.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        primary(Modifier.fillMaxWidth())
                        secondary(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        primary(Modifier.weight(1f))
                        secondary(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeTransactionRow(
    transaction: Transaction,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    amountWidth: Int,
    showDate: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    badge: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val latestOnEdit by rememberUpdatedState(onEdit)
    val latestOnDelete by rememberUpdatedState(onDelete)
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

                SwipeToDismissBoxValue.Settled -> {
                    Unit
                }
            }
        }

        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = {
                SwipeActionBackground(dismissDirection = dismissState.dismissDirection)
            },
            modifier =
                modifier
                    .fillMaxWidth()
                    .testTag("transaction_row"),
        ) {
            TransactionRow(transaction = transaction, onClick = onEdit, onDelete = onDelete, showDate = showDate, amountWidth = amountWidth, compact = compact, badge = badge)
        }
    }
}

@Composable
private fun SwipeActionBackground(dismissDirection: SwipeToDismissBoxValue) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        when (dismissDirection) {
            SwipeToDismissBoxValue.StartToEnd -> {
                Text(
                    text = "Edit",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier =
                        Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 18.dp),
                )
            }

            SwipeToDismissBoxValue.EndToStart -> {
                Text(
                    text = "Delete",
                    color = LocalFinanceColors.current.expense,
                    fontWeight = FontWeight.SemiBold,
                    modifier =
                        Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 18.dp),
                )
            }

            SwipeToDismissBoxValue.Settled -> {
                Unit
            }
        }
    }
}

@Composable
internal fun TransactionRow(
    transaction: Transaction,
    amountWidth: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onDelete: (() -> Unit)? = null,
    showDate: Boolean = false,
    compact: Boolean = false,
    badge: Boolean = false,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .background(if (compact) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow)
                .testTag("transaction_content_${transaction.id}")
                .clickable(onClickLabel = "Edit", onClick = onClick)
                .clearAndSetSemantics {
                    contentDescription = transaction.rowAccessibility()
                    customActions =
                        buildList {
                            add(
                                CustomAccessibilityAction("Edit") {
                                    onClick()
                                    true
                                },
                            )
                            onDelete?.let { delete ->
                                add(
                                    CustomAccessibilityAction("Delete") {
                                        delete()
                                        true
                                    },
                                )
                            }
                        }
                },
    ) {
        when {
            compact -> RecentEntry(transaction)
            // Large text takes the badge's room.
            badge && !pennyLargeText() ->
                Row(Modifier.heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
                    TransactionBadge(transaction, Modifier.padding(start = 12.dp))
                    TransactionPresentation(transaction, amountWidth, Modifier.weight(1f), showDate, padded = true, badged = true)
                }
            else -> TransactionPresentation(transaction, amountWidth = amountWidth, showDate = showDate, padded = true, badged = badge)
        }
    }
}

@Composable
private fun TransactionBadge(
    transaction: Transaction,
    modifier: Modifier = Modifier,
) {
    val review = transaction.reportingSpendingCategory() == CategoryKey.Uncategorized
    PennyIconBadge(
        icon =
            when {
                review -> PennyIcons.Uncategorized
                transaction.effectiveFlowKind == FlowKind.TRANSFER -> PennyIcons.Sync
                else -> categoryIcon(transaction.storedCategoryLabel())
            },
        modifier = modifier,
        tone =
            when {
                review -> PennyBadgeTone.Review
                transaction.effectiveFlowKind == FlowKind.NORMAL && transaction.cents > 0 -> PennyBadgeTone.Income
                else -> PennyBadgeTone.Standard
            },
    )
}

internal fun transactionAmountCandidates(transactions: List<Transaction>): List<Int> {
    var negative: Int? = null
    var positive: Int? = null
    for (transaction in transactions) {
        val cents = transaction.cents
        if (cents < 0 && (negative == null || cents.toLong() < negative.toLong())) negative = cents
        if (cents >= 0 && (positive == null || cents > positive)) positive = cents
    }
    return listOfNotNull(negative, positive)
}

internal fun transactionAmountWidth(transactions: List<Transaction>, measure: (String) -> Int): Int =
    transactionAmountCandidates(transactions).maxOfOrNull { measure(MoneyFormatter.formatUsd(it)) } ?: 0

@Composable
internal fun rememberTransactionAmountWidth(transactions: List<Transaction>): Int {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
    val density = LocalDensity.current
    val resolver = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    return remember(transactions, measurer, style, density, resolver) {
        transactionAmountWidth(transactions) { text ->
            measurer.measure(text, style = style, softWrap = false).size.width
        }
    }
}

@Composable
private fun TransactionMetadata(transaction: Transaction, showDate: Boolean, availablePx: Float, badged: Boolean) {
    val (storedCategory, place, temporal) = transaction.rowMetadata(showDate)
    val needsReview = badged && transaction.reportingSpendingCategory() == CategoryKey.Uncategorized
    val category =
        if (needsReview) {
            "Review: " + if (storedCategory == "Other") "choose category" else "$storedCategory?"
        } else {
            storedCategory
        }
    val style = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val temporalWidth = remember(temporal, style, density, measurer) {
        if (temporal.isEmpty()) 0 else measurer.measure(temporal, style = style, softWrap = false).size.width
    }
    val hasRepeat = transaction.recurringInterval != null
    val repeatSize = 14.dp * density.fontScale.coerceAtMost(2f)
    val metadataPx = (availablePx - if (hasRepeat) with(density) { (repeatSize + 4.dp).toPx() } else 0f).coerceAtLeast(0f)
    val together = temporal.isEmpty() || metadataPx >= temporalWidth + with(density) { 74.dp.toPx() }
    val flexibleWidth = if (together && temporal.isNotEmpty()) metadataPx - temporalWidth - with(density) { 10.dp.toPx() } else metadataPx
    val minimumPlaceWidth = remember(category, place, style, density, measurer) {
        if (place.isEmpty()) 0 else measurer.measure("$category · ${place.take(1)}…", style = style, softWrap = false).size.width
    }
    val showPlace = place.isNotEmpty() && flexibleWidth >= with(density) { 64.dp.toPx() } && flexibleWidth >= minimumPlaceWidth
    val flexible = if (showPlace) "$category · $place" else category
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (hasRepeat) {
                Icon(painterResource(R.drawable.ic_repeat), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(repeatSize).testTag("transaction_repeat_${transaction.id}"))
                Spacer(Modifier.width(4.dp))
            }
            Text(flexible, modifier = Modifier.weight(1f), color = if (needsReview) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (together && temporal.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(temporal, modifier = Modifier.width(with(density) { temporalWidth.toDp() } + 2.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = style, softWrap = false)
            }
        }
        if (!together) Text(temporal, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = style)
    }
}

@Composable
internal fun TransactionPresentation(
    transaction: Transaction,
    amountWidth: Int,
    modifier: Modifier = Modifier,
    showDate: Boolean = false,
    padded: Boolean = false,
    decisionWidthInset: androidx.compose.ui.unit.Dp = 0.dp,
    badged: Boolean = false,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val amountStyle = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
    val amountText = MoneyFormatter.formatUsd(transaction.cents)
    val ownAmountWidth = remember(amountText, amountStyle, density, measurer) {
        measurer.measure(amountText, style = amountStyle, softWrap = false).size.width
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val actualAvailable = with(density) { (maxWidth - if (padded) 28.dp else 0.dp).coerceAtLeast(0.dp).toPx() }
        val merchantReservation = 96.dp * density.fontScale.coerceAtMost(2f) + 8.dp + decisionWidthInset
        val stack = amountWidth + with(density) { merchantReservation.toPx() } > actualAvailable
        Column(modifier = Modifier.fillMaxWidth().then(if (padded) Modifier.padding(horizontal = 14.dp, vertical = 10.dp) else Modifier)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = transaction.merchant.ifBlank { "Untitled" },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (pennyLargeText()) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!stack) {
                    Spacer(Modifier.width(8.dp))
                    TransactionAmount(transaction, Modifier.width(with(density) { ownAmountWidth.toDp() }), availablePx = actualAvailable, measuredWidth = ownAmountWidth, badged = badged)
                }
            }
            TransactionMetadata(transaction, showDate, actualAvailable, badged)
            if (stack) TransactionAmount(transaction, Modifier.fillMaxWidth(), availablePx = actualAvailable, measuredWidth = ownAmountWidth, badged = badged)
        }
    }
}

@Composable
private fun TransactionAmount(
    transaction: Transaction,
    modifier: Modifier = Modifier,
    availablePx: Float,
    measuredWidth: Int,
    badged: Boolean,
) {
    val color = when {
        transaction.effectiveFlowKind == FlowKind.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
        transaction.cents < 0 && badged -> MaterialTheme.colorScheme.onSurface
        transaction.cents < 0 -> LocalFinanceColors.current.expense
        else -> LocalFinanceColors.current.income
    }
    val baseStyle = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", color = color, textAlign = TextAlign.End)
    val text = MoneyFormatter.formatUsd(transaction.cents)
    val measurer = rememberTextMeasurer()
    val fontSize = remember(text, baseStyle, availablePx, measuredWidth, measurer) {
        var size = baseStyle.fontSize
        if (measuredWidth > availablePx) {
            while (size.value > 8f && measurer.measure(text, style = baseStyle.copy(fontSize = size), softWrap = false).size.width > availablePx) {
                size = (size.value - 0.5f).coerceAtLeast(8f).sp
            }
        }
        size
    }
    BasicText(
        text = text,
        style = baseStyle.copy(fontSize = fontSize),
        softWrap = false,
        maxLines = 1,
        modifier = modifier,
    )
}

internal fun Transaction.occurredAtDateTime(): LocalDateTime =
    Instant
        .ofEpochMilli(occurredAtEpochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()

internal fun Transaction.rowMetadata(showDate: Boolean): Triple<String, String, String> {
    val categoryLabel = if (effectiveFlowKind == FlowKind.TRANSFER) "Transfer" else category.trim().ifBlank { "Other" }
    val location = listOfNotNull(locationCity?.trim()?.takeIf { it.isNotEmpty() }, locationState?.trim()?.takeIf { it.isNotEmpty() })
        .joinToString(", ").ifBlank { accountName?.trim().orEmpty() }
    val timestamp = transactedAtEpochMillis ?: occurredAtEpochMillis.takeIf { source != "simplefin" }
    val whenLabel = if (showDate) {
        val posted = occurredAtDateTime().toLocalDate()
        val purchase = transactedAtEpochMillis?.takeIf { source == "simplefin" }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
        if (purchase != null && purchase != posted) "${purchase.format(ShortDateFormatter)} · posted ${posted.format(ShortDateFormatter)}" else posted.format(ShortDateFormatter)
    } else {
        timestamp?.let {
            val dateTime = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
            val time = dateTime.format(RowTimeFormatter)
            if (transactedAtEpochMillis != null && dateTime.toLocalDate() != occurredAtDateTime().toLocalDate()) {
                "${dateTime.format(ShortDateFormatter)}, $time"
            } else {
                time
            }
        }.orEmpty()
    }
    return Triple(categoryLabel, location, whenLabel)
}

internal fun Transaction.rowAccessibility(): String {
    val timestamp = transactedAtEpochMillis
    val date = when {
        timestamp != null -> {
            val purchase = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
            "Purchase ${purchase.format(AccessibilityDateTimeFormatter)}" +
                if (purchase.toLocalDate() != occurredAtDateTime().toLocalDate()) ", Posted ${occurredAtDateTime().format(AccessibilityDateFormatter)}" else ""
        }
        source == "simplefin" -> "Posted ${occurredAtDateTime().format(AccessibilityDateFormatter)}"
        else -> "Occurred ${occurredAtDateTime().format(AccessibilityDateTimeFormatter)}"
    }
    val categoryLabel = if (effectiveFlowKind == FlowKind.TRANSFER) "Transfer" else category.trim().ifBlank { "Other" }
    val place = listOfNotNull(locationCity?.trim()?.takeIf { it.isNotEmpty() }, locationState?.trim()?.takeIf { it.isNotEmpty() }).joinToString(", ").takeIf { it.isNotBlank() }
    return listOfNotNull(merchant.ifBlank { "Untitled" }, MoneyFormatter.formatUsd(cents), categoryLabel, place, accountName?.trim()?.takeIf { it.isNotEmpty() }, date, recurringInterval?.let { "Recurring ${it.label}" }).joinToString(", ")
}

internal fun Transaction.deleteDescription(): String {
    val direction = if (cents < 0) "expense" else "income"
    val place =
        merchant.takeIf { it.isNotBlank() }?.let { name ->
            category.takeIf { it.isNotBlank() }?.let { "$name, $it" } ?: name
        } ?: category.ifBlank { "Untitled" }
    return "$direction of ${MoneyFormatter.formatUsd(cents.absoluteValue)} at $place on ${occurredAtDateTime().format(ListDateFormatter)}"
}

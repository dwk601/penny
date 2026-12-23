package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue

private val homeMonthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)
private val dayLabel = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val LocalRecentSuggestion = compositionLocalOf<String?> { null }

/** Amounts longer than this use smaller type so the merchant keeps its room. */
private const val LONG_AMOUNT_LENGTH = 11

internal fun formatNet(cents: Long) = (if (cents > 0) "+" else "") + MoneyFormatter.formatUsd(cents)

@Composable
internal fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val budget = state.budget
    val recent = state.overview.recent
    val review = state.overview.review
    Box(modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxSize().testTag("overview_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item {
                HomeHeader(
                    title = homeMonthLabel.format(budget.month),
                    syncHealth = state.syncHealth,
                    syncEnabled = !state.syncBusy,
                    onSync = actions.retrySync,
                    onSettings = actions.openSettings,
                )
            }
            item { SyncStrip(state, actions) }
            item {
                val setBudget = { actions.openLimit(BudgetTarget.Overall) }
                if (budget.overall.limitCents == null) {
                    SpentHero(budget.overall.spentCents, setBudget, Modifier.testTag("monthly_summary"))
                } else {
                    BudgetHero(budget)
                }
            }
            if (review.isNotEmpty()) item {
                val first = review.first().merchant.ifBlank { "Untitled" }
                val more = review.size - 1
                PennyStrip(
                    title = "${review.size} to review",
                    supporting = if (more == 0) first else "$first and $more more",
                    onClick = actions.openReview,
                    modifier =
                        Modifier.padding(top = 8.dp).semantics {
                            contentDescription =
                                "Review ${review.size} synced ${if (review.size == 1) "transaction" else "transactions"}"
                        },
                    testTag = "overview_review_action",
                )
            }
            item {
                PennySectionHeader(
                    "Recent",
                    actionLabel = "See all".takeIf { recent.isNotEmpty() },
                    onAction = { actions.openActivity(TransactionFilter()) },
                    testTag = "overview_recent",
                )
            }
            if (recent.isEmpty()) {
                item {
                    HomeEmptyState(
                        actions,
                        disconnected = state.simpleFin.profile == null && !state.simpleFin.isConnectionPending,
                    )
                }
            }
            itemsIndexed(recent, key = { _, row -> row.id }) { index, row ->
                val source = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .padding(top = if (index == 0) 0.dp else 3.dp)
                        .clip(pennyRowShape(source, first = index == 0, last = index == recent.lastIndex)),
                ) {
                    CompositionLocalProvider(LocalRecentSuggestion provides state.overview.suggestions[row.id]) {
                        SwipeTransactionRow(
                            row,
                            { actions.editTransaction(row) },
                            { actions.deleteTransaction(row) },
                            amountWidth = 0,
                            showDate = true,
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}

/** Bank problems that leave the totals behind; a healthy or disconnected bank shows nothing. */
@Composable
private fun SyncStrip(
    state: HomeState,
    actions: HomeActions,
) {
    val health = state.syncHealth
    val updated =
        state.simpleFin.profile?.lastSuccessfulSyncAtEpochMillis?.let {
            val at = it.toLocalDateTime()
            val format = if (at.toLocalDate() == state.budget.today) RowTimeFormatter else ListDateFormatter
            "Last updated ${at.format(format)}."
        } ?: "Not updated yet."
    val spacing = Modifier.padding(bottom = 8.dp)
    when (health.kind) {
        SyncHealthKind.Error -> {
            val retryAt =
                state.simpleFin.profile
                    ?.takeUnless { health.manualSync }
                    ?.let(::simpleFinNextEligibleSyncAt)
            PennyStrip(
                title = "Bank sync failed",
                supporting = "$updated " + (retryAt?.let { "Retry after ${it.toSyncTime()}." } ?: "Totals may be behind."),
                modifier = spacing,
                error = true,
                actionLabel = "Retry".takeIf { health.manualSync },
                onAction = actions.retrySync,
                testTag = "sync_strip",
            )
        }
        SyncHealthKind.ReconnectRequired ->
            PennyStrip(
                title = "Bank connection paused",
                supporting = "$updated Reconnect in Settings.",
                modifier = spacing,
                error = true,
                onClick = actions.openSettings,
                testTag = "sync_strip",
            )
        SyncHealthKind.Pending ->
            PennyStrip(
                title = "Bank connection pending",
                supporting = "Finish connecting in Settings.",
                modifier = spacing,
                onClick = actions.openSettings,
                testTag = "sync_strip",
            )
        else -> Unit
    }
}

private fun Long.toLocalDateTime() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime()

internal val HeroShape = RoundedCornerShape(40.dp)

/** The hero before an overall budget exists: spending, with no invented allowance. */
@Composable
internal fun SpentHero(
    spentCents: Long,
    onSetBudget: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = HeroShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 16.dp)) {
            HeroFigure("Spent this month", spentCents)
            PennyButton(
                "Set a budget",
                onSetBudget,
                modifier = Modifier.fillMaxWidth(),
                style = PennyButtonStyle.Primary,
                testTag = "set_budget",
            )
        }
    }
}

@Composable
private fun HeroFigure(
    label: String,
    cents: Long,
) {
    Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    PennyBigAmount(
        cents = cents,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp),
        testTag = "hero_amount",
    )
}

@Composable
private fun BudgetHero(budget: BudgetSnapshot) {
    val limit = budget.overall.limitCents ?: return
    val spent = budget.overall.spentCents
    val over = budget.overall.status == BudgetStatus.Over
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("monthly_summary"),
        shape = HeroShape,
        color = if (over) colors.errorContainer else colors.primaryContainer,
        contentColor = if (over) colors.onErrorContainer else colors.onPrimaryContainer,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp)) {
            Column(Modifier.padding(horizontal = 8.dp)) {
                HeroFigure(if (over) "Over budget by" else "Left to spend", (limit - spent).absoluteValue)
                PennyWavyProgress(
                    progress = spent.toFloat() / limit,
                    contentDescription = "${budget.overall.percent} percent of budget used",
                    over = over,
                    testTag = "budget_wave",
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight(550))
                    Text("${MoneyFormatter.formatUsd(spent)} spent", Modifier.testTag("monthly_spent"), style = style)
                    Text("of ${formatShortUsd(limit)}", Modifier.testTag("monthly_limit"), style = style)
                }
            }
            DailyCard(budget, over)
        }
    }
}

@Composable
private fun DailyCard(
    budget: BudgetSnapshot,
    over: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp).testTag("daily_card"),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        FlowRow(
            Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    "${if (over) "$0" else MoneyFormatter.formatUsd(budget.safePerDayCents ?: 0)} a day",
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight(720),
                )
                val days = budget.daysRemaining
                Text(
                    if (over) {
                        "$days ${if (days == 1) "day" else "days"} left in ${homeMonthLabel.format(budget.month)}"
                    } else {
                        "lasts through ${budget.month.atEndOfMonth().format(ShortDateFormatter)}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val (verdict, tone) =
                when (budget.pace) {
                    PaceVerdict.TooFast -> "Too fast" to PennyTone.Near
                    PaceVerdict.Over -> "Over" to PennyTone.Over
                    else -> "On pace" to PennyTone.OnTrack
                }
            PennyTag(
                verdict,
                tone,
                supporting = "${MoneyFormatter.formatUsd(budget.recentPaceCents).substringBefore('.')} a day lately",
                testTag = "pace_tag",
            )
        }
    }
}

@Composable
private fun HomeEmptyState(
    actions: HomeActions,
    disconnected: Boolean,
) {
    PennyEmptyState(
        icon = PennyIcons.Activity,
        title = "Nothing here yet",
        body =
            if (disconnected) {
                "Connect your bank to track synced spending, or add a transaction manually."
            } else {
                "Add your first expense to see what you have left."
            },
    ) {
        val add: @Composable () -> Unit = {
            actions.addTransaction?.let {
                PennyButton(
                    "Add transaction",
                    it,
                    style = if (disconnected) PennyButtonStyle.Tonal else PennyButtonStyle.Primary,
                    icon = PennyIcons.Add,
                    testTag = "empty_add_transaction",
                )
            }
        }
        val data: @Composable () -> Unit = {
            PennyButton(
                if (disconnected) "Connect your bank" else "Import from Settings",
                actions.openSettings,
                style = if (disconnected) PennyButtonStyle.Primary else PennyButtonStyle.Text,
                testTag = "empty_data_action",
            )
        }
        if (disconnected) {
            data()
            add()
        } else {
            add()
            data()
        }
    }
}

/** One of Home's recent rows, drawn inside the swipeable [TransactionRow]. */
@Composable
internal fun RecentEntry(row: Transaction) {
    val transfer = row.effectiveFlowKind == FlowKind.TRANSFER
    val needsReview = row.isUnreviewed && !transfer
    val income = row.cents > 0 && !transfer
    val category = if (transfer) "Transfer" else row.category.trim().ifBlank { "Other" }
    val title =
        row.merchant.ifBlank {
            when {
                needsReview -> "Uncategorized"
                category != "Other" -> category
                row.cents < 0 -> "Other expense"
                else -> "Other income"
            }
        }
    val amount = (if (row.cents > 0) "+" else "") + MoneyFormatter.formatUsd(row.cents.toLong().absoluteValue)
    val large = pennyLargeText()
    val long = amount.length > LONG_AMOUNT_LENGTH
    val colors = MaterialTheme.colorScheme
    val amountView: @Composable (Modifier) -> Unit = {
        Text(
            amount,
            it,
            color = if (income) colors.primary else colors.onSurface,
            style = MaterialTheme.typography.bodyLarge,
            fontSize = if (long) 14.sp else 16.sp,
            fontWeight = FontWeight(650),
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerLow)
            .heightIn(min = 68.dp)
            .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PennyIconBadge(
            icon =
                when {
                    transfer -> PennyIcons.Sync
                    needsReview -> PennyIcons.Uncategorized
                    else -> categoryIcon(category)
                },
            tone =
                when {
                    needsReview -> PennyBadgeTone.Review
                    income -> PennyBadgeTone.Income
                    else -> PennyBadgeTone.Standard
                },
        )
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight(620),
                maxLines = if (large) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            RecentSubtitle(row, category, needsReview, transfer)
            if (large) amountView(Modifier.fillMaxWidth())
        }
        if (!large) amountView(Modifier)
    }
}

@Composable
private fun RecentSubtitle(
    row: Transaction,
    category: String,
    needsReview: Boolean,
    transfer: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium
    val posted = row.occurredAtDateTime().toLocalDate()
    val today = LocalDate.now()
    val dates = row.rowMetadata(showDate = true).third
    val day =
        when {
            // A purchase that posted on another day keeps both dates.
            dates != posted.format(ShortDateFormatter) -> dates
            posted == today -> "Today"
            posted == today.minusDays(1) -> "Yesterday"
            else -> posted.format(dayLabel)
        }
    val details =
        listOfNotNull(
            day,
            category.takeIf { (row.merchant.isNotBlank() && !needsReview) || transfer },
            row.note.trim().takeIf { it.isNotEmpty() },
        ).joinToString(", ")
    val suggestion = LocalRecentSuggestion.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (row.recurringInterval != null) {
            Icon(
                painterResource(R.drawable.ic_repeat),
                null,
                Modifier.size(14.dp).testTag("transaction_repeat_${row.id}"),
                tint = colors.onSurfaceVariant,
            )
        }
        Text(
            buildAnnotatedString {
                if (needsReview) {
                    withStyle(SpanStyle(color = colors.tertiary, fontWeight = FontWeight.SemiBold)) {
                        append("Review: ${suggestion?.let { "$it?" } ?: "choose category"}")
                    }
                    append(", ")
                }
                append(details)
            },
            style = style,
            color = colors.onSurfaceVariant,
            maxLines = if (pennyLargeText()) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun HomeHeader(
    title: String,
    syncHealth: SyncHealthUiState,
    syncEnabled: Boolean,
    onSync: () -> Unit,
    onSettings: () -> Unit,
) {
    val density = LocalDensity.current
    val label =
        when {
            density.fontScale >= 1.5f && syncHealth.kind == SyncHealthKind.ReconnectRequired -> "Fix"
            density.fontScale >= 1.5f && syncHealth.kind == SyncHealthKind.Disconnected -> "No bank"
            else -> syncHealth.label
        }
    val labelStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    // An exact width keeps the short status from wrapping or clipping at large font scales.
    val labelWidth =
        remember(label, labelStyle, density, measurer) {
            with(density) { measurer.measure(label, style = labelStyle, softWrap = false).size.width.toDp() } + 2.dp
        }
    val failing = syncHealth.kind == SyncHealthKind.Error || syncHealth.kind == SyncHealthKind.ReconnectRequired
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("penny_top_bar"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .widthIn(min = 48.dp)
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.large)
                    .clickable(enabled = syncEnabled, role = Role.Button) { if (syncHealth.manualSync) onSync() else onSettings() }
                    .semantics {
                        contentDescription = "Bank sync status"
                        stateDescription = syncHealth.stateDescription
                    }.padding(horizontal = 8.dp)
                    .testTag("sync_health_action"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier.width(labelWidth),
                    color = if (failing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = labelStyle,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            PennyIconButton(PennyIcons.Settings, "Settings", onSettings, testTag = "open_settings")
        }
    }
}

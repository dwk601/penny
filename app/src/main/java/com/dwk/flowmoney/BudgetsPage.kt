package com.dwk.flowmoney

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue

private val budgetMonthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)

private const val LIMIT_STEP_CENTS = 2_500L

/** Whole dollars without ".00". */
internal fun formatShortUsd(cents: Long): String = MoneyFormatter.formatUsd(cents).removeSuffix(".00")

@Composable
internal fun BudgetsScreen(
    state: BudgetsState,
    actions: BudgetsActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val budget = state.budget
    val overallLimit = budget.overall.limitCents
    val byUse =
        remember(budget.categories) {
            budget.categories.sortedWith(
                compareByDescending<CategoryBudget> { row ->
                    row.progress.limitCents?.let { row.progress.spentCents.toDouble() / it } ?: 0.0
                }.thenByDescending { it.progress.spentCents },
            )
        }
    var choosingCategory by rememberSaveable { mutableStateOf(false) }
    Box(modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 632.dp).fillMaxSize().testTag("budgets_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item {
                Box(Modifier.heightIn(min = 64.dp), contentAlignment = Alignment.CenterStart) {
                    Text(
                        "${budgetMonthLabel.format(budget.month)} budgets",
                        Modifier.semantics { heading() },
                        fontSize = 18.sp,
                        fontWeight = FontWeight(650),
                    )
                }
            }
            item {
                Text(
                    budgetHeadline(budget),
                    Modifier.padding(top = 4.dp, bottom = 20.dp).testTag("budgets_headline"),
                    style = MaterialTheme.typography.displaySmall,
                )
            }
            item {
                val openOverall = { actions.openLimit(BudgetTarget.Overall) }
                if (overallLimit == null) {
                    SpentHero(
                        budget.overall.spentCents,
                        openOverall,
                        Modifier.testTag("budget_overall").clip(HeroShape).clickable(role = Role.Button, onClick = openOverall),
                    )
                } else {
                    BudgetRow("Overall", budget.overall, openOverall, prominent = true, testTag = "budget_overall")
                }
            }
            if (budget.uncategorizedCents > 0) {
                item {
                    PennyStrip(
                        title = "${MoneyFormatter.formatUsd(budget.uncategorizedCents)} has no category",
                        modifier = Modifier.padding(top = 8.dp),
                        supporting = "Counted overall. Review to add it below.",
                        onClick = actions.openReview,
                        testTag = "budgets_review",
                    )
                }
            }
            budgetGroup(
                "Needs attention",
                byUse.filter { it.progress.status == BudgetStatus.Over || it.progress.status == BudgetStatus.Near },
                actions,
            )
            budgetGroup("On track", byUse.filter { it.progress.status == BudgetStatus.OnTrack }, actions)
            budgetGroup("No limit", byUse.filter { it.progress.status == BudgetStatus.None }, actions)
            item {
                PennyRow(
                    title = "Add a category limit",
                    modifier = Modifier.padding(top = 16.dp),
                    onClick = { choosingCategory = true },
                    leading = { PennyIconBadge(PennyIcons.Add) },
                    first = true,
                    last = true,
                    testTag = "add_category_limit",
                )
            }
            val limitsSum = budget.categoryLimitsSumCents
            if (overallLimit != null && limitsSum > 0) {
                item {
                    val above = limitsSum > overallLimit
                    Text(
                        if (above) {
                            "Category limits add up to ${formatShortUsd(limitsSum)}, which is " +
                                "${formatShortUsd(limitsSum - overallLimit)} more than your overall budget."
                        } else {
                            "Category limits use ${formatShortUsd(limitsSum)} of your ${formatShortUsd(overallLimit)} budget."
                        },
                        Modifier.padding(horizontal = 4.dp, vertical = 16.dp).testTag("budgets_sum_note"),
                        color =
                            if (above) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight(550),
                    )
                }
            }
        }
    }
    if (choosingCategory) {
        CategorySearchSheet(
            categories = remember(state.categories, budget.categories) {
                (state.categories + budget.categories.map { it.category }).distinct()
            },
            selected = null,
            onSelect = {
                choosingCategory = false
                actions.openLimit(BudgetTarget.Category(it))
            },
            onDismiss = { choosingCategory = false },
            testTag = "limit_category",
        )
    }
}

private fun budgetHeadline(budget: BudgetSnapshot): String {
    val over = budget.categories.count { it.progress.status == BudgetStatus.Over }
    val near = budget.categories.count { it.progress.status == BudgetStatus.Near }
    if (over > 0 || near > 0) {
        // Non-breaking spaces keep each count with its words.
        return listOfNotNull(
            "$over\u00a0over".takeIf { over > 0 },
            "$near\u00a0near\u00a0the\u00a0limit".takeIf { near > 0 },
        ).joinToString(", ")
    }
    return when (budget.overall.status) {
        BudgetStatus.Over -> "Over budget"
        BudgetStatus.Near -> "Close to your budget"
        BudgetStatus.OnTrack -> "Everything on track"
        BudgetStatus.None -> "Set a monthly budget"
    }
}

private fun LazyListScope.budgetGroup(
    title: String,
    rows: List<CategoryBudget>,
    actions: BudgetsActions,
) {
    if (rows.isEmpty()) return
    item(key = "group:$title") { PennySectionHeader(title) }
    itemsIndexed(rows, key = { _, row -> "category:${row.category}" }) { index, row ->
        BudgetRow(
            title = row.category,
            progress = row.progress,
            onClick = { actions.openLimit(BudgetTarget.Category(row.category)) },
            modifier = Modifier.padding(top = if (index == 0) 0.dp else 3.dp),
            first = index == 0,
            last = index == rows.lastIndex,
            testTag = "budget_category_${row.category}",
        )
    }
}

private val BudgetStatus.tone: PennyTone
    get() =
        when (this) {
            BudgetStatus.None -> PennyTone.Neutral
            BudgetStatus.OnTrack -> PennyTone.OnTrack
            BudgetStatus.Near -> PennyTone.Near
            BudgetStatus.Over -> PennyTone.Over
        }

@Composable
internal fun BudgetRow(
    title: String,
    progress: BudgetProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    first: Boolean = false,
    last: Boolean = false,
    testTag: String? = null,
) {
    val limit = progress.limitCents
    val remaining = progress.remainingCents
    PennyBudgetBar(
        title = title,
        amount =
            when {
                remaining == null -> "${MoneyFormatter.formatUsd(progress.spentCents)} spent"
                remaining < 0 -> "${MoneyFormatter.formatUsd(-remaining)} over"
                else -> "${MoneyFormatter.formatUsd(remaining)} left"
            },
        amountSupporting =
            when {
                limit == null -> "Set a limit"
                prominent -> "${MoneyFormatter.formatUsd(progress.spentCents)} of ${formatShortUsd(limit)}"
                else -> "of ${formatShortUsd(limit)}"
            },
        status =
            when (progress.status) {
                BudgetStatus.None -> "No limit"
                BudgetStatus.OnTrack -> "On track"
                BudgetStatus.Near -> "Near limit"
                BudgetStatus.Over -> "Over limit"
            },
        tone = progress.status.tone,
        progress = (progress.percent ?: 0) / 100f,
        onClick = onClick,
        modifier = modifier,
        icon = if (prominent) null else categoryIcon(title),
        prominent = prominent,
        first = first,
        last = last,
        testTag = testTag,
    )
}

@Composable
internal fun LimitSheet(
    state: LimitState,
    actions: LimitActions,
) {
    val progress =
        when (val target = state.target) {
            BudgetTarget.Overall -> state.budget.overall
            is BudgetTarget.Category -> state.budget.category(target.name).progress
        }
    val title = (state.target as? BudgetTarget.Category)?.let { "${it.name} limit" } ?: "Monthly budget"
    var text by rememberSaveable(state.target) {
        mutableStateOf(progress.limitCents?.let { pennyAmountEntry(it).text }.orEmpty())
    }
    var fresh by rememberSaveable(state.target) { mutableStateOf(true) }
    val entry = PennyAmountEntry(text, fresh)

    fun change(edit: PennyAmountEntry.() -> PennyAmountEntry) {
        val next = PennyAmountEntry(text, fresh).edit()
        text = next.text
        fresh = next.fresh
    }

    fun save() {
        val cents = PennyAmountEntry(text, fresh).cents
        if (!state.busy && cents > 0) actions.setLimit(cents)
    }

    fun onHardwareKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val typed = event.utf16CodePoint.toChar()
        when {
            event.key == Key.Enter || event.key == Key.NumPadEnter -> save()
            event.key == Key.Backspace -> change { press(PennyKey.Delete) }
            typed in '0'..'9' -> change { press(PennyKey.Digit(typed.digitToInt())) }
            typed == '.' || typed == ',' -> change { press(PennyKey.Decimal) }
            else -> return false
        }
        return true
    }

    PennyBottomSheet(onDismiss = actions.dismiss, title = title, testTag = "limit_sheet") {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(
            Modifier.fillMaxWidth().focusRequester(focus).onKeyEvent(::onHardwareKey).focusable(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.heightIn(min = 88.dp), verticalAlignment = Alignment.CenterVertically) {
                PennyIconButton(
                    PennyIcons.Remove,
                    "$25 less",
                    { change { step(-LIMIT_STEP_CENTS) } },
                    tonal = true,
                    testTag = "limit_less",
                )
                PennyAmountDisplay(entry, Modifier.weight(1f), maxSize = 64.dp, testTag = "limit_amount")
                PennyIconButton(
                    PennyIcons.Add,
                    "$25 more",
                    { change { step(LIMIT_STEP_CENTS) } },
                    tonal = true,
                    testTag = "limit_more",
                )
            }
            LimitResult(progress.spentCents, entry.cents)
            progress.hint?.takeIf { it.averageCents > 0 }?.let { hint ->
                val every = if (hint.monthsCounted > 1) " a month" else ""
                FlowRow(
                    horizontalArrangement = Arrangement.Center,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Your ${hint.label} is ${MoneyFormatter.formatUsd(hint.averageCents)}$every",
                        Modifier.testTag("limit_hint"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    PennyButton(
                        "Use",
                        { change { pennyAmountEntry(hint.averageCents) } },
                        style = PennyButtonStyle.Text,
                        small = true,
                        testTag = "limit_use_hint",
                    )
                }
            }
            PennyNumberPad(onKey = { key -> change { press(key) } })
            LimitButtons(
                removable = progress.limitCents != null,
                entered = entry.cents > 0,
                busy = state.busy,
                onRemove = actions.removeLimit,
                onSave = ::save,
            )
            PennyButton(
                "See transactions",
                actions.openTransactions,
                modifier = Modifier.fillMaxWidth(),
                style = PennyButtonStyle.Text,
                testTag = "limit_transactions",
            )
        }
    }
}

/** Side by side, or stacked so large text never breaks inside a word. */
@Composable
private fun LimitButtons(
    removable: Boolean,
    entered: Boolean,
    busy: Boolean,
    onRemove: () -> Unit,
    onSave: () -> Unit,
) {
    val remove: @Composable (Modifier) -> Unit = {
        if (removable) {
            PennyButton("Remove", onRemove, it, PennyButtonStyle.Danger, enabled = !busy, testTag = "limit_remove")
        }
    }
    val save: @Composable (Modifier) -> Unit = {
        PennyButton(
            if (entered) "Save limit" else "Enter a limit",
            onSave,
            it,
            PennyButtonStyle.Primary,
            enabled = !busy && entered,
            testTag = "limit_save",
        )
    }
    if (pennyLargeText()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            save(Modifier.fillMaxWidth())
            remove(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            remove(Modifier.weight(1f))
            save(Modifier.weight(2f))
        }
    }
}

/** What the typed limit would mean for this month's spending. */
@Composable
private fun LimitResult(
    spentCents: Long,
    limitCents: Long,
) {
    val modifier = Modifier.testTag("limit_result").semantics { liveRegion = LiveRegionMode.Polite }
    val spent = MoneyFormatter.formatUsd(spentCents)
    if (limitCents == 0L) {
        Text("$spent spent this month", modifier, style = MaterialTheme.typography.titleSmall)
    } else {
        val left = limitCents - spentCents
        val rest = "${MoneyFormatter.formatUsd(left.absoluteValue)} ${if (left < 0) "over" else "left"}"
        PennyTag("$spent spent, $rest", BudgetProgress(limitCents, spentCents, null).status.tone, modifier)
    }
}

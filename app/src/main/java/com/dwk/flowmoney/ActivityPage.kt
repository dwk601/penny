package com.dwk.flowmoney

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class TransactionDayGroup(
    val date: LocalDate,
    val transactions: List<Transaction>,
    val spentCents: Long,
    val receivedCents: Long,
)

internal fun transactionDayGroups(
    transactions: List<Transaction>,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<TransactionDayGroup> {
    // Neighbours usually share a day, so its bounds save a calendar conversion per row.
    var date = LocalDate.MIN
    var instants = LongRange.EMPTY
    return transactions
        .groupBy {
            if (it.occurredAtEpochMillis !in instants) {
                date = it.localDate(zoneId)
                instants = epochMillisBetween(date, date.plusDays(1), zoneId)
            }
            date
        }
        .map { (date, dayTransactions) ->
            val metrics = DashboardAnalytics.metrics(dayTransactions)
            TransactionDayGroup(
                date = date,
                transactions = dayTransactions,
                spentCents = metrics.spentCents,
                receivedCents = metrics.incomeCents,
            )
        }
}

/** One item of the Activity list. */
internal sealed interface ActivityEntry {
    data class Day(
        val group: TransactionDayGroup,
    ) : ActivityEntry

    data class Row(
        val transaction: Transaction,
        val first: Boolean,
        val last: Boolean,
    ) : ActivityEntry
}

internal class ActivityResults(
    val matches: List<Transaction>,
    private val zone: ZoneId,
    private val filtered: Boolean,
) {
    val summary: String by lazy { transactionSummary(matches, filtered) }

    val entries: List<ActivityEntry> by lazy {
        transactionDayGroups(matches, zone).flatMap { group ->
            listOf(ActivityEntry.Day(group)) +
                group.transactions.mapIndexed { index, transaction ->
                    ActivityEntry.Row(transaction, first = index == 0, last = index == group.transactions.lastIndex)
                }
        }
    }
}

/** What Activity derives from the whole history, kept while the history and [day] are the same. */
internal class ActivityIndex(
    private val transactions: List<Transaction>,
    val day: ReportingDay,
    /** Independent of the day, so it can outlive this index. */
    private val searchTexts: TransactionSearchTexts = TransactionSearchTexts(transactions),
) {
    private val everything = ActivityResults(transactions, day.zone, filtered = false)

    /** Searched within a frame. */
    val isSmall = transactions.size <= 2_000

    fun results(filter: TransactionFilter): ActivityResults =
        if (filter == TransactionFilter()) {
            everything
        } else {
            ActivityResults(
                TransactionFilters.apply(transactions, filter, day.today, day.zone, searchTexts),
                day.zone,
                filtered = true,
            )
        }

    /** Does the slow first-time work before a tap or a keystroke needs it. */
    suspend fun prepare() =
        withContext(Dispatchers.Default) {
            everything.entries
            everything.summary
            if (transactions.isNotEmpty()) searchTexts[0]
        }
}

/** A long history is searched off the main thread, showing the last results until it is done. */
@Composable
private fun activityResults(
    index: ActivityIndex,
    filter: TransactionFilter,
): ActivityResults {
    if (index.isSmall) return remember(index, filter) { index.results(filter) }
    var results by remember { mutableStateOf(index.results(filter)) }
    LaunchedEffect(index, filter) {
        results =
            withContext(Dispatchers.Default) {
                index.results(filter).also {
                    it.entries
                    it.summary
                }
            }
    }
    return results
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActivityScreen(
    state: ActivityState,
    actions: ActivityActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val transactions = state.transactions
    val day = state.index.day
    val filter = state.filter
    val currentFilter by rememberUpdatedState(filter)
    fun change(update: (TransactionFilter) -> TransactionFilter) = actions.changeFilter(update(currentFilter))
    var viewMode by rememberSaveable { mutableStateOf(TransactionViewMode.List) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val options by remember(transactions, state.accounts, day) { lazy { filterOptions(state) } }
    val geocoder =
        remember(context) {
            PlaceGeocoder(dao = FlowMoneyDatabase.get(context).placeGeocodeDao(), context = context)
        }
    val results = activityResults(state.index, filter)
    val filtered = results.matches
    val chips = activeFilterChips(filter, state.accounts, day.today)
    val filterCount = activeFilterCount(filter)

    LaunchedEffect(filter, transactions, state.accounts) {
        if (!filter.hasDataOption) return@LaunchedEffect
        // Options disappear with their last transaction; a filter on one would be stuck.
        val pruned =
            filter.copy(
                category = filter.category?.takeIf { it in options.categories },
                uncategorized = filter.uncategorized && options.hasUncategorized,
                accountKey = filter.accountKey?.takeIf { key -> options.accounts.any { it.accountKey == key } },
                city =
                    filter.city?.takeIf { city ->
                        options.cities.any { option ->
                            option.city == city &&
                                (filter.state == null || option.state == filter.state) &&
                                (filter.country == null || option.country == filter.country)
                        }
                    },
                state = filter.state?.takeIf { it in options.states },
                country = filter.country?.takeIf { it in options.countries },
            )
        if (pruned != filter) actions.changeFilter(pruned)
    }

    PennyScreenList(contentPadding, "transactions_list", modifier) {
        item { PennyPageTitle("Activity") }
        stickyHeader {
            SearchBar(
                query = filter.where,
                onQueryChange = { query -> change { it.copy(where = query) } },
                filterCount = filterCount,
                onFilters = { showFilters = true },
            )
        }
        item {
            PennySegmentedControl(
                options = TransactionViewMode.entries.map { it.label },
                selectedIndex = viewMode.ordinal,
                onSelect = { viewMode = TransactionViewMode.entries[it] },
                testTag = "transaction_view_mode_group",
                optionTags = TransactionViewMode.entries.map { "transaction_view_${it.name.lowercase(Locale.US)}" },
            )
        }
        if (chips.isNotEmpty()) {
            item { ActiveFilterChips(chips, ::change) }
        }
        if (filtered.isNotEmpty()) {
            item { ActivitySummary(results.summary) }
        }
        when {
            viewMode == TransactionViewMode.Map ->
                item {
                    TransactionMap(
                        transactions = filtered,
                        day = day,
                        geocoder = geocoder,
                        onEdit = actions.editTransaction,
                        suggestions = state.suggestions,
                        modifier =
                            Modifier
                                .padding(top = 8.dp)
                                .fillMaxWidth()
                                .fillParentMaxHeight(0.72f)
                                .heightIn(min = 320.dp),
                    )
                }
            transactions.isEmpty() -> item { NoTransactions(actions.addTransaction, actions.openSettings) }
            filtered.isEmpty() ->
                item {
                    PennyEmptyState(
                        PennyIcons.Search,
                        "No matches",
                        "Try another merchant, or remove a filter.",
                        testTag = "transactions_empty_filter",
                    ) {
                        PennyButton(
                            "Clear search and filters",
                            { actions.changeFilter(TransactionFilter()) },
                            testTag = "transaction_filter_clear_compact",
                        )
                    }
                }
            else ->
                items(
                    results.entries,
                    key = { entry ->
                        when (entry) {
                            is ActivityEntry.Day -> "transaction_day_${entry.group.date}"
                            is ActivityEntry.Row -> entry.transaction.id
                        }
                    },
                    contentType = { it::class },
                ) { entry ->
                    when (entry) {
                        is ActivityEntry.Day -> ActivityDayHeader(entry.group, day.today)
                        is ActivityEntry.Row ->
                            SwipeTransactionRow(
                                transaction = entry.transaction,
                                day = day,
                                onEdit = { actions.editTransaction(entry.transaction) },
                                onDelete = { actions.deleteTransaction(entry.transaction) },
                                first = entry.first,
                                last = entry.last,
                                suggestion = state.suggestions[entry.transaction.id],
                            )
                    }
                }
        }
    }

    if (showFilters) {
        FilterSheet(
            filter = filter,
            options = options,
            today = day.today,
            matches = filtered.size,
            change = ::change,
            onDismiss = { showFilters = false },
        )
    }
}

private data class FilterOptions(
    val months: List<YearMonth>,
    /** Most used first. */
    val categories: List<String>,
    val hasUncategorized: Boolean,
    val accounts: List<TransactionAccountOption>,
    val cities: List<TransactionCityOption>,
    val states: List<String>,
    val countries: List<String>,
)

private fun filterOptions(state: ActivityState): FilterOptions {
    val rows = state.transactions
    return FilterOptions(
        months = transactionDayGroups(rows, state.index.day.zone).map { YearMonth.from(it.date) }.distinct().sortedDescending(),
        categories = TransactionFilters.rankedCategories(rows),
        hasUncategorized = rows.any { it.reportingSpendingCategory() == CategoryKey.Uncategorized },
        accounts = TransactionFilters.accountOptions(state.accounts),
        cities = TransactionFilters.cityOptions(rows),
        states = TransactionFilters.stateOptions(rows),
        countries = TransactionFilters.countryOptions(rows),
    )
}

/** Whether the filter names something that only exists while a transaction or account has it. */
private val TransactionFilter.hasDataOption: Boolean
    get() = uncategorized || listOf(category, accountKey, city, state, country).any { it != null }

private class ActiveFilterChip(
    val id: String,
    val label: String,
    val remove: (TransactionFilter) -> TransactionFilter,
)

private fun activeFilterChips(
    filter: TransactionFilter,
    accounts: List<SimpleFinAccountEntity>,
    today: LocalDate,
): List<ActiveFilterChip> =
    listOfNotNull(
        filter.type.takeIf { it != TransactionTypeFilter.All }?.let { type ->
            ActiveFilterChip("type", type.label) { it.copy(type = TransactionTypeFilter.All) }
        },
        filter.month?.let { month -> ActiveFilterChip("month", monthChipLabel(month, today)) { it.copy(month = null) } },
        filter.time.takeIf { it != TransactionTimeFilter.All }?.let { time ->
            ActiveFilterChip("period", time.chipLabel) { it.copy(time = TransactionTimeFilter.All) }
        },
        filter.category?.let { category -> ActiveFilterChip("category", category) { it.copy(category = null) } },
        CategoryKey.Uncategorized.label.takeIf { filter.uncategorized }?.let { label ->
            ActiveFilterChip("uncategorized", label) { it.copy(uncategorized = false) }
        },
        "Needs review".takeIf { filter.unreviewedOnly }?.let { label ->
            ActiveFilterChip("review", label) { it.copy(unreviewedOnly = false) }
        },
        filter.source.takeIf { it != TransactionSourceFilter.All }?.let { source ->
            ActiveFilterChip("source", source.label) { it.copy(source = TransactionSourceFilter.All) }
        },
        TransactionFilters.accountOptions(accounts).firstOrNull { it.accountKey == filter.accountKey }?.let { account ->
            ActiveFilterChip("account", account.label) { it.copy(accountKey = null) }
        },
        filter.city?.let { city -> ActiveFilterChip("city", city) { it.copy(city = null) } },
        filter.state?.let { state -> ActiveFilterChip("state", state) { it.copy(state = null) } },
        filter.country?.let { country -> ActiveFilterChip("country", country) { it.copy(country = null) } },
    )

/** City, state and country count as one "place" filter; search text does not count. */
private fun activeFilterCount(filter: TransactionFilter): Int =
    listOf(
        filter.type != TransactionTypeFilter.All,
        filter.month != null,
        filter.time != TransactionTimeFilter.All,
        filter.category != null || filter.uncategorized,
        filter.unreviewedOnly,
        filter.source != TransactionSourceFilter.All,
        filter.accountKey != null,
        filter.city != null || filter.state != null || filter.country != null,
    ).count { it }

private val TransactionTimeFilter.chipLabel: String
    get() =
        when (this) {
            TransactionTimeFilter.All -> "Any time"
            TransactionTimeFilter.Week -> "Last 7 days"
            TransactionTimeFilter.Month -> "This month"
        }

private const val PrimaryMonthChips = 6
private const val PrimaryCategoryChips = 8

@Composable
private fun FilterSheet(
    filter: TransactionFilter,
    options: FilterOptions,
    today: LocalDate,
    matches: Int,
    change: ((TransactionFilter) -> TransactionFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Filters", scrollable = false, testTag = "transaction_filter_sheet") {
        // The sections scroll; Clear and Show stay in reach.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            TypeChoice(filter.type) { type -> change { it.copy(type = type) } }
            if (options.months.isNotEmpty()) {
                var showAllMonths by rememberSaveable { mutableStateOf(false) }
                val months =
                    if (showAllMonths) {
                        options.months
                    } else {
                        (options.months.take(PrimaryMonthChips) + listOfNotNull(filter.month)).distinct()
                    }
                FilterSection("Month", "transaction_month_filter_group") {
                    FilterChoice("Any", filter.month == null, "transaction_month_filter_all") {
                        change { it.copy(month = null) }
                    }
                    months.forEach { month ->
                        FilterChoice(monthChipLabel(month, today), filter.month == month, "transaction_month_filter_$month") {
                            change { it.copy(month = month, time = TransactionTimeFilter.All) }
                        }
                    }
                    if (options.months.size > PrimaryMonthChips) {
                        MoreChoices(showAllMonths, "transaction_month_filter_more") { showAllMonths = !showAllMonths }
                    }
                }
            }
            CategorySection(filter, options, change)
            FilterSection("Status", "transaction_status_filter_group") {
                FilterChoice("Needs review", filter.unreviewedOnly, "transaction_unreviewed_filter") {
                    change { it.copy(unreviewedOnly = !it.unreviewedOnly) }
                }
            }
            FilterSection("Period", "transaction_time_filter_group") {
                TransactionTimeFilter.entries.forEach { time ->
                    FilterChoice(time.chipLabel, filter.time == time, "transaction_filter_${time.name.lowercase(Locale.US)}") {
                        change { it.copy(time = time, month = it.month.takeIf { time == TransactionTimeFilter.All }) }
                    }
                }
            }
            FilterSection("Source", "transaction_source_filter_group") {
                TransactionSourceFilter.entries.forEach { source ->
                    FilterChoice(source.label, filter.source == source, "transaction_source_filter_${source.name.lowercase(Locale.US)}") {
                        change { it.copy(source = source) }
                    }
                }
            }
            if (options.accounts.isNotEmpty()) {
                FilterSection("Account", "transaction_account_filter_group") {
                    FilterChoice("All accounts", filter.accountKey == null, "transaction_account_filter_all") {
                        change { it.copy(accountKey = null) }
                    }
                    options.accounts.forEach { account ->
                        FilterChoice(account.label, filter.accountKey == account.accountKey, "transaction_account_filter_${account.accountKey}") {
                            change { it.copy(accountKey = account.accountKey) }
                        }
                    }
                }
            }
            PlaceSections(filter, options, change)
        }
        SheetActions(
            matches = matches,
            onClear = { change { TransactionFilter(where = it.where) } },
            onShow = onDismiss,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TypeChoice(
    selected: TransactionTypeFilter,
    onSelect: (TransactionTypeFilter) -> Unit,
) {
    val labels = listOf("All", "Expense", "Income")
    val tags = TransactionTypeFilter.entries.map { "transaction_type_filter_${it.name.lowercase(Locale.US)}" }
    if (pennyLargeText()) {
        FlowRow(
            Modifier.selectableGroup().testTag("transaction_type_filter_group"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TransactionTypeFilter.entries.forEach { type ->
                FilterChoice(labels[type.ordinal], type == selected, tags[type.ordinal]) { onSelect(type) }
            }
        }
    } else {
        PennySegmentedControl(
            options = labels,
            selectedIndex = selected.ordinal,
            onSelect = { onSelect(TransactionTypeFilter.entries[it]) },
            testTag = "transaction_type_filter_group",
            optionTags = tags,
        )
    }
}

@Composable
private fun SheetActions(
    matches: Int,
    onClear: () -> Unit,
    onShow: () -> Unit,
) {
    @Composable
    fun Clear(modifier: Modifier) = PennyButton("Clear", onClear, modifier, testTag = "transaction_filter_clear")

    @Composable
    fun Show(modifier: Modifier) =
        PennyButton("Show ${"%,d".format(Locale.US, matches)}", onShow, modifier, style = PennyButtonStyle.Primary, testTag = "transaction_filter_show")

    val top = Modifier.fillMaxWidth().padding(top = 12.dp)
    if (pennyLargeText()) {
        Column(top, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Show(Modifier.fillMaxWidth())
            Clear(Modifier.fillMaxWidth())
        }
    } else {
        Row(top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Clear(Modifier.weight(1f))
            Show(Modifier.weight(2f))
        }
    }
}

@Composable
private fun CategorySection(
    filter: TransactionFilter,
    options: FilterOptions,
    change: ((TransactionFilter) -> TransactionFilter) -> Unit,
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val primary = options.categories.take(PrimaryCategoryChips)
    val visible =
        if (showAll) options.categories else (primary + listOfNotNull(filter.category)).distinct()
    FilterSection("Category", "transaction_category_filter_group") {
        FilterChoice("Any", filter.category == null && !filter.uncategorized, "transaction_category_filter_all") {
            change { it.copy(category = null, uncategorized = false) }
        }
        if (options.hasUncategorized) {
            FilterChoice(CategoryKey.Uncategorized.label, filter.uncategorized, "transaction_category_filter_uncategorized") {
                change { it.copy(category = null, uncategorized = true) }
            }
        }
        visible.forEach { category ->
            FilterChoice(category, filter.category == category, "transaction_category_filter_${category.toCategoryChipTagSuffix()}") {
                change { it.copy(category = category, uncategorized = false) }
            }
        }
        if (options.categories.size > PrimaryCategoryChips) {
            MoreChoices(showAll, "transaction_category_filter_more") { showAll = !showAll }
        }
    }
}

@Composable
private fun PlaceSections(
    filter: TransactionFilter,
    options: FilterOptions,
    change: ((TransactionFilter) -> TransactionFilter) -> Unit,
) {
    val cities = options.cities
    if (cities.isNotEmpty()) {
        FilterSection("City", "transaction_city_filter_group") {
            FilterChoice("Any city", filter.city == null, "transaction_city_filter_all") {
                change { it.copy(city = null) }
            }
            cities.forEach { option ->
                val repeated = cities.count { it.city == option.city } > 1
                val selected =
                    option.city == filter.city &&
                        (filter.state == null || option.state == filter.state) &&
                        (filter.country == null || option.country == filter.country) &&
                        (!repeated || (option.state == filter.state && option.country == filter.country))
                FilterChoice(option.label, selected, "transaction_city_filter_${option.label.toCategoryChipTagSuffix()}") {
                    change { current ->
                        if (repeated) {
                            current.copy(city = option.city, state = option.state, country = option.country)
                        } else {
                            current.copy(
                                city = option.city,
                                state = current.state?.takeIf { it == option.state },
                                country = current.country?.takeIf { it == option.country },
                            )
                        }
                    }
                }
            }
        }
    }
    if (options.states.isNotEmpty()) {
        FilterSection("State", "transaction_state_filter_group") {
            FilterChoice("Any state", filter.state == null, "transaction_state_filter_all") {
                change { it.copy(state = null) }
            }
            options.states.forEach { state ->
                FilterChoice(state, filter.state == state, "transaction_state_filter_${state.toCategoryChipTagSuffix()}") {
                    change { it.copy(state = state) }
                }
            }
        }
    }
    if (options.countries.isNotEmpty()) {
        FilterSection("Country", "transaction_country_filter_group") {
            FilterChoice("Any country", filter.country == null, "transaction_country_filter_all") {
                change { it.copy(country = null) }
            }
            options.countries.forEach { country ->
                FilterChoice(country, filter.country == country, "transaction_country_filter_${country.toCategoryChipTagSuffix()}") {
                    change { it.copy(country = country) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSection(
    title: String,
    testTag: String,
    chips: @Composable () -> Unit,
) {
    Text(
        title,
        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.titleSmall,
    )
    FlowRow(
        modifier = Modifier.selectableGroup().testTag(testTag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { chips() }
}

@Composable
private fun MoreChoices(
    expanded: Boolean,
    testTag: String,
    onToggle: () -> Unit,
) {
    PennyChip(
        label = if (expanded) "Fewer" else "More",
        onClick = onToggle,
        icon = if (expanded) PennyIcons.Remove else PennyIcons.Add,
        testTag = testTag,
    )
}

@Composable
private fun FilterChoice(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    PennyChip(label = label, onClick = onClick, selected = selected, testTag = testTag)
}

/** The large title of a primary destination, aligned with the content below it. */
@Composable
internal fun PennyPageTitle(title: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 64.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
        )
    }
}

@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    filterCount: Int,
    onFilters: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().background(colors.background).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("transaction_where_filter"),
            placeholder = {
                Text(
                    if (pennyLargeText()) "Search" else "Merchant, note or amount",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(PennyIcons.Search, contentDescription = null) },
            trailingIcon =
                if (query.isEmpty()) {
                    null
                } else {
                    { PennyIconButton(PennyIcons.Close, "Clear search", { onQueryChange("") }, testTag = "transaction_search_clear") }
                },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(28.dp),
            colors =
                TextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainer,
                    unfocusedContainerColor = colors.surfaceContainer,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
        )
        PennyIconButton(
            icon = PennyIcons.Tune,
            contentDescription = if (filterCount > 0) "Filters, $filterCount active" else "Filters",
            onClick = onFilters,
            modifier = Modifier.size(56.dp),
            tonal = true,
            badge = filterCount,
            testTag = "transaction_filter_toggle",
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveFilterChips(
    chips: List<ActiveFilterChip>,
    change: ((TransactionFilter) -> TransactionFilter) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("transaction_active_filters"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEach { chip ->
            PennyChip(
                label = chip.label,
                onClick = { change(chip.remove) },
                trailingIcon = PennyIcons.Close,
                contentDescription = "Remove filter ${chip.label}",
                testTag = "remove_filter_${chip.id}",
            )
        }
    }
}

/**
 * "2 transactions, $12.00 spent, $5.00 income, 1 transfer not counted", without the parts that are zero.
 * A [filtered] list starts with every row it found, so transfers alone read "2 found, 2 transfers not counted".
 */
internal fun transactionSummary(
    transactions: List<Transaction>,
    filtered: Boolean = false,
): String {
    fun counted(
        count: Int,
        noun: String,
    ) = "${"%,d".format(Locale.US, count)} $noun" + if (count == 1) "" else "s"
    val metrics = DashboardAnalytics.metrics(transactions)
    val count = metrics.transactionCount
    val transfers = transactions.size - count
    return listOfNotNull(
        if (filtered) "${"%,d".format(Locale.US, transactions.size)} found" else counted(count, "transaction"),
        "${MoneyFormatter.formatUsd(metrics.spentCents)} spent".takeUnless { filtered && count == 0 && transfers > 0 },
        "${MoneyFormatter.formatUsd(metrics.incomeCents)} income".takeIf { metrics.incomeCents > 0 },
        "${counted(transfers, "transfer")} not counted".takeIf { transfers > 0 },
    ).joinToString(", ")
}

@Composable
private fun ActivitySummary(text: String) {
    Text(
        text = text,
        modifier =
            Modifier
                .padding(start = 4.dp, top = 12.dp)
                .testTag("transaction_filter_summary")
                .semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.titleSmall,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityDayHeader(
    group: TransactionDayGroup,
    today: LocalDate,
) {
    val style = MaterialTheme.typography.titleSmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(top = 16.dp)
                .heightIn(min = 48.dp)
                .testTag("transaction_day_header_${group.date}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = dayName(group.date, today),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        if (group.spentCents != 0L || group.receivedCents != 0L) {
            FlowRow(
                modifier = Modifier.testTag("transaction_day_totals_${group.date}"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (group.spentCents != 0L) {
                    Text(
                        "${MoneyFormatter.formatUsd(group.spentCents)} spent",
                        Modifier.testTag("transaction_day_spent_${group.date}"),
                        color = color,
                        style = style,
                    )
                }
                if (group.receivedCents != 0L) {
                    Text(
                        "${MoneyFormatter.formatUsd(group.receivedCents)} income",
                        Modifier.testTag("transaction_day_received_${group.date}"),
                        color = color,
                        style = style,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoTransactions(
    onAdd: (() -> Unit)?,
    onSettings: () -> Unit,
) {
    PennyEmptyState(
        PennyIcons.Activity,
        "No transactions",
        "Expenses and income you add will be grouped by day here.",
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onAdd != null) {
                PennyButton(
                    "Add transaction",
                    onAdd,
                    style = PennyButtonStyle.Primary,
                    icon = PennyIcons.Add,
                    testTag = "empty_add_transaction",
                )
            }
            PennyButton(
                if (onAdd == null) "Open Settings" else "Import from Settings",
                onSettings,
                testTag = "empty_data_action",
            )
        }
    }
}


/** "Dec", or "Dec 2025" for another year. */
internal fun monthChipLabel(
    month: YearMonth,
    today: LocalDate,
): String = month.format(if (month.year == today.year) ChipMonthFormatter else ChipMonthYearFormatter)

private val ChipMonthFormatter = DateTimeFormatter.ofPattern("MMM", Locale.US)
private val ChipMonthYearFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)

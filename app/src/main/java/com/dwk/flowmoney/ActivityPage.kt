package com.dwk.flowmoney

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class TransactionDayGroup(
    val date: LocalDate,
    val transactions: List<Transaction>,
    val spentCents: Long,
    val receivedCents: Long,
)

internal fun transactionDayGroups(transactions: List<Transaction>): List<TransactionDayGroup> =
    transactions
        .groupBy { it.occurredAtDateTime().toLocalDate() }
        .map { (date, dayTransactions) ->
            val metrics = DashboardAnalytics.metrics(dayTransactions)
            TransactionDayGroup(
                date = date,
                transactions = dayTransactions,
                spentCents = metrics.spentCents,
                receivedCents = metrics.incomeCents,
            )
        }

/** The shape of one row in a lazy list's group; [first] and [last] mark the group's ends. */
@Composable
internal fun Modifier.pennyGroupedRow(
    first: Boolean,
    last: Boolean,
): Modifier =
    padding(top = if (first) 0.dp else 3.dp)
        .clip(pennyRowShape(remember { MutableInteractionSource() }, first, last))

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActivityScreen(
    state: ActivityState,
    actions: ActivityActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val transactions = state.transactions
    val filter = state.filter
    val currentFilter by rememberUpdatedState(filter)
    fun change(update: (TransactionFilter) -> TransactionFilter) = actions.changeFilter(update(currentFilter))
    var viewMode by rememberSaveable { mutableStateOf(TransactionViewMode.List) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val options = rememberFilterOptions(state)
    val geocoder =
        remember(context) {
            PlaceGeocoder(dao = FlowMoneyDatabase.get(context).placeGeocodeDao(), context = context)
        }
    val filtered = remember(transactions, filter) { TransactionFilters.apply(transactions, filter) }
    val dayGroups = remember(filtered) { transactionDayGroups(filtered) }
    val amountWidth = rememberTransactionAmountWidth(filtered)
    val chips = activeFilterChips(filter, options)
    val filterCount = activeFilterCount(filter)

    LaunchedEffect(filter, options) {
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

    Box(modifier = modifier.padding(contentPadding)) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = 632.dp)
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .testTag("transactions_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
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
            if (filtered.isNotEmpty() && (filterCount > 0 || filter.where.isNotBlank())) {
                item { FoundSummary(filtered) }
            }
            when {
                viewMode == TransactionViewMode.Map ->
                    item {
                        TransactionMap(
                            transactions = filtered,
                            geocoder = geocoder,
                            onEdit = actions.editTransaction,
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
                    dayGroups.forEach { group ->
                        item(key = "transaction_day_${group.date}") { ActivityDayHeader(group) }
                        itemsIndexed(group.transactions, key = { _, row -> row.id }) { index, transaction ->
                            SwipeTransactionRow(
                                transaction = transaction,
                                onEdit = { actions.editTransaction(transaction) },
                                onDelete = { actions.deleteTransaction(transaction) },
                                amountWidth = amountWidth,
                                modifier = Modifier.pennyGroupedRow(index == 0, index == group.transactions.lastIndex),
                                badge = true,
                            )
                        }
                    }
            }
        }
    }

    if (showFilters) {
        FilterSheet(
            filter = filter,
            options = options,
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

@Composable
private fun rememberFilterOptions(state: ActivityState): FilterOptions =
    remember(state.transactions, state.accounts) {
        val rows = state.transactions
        FilterOptions(
            months = rows.map { YearMonth.from(it.localDate()) }.distinct().sortedDescending(),
            categories = TransactionFilters.rankedCategories(rows),
            hasUncategorized = rows.any { it.reportingSpendingCategory() == CategoryKey.Uncategorized },
            accounts = TransactionFilters.accountOptions(state.accounts),
            cities = TransactionFilters.cityOptions(rows),
            states = TransactionFilters.stateOptions(rows),
            countries = TransactionFilters.countryOptions(rows),
        )
    }

private class ActiveFilterChip(
    val id: String,
    val label: String,
    val remove: (TransactionFilter) -> TransactionFilter,
)

private fun activeFilterChips(
    filter: TransactionFilter,
    options: FilterOptions,
): List<ActiveFilterChip> =
    listOfNotNull(
        filter.type.takeIf { it != TransactionTypeFilter.All }?.let { type ->
            ActiveFilterChip("type", type.label) { it.copy(type = TransactionTypeFilter.All) }
        },
        filter.month?.let { month -> ActiveFilterChip("month", monthChipLabel(month)) { it.copy(month = null) } },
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
        options.accounts.firstOrNull { it.accountKey == filter.accountKey }?.let { account ->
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

private const val PrimaryCategoryChips = 8

@Composable
private fun FilterSheet(
    filter: TransactionFilter,
    options: FilterOptions,
    matches: Int,
    change: ((TransactionFilter) -> TransactionFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Filters", scrollable = false, testTag = "transaction_filter_sheet") {
        // The sections scroll; Clear and Show stay in reach.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            TypeChoice(filter.type) { type -> change { it.copy(type = type) } }
            if (options.months.isNotEmpty()) {
                FilterSection("Month", "transaction_month_filter_group") {
                    FilterChoice("Any", filter.month == null, "transaction_month_filter_all") {
                        change { it.copy(month = null) }
                    }
                    options.months.forEach { month ->
                        FilterChoice(monthChipLabel(month), filter.month == month, "transaction_month_filter_$month") {
                            change { it.copy(month = month, time = TransactionTimeFilter.All) }
                        }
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
        PennyButton("Show $matches", onShow, modifier, style = PennyButtonStyle.Primary, testTag = "transaction_filter_show")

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
            PennyChip(
                label = if (showAll) "Fewer" else "More",
                onClick = { showAll = !showAll },
                icon = if (showAll) PennyIcons.Remove else PennyIcons.Add,
                testTag = "transaction_category_filter_more",
            )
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

@Composable
private fun FoundSummary(filtered: List<Transaction>) {
    val metrics = remember(filtered) { DashboardAnalytics.metrics(filtered) }
    Text(
        text =
            "${filtered.size} found, ${MoneyFormatter.formatUsd(metrics.spentCents)} spent" +
                if (metrics.incomeCents > 0) ", ${MoneyFormatter.formatUsd(metrics.incomeCents)} income" else "",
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
private fun ActivityDayHeader(group: TransactionDayGroup) {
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
            text = dayName(group.date),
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

/** The review queue's day header. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun TransactionDayHeader(group: TransactionDayGroup) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("transaction_day_header_${group.date}"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = group.date.format(DayHeaderFormatter),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (group.spentCents != 0L || group.receivedCents != 0L) FlowRow(
                modifier = Modifier.testTag("transaction_day_totals_${group.date}"),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (group.spentCents != 0L) Text(
                    text = "Spent ${MoneyFormatter.formatUsd(group.spentCents)}",
                    color = LocalFinanceColors.current.expense,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("transaction_day_spent_${group.date}"),
                )
                if (group.receivedCents != 0L) Text(
                    text = "Received ${MoneyFormatter.formatUsd(group.receivedCents)}",
                    color = LocalFinanceColors.current.income,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("transaction_day_received_${group.date}"),
                )
            }
        }
    }
}

private fun dayName(
    date: LocalDate,
    today: LocalDate = LocalDate.now(),
): String =
    when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(if (date.year == today.year) DayFormatter else DayWithYearFormatter)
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

private val DayHeaderFormatter = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val DayFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val DayWithYearFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)

/** "Dec", or "Dec 2025" for another year. */
internal fun monthChipLabel(
    month: YearMonth,
    today: LocalDate = LocalDate.now(),
): String = month.format(if (month.year == today.year) ChipMonthFormatter else ChipMonthYearFormatter)

private val ChipMonthFormatter = DateTimeFormatter.ofPattern("MMM", Locale.US)
private val ChipMonthYearFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)

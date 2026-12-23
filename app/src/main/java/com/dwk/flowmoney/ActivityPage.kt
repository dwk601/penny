package com.dwk.flowmoney

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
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

@Composable
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
internal fun TransactionsPage(
    sortedTransactions: List<Transaction>,
    simpleFinAccounts: List<SimpleFinAccountEntity>,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
    onAddTransaction: (() -> Unit)?,
    onData: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var timeFilterName by rememberSaveable { mutableStateOf(TransactionTimeFilter.All.name) }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var whereFilter by rememberSaveable { mutableStateOf("") }
    var sourceFilterName by rememberSaveable { mutableStateOf(TransactionSourceFilter.All.name) }
    var selectedAccountKey by rememberSaveable { mutableStateOf<String?>(null) }
    var unreviewedOnly by rememberSaveable { mutableStateOf(false) }
    var selectedCity by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedState by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedCountry by rememberSaveable { mutableStateOf<String?>(null) }
    var viewModeName by rememberSaveable { mutableStateOf(TransactionViewMode.List.name) }
    var filtersExpanded by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val timeFilter = remember(timeFilterName) { TransactionTimeFilter.valueOf(timeFilterName) }
    val sourceFilter = remember(sourceFilterName) { TransactionSourceFilter.valueOf(sourceFilterName) }
    val viewMode = remember(viewModeName) { TransactionViewMode.valueOf(viewModeName) }
    val categories = remember(sortedTransactions) { TransactionFilters.categories(sortedTransactions) }
    val accountOptions = remember(simpleFinAccounts) { TransactionFilters.accountOptions(simpleFinAccounts) }
    val cityOptions = remember(sortedTransactions) { TransactionFilters.cityOptions(sortedTransactions) }
    val stateOptions = remember(sortedTransactions) { TransactionFilters.stateOptions(sortedTransactions) }
    val countryOptions = remember(sortedTransactions) { TransactionFilters.countryOptions(sortedTransactions) }
    val geocoder =
        remember(context) {
            PlaceGeocoder(
                dao = FlowMoneyDatabase.get(context).placeGeocodeDao(),
                context = context,
            )
        }
    val filter =
        remember(
            timeFilter,
            selectedCategory,
            whereFilter,
            sourceFilter,
            selectedAccountKey,
            unreviewedOnly,
            selectedCity,
            selectedState,
            selectedCountry,
        ) {
            TransactionFilter(
                time = timeFilter,
                category = selectedCategory,
                where = whereFilter,
                source = sourceFilter,
                accountKey = selectedAccountKey,
                unreviewedOnly = unreviewedOnly,
                city = selectedCity,
                state = selectedState,
                country = selectedCountry,
            )
        }
    val filteredTransactions =
        remember(sortedTransactions, filter) {
            TransactionFilters.apply(sortedTransactions, filter)
        }

    LaunchedEffect(categories) {
        if (selectedCategory != null && categories.none { it == selectedCategory }) selectedCategory = null
    }
    LaunchedEffect(accountOptions) {
        if (selectedAccountKey != null && accountOptions.none { it.accountKey == selectedAccountKey }) {
            selectedAccountKey = null
        }
    }
    LaunchedEffect(cityOptions, selectedCity, selectedState, selectedCountry) {
        if (selectedCity != null &&
            cityOptions.none { option ->
                option.city == selectedCity &&
                    (selectedState == null || option.state == selectedState) &&
                    (selectedCountry == null || option.country == selectedCountry)
            }
        ) {
            selectedCity = null
        }
    }
    LaunchedEffect(stateOptions) {
        if (selectedState != null && stateOptions.none { it == selectedState }) selectedState = null
    }
    LaunchedEffect(countryOptions) {
        if (selectedCountry != null && countryOptions.none { it == selectedCountry }) selectedCountry = null
    }
    val dayGroups = remember(filteredTransactions) { transactionDayGroups(filteredTransactions) }
    val amountWidth = rememberTransactionAmountWidth(filteredTransactions)

    val filteredMetrics = remember(filteredTransactions) { DashboardAnalytics.metrics(filteredTransactions) }
    val clearFilters: () -> Unit = {
        timeFilterName = TransactionTimeFilter.All.name
        selectedCategory = null
        whereFilter = ""
        sourceFilterName = TransactionSourceFilter.All.name
        selectedAccountKey = null
        unreviewedOnly = false
        selectedCity = null
        selectedState = null
        selectedCountry = null
        filtersExpanded = false
    }
    val filterBar: @Composable () -> Unit = {
        TransactionFilterBar(
            timeFilter = timeFilter,
            selectedCategory = selectedCategory,
            categories = categories,
            whereFilter = whereFilter,
            sourceFilter = sourceFilter,
            selectedAccountKey = selectedAccountKey,
            accountOptions = accountOptions,
            unreviewedOnly = unreviewedOnly,
            selectedCity = selectedCity,
            selectedState = selectedState,
            selectedCountry = selectedCountry,
            cityOptions = cityOptions,
            stateOptions = stateOptions,
            countryOptions = countryOptions,
            viewMode = viewMode,
            isExpanded = filtersExpanded,
            onExpandedChange = { filtersExpanded = it },
            onTimeFilterChange = { timeFilterName = it.name },
            onCategoryChange = { selectedCategory = it },
            onWhereFilterChange = { whereFilter = it },
            onSourceFilterChange = { sourceFilterName = it.name },
            onAccountChange = { selectedAccountKey = it },
            onUnreviewedOnlyChange = { unreviewedOnly = it },
            onCityOptionChange = { option ->
                if (option == null) {
                    selectedCity = null
                } else {
                    val duplicate = cityOptions.count { it.city == option.city } > 1
                    selectedCity = option.city
                    if (duplicate) {
                        selectedState = option.state
                        selectedCountry = option.country
                    } else {
                        if (selectedState != null && selectedState != option.state) {
                            selectedState = null
                        }
                        if (selectedCountry != null && selectedCountry != option.country) {
                            selectedCountry = null
                        }
                    }
                }
            },
            onStateChange = { selectedState = it },
            onCountryChange = { selectedCountry = it },
            onViewModeChange = { viewModeName = it.name },
            onClear = clearFilters,
        )
    }

    Box(modifier = modifier) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .testTag("transactions_list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding =
                PaddingValues(
                    start = 20.dp,
                    top = 16.dp,
                    end = 20.dp,
                    bottom = 16.dp,
                ),
        ) {
            item {
                TransactionsHeader(
                    metrics = filteredMetrics,
                    hasTransfers = filteredTransactions.any { it.effectiveFlowKind == FlowKind.TRANSFER },
                )
            }
            item {
                filterBar()
            }
            if (viewMode == TransactionViewMode.Map) {
                item {
                    TransactionMap(
                        transactions = filteredTransactions,
                        geocoder = geocoder,
                        onEdit = onEdit,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .fillParentMaxHeight(0.72f)
                                .heightIn(min = 320.dp),
                    )
                }
            } else {
            if (sortedTransactions.isEmpty()) {
                item {
                    EmptyState(
                        onAddTransaction = onAddTransaction,
                        onData = onData,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 320.dp),
                    )
                }
            }
            if (sortedTransactions.isNotEmpty() && filteredTransactions.isEmpty()) {
                item {
                    Text(
                        text = "No matching transactions",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp)
                                .testTag("transactions_empty_filter"),
                        textAlign = TextAlign.Center,
                    )
                }
            } else if (sortedTransactions.isNotEmpty()) {
                dayGroups.forEach { group ->
                    stickyHeader(key = "transaction_day_${group.date}") {
                        TransactionDayHeader(group)
                    }
                    item(key = "transaction_day_rows_${group.date}") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                group.transactions.forEachIndexed { index, transaction ->
                                    key(transaction.id) {
                                        SwipeTransactionRow(
                                            transaction = transaction,
                                            onEdit = { onEdit(transaction) },
                                            onDelete = { onDelete(transaction) },
                                            amountWidth = amountWidth,
                                        )
                                    }
                                    if (index < group.transactions.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 14.dp),
                                            thickness = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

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

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TransactionFilterBar(
    timeFilter: TransactionTimeFilter,
    selectedCategory: String?,
    categories: List<String>,
    whereFilter: String,
    sourceFilter: TransactionSourceFilter,
    selectedAccountKey: String?,
    accountOptions: List<TransactionAccountOption>,
    unreviewedOnly: Boolean,
    selectedCity: String?,
    selectedState: String?,
    selectedCountry: String?,
    cityOptions: List<TransactionCityOption>,
    stateOptions: List<String>,
    countryOptions: List<String>,
    viewMode: TransactionViewMode,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onTimeFilterChange: (TransactionTimeFilter) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onWhereFilterChange: (String) -> Unit,
    onSourceFilterChange: (TransactionSourceFilter) -> Unit,
    onAccountChange: (String?) -> Unit,
    onUnreviewedOnlyChange: (Boolean) -> Unit,
    onCityOptionChange: (TransactionCityOption?) -> Unit,
    onStateChange: (String?) -> Unit,
    onCountryChange: (String?) -> Unit,
    onViewModeChange: (TransactionViewMode) -> Unit,
    onClear: () -> Unit,
) {
    var accountMenuExpanded by rememberSaveable { mutableStateOf(false) }
    val selectedAccountLabel = accountOptions.firstOrNull { it.accountKey == selectedAccountKey }?.label
    val selectedCityLabel =
        cityOptions
            .firstOrNull { option ->
                option.city == selectedCity &&
                    (selectedState == null || option.state == selectedState) &&
                    (selectedCountry == null || option.country == selectedCountry)
            }?.label ?: selectedCity
    val activeCount = listOf(
        timeFilter != TransactionTimeFilter.All, selectedCategory != null,
        sourceFilter != TransactionSourceFilter.All, selectedAccountKey != null, unreviewedOnly,
        selectedCity != null || selectedState != null || selectedCountry != null,
    ).count { it }
    val hasActiveFilter = activeCount > 0 || whereFilter.isNotBlank()
    val summary =
        buildList {
            add(when (timeFilter) {
                TransactionTimeFilter.All -> "All time"
                TransactionTimeFilter.Week -> "Last 7 days"
                TransactionTimeFilter.Month -> "This month"
            })
            selectedCategory?.let { add(it) }
            if (sourceFilter != TransactionSourceFilter.All) add(sourceFilter.label)
            selectedAccountLabel?.let { add(it) }
            if (unreviewedOnly) add("Needs review")
            selectedCityLabel?.let { add(it) }
            if (selectedState != null && selectedCityLabel?.contains(selectedState) != true) add(selectedState)
            selectedCountry?.let { add(it) }
            if (whereFilter.isNotBlank()) add("“${whereFilter.trim()}”")
        }.joinToString(" · ")

    Column(
        modifier =
            Modifier.animateContentSize(
                animationSpec =
                    tween(
                        durationMillis = PennyMotion.DurationMedium,
                        easing = PennyMotion.StandardEasing,
                    ),
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = whereFilter,
            onValueChange = onWhereFilterChange,
            placeholder = { Text("Merchant, place, note, or account", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = if (whereFilter.isNotEmpty()) {
                { IconButton(onClick = { onWhereFilterChange("") }, modifier = Modifier.testTag("transaction_search_clear").semantics { contentDescription = "Clear search" }) { Text("×") } }
            } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedBorderColor = Color.Transparent,
            ),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(19.dp),
            modifier = Modifier.fillMaxWidth().testTag("transaction_where_filter"),
        )
        val filterLabel = if (activeCount > 0) "Filters · $activeCount" else "Filters"
        val labelStyle = MaterialTheme.typography.labelLarge
        val caretStyle = MaterialTheme.typography.bodyLarge
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val caret = if (isExpanded) "▴" else "▾"
        val desiredWidth = remember(filterLabel, caret, labelStyle, caretStyle, density, measurer) {
            with(density) {
                (measurer.measure(filterLabel, style = labelStyle, softWrap = false).size.width +
                    measurer.measure(caret, style = caretStyle, softWrap = false).size.width).toDp() + 20.dp
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("transaction_filter_controls")) {
            val stacked = maxWidth < desiredWidth + 120.dp
            val filterWidth = if (stacked) maxWidth else desiredWidth.coerceAtLeast(48.dp)
            val modesWidth = if (stacked) maxWidth else maxWidth - filterWidth - 8.dp
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                BoxWithConstraints(Modifier.width(modesWidth).selectableGroup().testTag("transaction_view_mode_group")) {
                    val availableLabelPx = with(density) { (maxWidth / 2 - 10.dp).coerceAtLeast(0.dp).toPx() }
                    val sharedSize = remember(availableLabelPx, labelStyle, density, measurer) {
                        var size = labelStyle.fontSize.value
                        while (size > 10f && TransactionViewMode.entries.any { mode ->
                            measurer.measure(mode.label, style = labelStyle.copy(fontSize = size.sp), softWrap = false).size.width > availableLabelPx
                        }) size = (size - 0.25f).coerceAtLeast(10f)
                        size.sp
                    }
                    Row(Modifier.fillMaxWidth()) {
                        TransactionViewMode.entries.forEach { mode ->
                            val selected = viewMode == mode
                            Box(
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.large)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer)
                                    .selectable(selected = selected, role = Role.RadioButton) { onViewModeChange(mode) }
                                    .testTag("transaction_view_${mode.name.lowercase(Locale.US)}").padding(horizontal = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(mode.label, modifier = Modifier.fillMaxWidth(), style = labelStyle.copy(fontSize = sharedSize, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer, textAlign = TextAlign.Center), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.width(filterWidth).heightIn(min = 48.dp).clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(role = Role.Button) { onExpandedChange(!isExpanded) }
                        .semantics {
                            contentDescription = if (activeCount > 0) "Filters, $activeCount active" else "Filters"
                            stateDescription = if (isExpanded) "Expanded" else "Collapsed"
                        }
                        .padding(horizontal = 8.dp).testTag("transaction_filter_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(filterLabel, modifier = Modifier.weight(1f).testTag("transaction_filter_label"), style = labelStyle.copy(color = MaterialTheme.colorScheme.onSurface), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = labelStyle.fontSize))
                    Text(caret, color = MaterialTheme.colorScheme.primary, style = caretStyle, modifier = Modifier.testTag("transaction_filter_caret").clearAndSetSemantics { })
                }
            }
        }
        if (hasActiveFilter) {
            val clearTextWidth = remember(labelStyle, density, measurer) {
                with(density) { measurer.measure("Clear all", style = labelStyle, softWrap = false).size.width.toDp() + 2.dp }
            }
            val clearWidth = (clearTextWidth + 24.dp).coerceAtLeast(80.dp)
            val summaryStyle = MaterialTheme.typography.bodySmall
            val summaryWidth = remember(summary, summaryStyle, density, measurer) {
                with(density) { measurer.measure(summary, style = summaryStyle, softWrap = false).size.width.toDp() }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val sharesLine = summaryWidth + 4.dp + clearWidth <= maxWidth
                FlowRow(modifier = Modifier.fillMaxWidth().testTag("transaction_filter_summary_row"), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, style = summaryStyle, modifier = Modifier.testTag("transaction_filter_summary"))
                    Box(if (sharesLine) Modifier.weight(1f) else Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        TextButton(onClick = onClear, modifier = Modifier.testTag("transaction_filter_clear_compact").semantics { contentDescription = "Clear all filters" }) { Text("Clear all", modifier = Modifier.width(clearTextWidth), maxLines = 1) }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter =
                expandVertically(
                    animationSpec =
                        tween(
                            durationMillis = PennyMotion.DurationMedium,
                            easing = PennyMotion.StandardEasing,
                        ),
                ) +
                    fadeIn(
                        animationSpec =
                            tween(
                                durationMillis = PennyMotion.DurationShort,
                                easing = PennyMotion.StandardDecelerateEasing,
                            ),
                    ),
            exit =
                shrinkVertically(
                    animationSpec =
                        tween(
                            durationMillis = PennyMotion.DurationMedium,
                            easing = PennyMotion.StandardEasing,
                        ),
                ) +
                    fadeOut(
                        animationSpec =
                            tween(
                                durationMillis = PennyMotion.DurationShort,
                                easing = PennyMotion.StandardAccelerateEasing,
                            ),
                    ),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Range")
                FlowRow(
                    modifier =
                        Modifier
                            .selectableGroup()
                            .testTag("transaction_time_filter_group"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TransactionTimeFilter.entries.forEach { filter ->
                        SuggestionChip(
                            label = filter.label,
                            selected = timeFilter == filter,
                            testTag = "transaction_filter_${filter.name.lowercase(Locale.US)}",
                            onClick = { onTimeFilterChange(filter) },
                        )
                    }
                }
                SectionLabel("Source")
                FlowRow(
                    modifier =
                        Modifier
                            .selectableGroup()
                            .testTag("transaction_source_filter_group"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TransactionSourceFilter.entries.forEach { source ->
                        SuggestionChip(
                            label = source.label,
                            selected = sourceFilter == source,
                            testTag = "transaction_source_filter_${source.name.lowercase(Locale.US)}",
                            onClick = { onSourceFilterChange(source) },
                        )
                    }
                }
                if (accountOptions.isNotEmpty()) {
                    Box {
                        TextButton(
                            onClick = { accountMenuExpanded = true },
                            modifier =
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("transaction_account_filter_action")
                                    .semantics {
                                        contentDescription = "Filter by account"
                                        stateDescription = selectedAccountLabel ?: "All accounts"
                                    },
                        ) { Text(selectedAccountLabel?.let { "Account: $it" } ?: "All accounts") }
                        DropdownMenu(
                            expanded = accountMenuExpanded,
                            onDismissRequest = { accountMenuExpanded = false },
                            modifier = Modifier.testTag("transaction_account_filter_menu"),
                        ) {
                            DropdownMenuItem(
                                text = { Text("All accounts") },
                                onClick = {
                                    accountMenuExpanded = false
                                    onAccountChange(null)
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("transaction_account_filter_all"),
                            )
                            accountOptions.forEach { account ->
                                DropdownMenuItem(
                                    text = { Text(account.label) },
                                    onClick = {
                                        accountMenuExpanded = false
                                        onAccountChange(account.accountKey)
                                    },
                                    modifier =
                                        Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("transaction_account_filter_${account.accountKey}"),
                                )
                            }
                        }
                    }
                }
                SuggestionChip(
                    label = "Needs review only",
                    selected = unreviewedOnly,
                    testTag = "transaction_unreviewed_filter",
                    onClick = { onUnreviewedOnlyChange(!unreviewedOnly) },
                )
                SectionLabel("Category")
                FlowRow(
                    modifier =
                        Modifier
                            .selectableGroup()
                            .testTag("transaction_category_filter_group"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SuggestionChip(
                        label = "Any category",
                        selected = selectedCategory == null,
                        testTag = "transaction_category_filter_all",
                        onClick = { onCategoryChange(null) },
                    )
                    categories.forEach { category ->
                        SuggestionChip(
                            label = category,
                            selected = selectedCategory == category,
                            testTag = "transaction_category_filter_${category.toCategoryChipTagSuffix()}",
                            onClick = { onCategoryChange(category) },
                        )
                    }
                }
                if (cityOptions.isNotEmpty()) {
                    SectionLabel("City")
                    FlowRow(
                        modifier =
                            Modifier
                                .selectableGroup()
                                .testTag("transaction_city_filter_group"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SuggestionChip(
                            label = "Any city",
                            selected = selectedCity == null,
                            testTag = "transaction_city_filter_all",
                            onClick = { onCityOptionChange(null) },
                        )
                        cityOptions.forEach { option ->
                            val selected =
                                option.city == selectedCity &&
                                    (selectedState == null || option.state == selectedState) &&
                                    (selectedCountry == null || option.country == selectedCountry) &&
                                    (
                                        cityOptions.count { it.city == option.city } == 1 ||
                                            (option.state == selectedState && option.country == selectedCountry)
                                    )
                            SuggestionChip(
                                label = option.label,
                                selected = selected,
                                testTag = "transaction_city_filter_${option.label.toCategoryChipTagSuffix()}",
                                onClick = { onCityOptionChange(option) },
                            )
                        }
                    }
                }
                if (stateOptions.isNotEmpty()) {
                    SectionLabel("State")
                    FlowRow(
                        modifier =
                            Modifier
                                .selectableGroup()
                                .testTag("transaction_state_filter_group"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SuggestionChip(
                            label = "Any state",
                            selected = selectedState == null,
                            testTag = "transaction_state_filter_all",
                            onClick = { onStateChange(null) },
                        )
                        stateOptions.forEach { state ->
                            SuggestionChip(
                                label = state,
                                selected = selectedState == state,
                                testTag = "transaction_state_filter_${state.toCategoryChipTagSuffix()}",
                                onClick = { onStateChange(state) },
                            )
                        }
                    }
                }
                if (countryOptions.isNotEmpty()) {
                    SectionLabel("Country")
                    FlowRow(
                        modifier =
                            Modifier
                                .selectableGroup()
                                .testTag("transaction_country_filter_group"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SuggestionChip(
                            label = "Any country",
                            selected = selectedCountry == null,
                            testTag = "transaction_country_filter_all",
                            onClick = { onCountryChange(null) },
                        )
                        countryOptions.forEach { country ->
                            SuggestionChip(
                                label = country,
                                selected = selectedCountry == country,
                                testTag = "transaction_country_filter_${country.toCategoryChipTagSuffix()}",
                                onClick = { onCountryChange(country) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val DayHeaderFormatter = DateTimeFormatter.ofPattern("EEEE, MMM d")

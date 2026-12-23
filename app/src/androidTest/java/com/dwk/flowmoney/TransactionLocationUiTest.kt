package com.dwk.flowmoney

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Transactions tab list/map toggle and the three location filters. The geocode cache is seeded up
 * front so the map path never needs a Nominatim request, and no assertion depends on a map tile
 * being fetched.
 */
class TransactionLocationUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var transactions by mutableStateOf(allTransactions)

    @Before fun seedGeocodeCache() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        transactions = allTransactions
        runBlocking {
            val dao = FlowMoneyDatabase.get(context).placeGeocodeDao()
            listOf(
                Triple("portland|or|us", 45.5152 to -122.6784, "Portland"),
                Triple("portland|me|us", 43.6591 to -70.2568, "Portland"),
                Triple("seattle|wa|us", 47.6062 to -122.3321, "Seattle"),
            ).forEach { (key, coordinates, city) ->
                dao.upsert(
                    PlaceGeocodeEntity(
                        placeKey = key,
                        city = city,
                        state = null,
                        country = "US",
                        latitude = coordinates.first,
                        longitude = coordinates.second,
                        resolvedAtEpochMillis = 1_700_000_000_000,
                    ),
                )
            }
        }
    }

    @After fun clearDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    @Test fun listAndMapViewsToggleAndTheMapReportsTransactionsItCannotPlace() {
        setTransactionsTab()

        composeRule.onNodeWithTag("transaction_view_list").assertIsSelected()
        composeRule.onNodeWithTag("transaction_view_map").assertIsNotSelected()
        composeRule.onNodeWithTag("transactions_list").assertExists()
        composeRule.onNodeWithTag("transactions_map").assertDoesNotExist()

        composeRule.onNodeWithTag("transaction_view_map").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transaction_view_map").assertIsSelected()
        composeRule.onNodeWithTag("transactions_map").assertExists()
        // One list hosts both modes, so map mode is proven by the rows being gone, not the list.
        composeRule.onNodeWithTag("transaction_content_tx-nowhere").assertDoesNotExist()
        // One seeded transaction has no location at all, so the map has to surface it.
        composeRule.onNodeWithTag("transactions_unmappable").assertExists()

        composeRule.onNodeWithTag("transaction_view_list").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_list").assertExists()
        composeRule.onNodeWithTag("transactions_map").assertDoesNotExist()
        composeRule.onNodeWithTag("transaction_content_tx-nowhere").assertExists()
    }

    @Test fun theMapRendersAMarkerForACachedResolvablePlace() {
        val geocoder = PlaceGeocoder(FlowMoneyDatabase.get(context).placeGeocodeDao())
        composeRule.setContent {
            MaterialTheme {
                TransactionMap(
                    day = REPORTING_DAY,
                    transactions = listOf(allTransactions.first()),
                    geocoder = geocoder,
                    onEdit = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_map").assertExists()
        composeRule.onNodeWithTag("transactions_unmappable").assertDoesNotExist()
    }

    @Test fun theMapCanBeLeftAndReenteredRepeatedly() {
        setTransactionsTab()

        repeat(3) {
            composeRule.onNodeWithTag("transaction_view_map").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("transactions_map").assertExists()
            // Leaving the map releases the osmdroid view; re-entering must build a usable one.
            composeRule.onNodeWithTag("transactions_unmappable").assertExists()

            composeRule.onNodeWithTag("transaction_view_list").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("transactions_list").assertExists()
            composeRule.onNodeWithTag("transactions_map").assertDoesNotExist()
        }

        assertVisible("tx-portland-or", "tx-portland-me", "tx-seattle", "tx-nowhere")
    }

    /**
     * Regression guard for the detach crash: the map is only ever reachable by toggling into it,
     * which means it is always composed after the first frame.
     */
    @Test fun theMapSurvivesBeingComposedAfterTheFirstFrame() {
        val geocoder = PlaceGeocoder(FlowMoneyDatabase.get(context).placeGeocodeDao())
        var showMap by mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme {
                if (showMap) {
                    TransactionMap(
                        day = REPORTING_DAY,
                        transactions = listOf(allTransactions.first()),
                        geocoder = geocoder,
                        onEdit = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { showMap = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_map").assertExists()
    }

    @Test fun theMapReportsEveryTransactionItCannotPlaceWhenNothingResolves() {
        val geocoder = PlaceGeocoder(FlowMoneyDatabase.get(context).placeGeocodeDao())
        composeRule.setContent {
            MaterialTheme {
                TransactionMap(
                    day = REPORTING_DAY,
                    transactions = allTransactions.filter { it.locationCity == null },
                    geocoder = geocoder,
                    onEdit = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_map").assertExists()
        composeRule.onNodeWithTag("transactions_unmappable").assertExists()
    }

    @Test fun unmappableSheetUsesSharedRowsAndScrollsToEditableLastItem() {
        val date = LocalDate.of(2026, 7, 10).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val rows = (0..11).map { index ->
            Transaction("sheet-$index", date + 11 - index, "Merchant $index", "Other", "", -12300 - index,
                accountName = "Checking", locationState = if (index == 0) "NY" else null,
                source = if (index == 0) "simplefin" else "manual",
                transactedAtEpochMillis = if (index == 0) date - 2 * 86_400_000L else null,
                recurringInterval = if (index == 0) RecurrenceInterval.Monthly else null)
        }.reversed()
        var edited: String? = null
        val geocoder = PlaceGeocoder(FlowMoneyDatabase.get(context).placeGeocodeDao())
        composeRule.setContent {
            MaterialTheme { TransactionMap(transactions = rows, day = REPORTING_DAY, geocoder = geocoder, onEdit = { edited = it.id }, modifier = Modifier.fillMaxSize()) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transactions_unmappable").performClick()
        composeRule.onNodeWithTag("transaction_unmappable_sheet").assertExists()
        composeRule.onNodeWithText("Review: choose category", substring = true, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("transaction_content_sheet-0").assertExists()
        composeRule.onNode(hasText("Jul 8, posted Jul 10", substring = true) and hasAnyAncestor(hasTestTag("transaction_content_sheet-0")), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("transaction_repeat_sheet-0", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("\$123.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("transaction_map_rows").performScrollToNode(hasTestTag("transaction_content_sheet-11"))
        composeRule.onNode(hasText("Fri, Jul 10, Other") and hasAnyAncestor(hasTestTag("transaction_content_sheet-11")), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("\$123.11", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("transaction_content_sheet-11").performClick()
        composeRule.runOnIdle { org.junit.Assert.assertEquals("sheet-11", edited) }
        composeRule.onNodeWithTag("transaction_unmappable_sheet").assertDoesNotExist()
    }

    @Test fun everyLocationFilterGroupIsOfferedOnlyForPlacesThatExist() {
        setTransactionsTab()
        expandFilters()

        scrollTo("transaction_city_filter_all")
        composeRule.onNodeWithTag("transaction_city_filter_all").assertIsSelected()
        // Repeated city names are disambiguated by state and country in both label and tag.
        composeRule.onNodeWithTag("transaction_city_filter_portlandorus").assertExists()
        composeRule.onNodeWithTag("transaction_city_filter_portlandmeus").assertExists()
        composeRule.onNodeWithTag("transaction_city_filter_seattle").assertExists()

        scrollTo("transaction_state_filter_group")
        listOf("or", "me", "wa").forEach { state ->
            composeRule.onNodeWithTag("transaction_state_filter_$state").assertExists()
        }

        scrollTo("transaction_country_filter_us")
        composeRule.onNodeWithTag("transaction_country_filter_us").assertExists()
        composeRule.onNodeWithTag("transaction_country_filter_ca").assertDoesNotExist()
    }

    @Test fun freeTextSearchMatchesCityAndStateAndClearRestoresHistory() {
        setTransactionsTab()
        composeRule.onNodeWithTag("transaction_where_filter").performTextInput("Seattle")
        composeRule.onNodeWithTag("transaction_filter_toggle").assertContentDescriptionEquals("Filters")
        composeRule.onNodeWithTag("transaction_filter_summary").assertTextEquals("1 found, \$5.00 spent")
        assertVisible("tx-seattle")
        assertHidden("tx-portland-or", "tx-portland-me", "tx-nowhere")
        composeRule.onNodeWithTag("transaction_where_filter").performTextClearance()
        composeRule.onNodeWithTag("transaction_where_filter").performTextInput("WA")
        assertVisible("tx-seattle")
        assertHidden("tx-portland-or", "tx-portland-me", "tx-nowhere")
        composeRule.onNodeWithTag("transaction_search_clear").performClick()
        assertVisible("tx-portland-or", "tx-portland-me", "tx-seattle", "tx-nowhere")
        composeRule.onNodeWithTag("transaction_filter_summary").assertTextEquals("4 transactions, \$20.00 spent")
    }

    @Test fun selectingADuplicatedCityNarrowsToExactlyThatPlace() {
        setTransactionsTab()
        expandFilters()
        scrollTo("transaction_city_filter_group")

        composeRule.onNodeWithTag("transaction_city_filter_portlandorus").performClick()
        composeRule.waitForIdle()

        assertVisible("tx-portland-or")
        assertHidden("tx-portland-me", "tx-seattle", "tx-nowhere")

        // Dropping the state widens back to both cities named Portland.
        choose("transaction_state_filter_all")
        composeRule.waitForIdle()

        assertVisible("tx-portland-or", "tx-portland-me")
        assertHidden("tx-seattle", "tx-nowhere")
    }

    @Test fun aUniqueCitySelectionClearsAConflictingStateAndAppliesTheCity() {
        setTransactionsTab()
        expandFilters()

        // Oregon is active, then the user picks Seattle, which is in Washington.
        choose("transaction_state_filter_or")
        composeRule.waitForIdle()
        assertVisible("tx-portland-or")
        assertHidden("tx-seattle")

        choose("transaction_city_filter_seattle")
        composeRule.waitForIdle()

        assertVisible("tx-seattle")
        assertHidden("tx-portland-or", "tx-portland-me", "tx-nowhere")
        composeRule.onNodeWithTag("transaction_city_filter_seattle").assertIsSelected()
        scrollTo("transaction_state_filter_all")
        composeRule.onNodeWithTag("transaction_state_filter_all").assertIsSelected()
        composeRule.onNodeWithTag("transaction_state_filter_or").assertIsNotSelected()
    }

    @Test fun aUniqueCitySelectionClearsBothAConflictingStateAndCountry() {
        transactions = allTransactions + toronto
        setTransactionsTab()
        expandFilters()

        choose("transaction_state_filter_or")
        choose("transaction_country_filter_us")
        composeRule.waitForIdle()
        assertVisible("tx-portland-or")
        assertHidden("tx-toronto")

        choose("transaction_city_filter_toronto")
        composeRule.waitForIdle()

        assertVisible("tx-toronto")
        assertHidden("tx-portland-or", "tx-portland-me", "tx-seattle", "tx-nowhere")
        scrollTo("transaction_state_filter_all")
        composeRule.onNodeWithTag("transaction_state_filter_all").assertIsSelected()
        scrollTo("transaction_country_filter_all")
        composeRule.onNodeWithTag("transaction_country_filter_all").assertIsSelected()
    }

    @Test fun aUniqueCitySelectionKeepsAnAlreadyAgreeingStateAndCountry() {
        transactions = allTransactions + toronto
        setTransactionsTab()
        expandFilters()

        choose("transaction_state_filter_wa")
        choose("transaction_country_filter_us")
        composeRule.waitForIdle()

        choose("transaction_city_filter_seattle")
        composeRule.waitForIdle()

        assertVisible("tx-seattle")
        assertHidden("tx-portland-or", "tx-portland-me", "tx-toronto", "tx-nowhere")
        scrollTo("transaction_state_filter_wa")
        composeRule.onNodeWithTag("transaction_state_filter_wa").assertIsSelected()
        scrollTo("transaction_country_filter_us")
        composeRule.onNodeWithTag("transaction_country_filter_us").assertIsSelected()
    }

    @Test fun duplicateCityDisambiguationStillOverridesAConflictingStateAndCountry() {
        transactions = allTransactions + toronto
        setTransactionsTab()
        expandFilters()

        choose("transaction_state_filter_on")
        choose("transaction_country_filter_ca")
        composeRule.waitForIdle()
        assertVisible("tx-toronto")

        // A duplicated city name still pins state and country to that exact place.
        choose("transaction_city_filter_portlandmeus")
        composeRule.waitForIdle()

        assertVisible("tx-portland-me")
        assertHidden("tx-portland-or", "tx-seattle", "tx-toronto", "tx-nowhere")
        scrollTo("transaction_state_filter_me")
        composeRule.onNodeWithTag("transaction_state_filter_me").assertIsSelected()
        scrollTo("transaction_country_filter_us")
        composeRule.onNodeWithTag("transaction_country_filter_us").assertIsSelected()
    }

    @Test fun clearingTheCityLeavesTheOtherLocationFiltersAlone() {
        setTransactionsTab()
        expandFilters()

        choose("transaction_country_filter_us")
        choose("transaction_city_filter_seattle")
        composeRule.waitForIdle()
        assertVisible("tx-seattle")

        composeRule.onNodeWithTag("transaction_city_filter_all").performClick()
        composeRule.waitForIdle()

        assertVisible("tx-portland-or", "tx-portland-me", "tx-seattle")
        assertHidden("tx-nowhere")
        scrollTo("transaction_country_filter_us")
        composeRule.onNodeWithTag("transaction_country_filter_us").assertIsSelected()
    }

    @Test fun stateAndCountryFiltersNarrowTheListIndependently() {
        setTransactionsTab()
        expandFilters()

        choose("transaction_state_filter_wa")
        composeRule.waitForIdle()
        assertVisible("tx-seattle")
        assertHidden("tx-portland-or", "tx-portland-me", "tx-nowhere")

        choose("transaction_state_filter_all")
        choose("transaction_country_filter_us")
        composeRule.waitForIdle()

        assertVisible("tx-portland-or", "tx-portland-me", "tx-seattle")
        assertHidden("tx-nowhere")
    }

    @Test fun locationFiltersSurviveTheSwitchToTheMapView() {
        setTransactionsTab()
        expandFilters()
        choose("transaction_city_filter_seattle")
        closeFilters()

        composeRule.onNodeWithTag("transaction_view_map").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transaction_view_map").assertIsSelected()
        composeRule.onNodeWithTag("transactions_map").assertExists()
        // Everything on the map now has a place, so there is nothing to report as unmappable.
        composeRule.onNodeWithTag("transactions_unmappable").assertDoesNotExist()
        composeRule.onNodeWithTag("remove_filter_city").assertExists()
        expandFilters()
        scrollTo("transaction_city_filter_seattle")
        composeRule.onNodeWithTag("transaction_city_filter_seattle").assertIsSelected()
    }

    @Test fun optionsThatDisappearFromTheDataClearTheSelectionInsteadOfEmptyingTheList() {
        setTransactionsTab()
        expandFilters()
        choose("transaction_city_filter_seattle")
        assertVisible("tx-seattle")
        assertHidden("tx-portland-or")

        composeRule.runOnIdle { transactions = allTransactions.filterNot { it.id == "tx-seattle" } }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transaction_city_filter_seattle").assertDoesNotExist()
        composeRule.onNodeWithTag("transaction_city_filter_all").assertIsSelected()
        closeFilters()
        assertVisible("tx-portland-or", "tx-portland-me", "tx-nowhere")
    }

    @Test fun clearResetsEveryLocationFilterAtOnce() {
        setTransactionsTab()
        expandFilters()
        choose("transaction_city_filter_portlandorus")
        choose("transaction_country_filter_us")
        assertVisible("tx-portland-or")
        assertHidden("tx-nowhere")

        composeRule.onNodeWithTag("transaction_filter_clear").performClick()
        composeRule.waitForIdle()

        assertVisible("tx-portland-or", "tx-portland-me", "tx-seattle", "tx-nowhere")
        composeRule.onNodeWithTag("transaction_city_filter_all").assertIsSelected()
        closeFilters()
        composeRule.onNodeWithTag("transaction_active_filters").assertDoesNotExist()
    }

    @Test fun everyCombinationOfPlaceFiltersCountsAsOneGroup() {
        setTransactionsTab()
        expandFilters()
        fun count(expected: String) {
            composeRule.onNodeWithTag("transaction_filter_toggle").assertContentDescriptionEquals(expected)
        }
        choose("transaction_city_filter_seattle"); count("Filters, 1 active")
        choose("transaction_state_filter_wa"); count("Filters, 1 active")
        choose("transaction_country_filter_us"); count("Filters, 1 active")
        choose("transaction_city_filter_all"); count("Filters, 1 active")
        choose("transaction_state_filter_all"); count("Filters, 1 active")
        choose("transaction_city_filter_seattle"); count("Filters, 1 active")
        choose("transaction_country_filter_all"); count("Filters, 1 active")
        choose("transaction_state_filter_wa"); count("Filters, 1 active")
        choose("transaction_city_filter_all"); count("Filters, 1 active")
        choose("transaction_state_filter_all"); count("Filters")
    }

    @Test fun removingActiveChipsRestoresTheList() {
        setTransactionsTab()
        expandFilters()
        choose("transaction_city_filter_portlandorus")
        closeFilters()
        assertVisible("tx-portland-or")
        listOf("city", "state", "country").forEach { composeRule.onNodeWithTag("remove_filter_$it").performClick() }
        assertVisible("tx-portland-or", "tx-portland-me", "tx-seattle", "tx-nowhere")
        composeRule.onNodeWithTag("transaction_active_filters").assertDoesNotExist()
    }

    private fun setTransactionsTab() {
        composeRule.setContent {
            MaterialTheme {
                TabScreen(
                    uiState =
                        MainUiState(
                            isLoading = false,
                            day = REPORTING_DAY,
                            sortedTransactions = transactions,
                            rangeTransactions = transactions,
                            metrics = DashboardMetrics(0, 0, transactions.size),
                            dateRange =
                                DashboardDateRange(
                                    LocalDate.of(2026, 7, 1),
                                    LocalDate.of(2026, 8, 1),
                                    "July 2026",
                                ),
                            selectedMonth = YearMonth.of(2026, 7),
                            availableMonths = listOf(YearMonth.of(2026, 7)),
                        ),
                    selectedTab = DashboardTab.Activity,
                    onChartRangeModeSelected = {},
                    onSelectedMonthChange = {},
                    onEdit = {},
                    onViewAllTransactions = {},
                    onDelete = {},
                    onAddTransaction = {},
                    onData = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun expandFilters() {
        composeRule.onNodeWithTag("transaction_filter_toggle").performClick()
        composeRule.waitForIdle()
    }

    private fun closeFilters() {
        composeRule.onNodeWithTag("transaction_filter_show").performClick()
        composeRule.waitForIdle()
    }

    private fun choose(tag: String) {
        scrollTo(tag)
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.waitForIdle()
    }

    /** Scrolls to a row in the list, or to a choice in the filter sheet. */
    private fun scrollTo(tag: String) {
        if (tag.startsWith("transaction_content_")) {
            composeRule.onNodeWithTag("transactions_list").performScrollToNode(hasTestTag(tag))
        } else {
            composeRule.onNodeWithTag(tag).performScrollTo()
        }
    }

    private fun assertVisible(vararg ids: String) {
        ids.forEach { id ->
            scrollTo("transaction_content_$id")
            // Rows stay composed behind an open filter sheet.
            composeRule.onNodeWithTag("transaction_content_$id").assertExists()
        }
    }

    private fun assertHidden(vararg ids: String) {
        ids.forEach { id -> composeRule.onNodeWithTag("transaction_content_$id").assertDoesNotExist() }
    }

    private companion object {
        val REPORTING_DAY = ReportingDay(LocalDate.of(2026, 9, 15), ZoneId.systemDefault())

        val allTransactions =
            listOf(
                transaction("tx-portland-or", "Blue Bottle", "Coffee", "Portland", "OR", "US"),
                transaction("tx-portland-me", "Lobster Shack", "Food", "Portland", "ME", "US"),
                transaction("tx-seattle", "Pike Place", "Food", "Seattle", "WA", "US"),
                transaction("tx-nowhere", "Rent", "Home", null, null, null),
            )

        /** Only used by the conflict tests, so the shared fixture above stays untouched. */
        val toronto = transaction("tx-toronto", "Tim Hortons", "Coffee", "Toronto", "ON", "CA")

        fun transaction(
            id: String,
            merchant: String,
            category: String,
            city: String?,
            state: String?,
            country: String?,
        ) = Transaction(
            id = id,
            occurredAtEpochMillis =
                LocalDate
                    .of(2026, 7, 10)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli(),
            merchant = merchant,
            category = category,
            note = "",
            cents = -500,
            locationCity = city,
            locationState = state,
            locationCountry = country,
        )
    }
}

package com.dwk.flowmoney

import android.content.Intent
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.graphics.vector.ImageVector
import java.time.YearMonth

/** The four primary destinations. */
internal enum class DashboardTab(
    val label: String,
) {
    Home("Home"),
    Activity("Activity"),
    Budgets("Budgets"),
    Insights("Insights"),
    ;

    val icon: ImageVector
        get() =
            when (this) {
                Home -> PennyIcons.Home
                Activity -> PennyIcons.Activity
                Budgets -> PennyIcons.Budgets
                Insights -> PennyIcons.Insights
            }
}

/** A screen pushed over a tab. */
internal sealed interface PennyRoute {
    data object Review : PennyRoute

    data object Settings : PennyRoute

    /** The category in [month], or over the [range] that ends with it. */
    data class CategoryDetail(
        val category: CategoryKey,
        val month: YearMonth,
        val range: ChartRangeMode? = null,
    ) : PennyRoute

    fun encode(): String =
        when (this) {
            Review -> "review"
            Settings -> "settings"
            is CategoryDetail -> {
                val period = listOfNotNull(month, range?.name).joinToString("/")
                when (category) {
                    CategoryKey.Uncategorized -> "category:$period"
                    is CategoryKey.Named -> "category:$period:${category.label}"
                }
            }
        }

    companion object {
        fun decode(encoded: String): PennyRoute? {
            val parts = encoded.split(':', limit = 3)
            return when (parts[0]) {
                "review" -> Review
                "settings" -> Settings
                "category" -> {
                    val period = parts.getOrNull(1)?.split('/') ?: return null
                    val month = runCatching { YearMonth.parse(period[0]) }.getOrNull() ?: return null
                    val range = ChartRangeMode.entries.firstOrNull { it.name == period.getOrNull(1) }
                    CategoryDetail(parts.getOrNull(2)?.let(CategoryKey::Named) ?: CategoryKey.Uncategorized, month, range)
                }
                else -> null
            }
        }
    }
}

internal data class DashboardNavigationState(
    val selectedTab: DashboardTab = DashboardTab.Home,
    val stack: List<PennyRoute> = emptyList(),
    val coldStartRoutingHandled: Boolean = false,
    val restoredNavigation: Boolean = false,
    val userSelectedBeforeLoading: Boolean = false,
    val externalRouteHandled: Boolean = false,
) {
    /** Null while a tab is showing. */
    val route: PennyRoute? get() = stack.lastOrNull()

    val canGoBack: Boolean get() = stack.isNotEmpty() || selectedTab != DashboardTab.Home

    fun push(route: PennyRoute): DashboardNavigationState = copy(stack = stack - route + route)

    /** Pushed screen to its tab, then any tab to Home. */
    fun back(): DashboardNavigationState =
        if (stack.isNotEmpty()) copy(stack = stack.dropLast(1)) else copy(selectedTab = DashboardTab.Home)

    fun selectTab(tab: DashboardTab): DashboardNavigationState =
        copy(
            selectedTab = tab,
            stack = emptyList(),
            userSelectedBeforeLoading = userSelectedBeforeLoading || !coldStartRoutingHandled,
        )

    /** Applies a destination requested from outside the app. */
    fun open(
        destination: PennyDestination,
        month: YearMonth,
    ): DashboardNavigationState {
        val handled = copy(coldStartRoutingHandled = true, externalRouteHandled = true)

        fun show(
            tab: DashboardTab,
            vararg routes: PennyRoute,
        ) = handled.copy(selectedTab = tab, stack = routes.toList())

        return when (destination) {
            PennyDestination.Home -> show(DashboardTab.Home)
            PennyDestination.Activity -> show(DashboardTab.Activity)
            PennyDestination.Budgets -> show(DashboardTab.Budgets)
            PennyDestination.Review -> show(DashboardTab.Home, PennyRoute.Review)
            is PennyDestination.Category ->
                show(DashboardTab.Budgets, PennyRoute.CategoryDetail(destination.category, month))
            is PennyDestination.AddTransaction -> handled
        }
    }
}

internal val DashboardNavigationStateSaver =
    Saver<DashboardNavigationState, Any>(
        save = { state ->
            arrayListOf(
                state.selectedTab.name,
                state.coldStartRoutingHandled,
                state.userSelectedBeforeLoading,
                state.externalRouteHandled,
                ArrayList(state.stack.map(PennyRoute::encode)),
            )
        },
        restore = { saved ->
            val values = saved as List<*>
            DashboardNavigationState(
                selectedTab = DashboardTab.entries.firstOrNull { it.name == values[0] } ?: DashboardTab.Home,
                coldStartRoutingHandled = values[1] as Boolean,
                restoredNavigation = true,
                userSelectedBeforeLoading = values[2] as Boolean,
                externalRouteHandled = values[3] as Boolean,
                stack = (values[4] as List<*>).mapNotNull { PennyRoute.decode(it as String) },
            )
        },
    )

internal fun completeColdStartNavigation(
    state: DashboardNavigationState,
    isLoading: Boolean,
): DashboardNavigationState {
    if (isLoading || state.coldStartRoutingHandled) return state
    val isTrueColdStart =
        !state.restoredNavigation &&
            !state.userSelectedBeforeLoading &&
            !state.externalRouteHandled
    return state.copy(
        selectedTab = if (isTrueColdStart) DashboardTab.Home else state.selectedTab,
        coldStartRoutingHandled = true,
    )
}

/** Where a launcher or widget intent wants the app to go. */
internal sealed interface PennyDestination {
    data object Home : PennyDestination

    data object Activity : PennyDestination

    data object Budgets : PennyDestination

    data object Review : PennyDestination

    /** The category's detail for the current month. */
    data class Category(
        val category: CategoryKey,
    ) : PennyDestination

    /** The editor for a new expense, optionally with its category chosen. */
    data class AddTransaction(
        val category: String? = null,
    ) : PennyDestination
}

internal const val EXTRA_OPEN_OVERVIEW = "com.dwk.flowmoney.OPEN_OVERVIEW"

/**
 * Extras do not distinguish PendingIntents, so each destination and category needs its own
 * request code or data URI.
 */
internal fun Intent.putPennyDestination(destination: PennyDestination): Intent {
    when (destination) {
        PennyDestination.Home -> putExtra(EXTRA_OPEN_OVERVIEW, true)
        PennyDestination.Activity -> putExtra(PennyWidgetProvider.EXTRA_DESTINATION, "activity")
        PennyDestination.Budgets -> putExtra(PennyWidgetProvider.EXTRA_DESTINATION, "budgets")
        PennyDestination.Review -> putExtra(PennyWidgetProvider.EXTRA_DESTINATION, "review")
        is PennyDestination.Category -> {
            putExtra(PennyWidgetProvider.EXTRA_DESTINATION, "category")
            (destination.category as? CategoryKey.Named)?.let { putExtra(PennyWidgetProvider.EXTRA_CATEGORY, it.label) }
        }
        is PennyDestination.AddTransaction -> {
            putExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION, true)
            destination.category?.let { putExtra(PennyWidgetProvider.EXTRA_CATEGORY, it) }
        }
    }
    return this
}

/** Reads and removes the destination so that it is delivered once. */
internal fun Intent.takePennyDestination(): PennyDestination? {
    val category = getStringExtra(PennyWidgetProvider.EXTRA_CATEGORY)
    val destination =
        when {
            getBooleanExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION, false) ->
                PennyDestination.AddTransaction(category)
            getBooleanExtra(EXTRA_OPEN_OVERVIEW, false) -> PennyDestination.Home
            else ->
                when (getStringExtra(PennyWidgetProvider.EXTRA_DESTINATION)) {
                    "activity" -> PennyDestination.Activity
                    "budgets" -> PennyDestination.Budgets
                    "review" -> PennyDestination.Review
                    "category" ->
                        PennyDestination.Category(category?.let(CategoryKey::Named) ?: CategoryKey.Uncategorized)
                    else -> null
                }
        } ?: return null
    removeExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION)
    removeExtra(EXTRA_OPEN_OVERVIEW)
    removeExtra(PennyWidgetProvider.EXTRA_DESTINATION)
    removeExtra(PennyWidgetProvider.EXTRA_CATEGORY)
    return destination
}

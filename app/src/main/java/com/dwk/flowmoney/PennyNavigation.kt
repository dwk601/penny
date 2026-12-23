package com.dwk.flowmoney

import androidx.compose.runtime.saveable.Saver

internal data class DashboardNavigationState(
    val selectedTab: DashboardTab = DashboardTab.Overview,
    val coldStartRoutingHandled: Boolean = false,
    val restoredNavigation: Boolean = false,
    val userSelectedBeforeLoading: Boolean = false,
    val externalRouteHandled: Boolean = false,
    val reviewOriginTab: DashboardTab = DashboardTab.Overview,
)

internal val DashboardNavigationStateSaver =
    Saver<DashboardNavigationState, Any>(
        save = { state ->
            listOf(
                state.selectedTab.name,
                state.coldStartRoutingHandled,
                state.userSelectedBeforeLoading,
                state.externalRouteHandled,
                state.reviewOriginTab.name,
            )
        },
        restore = { saved ->
            // The String branch restores process state written before Review navigation existed.
            val values = saved as? List<*>
            val selectedName = (values?.getOrNull(0) as? String) ?: (saved as? String)
            DashboardNavigationState(
                selectedTab = DashboardTab.entries.firstOrNull { it.name == selectedName } ?: DashboardTab.Overview,
                coldStartRoutingHandled = (values?.getOrNull(1) as? Boolean) ?: true,
                restoredNavigation = true,
                userSelectedBeforeLoading = (values?.getOrNull(2) as? Boolean) ?: false,
                externalRouteHandled = (values?.getOrNull(3) as? Boolean) ?: false,
                reviewOriginTab = DashboardTab.entries.firstOrNull { it.name == values?.getOrNull(4) && it != DashboardTab.Review } ?: DashboardTab.Overview,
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
        selectedTab = if (isTrueColdStart) DashboardTab.Overview else state.selectedTab,
        coldStartRoutingHandled = true,
    )
}

internal enum class DashboardTab(
    val label: String,
    val iconRes: Int,
) {
    Overview("Overview", R.drawable.ic_nav_overview),
    Transactions("Transactions", R.drawable.ic_nav_transactions),
    Insights("Insights", R.drawable.ic_nav_insights),
    Review("Review", R.drawable.ic_nav_review),
}

internal val PrimaryDashboardTabs =
    listOf(
        DashboardTab.Overview,
        DashboardTab.Transactions,
        DashboardTab.Insights,
    )

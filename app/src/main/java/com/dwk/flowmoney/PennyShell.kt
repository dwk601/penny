package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal enum class SyncHealthKind {
    Connected,
    Pending,
    ReconnectRequired,
    Syncing,
    Error,
    CoolingDown,
    Disconnected,
}

internal data class SyncHealthUiState(
    val kind: SyncHealthKind,
    val stateDescription: String,
    val manualSync: Boolean = false,
    val completed: Boolean = false,
) {
    val label: String get() = when (kind) {
        SyncHealthKind.Connected, SyncHealthKind.CoolingDown -> if (completed) "Synced" else "Sync now"
        SyncHealthKind.Syncing -> "Syncing"
        SyncHealthKind.Error -> "Error"
        SyncHealthKind.ReconnectRequired -> "Reconnect"
        SyncHealthKind.Disconnected -> "Disconnected"
        SyncHealthKind.Pending -> "Pending"
    }
}

internal fun simpleFinNextEligibleSyncAt(profile: SimpleFinProfileEntity): Long? {
    val attempt = profile.lastSyncAttemptAtEpochMillis
    val success = profile.lastSuccessfulSyncAtEpochMillis
    val lastAttemptSucceeded = success != null && (attempt == null || success >= attempt)
    val anchor = if (lastAttemptSucceeded) success else attempt ?: return null
    val interval =
        if (lastAttemptSucceeded) {
            automaticSyncIntervalMillis(profile.automaticSyncsPerDay)
        } else {
            SIMPLEFIN_RETRY_INTERVAL_MILLIS
        }
    return try {
        Math.addExact(anchor, interval)
    } catch (_: ArithmeticException) {
        Long.MAX_VALUE
    }
}

internal fun syncHealthUiState(
    simpleFin: SimpleFinUiState,
    operation: DataOperation?,
    nowEpochMillis: Long,
): SyncHealthUiState {
    if (operation == DataOperation.Sync) {
        return SyncHealthUiState(SyncHealthKind.Syncing, "Bank sync in progress")
    }
    if (simpleFin.isConnectionPending) {
        return SyncHealthUiState(SyncHealthKind.Pending, "Connection pending; open Data to retry")
    }
    val profile =
        simpleFin.profile
            ?: return SyncHealthUiState(SyncHealthKind.Disconnected, "Bank sync disconnected; open Data to connect")
    if (profile.isPaused) {
        return SyncHealthUiState(
            SyncHealthKind.ReconnectRequired,
            "Bank reconnect required; open Data",
        )
    }

    val attempt = profile.lastSyncAttemptAtEpochMillis
    val success = profile.lastSuccessfulSyncAtEpochMillis
    val lastAttemptSucceeded = success != null && (attempt == null || success >= attempt)
    val failedAttempt =
        profile.lastError?.isNotBlank() == true &&
            profile.lastSyncAttemptAtEpochMillis != null &&
            (
                profile.lastSuccessfulSyncAtEpochMillis == null ||
                    profile.lastSyncAttemptAtEpochMillis > profile.lastSuccessfulSyncAtEpochMillis
            )
    if (!isSimpleFinSyncEligible(profile, nowEpochMillis)) {
        val next = simpleFinNextEligibleSyncAt(profile).toSyncTime()
        return SyncHealthUiState(
            kind = if (failedAttempt) SyncHealthKind.Error else SyncHealthKind.CoolingDown,
            stateDescription =
                if (failedAttempt) {
                    "Sync error; cooling down until $next; open Data"
                } else if (lastAttemptSucceeded) {
                    "Sync completed; cooling down until $next; open Data"
                } else {
                    "Last sync didn’t finish; retry after $next; open Data"
                },
            completed = lastAttemptSucceeded && !failedAttempt,
        )
    }
    if (failedAttempt) {
        return SyncHealthUiState(
            SyncHealthKind.Error,
            "Sync error; retry now",
            manualSync = true,
        )
    }
    if (profile.automaticSyncsPerDay == 1) {
        return SyncHealthUiState(
            SyncHealthKind.Connected,
            when {
                attempt == null && success == null -> "Not synced yet; automatic sync is once daily; open Data to change cadence"
                !lastAttemptSucceeded -> "Last sync didn’t finish; automatic sync is once daily; open Data to change cadence"
                else -> "Sync due; automatic sync is once daily; open Data to change cadence"
            },
        )
    }
    return SyncHealthUiState(
        kind = SyncHealthKind.Connected,
        stateDescription = when {
            attempt == null && success == null -> "Not synced yet; sync now"
            !lastAttemptSucceeded -> "Last sync didn’t finish; sync now"
            else -> "Sync due; sync now"
        },
        manualSync = true,
    )
}

@Composable
internal fun rememberSyncHealthNow(clock: Clock, profile: SimpleFinProfileEntity?): Long {
    var now by remember(clock) { mutableStateOf(clock.millis()) }
    var resumeGeneration by remember(clock) { mutableIntStateOf(0) }
    LifecycleResumeEffect(clock) {
        now = clock.millis()
        resumeGeneration++
        onPauseOrDispose { }
    }
    LaunchedEffect(clock, profile, resumeGeneration) {
        val current = clock.millis()
        now = current
        val next = profile?.let(::simpleFinNextEligibleSyncAt)
        if (next != null && next != Long.MAX_VALUE && next > current) {
            var observed = current
            while (observed < next) {
                val wait = try { Math.subtractExact(next, observed) } catch (_: ArithmeticException) { Long.MAX_VALUE }
                delay(wait)
                observed = clock.millis()
            }
            now = observed
        }
    }
    return now
}

@Composable
internal fun AdaptiveFlowMoneyShell(
    selectedTab: DashboardTab,
    snackbarHostState: SnackbarHostState,
    onTabSelected: (DashboardTab) -> Unit,
    onAddTransaction: () -> Unit,
    onData: () -> Unit,
    simpleFin: SimpleFinUiState = SimpleFinUiState(),
    operation: DataOperation? = null,
    syncHealthNowEpochMillis: Long = System.currentTimeMillis(),
    onManualSync: () -> Unit = {},
    modifier: Modifier = Modifier,
    reviewOriginTab: DashboardTab = DashboardTab.Overview,
    content: @Composable (PaddingValues) -> Unit,
) {
    val navigationTab = if (selectedTab == DashboardTab.Review) reviewOriginTab.takeUnless { it == DashboardTab.Review } ?: DashboardTab.Overview else selectedTab
    BoxWithConstraints(modifier = modifier) {
        val isWide = maxWidth >= NavigationBreakpoint
        if (isWide) {
            Row(modifier = Modifier.fillMaxSize()) {
                FlowMoneyNavigationRail(
                    selectedTab = navigationTab,
                    onTabSelected = onTabSelected,
                )
                FlowMoneyScaffold(
                    selectedTab = navigationTab,
                    isWide = true,
                    snackbarHostState = snackbarHostState,
                    onTabSelected = onTabSelected,
                    onAddTransaction = onAddTransaction,
                    onData = onData,
                    simpleFin = simpleFin,
                    operation = operation,
                    syncHealthNowEpochMillis = syncHealthNowEpochMillis,
                    onManualSync = onManualSync,
                    modifier = Modifier.weight(1f),
                    content = content,
                )
            }
        } else {
            FlowMoneyScaffold(
                selectedTab = navigationTab,
                isWide = false,
                snackbarHostState = snackbarHostState,
                onTabSelected = onTabSelected,
                onAddTransaction = onAddTransaction,
                onData = onData,
                simpleFin = simpleFin,
                operation = operation,
                syncHealthNowEpochMillis = syncHealthNowEpochMillis,
                onManualSync = onManualSync,
                modifier = Modifier.fillMaxSize(),
                content = content,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlowMoneyScaffold(
    selectedTab: DashboardTab,
    isWide: Boolean,
    snackbarHostState: SnackbarHostState,
    onTabSelected: (DashboardTab) -> Unit,
    onAddTransaction: () -> Unit,
    onData: () -> Unit,
    simpleFin: SimpleFinUiState,
    operation: DataOperation?,
    syncHealthNowEpochMillis: Long,
    onManualSync: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    var snackbarHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    Scaffold(
        modifier = modifier.background(MaterialTheme.colorScheme.background).background(
            Brush.radialGradient(
                listOf(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = .72f), Color.Transparent),
                center = with(density) { androidx.compose.ui.geometry.Offset(80.dp.toPx(), 0f) },
                radius = with(density) { 480.dp.toPx() },
            ),
        ),
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            FlowMoneyTopAppBar(
                simpleFin = simpleFin,
                operation = operation,
                syncHealthNowEpochMillis = syncHealthNowEpochMillis,
                onManualSync = onManualSync,
                onData = onData,
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.testTag("app_snackbar_host").onSizeChanged { snackbarHeight = it.height },
            )
        },
        bottomBar = {
            if (!isWide) {
                PennyDock(selectedTab, onTabSelected, onAddTransaction)
            } else {
                Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(8.dp), contentAlignment = Alignment.CenterEnd) {
                    DockAdd(onAddTransaction, Modifier.size(62.dp))
                }
            }
        },
        contentWindowInsets =
            if (isWide) {
                WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
            } else {
                WindowInsets(0.dp)
            },
        content = { padding ->
            val extra = if (selectedTab != DashboardTab.Overview && snackbarHostState.currentSnackbarData != null) {
                with(density) { snackbarHeight.toDp() }
            } else 0.dp
            Box(Modifier.fillMaxSize().padding(bottom = extra)) { content(padding) }
        },
    )
}

@Composable
internal fun FlowMoneyTopAppBar(
    onData: () -> Unit,
    simpleFin: SimpleFinUiState = SimpleFinUiState(),
    operation: DataOperation? = null,
    syncHealthNowEpochMillis: Long = System.currentTimeMillis(),
    onManualSync: () -> Unit = {},
) {
    val syncHealth = syncHealthUiState(simpleFin, operation, syncHealthNowEpochMillis)
    val syncActionEnabled = operation == null
    val density = LocalDensity.current
    val label = if (density.fontScale >= 1.5f && syncHealth.kind == SyncHealthKind.ReconnectRequired) "Fix"
        else if (density.fontScale >= 1.5f && syncHealth.kind == SyncHealthKind.Disconnected) "No bank"
        else syncHealth.label
    val labelStyle = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val labelWidth = remember(label, labelStyle, density, measurer) { measurer.measure(label, style = labelStyle, softWrap = false).size.width }
    PennyTopAppBar(
        status = {
            Box(
                modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                    .clickable(enabled = syncActionEnabled, role = Role.Button) {
                        if (syncHealth.manualSync) onManualSync() else onData()
                    }.semantics {
                        contentDescription = "Bank sync status"
                        stateDescription = syncHealth.stateDescription
                    }.padding(horizontal = 4.dp).testTag("sync_health_action"),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (density.fontScale <= 1.15f) Text("↻ SimpleFIN · ", style = labelStyle, color = MaterialTheme.colorScheme.primary)
                    Text(
                    text = label,
                    modifier = Modifier.width(with(density) { labelWidth.toDp() } + 2.dp),
                    color =
                        if (syncHealth.kind == SyncHealthKind.Error || syncHealth.kind == SyncHealthKind.ReconnectRequired) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    style = labelStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        onData = onData,
    )
}

@Composable
private fun DockAdd(onClick: () -> Unit, modifier: Modifier) {
    Box(modifier.shadow(3.dp, CircleShape).background(MaterialTheme.colorScheme.primary).clickable(role = Role.Button, onClick = onClick).testTag("add_transaction_fab"), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_add), "Add transaction", Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun PennyDock(
    selectedTab: DashboardTab,
    onTabSelected: (DashboardTab) -> Unit,
    onAddTransaction: () -> Unit,
) {
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val longestLabelPx = remember(measurer, style, density) {
        PrimaryDashboardTabs.maxOf { measurer.measure(it.label, style = style.copy(fontSize = 10.sp), softWrap = false).size.width }
    }
    val large = density.fontScale >= 1.5f
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val diameter = if (large) 54.dp else (windowHeight * .076f).coerceIn(62.dp, 70.dp)
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = if (large) 4.dp else 16.dp).padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(if (large) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).shadow(1.dp, CircleShape).background(MaterialTheme.colorScheme.surface).testTag("compact_navigation")) {
            val fallback = longestLabelPx > constraints.maxWidth * .38f || density.fontScale >= 1.5f
            Row(Modifier.fillMaxWidth().heightIn(min = diameter).selectableGroup()) {
                PrimaryDashboardTabs.forEach { tab ->
                    val selected = selectedTab == tab
                    val showLabel = !fallback || selected
                    val item = if (fallback && !selected) Modifier.width(48.dp) else Modifier.weight(if (tab == DashboardTab.Transactions) 1.3f else 1f)
                    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(item.heightIn(min = diameter).selectable(selected, role = Role.Tab, onClick = { onTabSelected(tab) }).testTag("tab_${tab.name.lowercase(Locale.US)}"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(painterResource(tab.iconRes), if (showLabel) null else tab.label, Modifier.size(23.dp), tint)
                        if (showLabel) BasicText(tab.label, Modifier.fillMaxWidth(), style = style.copy(color = tint, textAlign = TextAlign.Center), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 12.sp))
                    }
                }
            }
        }
        DockAdd(onAddTransaction, Modifier.size(diameter))
    }
}

@Composable
private fun FlowMoneyNavigationRail(
    selectedTab: DashboardTab,
    onTabSelected: (DashboardTab) -> Unit,
) {
    NavigationRail(
        modifier =
            Modifier
                .fillMaxHeight()
                .testTag("wide_navigation"),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
    ) {
        PrimaryDashboardTabs.forEach { tab ->
            NavigationRailItem(
                selected = selectedTab == tab,
                onClick = { onTabSelected(tab) },
                icon = { NavigationTabIcon(tab) },
                label = { Text(tab.label, maxLines = 1) },
                modifier = Modifier.testTag("tab_${tab.name.lowercase(Locale.US)}"),
            )
        }
    }
}

@Composable
private fun NavigationTabIcon(tab: DashboardTab, contentDescription: String? = null) {
    Icon(painter = painterResource(tab.iconRes), contentDescription = contentDescription)
}

internal fun Long?.toSyncTime(): String =
    this?.let {
        Instant
            .ofEpochMilli(it)
            .atZone(ZoneId.systemDefault())
            .toLocalDateTime()
            .format(ListDateFormatter)
    } ?: "Never"

private val NavigationBreakpoint = 600.dp

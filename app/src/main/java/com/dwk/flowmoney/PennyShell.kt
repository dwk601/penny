package com.dwk.flowmoney

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay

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
        return SyncHealthUiState(SyncHealthKind.Pending, "Connection pending; open Settings to retry")
    }
    val profile =
        simpleFin.profile
            ?: return SyncHealthUiState(SyncHealthKind.Disconnected, "Bank sync disconnected; open Settings to connect")
    if (profile.isPaused) {
        return SyncHealthUiState(
            SyncHealthKind.ReconnectRequired,
            "Bank reconnect required; open Settings",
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
                    "Sync error; cooling down until $next; open Settings"
                } else if (lastAttemptSucceeded) {
                    "Sync completed; cooling down until $next; open Settings"
                } else {
                    "Last sync didn’t finish; retry after $next; open Settings"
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
                attempt == null && success == null -> "Not synced yet; automatic sync is once daily; open Settings to change cadence"
                !lastAttemptSucceeded -> "Last sync didn’t finish; automatic sync is once daily; open Settings to change cadence"
                else -> "Sync due; automatic sync is once daily; open Settings to change cadence"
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

internal fun Long?.toSyncTime(): String =
    this?.let {
        Instant
            .ofEpochMilli(it)
            .atZone(ZoneId.systemDefault())
            .toLocalDateTime()
            .format(ListDateFormatter)
    } ?: "Never"

/**
 * The list of a screen. It fills the space down to the bottom edge, so that rows fade behind the dock,
 * and takes the bottom of [insets] as padding, so that the last row scrolls clear of it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PennyScreenList(
    insets: PaddingValues,
    testTag: String,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val bottom = insets.calculateBottomPadding() + 16.dp
    val bottomPx = with(LocalDensity.current) { bottom.toPx() }
    val platformSpec = LocalBringIntoViewSpec.current
    // A row that takes focus must not stay behind the dock.
    val aboveDock =
        remember(platformSpec, bottomPx) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float,
                ) = platformSpec.calculateScrollDistance(offset, size, containerSize - bottomPx)
            }
        }
    Box(
        modifier
            .fillMaxSize()
            .padding(
                start = insets.calculateStartPadding(direction),
                top = insets.calculateTopPadding(),
                end = insets.calculateEndPadding(direction),
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides aboveDock) {
            LazyColumn(
                Modifier.widthIn(max = 632.dp).fillMaxSize().testTag(testTag),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom),
                content = content,
            )
        }
    }
}

private val NavigationBreakpoint = 600.dp
private val FullDockBarWidth = 270.dp
private val DockFadeHeight = 16.dp

/**
 * Lays out the tab dock or rail, the Add button and the snackbar over [content]. The dock hides
 * on pushed screens, and [content] is given the space they cover as padding.
 */
@Composable
internal fun AdaptiveFlowMoneyShell(
    selectedTab: DashboardTab,
    snackbarHostState: SnackbarHostState,
    onTabSelected: (DashboardTab) -> Unit,
    onAddTransaction: () -> Unit,
    modifier: Modifier = Modifier,
    pushed: Boolean = false,
    content: @Composable (PaddingValues) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.background(MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= NavigationBreakpoint
        Row(Modifier.fillMaxSize()) {
            if (wide) PennyRail(selectedTab, onTabSelected, if (pushed) null else onAddTransaction)
            var snackbarHeight by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                snackbarHost = {
                    PennySnackbarHost(snackbarHostState, Modifier.onSizeChanged { snackbarHeight = it.height })
                },
                bottomBar = { if (!wide && !pushed) PennyDock(selectedTab, onTabSelected, onAddTransaction) },
                contentWindowInsets = WindowInsets.statusBars.union(WindowInsets.navigationBars),
            ) { padding ->
                val snackbar =
                    if (snackbarHostState.currentSnackbarData == null) {
                        0.dp
                    } else {
                        with(density) { snackbarHeight.toDp() }
                    }
                val direction = LocalLayoutDirection.current
                content(
                    PaddingValues(
                        start = padding.calculateStartPadding(direction),
                        top = padding.calculateTopPadding(),
                        end = padding.calculateEndPadding(direction),
                        bottom = padding.calculateBottomPadding() + snackbar,
                    ),
                )
            }
        }
    }
}

@Composable
private fun PennySnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(hostState, modifier.testTag("app_snackbar_host")) { data ->
        Snackbar(
            snackbarData = data,
            modifier = Modifier.widthIn(max = 560.dp),
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            actionColor = MaterialTheme.colorScheme.inversePrimary,
            dismissActionContentColor = MaterialTheme.colorScheme.inverseOnSurface,
        )
    }
}

@Composable
private fun PennyDock(
    selectedTab: DashboardTab,
    onTabSelected: (DashboardTab) -> Unit,
    onAddTransaction: () -> Unit,
) {
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
    val measurer = rememberTextMeasurer()
    val longestLabelPx =
        remember(measurer, labelStyle, density) {
            DashboardTab.entries.maxOf { measurer.measure(it.label, style = labelStyle, softWrap = false).size.width }
        }
    val fade = MaterialTheme.colorScheme.background
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val top = -DockFadeHeight.toPx()
                drawRect(
                    brush = Brush.verticalGradient(0f to Color.Transparent, 0.62f to fade, startY = top, endY = size.height),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, size.height - top),
                )
            }.windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = if (density.fontScale >= 1.5f) 4.dp else 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val narrow = maxWidth < 364.dp
        val large = density.fontScale >= 1.5f
        val fabSize = if (large) 52.dp else if (narrow) 64.dp else 68.dp
        val gap = if (narrow || large) 4.dp else 8.dp
        val barWidth = minOf(maxWidth - fabSize - gap, FullDockBarWidth)
        // Only the selected tab keeps its label when four labels cannot fit.
        val compact = large || with(density) { longestLabelPx.toDp() } > (barWidth - 14.dp) / 4
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .width(barWidth)
                    .clip(RoundedCornerShape(34.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(4.dp)
                    .selectableGroup()
                    .testTag("compact_navigation"),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 2.dp),
            ) {
                DashboardTab.entries.forEach { tab ->
                    val selected = selectedTab == tab
                    DockItem(
                        tab = tab,
                        selected = selected,
                        showLabel = !compact || selected,
                        labelStyle = labelStyle,
                        onClick = { onTabSelected(tab) },
                        modifier = if (compact && !selected) Modifier.width(48.dp) else Modifier.weight(1f),
                    )
                }
            }
            AddButton(onAddTransaction, fabSize)
        }
    }
}

@Composable
private fun DockItem(
    tab: DashboardTab,
    selected: Boolean,
    showLabel: Boolean,
    labelStyle: TextStyle,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val radius = pennyPressRadius(interactionSource, if (selected) 20.dp else 30.dp, 14.dp)
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    Column(
        modifier
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(radius))
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .selectable(selected, interactionSource, ripple(), role = Role.Tab, onClick = onClick)
            .testTag("tab_${tab.name.lowercase(Locale.US)}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(tab.icon, if (showLabel) null else tab.label, Modifier.size(23.dp), tint)
        if (showLabel) {
            BasicText(
                tab.label,
                Modifier.fillMaxWidth(),
                style = labelStyle.copy(color = tint, textAlign = TextAlign.Center),
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = labelStyle.fontSize),
            )
        }
    }
}

@Composable
private fun AddButton(
    onClick: () -> Unit,
    size: Dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val radius = pennyPressRadius(interactionSource, 24.dp, 34.dp)
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(interactionSource, ripple(), role = Role.Button, onClick = onClick)
            .testTag("add_transaction_fab"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(PennyIcons.Add, "Add transaction", Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun PennyRail(
    selectedTab: DashboardTab,
    onTabSelected: (DashboardTab) -> Unit,
    onAddTransaction: (() -> Unit)?,
) {
    NavigationRail(
        modifier = Modifier.fillMaxHeight().testTag("wide_navigation"),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        header = onAddTransaction?.let { add -> { AddButton(add, 56.dp) } },
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DashboardTab.entries.forEach { tab ->
                NavigationRailItem(
                    selected = selectedTab == tab,
                    onClick = { onTabSelected(tab) },
                    icon = { Icon(tab.icon, contentDescription = null) },
                    label = { Text(tab.label, maxLines = 1) },
                    modifier = Modifier.testTag("tab_${tab.name.lowercase(Locale.US)}"),
                )
            }
        }
    }
}

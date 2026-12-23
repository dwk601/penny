package com.dwk.flowmoney

import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val homeMonthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)
private val monthLabel = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
private val shortMonth = DateTimeFormatter.ofPattern("MMM", Locale.US)
private val cardShape = RoundedCornerShape(24.dp)
private val LocalRecentHeight = compositionLocalOf { 56.dp }

internal fun formatNet(cents: Long) = (if (cents > 0) "+" else "") + MoneyFormatter.formatUsd(cents)

@Composable
internal fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val data = state.overview
    Column(modifier.fillMaxSize().padding(contentPadding), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 20.dp, end = 8.dp)) {
        HomeHeader(
            title = homeMonthLabel.format(state.budget.month),
            syncHealth = state.syncHealth,
            syncEnabled = !state.syncBusy,
            onSync = actions.retrySync,
            onSettings = actions.openSettings,
        )
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val margin = (maxWidth * .0445f).coerceIn(14.dp, 21.dp)
        val available = maxHeight.coerceIn(500.dp, 690.dp)
        val rowHeight = (available * .096f).coerceIn(48.dp, 68.dp)
        val gap = available * .019f
        val heading = (available * .087f).coerceAtLeast(48.dp)
        val reviewHeight = (available * .18f).coerceAtLeast(104.dp)
        val heroHeight = available - heading - rowHeight * 3 - gap - reviewHeight - 4.dp
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().testTag("overview_list"), contentPadding = PaddingValues(horizontal = margin)) {
            item { Hero(state, actions.selectMonth, heroHeight.coerceAtLeast(190.dp)) }
            if (data.review.isNotEmpty()) item {
                Spacer(Modifier.height(gap))
                InlineReview(data, actions.openReview, state.busy, actions.acceptSuggestion, Modifier.heightIn(min = reviewHeight))
            }
            if (data.recent.isEmpty()) item {
                EmptyState(
                    onAddTransaction = actions.addTransaction,
                    onData = actions.openSettings,
                    disconnected = state.simpleFin.profile == null && !state.simpleFin.isConnectionPending,
                )
            } else {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = heading), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent transactions", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = (-.5).sp)
                        TextButton({ actions.openActivity(TransactionFilter()) }, Modifier.heightIn(min = 48.dp).testTag("overview_see_all")) { Text("See all") }
                    }
                }
                item {
                    Surface(shape = cardShape, shadowElevation = 1.dp) {
                        CompositionLocalProvider(LocalRecentHeight provides rowHeight) {
                            Column {
                                data.recent.take(3).forEachIndexed { i, row ->
                                    if (i > 0) HorizontalDivider(Modifier.padding(start = 62.dp, end = 16.dp))
                                    key(row.id) { SwipeTransactionRow(row, { actions.editTransaction(row) }, { actions.deleteTransaction(row) }, amountWidth = 0, showDate = true, compact = true) }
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
private fun Hero(state: HomeState, chooseMonth: (YearMonth) -> Unit, height: androidx.compose.ui.unit.Dp) {
    val data = state.overview
    val month = state.selectedMonth
    val large = LocalDensity.current.fontScale > 1.2f
    val palette = MaterialTheme.colorScheme
    val baseline = data.previous.lastOrNull() ?: 0L
    val amount = MoneyFormatter.formatUsd(data.spentCents)
    Surface(shape = cardShape, shadowElevation = 1.dp, modifier = Modifier.testTag("monthly_summary")) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            val size = minOf(52f, maxWidth.value / 6.4f, (maxWidth.value - if (baseline > 0 && !large) 96 else 0) / (.57f * amount.length)).coerceAtLeast(16f)
            Column {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        Text("Monthly spending", color = palette.onSurfaceVariant, fontSize = 14.sp)
                    }
                    var open by remember { mutableStateOf(false) }
                    Box {
                        TextButton({ open = true }, Modifier.heightIn(min = 48.dp).testTag("overview_month"), contentPadding = PaddingValues(0.dp)) { Text("${month.format(monthLabel)} ⌄", fontSize = 13.sp) }
                        DropdownMenu(open, { open = false }) {
                            state.availableMonths.forEach { option ->
                                DropdownMenuItem({ Text(option.format(monthLabel)) }, { open = false; chooseMonth(option) })
                            }
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(buildAnnotatedString {
                        append(amount.substringBeforeLast('.'))
                        withStyle(SpanStyle(fontSize = (size * .67f).sp, color = palette.onSurfaceVariant)) { append("." + amount.substringAfterLast('.')) }
                    }, Modifier.testTag("monthly_spent"), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold, letterSpacing = (-size * .05f).sp, fontSize = size.sp, lineHeight = (size * 1.12f).sp))
                    if (baseline > 0) {
                        val delta = Math.round((data.spentCents - baseline) * 100.0 / baseline)
                        val tint = if (delta > 0) palette.error else palette.primary
                        val arrow = if (delta > 0) "↑ " else if (delta < 0) "↓ " else ""
                        Text("$arrow${kotlin.math.abs(delta)}% vs ${month.minusMonths(1).format(shortMonth)}", Modifier.background(tint.copy(alpha = .09f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp).testTag("monthly_delta"), color = tint, style = MaterialTheme.typography.labelSmall)
                    }
                }
                val band = (height * .26f).coerceIn(52.dp, 82.dp)
                ComparisonChart(data, month, Modifier.fillMaxWidth().height((height - band - 78.dp - (size * 1.12f).dp).coerceAtLeast(32.dp)))
                HorizontalDivider(color = palette.outlineVariant.copy(alpha = .45f))
                val income = MoneyFormatter.formatUsd(data.incomeCents)
                val net = formatNet(data.netCents)
                if (large || maxOf(income.length, net.length) > 13) {
                    Metric("Income", income, Modifier.fillMaxWidth().padding(vertical = 6.dp))
                    HorizontalDivider()
                    Metric("Net", net, Modifier.fillMaxWidth().padding(vertical = 6.dp))
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = band), verticalAlignment = Alignment.CenterVertically) {
                        Metric("Income", income, Modifier.weight(1f))
                        VerticalDivider(Modifier.height(36.dp))
                        Metric("Net", net, Modifier.weight(1f).padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, formatted: String, modifier: Modifier) {
    val income = label == "Income"
    val palette = MaterialTheme.colorScheme
    val tint = if (income) palette.primary else palette.tertiary
    Row(modifier.testTag("monthly_${label.lowercase(Locale.US)}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(28.dp).background(tint.copy(alpha = .12f), CircleShape).padding(6.dp)) {
            val u = size.width / 16f
            fun point(x: Int, y: Int) = Offset(x * u, y * u)
            fun line(x: Int, y: Int, x2: Int, y2: Int) = drawLine(tint, point(x, y), point(x2, y2), 1.5f * u, StrokeCap.Round)
            if (income) {
                line(13, 3, 3, 13)
                line(3, 13, 3, 6)
                line(3, 13, 10, 13)
            } else {
                line(2, 5, 11, 2)
                line(11, 2, 11, 5)
                drawRoundRect(tint, point(1, 5), Size(13 * u, 9 * u), CornerRadius(2 * u), style = Stroke(1.5f * u))
                drawRoundRect(tint, point(9, 8), Size(6 * u, 3 * u), CornerRadius(u))
            }
        }
        Column {
            Text(label, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
            Text(formatted, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum", fontSize = minOf(16f, 150f / formatted.length).sp))
        }
    }
}

@Composable
private fun ComparisonChart(data: OverviewSnapshot, month: YearMonth, modifier: Modifier) {
    val current = data.spending
    val previous = data.previous
    if (current.isEmpty()) return
    val last = current.size
    val count = "${data.transactionCount} ${if (data.transactionCount == 1) "transaction" else "transactions"}" + if (data.hasTransfers) " · Transfers excluded" else ""
    val summary = "$count. Cumulative spending through ${month.format(shortMonth)} $last: ${MoneyFormatter.formatUsd(current.last())}. " +
        (previous.lastOrNull()?.let { "Dashed line: ${month.minusMonths(1).format(shortMonth)} ${previous.size}, ${MoneyFormatter.formatUsd(it)}." } ?: "No comparison history.")
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val line = if (dark) Color(0xFF68DECA) else Color(0xFF008C7E)
    val dashed = if (dark) Color(0xFFAFBFCE) else Color(0xFF667889)
    val drawing = remember(current, previous, dark) {
        Modifier.drawWithCache {
            val min = minOf(current.first(), previous.firstOrNull() ?: current.first())
            val span = (maxOf(current.last(), previous.lastOrNull() ?: 0L) - min).coerceAtLeast(1L)
            val inset = 6.dp.toPx()
            fun y(value: Long) = size.height - inset - (size.height - 2 * inset) * ((value - min).toFloat() / span)
            fun curve(series: List<Long>) = Path().apply {
                moveTo(inset, y(series.first()))
                if (series.size == 1) lineTo(size.width - inset, y(series.first()))
                val dx = (size.width - 2 * inset) / series.lastIndex.coerceAtLeast(1)
                for (i in 1..series.lastIndex) {
                    val mid = inset + dx * (i - .5f)
                    cubicTo(mid, y(series[i - 1]), mid, y(series[i]), inset + dx * i, y(series[i]))
                }
            }
            val solid = curve(current)
            val prior = previous.takeIf { it.isNotEmpty() }?.let(::curve)
            val area = Path().apply { addPath(solid); lineTo(size.width - inset, size.height); lineTo(inset, size.height); close() }
            val fade = Brush.verticalGradient(listOf(line.copy(alpha = .23f), Color.Transparent))
            val dots = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
            val stroke = Stroke(2.7.dp.toPx(), cap = StrokeCap.Round)
            val end = Offset(size.width - inset, y(current.last()))
            onDrawBehind {
                drawPath(area, fade)
                prior?.let { drawPath(it, dashed, style = dots) }
                drawPath(solid, line, style = stroke)
                drawCircle(line.copy(alpha = .15f), 7.dp.toPx(), end)
                drawCircle(line, 4.dp.toPx(), end)
            }
        }
    }
    Box(modifier.then(drawing).semantics { contentDescription = summary }.testTag("spending_comparison"), contentAlignment = Alignment.TopCenter) {
        if (data.spentCents == 0L && data.previous.isEmpty()) Text("No spending in this period", style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        val count = minOf(5, last)
        repeat(count) { i ->
            val day = 1 + (i.toFloat() * (last - 1) / maxOf(1, count - 1)).roundToInt()
            val label = when {
                day == last && month == YearMonth.now() -> "Today"
                day == 1 -> "${month.format(shortMonth)} 1"
                else -> "$day"
            }
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InlineReview(data: OverviewSnapshot, review: () -> Unit, busy: Boolean, accept: (Transaction, String) -> Unit, modifier: Modifier) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val queue = data.review
    val index = remember(queue, selected) { queue.indexOfFirst { it.id == selected }.coerceAtLeast(0) }
    val row = queue[index]
    val category = data.suggestions[row.id]
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val indigo = if (dark) Color(0xFFC5CAFF) else Color(0xFF424993)
    val colors = if (dark) listOf(Color(0xFF272F50), Color(0xFF202640)) else listOf(Color(0xFFE9EBFF), Color(0xFFE4E9FC))
    Column(modifier.fillMaxWidth().background(Brush.horizontalGradient(colors), cardShape).padding(horizontal = 16.dp), verticalArrangement = Arrangement.Center) {
        val stacked = LocalDensity.current.fontScale >= 1.5f
        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically) {
            val title = if (stacked) Modifier.fillMaxWidth() else Modifier.weight(1f)
            TextButton(review, title.heightIn(min = 48.dp).testTag("overview_review_action").semantics { contentDescription = "Review ${queue.size} synced ${if (queue.size == 1) "transaction" else "transactions"}" }, contentPadding = PaddingValues(0.dp)) {
                Text("✦  Category review", Modifier.fillMaxWidth(), color = indigo, style = MaterialTheme.typography.titleSmall, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            TextButton({ selected = queue[(index + 1) % queue.size].id }, enabled = queue.size > 1 && !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("review_next").semantics { contentDescription = "Next suggestion" }, contentPadding = PaddingValues(2.dp)) {
                Text("${index + 1} of ${queue.size} →", Modifier.testTag("overview_pending_review_count"), color = indigo, fontSize = 12.sp)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Box {
                var menu by remember(row.id) { mutableStateOf(false) }
                val large = LocalDensity.current.fontScale > 1.2f
                val width = if (large) Modifier.fillMaxWidth() else Modifier.widthIn(max = 188.dp)
                Column(width.heightIn(min = 48.dp).clickable(enabled = !busy, role = Role.Button, onClickLabel = "Change category") { menu = true }.testTag("review_change"), verticalArrangement = Arrangement.Center) {
                    Row {
                        Text(row.merchant.ifBlank { "Untitled" }, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(" · ${MoneyFormatter.formatUsd(row.cents)}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    Text("${category ?: "Choose category"} ⌄", color = indigo, fontSize = 13.sp)
                }
                DropdownMenu(menu, { menu = false }) {
                    CategoryCatalog.categoriesFor(row.cents < 0).forEach { option ->
                        DropdownMenuItem({ Text(option) }, { menu = false; accept(row, option) }, enabled = !busy)
                    }
                }
            }
            Button({ category?.let { accept(row, it) } }, enabled = !busy && category != null, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF5056B0), contentColor = Color.White), contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.heightIn(min = 48.dp).testTag("review_accept")) { Text("✓ Accept") }
        }
    }
}

@Composable
internal fun RecentEntry(row: Transaction) {
    val transfer = row.effectiveFlowKind == FlowKind.TRANSFER
    val label = when {
        transfer -> "Transfer"
        row.isUnreviewed -> "Needs review"
        else -> row.category
    }
    val tint = when {
        transfer -> MaterialTheme.colorScheme.tertiary
        row.isUnreviewed && MaterialTheme.colorScheme.surface.luminance() > .5f -> Color(0xFFA65412)
        row.isUnreviewed -> Color(0xFFFFBE86)
        else -> MaterialTheme.colorScheme.primary
    }
    val amount = MoneyFormatter.formatUsd(row.cents)
    val stack = LocalDensity.current.fontScale > 1.2f || amount.length > 13
    FlowRow(Modifier.fillMaxWidth().heightIn(min = LocalRecentHeight.current).padding(horizontal = 14.dp), itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(38.dp).background(tint.copy(alpha = .11f), CircleShape), contentAlignment = Alignment.Center) {
            val badge = when {
                transfer -> "⇄"
                row.isUnreviewed -> "?"
                row.cents > 0 -> "↙"
                else -> label.take(1)
            }
            Text(badge, color = tint, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Column(if (stack) Modifier.fillMaxWidth(.78f) else Modifier.weight(1f)) {
            Text(row.merchant.ifBlank { label }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val date = row.rowMetadata(showDate = true).third
            FlowRow(verticalArrangement = Arrangement.Center) {
                if (row.recurringInterval != null) Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_repeat), null, Modifier.size(14.dp).testTag("transaction_repeat_${row.id}"))
                Text("$label · ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val style = MaterialTheme.typography.bodySmall
                val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                val width = with(LocalDensity.current) { measurer.measure(date, style = style, softWrap = false).size.width.toDp() + 2.dp }
                Text(date, Modifier.width(width), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(amount, Modifier.then(if (stack) Modifier.fillMaxWidth() else Modifier), textAlign = androidx.compose.ui.text.style.TextAlign.End, color = if (row.cents > 0 && !transfer) tint else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum", fontSize = minOf(15f, 160f / amount.length).sp))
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
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("penny_top_bar"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .widthIn(min = 48.dp)
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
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

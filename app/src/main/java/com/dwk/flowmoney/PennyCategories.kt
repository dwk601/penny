package com.dwk.flowmoney

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

private const val PrimaryCategoryCount = 8
private val TileGap = 4.dp
private const val MinTileLabelScale = 0.84f
private val TileLabelScales = listOf(1f, 0.95f, 0.9f)

/**
 * The first eight of [categories] (ranked by the caller) plus More, which searches all of them.
 * A selected or suggested category outside the eight gets its own tile.
 * Tiles are tagged `<testTag>-<label>`, More `<testTag>-more`.
 */
@Composable
internal fun PennyCategoryGrid(
    categories: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    suggested: String? = null,
    testTag: String = "category",
    tileTag: (String) -> String = { "$testTag-$it" },
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val visible = (categories.take(PrimaryCategoryCount) + listOfNotNull(suggested, selected)).distinct()
    BoxWithConstraints(modifier.pennyTag(testTag).fillMaxWidth()) {
        val layout = rememberTileLayout(visible, maxWidth)
        val columns = layout.columns
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(TileGap)) {
            val openMore = { showAll = true }
            val rows = visible.chunked(columns)
            rows.forEachIndexed { index, row ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                    row.forEach { category ->
                        CategoryTile(
                            label = category,
                            labelSize = layout.labelSizes.getValue(category),
                            icon = categoryIcon(category),
                            selected = category == selected,
                            suggested = category == suggested,
                            onClick = { onSelect(category) },
                            modifier = Modifier.weight(1f).pennyTag(tileTag(category)),
                        )
                    }
                    if (index == rows.lastIndex && row.size < columns) {
                        val free = (columns - row.size).toFloat()
                        MoreTile(openMore, Modifier.weight(free).fillMaxHeight().pennyTag("$testTag-more"))
                    }
                }
            }
            // A full last row leaves More a slim row of its own.
            if (visible.size % columns == 0) MoreTile(openMore, Modifier.fillMaxWidth().pennyTag("$testTag-more"))
        }
    }
    if (showAll) {
        CategorySearchSheet(
            categories = (categories + visible).distinct(),
            selected = selected,
            onSelect = {
                showAll = false
                onSelect(it)
            },
            onDismiss = { showAll = false },
            testTag = testTag,
        )
    }
}

private class TileLayout(
    val columns: Int,
    val labelSizes: Map<String, TextUnit>,
)

/**
 * The most columns, up to four, at which no label has to break inside a word. A long word may
 * shrink to [MinTileLabelScale] before the grid gives up a column.
 */
@Composable
private fun rememberTileLayout(
    labels: List<String>,
    width: Dp,
): TileLayout {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    return remember(labels, width, style, density) {
        fun wordWidth(
            label: String,
            size: TextUnit,
        ) = with(density) { label.split(' ').maxOf { measurer.measure(it, style.copy(fontSize = size)).size.width }.toDp() }

        fun room(columns: Int) = (width - TileGap * (columns - 1)) / columns - 6.dp
        val smallest = style.fontSize * MinTileLabelScale
        val longest = labels.maxOfOrNull { wordWidth(it, smallest) } ?: 0.dp
        val columns = (4 downTo 2).firstOrNull { longest <= room(it) } ?: 1
        TileLayout(
            columns = columns,
            labelSizes =
                labels.associateWith { label ->
                    TileLabelScales.map { style.fontSize * it }.firstOrNull { wordWidth(label, it) <= room(columns) } ?: smallest
                },
        )
    }
}

@Composable
private fun CategoryTile(
    label: String,
    labelSize: TextUnit,
    icon: ImageVector,
    selected: Boolean,
    suggested: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val radius by animateDpAsState(
        if (isPressed || selected) 28.dp else 16.dp,
        pennyMotionSpec(fast = true),
        label = "tile",
    )
    val shape = RoundedCornerShape(radius.coerceAtLeast(0.dp))
    val content = if (selected) colors.onPrimary else colors.onSurface
    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .heightIn(min = 62.dp)
                .clip(shape)
                .background(if (selected) colors.primary else colors.surfaceContainer)
                .border(2.dp, if (suggested && !selected) colors.tertiary else Color.Transparent, shape)
                .selectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = ripple(),
                    role = Role.RadioButton,
                    onClick = onClick,
                ).semantics { if (suggested) contentDescription = "$label, suggested" }
                .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(22.dp), tint = content)
        Text(
            label,
            color = content,
            fontSize = labelSize,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MoreTile(
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(pennyPressRadius(interactionSource, 16.dp, 24.dp)))
            .background(colors.surfaceContainer)
            .clickable(interactionSource, ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "More categories" }
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PennyIcons.Add, contentDescription = null, Modifier.size(18.dp))
        Text("More", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun CategorySearchSheet(
    categories: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    testTag: String,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = categories.filter { it.contains(query.trim(), ignoreCase = true) }
    PennyBottomSheet(onDismiss = onDismiss, title = "All categories", scrollable = false, testTag = "$testTag-sheet") {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().pennyTag("$testTag-search"),
            placeholder = { Text("Search categories") },
            leadingIcon = { Icon(PennyIcons.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        )
        if (matches.isEmpty()) {
            PennyEmptyState(PennyIcons.Search, "No matches", "Try another category name.")
        } else {
            LazyColumn(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                itemsIndexed(matches, key = { _, category -> category }) { index, category ->
                    PennyRow(
                        title = category,
                        modifier = Modifier.semantics { this.selected = category == selected },
                        onClick = { onSelect(category) },
                        leading = { PennyIconBadge(categoryIcon(category)) },
                        trailing =
                            if (category == selected) {
                                { Icon(PennyIcons.Check, contentDescription = null) }
                            } else {
                                null
                            },
                        first = index == 0,
                        last = index == matches.lastIndex,
                        testTag = "$testTag-option-$category",
                    )
                }
            }
        }
    }
}

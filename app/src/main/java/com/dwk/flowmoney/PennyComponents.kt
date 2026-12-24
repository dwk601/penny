package com.dwk.flowmoney

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal fun Modifier.pennyTag(tag: String?): Modifier = if (tag == null) this else testTag(tag)

/** True when side-by-side layouts should stack instead of squeezing their text. */
@Composable
internal fun pennyLargeText(): Boolean = LocalDensity.current.fontScale >= 1.5f

/** A corner radius that springs between its resting and pressed values. */
@Composable
internal fun pennyPressRadius(
    interactionSource: MutableInteractionSource,
    rest: Dp,
    pressed: Dp,
): Dp {
    val isPressed by interactionSource.collectIsPressedAsState()
    val radius by animateDpAsState(if (isPressed) pressed else rest, pennyMotionSpec(fast = true), label = "corner")
    return radius.coerceAtLeast(0.dp)
}

internal enum class PennyButtonStyle { Primary, Tonal, Text, Danger }

@Composable
internal fun PennyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PennyButtonStyle = PennyButtonStyle.Tonal,
    small: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    testTag: String? = null,
    /** Looks unavailable but stays clickable, so that the click can say why. */
    dimmed: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val height = if (small) 48.dp else 56.dp
    val interactionSource = remember { MutableInteractionSource() }
    val radius = pennyPressRadius(interactionSource, height / 2, if (small) 12.dp else 14.dp)
    val (container, content) =
        when {
            !enabled || dimmed -> colors.surfaceContainerHigh to colors.onSurfaceVariant
            style == PennyButtonStyle.Primary -> colors.primary to colors.onPrimary
            style == PennyButtonStyle.Tonal -> colors.secondaryContainer to colors.onSecondaryContainer
            style == PennyButtonStyle.Text -> Color.Transparent to colors.primary
            else -> Color.Transparent to colors.error
        }
    PennyButtonContainer(
        onClick = onClick,
        container = container,
        content = content,
        shape = RoundedCornerShape(radius),
        interactionSource = interactionSource,
        modifier = modifier.pennyTag(testTag).heightIn(min = height),
        enabled = enabled,
        horizontalPadding = if (small) 20.dp else 24.dp,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, Modifier.size(22.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
private fun PennyButtonContainer(
    onClick: () -> Unit,
    container: Color,
    content: Color,
    shape: Shape,
    interactionSource: MutableInteractionSource,
    modifier: Modifier,
    enabled: Boolean,
    horizontalPadding: Dp,
    children: @Composable () -> Unit,
) {
    Row(
        modifier =
            modifier
                .widthIn(min = 48.dp)
                .clip(shape)
                .background(container)
                .clickable(interactionSource, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = horizontalPadding, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides content, content = children)
    }
}

@Composable
internal fun PennyIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tonal: Boolean = false,
    badge: Int = 0,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val radius = pennyPressRadius(interactionSource, 24.dp, 14.dp)
    val tint = if (tonal) colors.onSecondaryContainer else LocalContentColor.current
    Box(
        modifier =
            modifier
                .pennyTag(testTag)
                .size(48.dp)
                .clip(RoundedCornerShape(radius))
                .background(if (tonal) colors.secondaryContainer else Color.Transparent)
                .clickable(interactionSource, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tint else tint.copy(alpha = 0.35f))
        if (badge > 0) {
            Text(
                text = badge.toString(),
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp) // Stays inside the clipped circle.
                        .widthIn(min = 18.dp)
                        .background(colors.primary, CircleShape)
                        .padding(horizontal = 4.dp),
                color = colors.onPrimary,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Options are tagged `<testTag>-<index>` unless [optionTags] names them. */
@Composable
internal fun PennySegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "segment",
    optionTags: List<String>? = null,
) {
    Row(
        modifier = modifier.pennyTag(testTag).fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()

            @Composable
            fun corner(outer: Boolean): Dp {
                val target =
                    when {
                        isPressed -> 14.dp
                        selected || outer -> 24.dp
                        else -> 8.dp
                    }
                val radius by animateDpAsState(target, pennyMotionSpec(fast = true), label = "segment")
                return radius.coerceAtLeast(0.dp)
            }
            val start = corner(outer = index == 0)
            val end = corner(outer = index == options.lastIndex)
            val colors = MaterialTheme.colorScheme
            val content = if (selected) colors.onPrimary else colors.onSurfaceVariant
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 48.dp)
                        .pennyTag(optionTags?.get(index) ?: "$testTag-$index")
                        .clip(RoundedCornerShape(topStart = start, topEnd = end, bottomEnd = end, bottomStart = start))
                        .background(if (selected) colors.primary else colors.surfaceContainer)
                        .selectable(
                            selected = selected,
                            interactionSource = interactionSource,
                            indication = ripple(),
                            role = Role.RadioButton,
                            onClick = { onSelect(index) },
                        ).padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected && options.size < 4 && !pennyLargeText()) {
                    Icon(PennyIcons.Check, contentDescription = null, Modifier.size(18.dp), tint = content)
                }
                Text(
                    text = label,
                    color = content,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight(550),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** A filter chip when [selected] is non-null, otherwise an action chip. */
@Composable
internal fun PennyChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    icon: ImageVector? = if (selected == true) PennyIcons.Check else null,
    trailingIcon: ImageVector? = null,
    contentDescription: String? = null,
    testTag: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val radius = pennyPressRadius(interactionSource, if (selected == true) 24.dp else 14.dp, 20.dp)
    val content = if (selected == true) colors.onPrimary else colors.onSurface
    val action =
        if (selected == null) {
            Modifier.clickable(interactionSource, ripple(), role = Role.Button, onClick = onClick)
        } else {
            Modifier.selectable(selected, interactionSource, ripple(), role = Role.Checkbox, onClick = onClick)
        }
    Row(
        modifier =
            modifier
                .pennyTag(testTag)
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clip(RoundedCornerShape(radius))
                .background(if (selected == true) colors.primary else colors.surfaceContainer)
                .then(action)
                .semantics { contentDescription?.let { this.contentDescription = it } }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = content)
        Text(label, Modifier.weight(1f, fill = false), color = content, style = MaterialTheme.typography.labelLarge)
        if (trailingIcon != null) Icon(trailingIcon, contentDescription = null, Modifier.size(20.dp), tint = content)
    }
}

internal enum class PennyTone { Neutral, OnTrack, Near, Over }

internal val PennyTone.icon: ImageVector
    get() =
        when (this) {
            PennyTone.Neutral -> PennyIcons.Remove
            PennyTone.OnTrack -> PennyIcons.Check
            PennyTone.Near -> PennyIcons.Warning
            PennyTone.Over -> PennyIcons.Alert
        }

/** A status stated in words with a matching icon, never by color alone. */
@Composable
internal fun PennyTag(
    text: String,
    tone: PennyTone,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    color: Color = Color.Unspecified,
    testTag: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val tint =
        if (color != Color.Unspecified) {
            color
        } else {
            when (tone) {
                PennyTone.Neutral -> colors.onSurfaceVariant
                PennyTone.OnTrack -> colors.primary
                PennyTone.Near -> colors.tertiary
                PennyTone.Over -> colors.error
            }
        }
    Row(
        modifier = modifier.pennyTag(testTag).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(tone.icon, contentDescription = null, Modifier.size(18.dp), tint = tint)
        Column {
            Text(text, color = tint, style = MaterialTheme.typography.titleSmall)
            if (supporting != null) Text(supporting, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A full-width prompt. [error] switches from the tertiary to the error palette. */
@Composable
internal fun PennyStrip(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    error: Boolean = false,
    onClick: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    testTag: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val container = if (error) colors.errorContainer else colors.tertiaryContainer
    val content = if (error) colors.onErrorContainer else colors.onTertiaryContainer
    val interactionSource = remember { MutableInteractionSource() }
    val radius = pennyPressRadius(interactionSource, 26.dp, 14.dp)
    val click =
        if (onClick == null) {
            Modifier
        } else {
            Modifier.clickable(interactionSource, ripple(), role = Role.Button, onClick = onClick)
        }
    Row(
        modifier =
            modifier
                .pennyTag(testTag)
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(radius))
                .background(container)
                .then(click)
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = content, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            if (supporting != null) Text(supporting, color = content, style = MaterialTheme.typography.bodyMedium)
        }
        if (actionLabel != null) {
            val actionSource = remember { MutableInteractionSource() }
            val actionRadius = pennyPressRadius(actionSource, 24.dp, 12.dp)
            PennyButtonContainer(
                onClick = onAction,
                container = content,
                content = container,
                shape = RoundedCornerShape(actionRadius),
                interactionSource = actionSource,
                modifier = Modifier.pennyTag(testTag?.let { "$it-action" }).heightIn(min = 48.dp),
                enabled = true,
                horizontalPadding = 20.dp,
            ) { Text(actionLabel, style = MaterialTheme.typography.labelLarge) }
        } else if (onClick != null) {
            Icon(PennyIcons.Next, contentDescription = null, tint = content)
        }
    }
}

@Composable
internal fun PennySectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    testTag: String? = null,
) {
    Row(
        modifier = modifier.pennyTag(testTag).fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        if (trailing != null) {
            Text(trailing, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
        }
        if (actionLabel != null) {
            PennyButton(actionLabel, onAction, style = PennyButtonStyle.Text, small = true, testTag = testTag?.let { "$it-action" })
        }
    }
}

/** The title row of a screen; [onBack] adds the back button of a secondary screen. */
@Composable
internal fun PennyScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backEnabled: Boolean = true,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = if (onBack == null) 16.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            PennyIconButton(PennyIcons.Back, "Back", onBack, enabled = backEnabled, testTag = "screen_back")
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = if (onBack == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Stacks rows with 3dp gaps, 24dp outer corners and the rows' own 6dp inner corners. */
@Composable
internal fun PennyGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(PennyRowOuterRadius)),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

private val PennyRowOuterRadius = 24.dp
private val PennyRowInnerRadius = 6.dp

/**
 * The shape of one grouped row. Rows inside [PennyGroup] leave [first] and [last] false;
 * lazy lists set them on the end rows of each group.
 */
@Composable
internal fun pennyRowShape(
    interactionSource: MutableInteractionSource,
    first: Boolean,
    last: Boolean,
): Shape {
    val top = pennyPressRadius(interactionSource, if (first) PennyRowOuterRadius else PennyRowInnerRadius, 22.dp)
    val bottom = pennyPressRadius(interactionSource, if (last) PennyRowOuterRadius else PennyRowInnerRadius, 22.dp)
    return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

@Composable
internal fun PennyRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    first: Boolean = false,
    last: Boolean = false,
    testTag: String? = null,
    enabled: Boolean = true,
    /** False for a lone icon, which never crowds the text. */
    stackTrailing: Boolean = pennyLargeText(),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val action =
        if (onClick == null) {
            Modifier.semantics(mergeDescendants = true) {}
        } else {
            Modifier.clickable(interactionSource, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
        }
    PennyRowLayout(
        title = title,
        supporting = supporting,
        supportingColor = supportingColor,
        leading = leading,
        trailing = trailing,
        stackTrailing = stackTrailing,
        titleColor = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.outline,
        modifier =
            modifier
                .pennyTag(testTag)
                .clip(pennyRowShape(interactionSource, first, last))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .then(action),
    )
}

@Composable
internal fun PennySwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    first: Boolean = false,
    last: Boolean = false,
    testTag: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    PennyRowLayout(
        title = title,
        supporting = supporting,
        supportingColor = MaterialTheme.colorScheme.onSurfaceVariant,
        leading = null,
        trailing = { Switch(checked = checked, onCheckedChange = null) },
        stackTrailing = false,
        titleColor = Color.Unspecified,
        modifier =
            modifier
                .pennyTag(testTag)
                .clip(pennyRowShape(interactionSource, first, last))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .toggleable(checked, interactionSource, ripple(), role = Role.Switch, onValueChange = onCheckedChange),
    )
}

@Composable
private fun PennyRowLayout(
    title: String,
    supporting: String?,
    supportingColor: Color,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    stackTrailing: Boolean,
    titleColor: Color,
    modifier: Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .padding(start = if (leading == null) 20.dp else 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, color = titleColor, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight(620))
            if (supporting != null) Text(supporting, color = supportingColor, style = MaterialTheme.typography.bodyMedium)
            if (stackTrailing) trailing?.invoke()
        }
        if (!stackTrailing) trailing?.invoke()
    }
}

internal enum class PennyBadgeTone { Standard, Review, Income }

/** The 44dp icon disc that leads a row; decorative, the row text names it. */
@Composable
internal fun PennyIconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tone: PennyBadgeTone = PennyBadgeTone.Standard,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) =
        when (tone) {
            PennyBadgeTone.Standard -> colors.secondaryContainer to colors.onSecondaryContainer
            PennyBadgeTone.Review -> colors.tertiaryContainer to colors.onTertiaryContainer
            PennyBadgeTone.Income -> colors.primaryContainer to colors.onPrimaryContainer
        }
    Box(
        modifier =
            modifier
                .size(44.dp)
                .background(container, if (tone == PennyBadgeTone.Review) RoundedCornerShape(15.dp) else CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(22.dp), tint = content)
    }
}

@Composable
internal fun PennyEmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.pennyTag(testTag).fillMaxWidth().padding(horizontal = 16.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .padding(bottom = 8.dp)
                    .size(72.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = body,
            modifier = Modifier.widthIn(max = 280.dp).padding(bottom = 12.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        action?.invoke()
    }
}

private val LocalSheetEntry = staticCompositionLocalOf<() -> Float> { { 1f } }

/**
 * Slides content in with its full-screen sheet. Leave it off a number pad: a key that moves away under a finger cancels the press.
 */
@Composable
internal fun Modifier.pennySheetRise(): Modifier {
    val entry = LocalSheetEntry.current
    return clipToBounds().graphicsLayer { translationY = size.height * 0.6f * (1f - entry()) }
}

/** An edge-to-edge dialog for the editor; back and [onDismiss] are the only ways out. */
@Composable
internal fun PennyFullScreenSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "full_screen_sheet",
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        PennySystemBarAppearance(darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f)
        val reducedMotion = rememberPennyReducedMotion()
        val spec = pennyMotionSpec<Float>()
        var entered by rememberSaveable { mutableStateOf(reducedMotion) }
        val entry = remember { Animatable(if (entered) 1f else 0f) }
        LaunchedEffect(Unit) {
            entered = true
            entry.animateTo(1f, spec)
        }
        Surface(modifier.pennyTag(testTag).fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            CompositionLocalProvider(LocalSheetEntry provides { entry.value }) {
                Column(
                    Modifier
                        .graphicsLayer { alpha = (0.4f + 0.6f * entry.value).coerceAtMost(1f) }
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp),
                    content = content,
                )
            }
        }
    }
}

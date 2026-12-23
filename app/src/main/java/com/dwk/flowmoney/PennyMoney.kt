package com.dwk.flowmoney

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.sin

/**
 * A hero figure with smaller cents. It shrinks to the available width, so it is never cut off;
 * [maxSize] grows with the font scale up to 1.3x.
 */
@Composable
internal fun PennyBigAmount(
    cents: Long,
    modifier: Modifier = Modifier,
    maxSize: Dp = 104.dp,
    showCents: Boolean = true,
    color: Color = LocalContentColor.current,
    contentDescription: String = MoneyFormatter.formatUsd(cents),
    testTag: String? = null,
) {
    val formatted = MoneyFormatter.formatUsd(cents)
    val text =
        buildAnnotatedString {
            append(formatted.substringBefore('.'))
            if (showCents) {
                withStyle(SpanStyle(fontSize = 0.42.em, fontWeight = FontWeight(650))) {
                    append(".")
                    append(formatted.substringAfter('.'))
                }
            }
        }
    AutoFitFigure(
        text = text,
        maxSize = maxSize,
        color = color,
        modifier =
            modifier.clearAndSetSemantics {
                this.contentDescription = contentDescription
                testTag?.let { this.testTag = it }
            },
    )
}

@Composable
private fun AutoFitFigure(
    text: AnnotatedString,
    maxSize: Dp,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val scaledMax = maxSize * density.fontScale.coerceAtMost(1.3f)
    BasicText(
        text = text,
        modifier = modifier,
        style =
            TextStyle(
                color = color,
                fontFamily = PennyDisplayFontFamily,
                fontWeight = FontWeight(760),
                letterSpacing = (-0.018).em,
            ),
        maxLines = 1,
        softWrap = false,
        autoSize =
            with(density) {
                TextAutoSize.StepBased(minFontSize = 16.dp.toSp(), maxFontSize = scaledMax.toSp(), stepSize = 1.sp)
            },
    )
}

/** What has been typed on the number pad. [fresh] means the next digit replaces the value. */
internal data class PennyAmountEntry(
    val text: String = "",
    val fresh: Boolean = false,
) {
    val cents: Long
        get() {
            val whole = text.substringBefore('.').toLongOrNull() ?: 0L
            val fraction = text.substringAfter('.', "").padEnd(2, '0').take(2).toLong()
            return whole * 100 + fraction
        }
}

internal sealed interface PennyKey {
    data class Digit(val value: Int) : PennyKey

    data object Decimal : PennyKey

    data object Delete : PennyKey
}

private const val MaxWholeDigits = 7
private const val MaxSteppedCents = 999_999_900L

internal fun PennyAmountEntry.press(key: PennyKey): PennyAmountEntry {
    if (key == PennyKey.Delete) return PennyAmountEntry(text.dropLast(1))
    val current = if (fresh) "" else text
    val next =
        when (key) {
            PennyKey.Decimal -> if ('.' in current) current else current.ifEmpty { "0" } + "."
            is PennyKey.Digit ->
                when {
                    '.' in current -> if (current.substringAfter('.').length < 2) current + key.value else current
                    current == "0" -> key.value.toString()
                    current.length < MaxWholeDigits -> current + key.value
                    else -> current
                }
            PennyKey.Delete -> current
        }
    return PennyAmountEntry(next)
}

/** An entry pre-filled with [cents]; zero is blank. */
internal fun pennyAmountEntry(cents: Long): PennyAmountEntry {
    val text =
        when {
            cents <= 0 -> ""
            cents % 100 == 0L -> (cents / 100).toString()
            else -> "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
        }
    return PennyAmountEntry(text, fresh = true)
}

internal fun PennyAmountEntry.step(deltaCents: Long): PennyAmountEntry =
    pennyAmountEntry((cents + deltaCents).coerceIn(0, MaxSteppedCents))

/** The amount exactly as typed, including a trailing decimal point. */
@Composable
internal fun PennyAmountDisplay(
    entry: PennyAmountEntry,
    modifier: Modifier = Modifier,
    maxSize: Dp = 88.dp,
    testTag: String = "amount_display",
) {
    val whole = MoneyFormatter.formatUsd(entry.cents).substringBefore('.')
    val typed = if ('.' in entry.text) "$whole.${entry.text.substringAfter('.')}" else whole
    Box(
        modifier =
            modifier.fillMaxWidth().clearAndSetSemantics {
                contentDescription = "Amount ${MoneyFormatter.formatUsd(entry.cents)}"
                liveRegion = LiveRegionMode.Polite
                this.testTag = testTag
            },
        contentAlignment = Alignment.Center,
    ) {
        AutoFitFigure(
            text = AnnotatedString(typed),
            maxSize = maxSize,
            color = if (entry.cents == 0L) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
        )
    }
}

private val PadRows =
    listOf(
        listOf(PennyKey.Digit(1), PennyKey.Digit(2), PennyKey.Digit(3)),
        listOf(PennyKey.Digit(4), PennyKey.Digit(5), PennyKey.Digit(6)),
        listOf(PennyKey.Digit(7), PennyKey.Digit(8), PennyKey.Digit(9)),
        listOf(PennyKey.Decimal, PennyKey.Digit(0), PennyKey.Delete),
    )

/** Keys are tagged `<testTag>-0` to `-9`, `-dot` and `-back`, unless [keyTag] names them. */
@Composable
internal fun PennyNumberPad(
    onKey: (PennyKey) -> Unit,
    modifier: Modifier = Modifier,
    keyHeight: Dp = 58.dp,
    testTag: String = "key",
    keyTag: (String) -> String = { "$testTag-$it" },
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PadRows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { key -> PadKey(key, onKey, keyHeight, keyTag, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PadKey(
    key: PennyKey,
    onKey: (PennyKey) -> Unit,
    height: Dp,
    keyTag: (String) -> String,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val radius = pennyPressRadius(interactionSource, height / 2, 14.dp)
    val content = if (isPressed) colors.onPrimaryContainer else colors.onSurface
    val (suffix, description) =
        when (key) {
            is PennyKey.Digit -> key.value.toString() to null
            PennyKey.Decimal -> "dot" to "Decimal point"
            PennyKey.Delete -> "back" to "Delete digit"
        }
    Box(
        modifier =
            modifier
                .pennyTag(keyTag(suffix))
                .heightIn(min = height)
                .clip(RoundedCornerShape(radius))
                .background(if (isPressed) colors.primaryContainer else colors.surfaceContainerLow)
                .clickable(interactionSource, ripple(), role = Role.Button) { onKey(key) }
                .semantics { description?.let { contentDescription = it } },
        contentAlignment = Alignment.Center,
    ) {
        if (key == PennyKey.Delete) {
            Icon(PennyIcons.Backspace, contentDescription = null, tint = content)
        } else {
            Text(
                text = if (key is PennyKey.Digit) suffix else ".",
                color = content,
                style = MaterialTheme.typography.headlineSmall,
                fontSize = 26.sp,
                fontWeight = FontWeight(550),
            )
        }
    }
}

/** The month's progress as a wave that flattens once the budget is used up. */
@Composable
internal fun PennyWavyProgress(
    progress: Float,
    contentDescription: String,
    modifier: Modifier = Modifier,
    over: Boolean = false,
    testTag: String? = null,
) {
    val fraction = progress.coerceIn(0f, 1f)
    val wave = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = LocalContentColor.current.copy(alpha = 0.22f)
    val reducedMotion = rememberPennyReducedMotion()
    val sweep = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val spec = pennyMotionSpec<Float>()
    LaunchedEffect(Unit) { sweep.animateTo(1f, spec) }
    Canvas(
        modifier.pennyTag(testTag).fillMaxWidth().height(20.dp).semantics {
            this.contentDescription = contentDescription
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        },
    ) {
        val unit = 1.dp.toPx()
        val width = size.width / unit
        val end = if (fraction > 0f) maxOf(4f, (width - 8f) * fraction + 4f) else -11f
        val amplitude = if (fraction >= 1f) 0f else 4f
        fun height(x: Float) = (10f + amplitude * sin((x - 4f) / 6.4f)) * unit
        val stroke = Stroke(8 * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (end + 16f < width - 4f) {
            drawLine(track, Offset((end + 15f) * unit, 10 * unit), Offset((width - 4f) * unit, 10 * unit), 8 * unit, StrokeCap.Round)
        }
        if (fraction > 0f) {
            val path = Path().apply { moveTo(4 * unit, 10 * unit) }
            var x = 6f
            while (x <= end) {
                path.lineTo(x * unit, height(x))
                x += 2f
            }
            if (end > 4f) path.lineTo(end * unit, height(end))
            clipRect(left = -20 * unit, top = -20 * unit, right = size.width * sweep.value + 4 * unit, bottom = size.height + 20 * unit) {
                drawPath(path, wave, style = stroke)
            }
        }
    }
}

/**
 * A budget line whose container is its progress bar. [prominent] is the overall budget card.
 * [first] and [last] follow [pennyRowShape].
 */
@Composable
internal fun PennyBudgetBar(
    title: String,
    amount: String,
    amountSupporting: String,
    status: String,
    tone: PennyTone,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    prominent: Boolean = false,
    first: Boolean = false,
    last: Boolean = false,
    testTag: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fill =
        when {
            tone == PennyTone.Over -> colors.errorContainer
            tone == PennyTone.Near -> colors.tertiaryContainer
            prominent && tone == PennyTone.OnTrack -> colors.primaryContainer
            else -> colors.secondaryContainer
        }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val fraction by animateFloatAsState(if (shown) progress.coerceIn(0f, 1f) else 0f, pennyMotionSpec(), label = "budget")
    val interactionSource = remember { MutableInteractionSource() }
    val prominentRadius = pennyPressRadius(interactionSource, 36.dp, 22.dp)
    val shape =
        if (prominent) RoundedCornerShape(prominentRadius) else pennyRowShape(interactionSource, first, last)
    val stacked = pennyLargeText()
    Row(
        modifier =
            modifier
                .pennyTag(testTag)
                .fillMaxWidth()
                .heightIn(min = if (prominent) 112.dp else 72.dp)
                .clip(shape)
                .background(if (prominent) colors.surfaceContainer else colors.surfaceContainerLow)
                .drawBehind {
                    val width = size.width * fraction.coerceIn(0f, 1f)
                    val corner = if (tone == PennyTone.Over) CornerRadius.Zero else CornerRadius(14.dp.toPx())
                    val rect = Rect(Offset.Zero, Size(width, size.height))
                    drawPath(Path().apply { addRoundRect(RoundRect(rect, topRight = corner, bottomRight = corner)) }, fill)
                }.clickable(interactionSource, ripple(), role = Role.Button, onClick = onClick)
                .semantics { stateDescription = status }
                .padding(
                    start = if (prominent) 24.dp else 18.dp,
                    end = if (prominent) 24.dp else 20.dp,
                    top = if (prominent) 16.dp else 10.dp,
                    bottom = if (prominent) 16.dp else 10.dp,
                ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, Modifier.padding(horizontal = 2.dp).size(24.dp))
        Column(Modifier.weight(1f)) {
            if (prominent) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    amount,
                    style = MaterialTheme.typography.run { if (amount.length > 14) titleLarge else headlineMedium },
                    fontWeight = FontWeight(740),
                )
                Text(amountSupporting, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight(650))
            }
            if (!prominent || stacked) PennyTag(status, tone, Modifier.clearAndSetSemantics {}, color = colors.onSurface)
            if (!prominent && stacked) BudgetFigures(amount, amountSupporting, TextAlign.Start)
        }
        if (!stacked) {
            if (prominent) {
                PennyTag(status, tone, Modifier.clearAndSetSemantics {}, color = colors.onSurface)
            } else {
                BudgetFigures(amount, amountSupporting, TextAlign.End)
            }
        }
    }
}

@Composable
private fun BudgetFigures(
    amount: String,
    supporting: String,
    align: TextAlign,
) {
    Column(horizontalAlignment = if (align == TextAlign.End) Alignment.End else Alignment.Start) {
        Text(amount, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, textAlign = align)
        Text(supporting, style = MaterialTheme.typography.bodyMedium, textAlign = align)
    }
}

/** A category's share of spending; decorative, the row states the percentage. */
@Composable
internal fun PennyShareBar(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(3.dp)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)),
        )
    }
}

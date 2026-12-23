package com.dwk.flowmoney

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val SealLobes = 9
private const val SealDepth = 0.07f
private const val SealSegments = 180

/** The scalloped completion mark; decorative, the screen's heading announces completion. */
@Composable
internal fun PennyCompletionSeal(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val reducedMotion = rememberPennyReducedMotion()
    val entrance = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val spec = pennyMotionSpec<Float>()
    LaunchedEffect(Unit) { entrance.animateTo(1f, spec) }
    Box(modifier.size(176.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.size(176.dp).graphicsLayer {
                scaleX = 0.3f + 0.7f * entrance.value
                scaleY = scaleX
                rotationZ = -120f * (1f - entrance.value)
            },
        ) {
            val radius = size.minDimension / 2
            val path = Path()
            for (step in 0..SealSegments) {
                val angle = (step * 2 * PI / SealSegments).toFloat()
                val reach = radius * (1 - SealDepth + SealDepth * cos(SealLobes * angle))
                val x = radius + reach * cos(angle)
                val y = radius + reach * sin(angle)
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color)
        }
        Icon(PennyIcons.Check, contentDescription = null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

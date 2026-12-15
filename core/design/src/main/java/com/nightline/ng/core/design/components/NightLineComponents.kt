package com.nightline.ng.core.design.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.theme.LocalReducedMotion
import com.nightline.ng.core.design.theme.LocalStatusColors
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import kotlin.math.max

enum class LinkButtonState { OFF, CONNECTING, ON, ERROR }

@Composable
fun NLCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
    val cardModifier = if (LocalReducedMotion.current) modifier else modifier.animateContentSize(tween(NL.animState))
    val shape = RoundedCornerShape(NL.cardRadius)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = cardModifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            border = border,
            tonalElevation = 0.dp
        ) {
            NLCardInner(title, subtitle, content)
        }
    } else {
        Surface(
            modifier = cardModifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            border = border,
            tonalElevation = 0.dp
        ) {
            NLCardInner(title, subtitle, content)
        }
    }
}

@Composable
private fun NLCardInner(
    title: String?,
    subtitle: String?,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.padding(NL.space16)) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(NL.space12))
        }
        content()
    }
}

@Composable
fun PingChip(
    ms: Int?,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val st = LocalStatusColors.current
    val (label, color) = when {
        ms == null -> "—" to cs.onSurfaceVariant
        ms < 0 -> "Err" to cs.error
        ms < 100 -> "$ms ms" to st.success
        ms <= 250 -> "$ms ms" to st.warning
        else -> "$ms ms" to cs.error
    }
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = label,
            style = MonoStyle,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
fun TrafficGraph(
    downSamples: List<Long>,
    upSamples: List<Long>,
    currentDownBps: Long,
    currentUpBps: Long,
    modifier: Modifier = Modifier
) {
    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.secondary
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = .10f)
    val linePath = remember { Path() }
    val upPath = remember { Path() }
    val fillPath = remember { Path() }
    val reducedMotion = LocalReducedMotion.current
    val targetMax = max(downSamples.maxOrNull() ?: 1L, upSamples.maxOrNull() ?: 1L)
        .coerceAtLeast(1024L).toFloat()
    val animatedMax by animateFloatAsState(
        targetValue = targetMax,
        animationSpec = if (reducedMotion) tween(0) else tween(450),
        label = "trafficScale"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("↓ ${formatSpeed(currentDownBps)}", style = MonoSmallStyle, color = downColor)
            Text("↑ ${formatSpeed(currentUpBps)}", style = MonoSmallStyle, color = upColor)
        }
        Spacer(modifier = Modifier.height(NL.space8))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(NL.graphHeight)
        ) {
            if (downSamples.size < 2) return@Canvas
            // New peaks must fit, even on the first frame of a scale change.
            val maxVal = max(animatedMax, targetMax)
            val stepX = size.width / (downSamples.size - 1)
            val padY = 4.dp.toPx()
            val usableH = size.height - padY * 2

            for (i in 0..3) {
                val y = padY + usableH * i / 3
                drawLine(grid, Offset(0f,y), Offset(size.width,y), .7.dp.toPx())
            }
            fun trace(path: Path, data: List<Long>, step: Float): Offset {
                path.reset()
                var end = Offset.Zero
                data.forEachIndexed { idx, value ->
                    val x = idx * step
                    val y = size.height - padY - (value / maxVal).coerceIn(0f,1f) * usableH
                    if (idx == 0) path.moveTo(x,y) else {
                        val mid = x - step / 2f
                        path.cubicTo(mid,end.y,mid,y,x,y)
                    }
                    end = Offset(x,y)
                }
                return end
            }
            val latest = trace(linePath, downSamples, stepX)
            fillPath.reset()
            fillPath.addPath(linePath)
            fillPath.lineTo(size.width, size.height)
            fillPath.lineTo(0f, size.height)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(listOf(downColor.copy(alpha = 0.30f), downColor.copy(alpha = 0f)))
            )
            drawPath(
                path = linePath,
                color = downColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawCircle(downColor, 2.8.dp.toPx(), latest.copy(x = latest.x - 2.dp.toPx()))
            if (upSamples.size >= 2) {
                val upEnd = trace(upPath, upSamples, size.width / (upSamples.size - 1))
                drawCircle(upColor, 2.8.dp.toPx(), upEnd.copy(x = upEnd.x - 2.dp.toPx()))
                drawPath(
                    path = upPath,
                    color = upColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.2f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

fun formatSpeed(bps: Long): String = "${formatBytes(bps)}/s"

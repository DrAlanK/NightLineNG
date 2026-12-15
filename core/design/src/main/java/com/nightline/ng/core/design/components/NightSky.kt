package com.nightline.ng.core.design.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlin.math.*
import com.nightline.ng.core.design.theme.*

/** Draw at viewport size. Idle scenes do not schedule frames, and motion
 * reads happen in draw scope so the text and list do not recompose per frame. */
@Composable
fun NightSky(
    state: LinkButtonState,
    action: String,
    reducedMotion: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val style = LocalNightStyle.current
    val ink = when (style) {
        AppThemeStyle.FRONTIER_DUSK -> Color(0xff240e12)
        AppThemeStyle.NEON_COAST -> Color(0xff180d38)
        AppThemeStyle.NIGHTLINE_PANEL -> Color(0xff28251e)
        AppThemeStyle.MIDNIGHT_EMERALD -> Color(0xff051f1b)
        AppThemeStyle.NIGHTLINE_VINTAGE -> Color(0xff20231c)
        else -> Color(0xff071729)
    }
    val paper = style == AppThemeStyle.NIGHTLINE_PANEL
    val accent = if (paper) Color(0xffffdc9d) else MaterialTheme.colorScheme.primary
    val beam = if (paper) Color(0xffb7f4ca) else MaterialTheme.colorScheme.secondary
    val active = state == LinkButtonState.ON
    val busy = state == LinkButtonState.CONNECTING
    val tint by animateColorAsState(
        when (state) {
            LinkButtonState.OFF -> if (style == AppThemeStyle.CALM_DEFAULT) beam else accent
            LinkButtonState.CONNECTING -> Color(0xffffd995)
            LinkButtonState.ON -> if (style == AppThemeStyle.NEON_COAST) beam else if (paper) beam else LocalStatusColors.current.success
            LinkButtonState.ERROR -> Color(0xffff9eaa)
        }, tween(if (reducedMotion) 0 else 480), label = "skyLight"
    )
    val rotation = if (busy && !reducedMotion) {
        rememberInfiniteTransition(label = "orbit").animateFloat(
            0f, 360f, infiniteRepeatable(tween(2100, easing = LinearEasing)), label = "star"
        )
    } else null
    val reveal = animateFloatAsState(if (active) 1f else 0f,
        tween(if (reducedMotion) 0 else 850), label = "horizon")
    val height by animateDpAsState(if (active) 204.dp else 266.dp,
        tween(if (reducedMotion) 0 else 400), label = "skyHeight")
    val stars = remember {
        val rng = kotlin.random.Random(17)
        List(54) { Triple(rng.nextFloat(), rng.nextFloat() * .69f, rng.nextFloat()) }
    }
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(28.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val origin = Offset(w / 2, h / 2 - 17.dp.toPx())
            val sunlight = reveal.value
            when (style) {
                AppThemeStyle.FRONTIER_DUSK -> frontier(sunlight)
                AppThemeStyle.NEON_COAST -> neonCoast(sunlight)
                else -> {
                    drawRect(Brush.verticalGradient(
                        listOf(ink, lerp(ink,beam,.18f), lerp(ink,accent,.62f))))
                    drawRect(Brush.radialGradient(listOf(tint.copy(alpha = .52f + sunlight * .3f),
                        Color.Transparent), Offset(w * .5f, h * .77f), w * .73f))
                    val aurora = Path().apply {
                        moveTo(0f, h*.1f)
                        cubicTo(.22f*w, h*(.05f+sunlight*.08f), w*.71f, .83f*h, w, .06f*h)
                        lineTo(w,.24f*h)
                        cubicTo(.74f*w,h*.75f,.28f*w,.24f*h,0f,h*.15f)
                        close()
                    }
                    drawPath(aurora,Brush.verticalGradient(listOf(Color.Transparent, accent.copy(.27f),Color.Transparent),
                        endY = h*.52f))
                    for ((x, y, k) in stars) {
                        val p = Offset(x * w, y * h)
                        drawCircle(Color.White.copy(alpha = .33f + .55f * k), (.45f + k * .7f).dp.toPx(), p)
                        if (k > .935f) {
                            val d = 3.6.dp.toPx()
                            drawLine(Color.White, p - Offset(0f, d), p + Offset(0f, d), .8.dp.toPx())
                            drawLine(Color.White, p - Offset(d, 0f), p + Offset(d, 0f), .8.dp.toPx())
                        }
                    }
                    // A band of northern lights rising behind the ridge on connect.
                    for (i in 0..13) {
                        val offset = i * .011f
                        val y = h * (.61f - sunlight * .17f - offset)
                        val curve = Path().apply {
                            moveTo(0f, y - .18f * h)
                            cubicTo(.37f * w, y + .31f * h, .6f * w, y - .43f * h, w, y + .03f * h)
                        }
                        drawPath(curve, tint.copy(alpha = (.14f + .19f * sunlight) * (1f - i / 14f)),
                            style = Stroke(width = 1.dp.toPx()))
                    }
                    fun ridge(color: Color, vararg points: Float) {
                        val shape = Path().apply {
                            moveTo(0f, h)
                            for (i in points.indices step 2) lineTo(points[i] * w, points[i + 1] * h)
                            lineTo(w, h)
                            close()
                        }
                        drawPath(shape, color)
                    }
                    ridge(lerp(ink,beam,.30f), 0f,.58f, .12f,.50f, .26f,.66f, .34f,.60f, .56f,.77f,
                        .75f,.62f, .82f,.65f, .93f,.47f, 1f,.54f)
                    ridge(lerp(ink,beam,.15f), 0f,.52f, .07f,.62f, .12f,.57f, .25f,.73f, .35f,.70f,
                        .52f,.83f, .70f,.72f, .74f,.74f, .84f,.61f, .90f,.68f, 1f,.55f)
                    ridge(lerp(ink,beam,.035f), 0f,.62f, .15f,.76f, .21f,.73f, .37f,.82f, .62f,.82f,
                        .78f,.74f, .84f,.76f, .94f,.64f, 1f,.61f)
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, ink),
                        startY = .65f * h, endY = h))
                }
            }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, ink),
                startY = .73f * h, endY = .92f*h))
            val r = min(h * .327f, w * .44f)
            drawCircle(ink.copy(.36f), r, origin)
            drawCircle(tint.copy(.14f), r * .89f, origin)
            drawCircle(tint.copy(.42f), r * .89f, origin, style = Stroke(1.dp.toPx()))
            drawCircle(tint.copy(.25f), r, origin, style = Stroke(1.dp.toPx()))
            val angle = (rotation?.value ?: -52f) - if (busy) 90f else sunlight * 65f
            drawArc(tint, angle - 62, 62f, false, origin - Offset(r, r), Size(2*r, 2*r),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            val rad = angle * PI / 180
            val star = origin + Offset(cos(rad).toFloat(), sin(rad).toFloat()) * r
            drawCircle(tint.copy(.30f), 8.dp.toPx(), star)
            drawCircle(Color.White, 3.dp.toPx(), star)
        }
        Surface(
            onClick = onClick, enabled = enabled, shape = CircleShape, color = Color.Transparent,
            modifier = Modifier.offset(y = (-17).dp).size(height * .497f)
                .semantics { contentDescription = action; role = Role.Button }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize()) {
                    drawCircle(Brush.linearGradient(
                        if (active) listOf(lerp(tint,Color.White,.64f), tint, lerp(tint,ink,.2f))
                        else listOf(lerp(ink,tint,.24f), lerp(ink,tint,.055f),ink)
                    ))
                    drawCircle(tint.copy(.85f), size.minDimension / 2 - 1.dp.toPx(),
                        style = Stroke(1.6.dp.toPx()))
                }
                Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(height * .218f),
                    tint = if (active) ink else tint)
            }
        }
        Text(action, color = Color.White, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 15.dp)
                .clearAndSetSemantics { })
    }
}

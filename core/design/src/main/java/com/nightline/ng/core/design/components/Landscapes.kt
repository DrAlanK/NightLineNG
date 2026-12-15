package com.nightline.ng.core.design.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.min

// Resolution-independent silhouettes. All geometry is relative to the card.
private fun DrawScope.shape(ink: Color, vararg points: Float) {
    val p = Path()
    p.moveTo(size.width * points[0], size.height * points[1])
    for (i in 2 until points.size step 2) p.lineTo(size.width * points[i], size.height * points[i+1])
    p.close()
    drawPath(p, ink)
}

internal fun DrawScope.frontier(light: Float) {
    val w = size.width
    val h = size.height
    val near = Color(0xff230e12)
    val dark = Color(0xff170d10)
    drawRect(Brush.verticalGradient(0f to Color(0xff760e20), .27f to Color(0xffe23420),
        .60f to Color(0xffff932e), .8f to Color(0xfff5b759), 1f to near))
    val sun = Offset(w * .792f, h * (.368f - .06f * light))
    drawCircle(Brush.radialGradient(listOf(Color(0xffffd866), Color.Transparent), sun, .39f*h), .39f*h, sun)
    drawCircle(Color(0xffffda82), .122f*h, sun)
    repeat(20) { i ->
        val x = (i * .379f % 1f)
        val y = (.055f + (i * .137f % .43f))
        shape(Color(0x31ffce77), x-.20f,y, x,y-.006f, x+.073f,y-.003f, x+.09f,y+.003f, x-.07f,y+.006f)
    }
    shape(Color(0xffab3420), 0f,1f, 0f,.39f, .26f,.48f, .45f,.70f, .65f,.57f, .74f,.55f, .76f,.5f,
        .77f,.39f, .81f,.393f, .82f,.51f, .885f,.57f, .9f,.5f, 1f,.49f, 1f,1f)
    shape(Color(0xff61171b), 0f,1f, 0f,.38f, .08f,.345f, .094f,.206f, .115f,.19f,
        .164f,.194f, .17f,.31f, .184f,.305f, .189f,.26f, .201f,.254f, .215f,.415f,
        .23f,.425f, .26f,.51f, .42f,.63f, .55f,.71f, .77f,.66f, .88f,.58f, .932f,.44f, 1f,.36f, 1f,1f)
    shape(Color(0xff91271a), .16f,.197f, .163f,.43f, .19f,.46f, .177f,.31f, .17f,.31f)
    shape(near, 0f,1f, 0f,.53f, .115f,.56f, .155f,.61f, .203f,.59f, .24f,.63f,
        .36f,.73f, .59f,.755f, .68f,.72f, .86f,.68f, 1f,.60f, 1f,1f)
    fun cactus(x: Float, y: Float, s: Float) {
        val a = w*x
        val b = h*y
        val t = h*s
        drawLine(dark, Offset(a,b),Offset(a,b-t),t*.095f, StrokeCap.Round)
        for (side in listOf(-1f,1f)) {
            val top = b - (if (side > 0) .84f else .70f)*t
            val arm = Path().apply {
                moveTo(a,top+t*.29f)
                quadraticTo(a+side*.205f*t,top+t*.3f,a+side*.205f*t,top+t*.18f)
                lineTo(a+side*.205f*t,top)
            }
            drawPath(arm,dark, style = Stroke(t*.073f, cap = StrokeCap.Round))
        }
    }
    cactus(.884f,.773f,.345f)
    cactus(.810f,.807f,.202f)
    cactus(.105f,.735f,.174f)
    shape(dark, 0f,.62f, .12f,.66f, .21f,.71f, .29f,.755f, .56f,.83f, .74f,.79f, .9f,.72f,
        1f,.66f, 1f,1f, 0f,1f)
    for (i in 0..2) {
        val x = w*(.674f+i*.044f)
        val y = h*(.16f + (i%2)*.033f-i*.016f)
        val span = h * (.022f+i*.006f)
        drawPath(Path().apply {
            moveTo(x-span,y)
            quadraticTo(x-span*.25f,y,x,y+span*.48f)
            quadraticTo(x+span*.6f,y-span*.26f,x+span,y-span*.24f)
            quadraticTo(x+span*.5f,y,x,y+span*.8f)
            close()
        }, near)
    }
}

internal fun DrawScope.neonCoast(light: Float) {
    val w = size.width
    val h = size.height
    val ink = Color(0xff160d30)
    drawRect(Brush.verticalGradient(0f to Color(0xff35207c), .29f to Color(0xffbc4cb5),
        .51f to Color(0xffff7c94), .65f to Color(0xffffc47f), 1f to ink))
    val sun = Offset(w*.763f,h*(.433f-.06f*light))
    val radius = min(w*.135f,h*.168f)
    drawCircle(Brush.radialGradient(listOf(Color(0xffffd071),Color.Transparent),sun,radius*2.2f),radius*2.2f,sun)
    drawCircle(Brush.verticalGradient(listOf(Color(0xffffeea7),Color(0xffffa26c)),
        sun.y-radius,sun.y+radius),radius,sun)
    for (i in 0..5) {
        val d = (-.18f + .20f*i)
        val half = kotlin.math.sqrt(1f-d*d)*radius
        val pos = sun+Offset(0f,d*radius)
        drawLine(Color(0xfffd839e), pos-Offset(half,0f),pos+Offset(half,0f),(.015f+.012f*i)*radius)
    }
    val water = h*.675f
    for (i in 0 until 34) {
        val x = i*w/34
        val high = (.038f + ((i*17)%13)*.009f + (if (i%7==0) .106f else 0f))*h
        val fill = if (i%2==0) Color(0xff742d7c) else Color(0xff532064)
        drawRect(fill,Offset(x, water-high),Size(w*.03f,high+1f))
        if (i%3==0) drawLine(Color(0xffffb687), Offset(x,water-high), Offset(x,water), w*.003f)
        if (i%7==0) drawLine(fill,Offset(x+.014f*w,water-high),Offset(x+.014f*w,water-high-h*.05f),w*.003f)
        for (j in 1..4) if ((i+j)%3==0 && high > j*h*.021f) {
            val p=Offset(x+w*.011f,water-high+j*h*.021f)
            drawLine(Color(0xffff9eb1),p,p+Offset(w*.012f,0f),h*.005f)
        }
    }
    drawRect(Brush.verticalGradient(listOf(Color(0xffa34a95),Color(0xff343077),ink),
        water,h),Offset(0f,water),Size(w,h-water))
    for (i in 0..19) {
        val p=Offset(w*(.71f+(i%3)*.027f),water+h*(.013f+i*.0085f))
        drawLine(Color(0xa6ffa58a),p,p+Offset((.113f-i*.004f)*w,0f),h*.004f)
    }
    fun palm(x: Float, y: Float, scale: Float, mirror: Float) {
        val top = Offset(w*x,h*y)
        val trunk = scale*h
        val foot = top+Offset(-.16f*trunk*mirror, trunk)
        val p = Path().apply {
            moveTo(foot.x-.038f*trunk,foot.y)
            quadraticTo(foot.x-.033f*trunk,top.y+.42f*trunk,top.x-trunk*.011f,top.y)
            lineTo(top.x+trunk*.011f,top.y)
            quadraticTo(foot.x+.03f*trunk,top.y+.55f*trunk,foot.x+.038f*trunk,foot.y)
            close()
        }
        drawPath(p,ink)
        for (angle in listOf(-55f,-16f,15f,48f,103f,149f,178f,214f,249f)) {
            val length=trunk*(if (angle > 190f || angle == -55f) .21f else .31f)
            rotate(angle,top) {
                val a=top.x
                val b=top.y
                drawPath(Path().apply {
                    moveTo(a,b)
                    cubicTo(a+length*.34f,b-.32f*length,a+length*.77f,b-.21f*length,a+length,b+.19f*length)
                    for (i in 9 downTo 1) {
                        val t = i*.095f
                        val yy=b+length*(.62f*t*t-.43f*t+.045f)
                        lineTo(a+t*length,yy)
                        lineTo(a+length*(t-.054f),yy-.085f*length)
                    }
                    close()
                },ink)
            }
        }
    }
    palm(.18f,.226f,.65f,1f)
    palm(.053f,.408f,.49f,1f)
    palm(.922f,.333f,.58f,-1f)
    shape(ink,0f,.754f, .18f,.797f,.42f,.845f,.64f,.858f,.92f,.794f,1f,.76f,1f,1f,0f,1f)
}

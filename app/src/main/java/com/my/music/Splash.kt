package com.my.music

import android.media.MediaPlayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val GoldA = Color(0xFFFFF1C2)
private val GoldB = Color(0xFFE8C46A)
private val GoldC = Color(0xFF8A6420)

private fun mix(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

// A point along the triangle outline, s from 0 to 1 (unit square)
private fun triangleAt(s: Float): Offset {
    val a = Offset(.5f, .22f)
    val b = Offset(.8f, .78f)
    val c = Offset(.2f, .78f)
    val seg = (s * 3f) % 3f
    return when {
        seg < 1f -> mix(a, b, seg)
        seg < 2f -> mix(b, c, seg - 1f)
        else -> mix(c, a, seg - 2f)
    }
}

private fun smooth(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

// 1.8 second start animation with a wind sound: the triangle zooms in,
// turns into a gold circle, a ring pulses out, a timeline opens, then the app appears
@Composable
fun Splash(onDone: () -> Unit) {
    val context = LocalContext.current
    val wind: MediaPlayer? = remember { MediaPlayer.create(context, R.raw.wind) }
    DisposableEffect(Unit) { onDispose { wind?.release() } }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        wind?.setVolume(.7f, .7f)
        wind?.start()
        progress.animateTo(1f, tween(1500, easing = LinearEasing))
        onDone()
    }
    val p = progress.value
    val zoom = .6f + .4f * smooth(p / .25f)
    val morph = smooth((p - .2f) / .35f)
    val ring = smooth((p - .45f) / .45f)
    val timeline = smooth((p - .6f) / .3f)
    val fade = 1f - smooth((p - .9f) / .1f)

    Canvas(Modifier.fillMaxSize().background(Color(0xFF0B0B10)).alpha(fade)) {
        val cx = size.width / 2
        val cy = size.height / 2
        val s = min(size.width, size.height) * .7f * zoom
        val path = Path()
        val n = 120
        for (i in 0 until n) {
            val tri = triangleAt(i.toFloat() / n)
            val ang = (2 * PI * i / n - PI / 2).toFloat()
            val circ = Offset(.5f + .2f * cos(ang), .5f + .2f * sin(ang))
            val q = mix(tri, circ, morph)
            val x = cx + (q.x - .5f) * s
            val y = cy + (q.y - .5f) * s
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, Brush.linearGradient(listOf(GoldA, GoldB, GoldC), Offset(cx, cy - s / 2), Offset(cx, cy + s / 2)),
            style = Stroke(width = 6.dp.toPx(), join = StrokeJoin.Round))
        if (morph > .2f) {
            drawCircle(Brush.radialGradient(listOf(GoldA, GoldB, GoldC), Offset(cx - s * .05f, cy - s * .05f), s * .2f),
                radius = s * .2f * morph, center = Offset(cx, cy), alpha = morph)
        }
        if (ring > 0f && ring < 1f) {
            drawCircle(GoldB, radius = s * (.2f + .3f * ring), center = Offset(cx, cy),
                alpha = (1 - ring) * .8f, style = Stroke(width = 3.dp.toPx()))
        }
        if (timeline > 0f) {
            val y = cy + s * .42f
            val half = s * .42f * timeline
            drawLine(Color(0xFF3A3A48), Offset(cx - half, y), Offset(cx + half, y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(GoldB, radius = 8.dp.toPx(), center = Offset(cx - half + 2 * half * timeline, y))
        }
    }
}

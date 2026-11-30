package com.blazebaal.vega.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.blazebaal.vega.ui.theme.VegaColors
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * L'animazione mentre parli: onde di luce che scorrono sullo schermo e seguono la tua voce,
 * cerchi che si allargano dall'orb e particelle che salgono.
 * [center] è la posizione dell'orb in frazioni dello schermo (0..1).
 */
@Composable
fun ListeningWaves(level: Float, modifier: Modifier = Modifier, center: Offset = Offset(0.5f, 0.5f)) {
    val t = rememberInfiniteTransition(label = "listen")
    val time by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(2_600, easing = LinearEasing)), label = "time")
    val ripple by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2_200, easing = LinearEasing)), label = "ripple")
    val rise by t.animateFloat(0f, 1f, infiniteRepeatable(tween(6_000, easing = LinearEasing)), label = "rise")
    val energy by animateFloatAsState(level, spring(stiffness = Spring.StiffnessMediumLow), label = "energy")
    val particles = remember { List(46) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }

    val colors = listOf(VegaColors.Cyan, VegaColors.Blue, VegaColors.Violet, VegaColors.Cyan, VegaColors.Magenta)

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w < 4f || h < 4f) return@Canvas
        val c = Offset(w * center.x, h * center.y)

        // Cerchi che si allargano dall'orb
        for (k in 0..3) {
            val p = (ripple + k / 4f) % 1f
            val r = (w * 0.18f + p * w * 0.75f) * (0.9f + energy * 0.3f)
            drawCircle(
                VegaColors.Cyan.copy(alpha = (1f - p) * (0.18f + energy * 0.25f)),
                radius = r.coerceAtLeast(1f), center = c,
                style = Stroke((1.2f + energy * 2f).dp.toPx()),
            )
        }

        // Onde che scorrono, con ampiezza che segue la voce e svaniscono ai bordi
        val step = 6f
        for (k in 0 until 5) {
            val path = Path()
            val amp = h * (0.012f + 0.07f * energy) * (1f - k * 0.13f) + h * 0.006f
            val freq = 1.3f + k * 0.45f
            val speed = time * (1f + k * 0.35f) + k * 1.7f
            val y0 = c.y + (k - 2) * h * 0.012f
            var x = 0f
            path.moveTo(0f, y0)
            while (x <= w) {
                val envelope = sin(PI.toFloat() * x / w)
                val y = y0 + amp * envelope * sin(2f * PI.toFloat() * freq * x / w + speed)
                path.lineTo(x, y)
                x += step
            }
            val color = colors[k]
            drawPath(
                path,
                Brush.horizontalGradient(listOf(Color.Transparent, color.copy(alpha = 0.85f), color.copy(alpha = 0.85f), Color.Transparent)),
                style = Stroke(width = (3.2f - k * 0.45f).dp.toPx(), cap = StrokeCap.Round),
            )
        }

        // Particelle che salgono
        particles.forEach { (px, py, ps) ->
            val y = ((py - rise * (0.4f + ps * 0.6f)) % 1f + 1f) % 1f
            val x = px + 0.02f * sin(time * 2f + ps * 10f)
            val alpha = (0.15f + 0.5f * energy) * (0.4f + ps * 0.6f) * sin(PI.toFloat() * y)
            drawCircle(
                Color.White.copy(alpha = alpha.coerceIn(0f, 1f)),
                radius = (0.8f + ps * 1.8f).dp.toPx(),
                center = Offset(x * w, y * h),
            )
        }
    }
}

/**
 * "Tieni premuto per parlare": [onPress] appena tocchi, [onRelease] quando alzi il dito
 * (Vega distingue da sola tocco veloce e pressione lunga).
 */
fun Modifier.pressToTalk(onPress: () -> Unit, onRelease: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onPress()
        waitForUpOrCancellation()
        onRelease()
    }
}

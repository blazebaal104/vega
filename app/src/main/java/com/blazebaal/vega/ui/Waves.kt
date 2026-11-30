package com.blazebaal.vega.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.theme.VegaColors
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * L'animazione mentre parli: anelli ondulati concentrici attorno all'orb che si deformano con la voce,
 * cerchi che si allargano e particelle che girano a spirale.
 * [center] è la posizione dell'orb in frazioni dello schermo (0..1).
 */
@Composable
fun ListeningWaves(level: Float, modifier: Modifier = Modifier, center: Offset = Offset(0.5f, 0.5f)) {
    val t = rememberInfiniteTransition(label = "listen")
    val time by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(4_000, easing = LinearEasing)), label = "time")
    val ripple by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2_400, easing = LinearEasing)), label = "ripple")
    val swirl by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9_000, easing = LinearEasing)), label = "swirl")
    val energy by animateFloatAsState(level, spring(stiffness = Spring.StiffnessMediumLow), label = "energy")
    val particles = remember { List(60) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }
    val ring = remember { Path() }
    val colors = listOf(VegaColors.Cyan, VegaColors.Blue, VegaColors.Violet, VegaColors.Cyan, VegaColors.Magenta, VegaColors.Blue)

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w < 4f || h < 4f) return@Canvas
        val c = Offset(w * center.x, h * center.y)
        val base = minOf(w, h) * 0.26f

        // Cerchi che si allargano
        for (k in 0..3) {
            val p = (ripple + k / 4f) % 1f
            val r = (base * 0.9f + p * w * 0.7f) * (0.9f + energy * 0.3f)
            drawCircle(
                VegaColors.Cyan.copy(alpha = (1f - p) * (0.12f + energy * 0.22f)),
                radius = r.coerceAtLeast(1f), center = c,
                style = Stroke((1f + energy * 1.6f).dp.toPx()),
            )
        }

        // Anelli ondulati: ogni anello è un cerchio deformato da onde che girano
        for (k in 0 until 6) {
            ring.reset()
            val radius = base * (1.05f + k * 0.2f)
            val amp = base * (0.015f + 0.11f * energy) * (1f - k * 0.1f) + base * 0.01f
            val lobes = 4f + k * 2f
            val speed = time * (if (k % 2 == 0) 1f else -1f) * (1f + k * 0.25f)
            val steps = 140
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * 2f * PI.toFloat()
                val rr = radius + amp * sin(theta * lobes + speed) + amp * 0.4f * sin(theta * (lobes + 3f) - speed * 1.3f)
                val x = c.x + rr * cos(theta)
                val y = c.y + rr * sin(theta)
                if (i == 0) ring.moveTo(x, y) else ring.lineTo(x, y)
            }
            ring.close()
            val color = colors[k]
            drawPath(
                ring,
                Brush.sweepGradient(
                    listOf(color.copy(alpha = 0.0f), color.copy(alpha = 0.75f - k * 0.08f), Color.Transparent, color.copy(alpha = 0.55f), color.copy(alpha = 0.0f)),
                    center = c,
                ),
                style = Stroke(width = (2.6f - k * 0.3f).dp.toPx()),
            )
        }

        // Particelle che girano a spirale attorno all'orb
        particles.forEach { (pa, pr, ps) ->
            val angle = (pa + swirl * (0.3f + ps * 0.7f)) * 2f * PI.toFloat()
            val dist = base * (1.2f + pr * 2.6f) * (1f + 0.08f * sin(time * 2f + ps * 9f))
            val p = Offset(c.x + dist * cos(angle), c.y + dist * sin(angle))
            val alpha = (0.12f + 0.55f * energy) * (0.4f + ps * 0.6f) * (1f - pr * 0.6f)
            drawCircle(
                Color.White.copy(alpha = alpha.coerceIn(0f, 1f)),
                radius = (0.7f + ps * 1.7f).dp.toPx(),
                center = p,
            )
        }
    }
}

/**
 * L'orb da tenere premuto: mentre premi si ingrandisce con una molla, il nucleo diventa una goccia viva
 * e la doppia elica gli gira intorno; quando rilasci fa "pop, pop, pop" (si stringe, rimbalza, anelli d'urto)
 * e torna normale mentre inizia a pensare.
 */
@Composable
fun TalkOrb(
    phase: Phase,
    level: Float,
    pressed: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val scale = remember { Animatable(1f) }
    val bursts = remember { List(3) { Animatable(0f) } }
    var wasPressed by remember { mutableStateOf(false) }
    val morph by animateFloatAsState(
        if (pressed) 1f else 0f,
        spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow),
        label = "morph",
    )

    LaunchedEffect(pressed) {
        if (pressed) {
            wasPressed = true
            scale.animateTo(1.24f, spring(dampingRatio = 0.48f, stiffness = 320f))
        } else if (wasPressed) {
            wasPressed = false
            // Tre anelli d'urto uno dopo l'altro
            bursts.forEachIndexed { i, b ->
                launch {
                    kotlinx.coroutines.delay(i * 90L)
                    b.snapTo(0f)
                    b.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
                }
            }
            // Pop: si stringe, rimbalza un po' oltre, si assesta
            scale.animateTo(0.78f, tween(110, easing = FastOutLinearInEasing))
            scale.animateTo(1.1f, spring(dampingRatio = 0.35f, stiffness = 900f))
            scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 420f))
        }
    }

    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val r0 = size.minDimension / 2f * 0.42f
            bursts.forEachIndexed { i, b ->
                val p = b.value
                if (p > 0f && p < 1f) {
                    drawCircle(
                        (if (i == 1) VegaColors.Violet else VegaColors.Cyan).copy(alpha = (1f - p) * 0.8f),
                        radius = (r0 * (1f + p * (1.3f + i * 0.35f))).coerceAtLeast(1f),
                        style = Stroke(((1f - p) * 5f + 0.5f).dp.toPx()),
                    )
                }
            }
        }
        Orb(
            phase = phase,
            level = if (pressed) maxOf(level, 0.25f) else level,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
            compact = compact,
            morph = morph,
            helix = morph,
        )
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

package com.blazebaal.vega.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.theme.VegaColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * L'orb di Vega: una sfera luminosa con un anello di "onde" intorno.
 * Respira quando è in attesa, pulsa con la tua voce, gira veloce quando pensa, vibra quando parla.
 */
@Composable
fun Orb(phase: Phase, micLevel: Float, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "orb")
    val slowSpin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "slow")
    val fastSpin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1_400, easing = LinearEasing)), label = "fast")
    val breath by transition.animateFloat(
        0.97f, 1.03f,
        infiniteRepeatable(tween(2_600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val ripple by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1_800, easing = LinearEasing)), label = "ripple")
    val wave by transition.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(900, easing = LinearEasing)), label = "wave")

    val primary by animateColorAsState(
        when (phase) {
            Phase.IDLE, Phase.LISTENING -> VegaColors.Cyan
            Phase.THINKING -> VegaColors.Magenta
            Phase.SPEAKING -> VegaColors.Violet
        },
        tween(600), label = "primary",
    )
    val secondary by animateColorAsState(
        when (phase) {
            Phase.IDLE -> VegaColors.Violet
            Phase.LISTENING -> VegaColors.Blue
            Phase.THINKING -> VegaColors.Violet
            Phase.SPEAKING -> VegaColors.Amber
        },
        tween(600), label = "secondary",
    )
    val energyTarget = when (phase) {
        Phase.IDLE -> 0.1f
        Phase.LISTENING -> 0.25f + micLevel * 0.75f
        Phase.THINKING -> 0.4f
        Phase.SPEAKING -> 0.55f
    }
    val energy by animateFloatAsState(energyTarget, spring(stiffness = Spring.StiffnessLow), label = "energy")

    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2f * 0.42f * breath * (1f + energy * 0.12f)
        val spin = if (phase == Phase.THINKING) fastSpin else slowSpin

        // Alone esterno
        drawCircle(
            Brush.radialGradient(
                listOf(primary.copy(alpha = 0.32f + energy * 0.25f), secondary.copy(alpha = 0.10f), Color.Transparent),
                center = c, radius = r * 2.2f,
            ),
            radius = r * 2.2f, center = c,
        )

        // Onde che si allargano mentre ascolta
        if (phase == Phase.LISTENING) {
            for (k in 0..1) {
                val p = (ripple + k * 0.5f) % 1f
                drawCircle(
                    primary.copy(alpha = (1f - p) * 0.45f),
                    radius = r * (1.15f + p * 0.9f), center = c,
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }

        // Anello di barre radiali (l'"equalizzatore")
        val bars = 72
        for (i in 0 until bars) {
            val angle = Math.toRadians(i * 360.0 / bars + spin)
            val amp = when (phase) {
                Phase.IDLE -> 0.08f + 0.05f * sin(wave * 0.3f + i)
                Phase.LISTENING -> (0.4f + 0.6f * abs(sin(wave * 0.7f + i * 0.9f))) * energy
                Phase.THINKING -> if (i % 6 == 0) 0.5f else 0.12f
                Phase.SPEAKING -> 0.15f + 0.6f * (0.5f + 0.5f * sin(wave + i * 0.55f))
            }
            val inner = r * 1.24f
            val outer = inner + r * 0.45f * amp
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(
                lerp(primary, secondary, i / bars.toFloat()).copy(alpha = 0.85f),
                start = c + dir * inner, end = c + dir * outer,
                strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
            )
        }

        // Anello che gira
        rotate(spin, c) {
            drawCircle(
                Brush.sweepGradient(listOf(Color.Transparent, primary, secondary, Color.Transparent), c),
                radius = r * 1.12f, center = c, style = Stroke(2.5.dp.toPx()),
            )
        }
        // Archi sottili in controrotazione
        rotate(-slowSpin * 1.6f, c) {
            val arcSize = Size(r * 2.7f, r * 2.7f)
            val topLeft = c - Offset(r * 1.35f, r * 1.35f)
            val stroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
            drawArc(secondary.copy(alpha = 0.55f), 0f, 70f, false, topLeft, arcSize, style = stroke)
            drawArc(primary.copy(alpha = 0.45f), 180f, 40f, false, topLeft, arcSize, style = stroke)
        }

        // Nucleo
        drawCircle(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.95f), primary, secondary.copy(alpha = 0.85f), Color(0xFF0A0B14)),
                center = c + Offset(-r * 0.25f, -r * 0.3f), radius = r * 1.35f,
            ),
            radius = r, center = c,
        )
        // Vortice interno
        rotate(spin * 1.5f, c) {
            drawCircle(
                Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.25f), Color.Transparent), c),
                radius = r * 0.8f, center = c, style = Stroke(r * 0.18f),
            )
        }
        drawCircle(Color.White.copy(alpha = 0.18f), radius = r, center = c, style = Stroke(1.dp.toPx()))
    }
}

/** Sfondo: gradiente profondo con stelle che brillano piano. */
@Composable
fun Starfield(modifier: Modifier = Modifier) {
    val stars = remember { List(90) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }
    val twinkle by rememberInfiniteTransition(label = "stars").animateFloat(
        0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(6_000, easing = LinearEasing)),
        label = "twinkle",
    )
    Canvas(modifier) {
        drawRect(
            Brush.radialGradient(
                listOf(Color(0xFF111A33), VegaColors.Bg),
                center = Offset(size.width / 2f, size.height * 0.38f),
                radius = size.maxDimension * 0.7f,
            ),
        )
        stars.forEach { (x, y, p) ->
            val alpha = 0.12f + 0.45f * (0.5f + 0.5f * sin(twinkle + p * 20f))
            drawCircle(
                Color.White.copy(alpha = alpha),
                radius = (0.6f + p * 1.2f).dp.toPx(),
                center = Offset(x * size.width, y * size.height),
            )
        }
    }
}

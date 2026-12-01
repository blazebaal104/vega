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
 * L'orb di Vega. Respira quando aspetta, segue la tua voce quando ascolta,
 * gira veloce quando pensa e pulsa con la propria voce quando parla.
 */
@Composable
fun Orb(
    phase: Phase,
    level: Float,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    /** 0..1: il nucleo si deforma come una goccia viva (mentre tieni premuto). */
    morph: Float = 0f,
    /** 0..1: visibilità della doppia elica che gira attorno all'orb. */
    helix: Float = 0f,
) {
    val blobPath = remember { androidx.compose.ui.graphics.Path() }
    val helixTime by rememberInfiniteTransition(label = "helix").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(3_200, easing = LinearEasing)), label = "helixTime",
    )
    val transition = rememberInfiniteTransition(label = "orb")
    val slowSpin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(16_000, easing = LinearEasing)), label = "slow")
    val fastSpin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1_300, easing = LinearEasing)), label = "fast")
    val breath by transition.animateFloat(
        0.965f, 1.035f,
        infiniteRepeatable(tween(2_800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val ripple by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2_000, easing = LinearEasing)), label = "ripple")
    val wave by transition.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1_100, easing = LinearEasing)), label = "wave")

    val primary by animateColorAsState(
        when (phase) {
            Phase.IDLE, Phase.LISTENING -> VegaColors.Cyan
            Phase.TRANSCRIBING, Phase.THINKING -> VegaColors.Magenta
            Phase.SPEAKING -> VegaColors.Violet
        },
        tween(700), label = "primary",
    )
    val secondary by animateColorAsState(
        when (phase) {
            Phase.IDLE -> VegaColors.Violet
            Phase.LISTENING -> VegaColors.Blue
            Phase.TRANSCRIBING, Phase.THINKING -> VegaColors.Violet
            Phase.SPEAKING -> VegaColors.Amber
        },
        tween(700), label = "secondary",
    )
    val energyTarget = when (phase) {
        Phase.IDLE -> 0.08f
        Phase.LISTENING -> 0.2f + level * 0.8f
        Phase.TRANSCRIBING, Phase.THINKING -> 0.4f
        Phase.SPEAKING -> 0.25f + level * 0.75f
    }
    val energy by animateFloatAsState(energyTarget, spring(stiffness = Spring.StiffnessMediumLow), label = "energy")
    val bars = if (compact) 40 else 72

    Canvas(modifier) {
        val c = center
        val r = (size.minDimension / 2f * 0.42f * breath * (1f + energy * 0.14f)).coerceAtLeast(1f)
        if (size.minDimension < 4f) return@Canvas
        val spin = if (phase == Phase.THINKING || phase == Phase.TRANSCRIBING) fastSpin else slowSpin

        // Alone
        drawCircle(
            Brush.radialGradient(
                listOf(primary.copy(alpha = 0.30f + energy * 0.30f), secondary.copy(alpha = 0.10f), Color.Transparent),
                center = c, radius = r * 2.3f,
            ),
            radius = r * 2.3f, center = c,
        )

        // Onde mentre ascolta
        if (phase == Phase.LISTENING) {
            for (k in 0..2) {
                val p = (ripple + k / 3f) % 1f
                drawCircle(
                    primary.copy(alpha = (1f - p) * 0.35f),
                    radius = r * (1.15f + p * 0.95f), center = c,
                    style = Stroke(1.2.dp.toPx()),
                )
            }
        }

        // Equalizzatore radiale
        for (i in 0 until bars) {
            val angle = Math.toRadians(i * 360.0 / bars + spin)
            val amp = when (phase) {
                Phase.IDLE -> 0.07f + 0.05f * sin(wave * 0.35f + i * 0.8f)
                Phase.LISTENING -> (0.25f + 0.75f * abs(sin(wave * 0.8f + i * 0.9f))) * energy
                Phase.TRANSCRIBING, Phase.THINKING -> if (i % (bars / 12) == 0) 0.55f else 0.1f
                Phase.SPEAKING -> (0.2f + 0.8f * (0.5f + 0.5f * sin(wave * 1.3f + i * 0.5f))) * energy
            }
            val inner = r * 1.24f
            val outer = inner + r * 0.5f * amp
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(
                lerp(primary, secondary, i / bars.toFloat()).copy(alpha = 0.9f * (1f - morph * 0.85f)),
                start = c + dir * inner, end = c + dir * outer,
                strokeWidth = (if (compact) 1.6f else 2.2f).dp.toPx(), cap = StrokeCap.Round,
            )
        }

        // Anello luminoso rotante
        rotate(spin, c) {
            drawCircle(
                Brush.sweepGradient(listOf(Color.Transparent, primary, secondary, Color.Transparent), c),
                radius = r * 1.12f, center = c, style = Stroke(2.4.dp.toPx()),
            )
        }
        if (!compact) {
            rotate(-slowSpin * 1.7f, c) {
                val arcSize = Size(r * 2.76f, r * 2.76f)
                val topLeft = c - Offset(r * 1.38f, r * 1.38f)
                val stroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
                drawArc(secondary.copy(alpha = 0.55f), 0f, 64f, false, topLeft, arcSize, style = stroke)
                drawArc(primary.copy(alpha = 0.45f), 170f, 36f, false, topLeft, arcSize, style = stroke)
                drawArc(Color.White.copy(alpha = 0.18f), 250f, 14f, false, topLeft, arcSize, style = stroke)
            }
        }

        // Doppia elica (DNA) che gira attorno all'orb mentre tieni premuto
        if (helix > 0.01f) {
            val points = if (compact) 70 else 110
            val ringRadius = r * 1.62f
            val twist = 7f
            val rot = helixTime * 0.6f
            for (i in 0 until points) {
                val theta = (i.toFloat() / points) * 2f * PI.toFloat()
                val phaseA = theta * twist + helixTime * 3f
                val d = r * (0.16f + 0.12f * energy) * sin(phaseA)
                val depth = cos(phaseA) // davanti/dietro: cambia dimensione e luminosità
                val dir = Offset(cos(theta + rot), sin(theta + rot))
                val a = c + dir * (ringRadius + d)
                val b = c + dir * (ringRadius - d)
                val colorA = lerp(primary, secondary, (i.toFloat() / points))
                val colorB = lerp(secondary, primary, (i.toFloat() / points))
                // Pioli tra i due filamenti
                if (i % 4 == 0) {
                    drawLine(
                        Color.White.copy(alpha = 0.12f * helix),
                        start = a, end = b, strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round,
                    )
                }
                drawCircle(
                    colorA.copy(alpha = (0.45f + 0.5f * (depth + 1f) / 2f) * helix),
                    radius = (1.4f + 1.6f * (depth + 1f) / 2f).dp.toPx(),
                    center = a,
                )
                drawCircle(
                    colorB.copy(alpha = (0.45f + 0.5f * (1f - depth) / 2f) * helix),
                    radius = (1.4f + 1.6f * (1f - depth) / 2f).dp.toPx(),
                    center = b,
                )
            }
        }

        // Nucleo: cerchio, oppure goccia viva che cambia forma mentre tieni premuto
        val coreBrush = Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.95f), primary, secondary.copy(alpha = 0.85f), Color(0xFF090A12)),
            center = c + Offset(-r * 0.25f, -r * 0.32f), radius = r * 1.4f,
        )
        if (morph > 0.01f) {
            blobPath.reset()
            val steps = 96
            val amp = r * (0.05f + 0.10f * energy) * morph
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * 2f * PI.toFloat()
                val wobble = sin(theta * 3f + helixTime * 2f) * 0.55f +
                    sin(theta * 5f - helixTime * 3f) * 0.3f +
                    sin(theta * 7f + helixTime * 4f) * 0.15f
                val rr = r + amp * wobble
                val p = Offset(c.x + rr * cos(theta), c.y + rr * sin(theta))
                if (i == 0) blobPath.moveTo(p.x, p.y) else blobPath.lineTo(p.x, p.y)
            }
            blobPath.close()
            drawPath(blobPath, coreBrush)
        } else {
            drawCircle(coreBrush, radius = r, center = c)
        }
        rotate(spin * 1.5f, c) {
            drawCircle(
                Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.28f), Color.Transparent), c),
                radius = r * 0.78f, center = c, style = Stroke(r * 0.16f),
            )
        }
        drawCircle(Color.White.copy(alpha = 0.16f), radius = r, center = c, style = Stroke(1.dp.toPx()))
    }
}

/** Sfondo: nebulose che si muovono piano + stelle. */
@Composable
fun AuroraBackground(phase: Phase, modifier: Modifier = Modifier) {
    val stars = remember { List(70) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }
    val t = rememberInfiniteTransition(label = "aurora")
    val drift by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(24_000, easing = LinearEasing)), label = "drift")
    val twinkle by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(7_000, easing = LinearEasing)), label = "tw")
    val glow by animateColorAsState(
        when (phase) {
            Phase.IDLE, Phase.LISTENING -> VegaColors.Cyan
            Phase.TRANSCRIBING, Phase.THINKING -> VegaColors.Magenta
            Phase.SPEAKING -> VegaColors.Violet
        },
        tween(1200), label = "glow",
    )
    Canvas(modifier) {
        drawRect(VegaColors.Bg)
        val w = size.width
        val h = size.height
        if (w < 4f || h < 4f) return@Canvas
        val a = Offset(w * (0.25f + 0.12f * sin(drift)), h * (0.22f + 0.05f * cos(drift * 1.3f)))
        val b = Offset(w * (0.8f + 0.1f * cos(drift)), h * (0.42f + 0.06f * sin(drift * 0.8f)))
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.16f), Color.Transparent), a, w * 0.75f), w * 0.75f, a)
        drawCircle(Brush.radialGradient(listOf(VegaColors.Violet.copy(alpha = 0.14f), Color.Transparent), b, w * 0.7f), w * 0.7f, b)
        stars.forEach { (x, y, p) ->
            val alpha = 0.08f + 0.35f * (0.5f + 0.5f * sin(twinkle + p * 20f))
            drawCircle(Color.White.copy(alpha = alpha), radius = (0.5f + p * 1.1f).dp.toPx(), center = Offset(x * w, y * h))
        }
    }
}

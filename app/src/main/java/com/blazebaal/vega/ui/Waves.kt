package com.blazebaal.vega.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.theme.VegaColors
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Curva morbida "alla iOS": parte decisa e si posa lentamente. */
val SmoothEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

private const val TAU = (2 * PI).toFloat()

private fun reducedMotion(): Boolean = runCatching { VegaApp.instance.prefs.animations.value == "reduced" }.getOrDefault(false)

/**
 * Orologio a 60/120 fps in secondi. Va letto dentro il disegno (Canvas): così ridisegna a ogni fotogramma
 * senza ricomporre l'interfaccia, ed è perfettamente continuo (niente scatti quando un'animazione ricomincia).
 */
@Composable
fun rememberClock(): State<Float> {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { n -> t.floatValue = (n - start) / 1_000_000_000f }
    }
    return t
}

private fun frac(x: Float) = x - kotlin.math.floor(x)
private fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

// ======================================================================
// Velo a onde che sale e copre tutto lo schermo
// ======================================================================

/**
 * Tre strati d'onda semitrasparenti che salgono uno dopo l'altro dal basso e, piano piano,
 * ricoprono tutto lo schermo. [progress] va da 0 a 1 in modo lineare: la morbidezza la aggiunge qui.
 */
@Composable
fun WaveCurtain(progress: Float, modifier: Modifier = Modifier) {
    val clock = rememberClock()
    val path = remember { Path() }
    val edge = remember { Path() }
    val layers = remember {
        listOf(
            Triple(Color(0x552F6BFF), Color(0x40122C88), 0f),
            Triple(Color(0x661C4FE0), Color(0x8C0A1E5E), 1.7f),
            Triple(Color(0xB30B2068), Color(0xEB040B26), 3.4f),
        )
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (progress <= 0.001f || w <= 0f || h <= 0f) return@Canvas
        val t = clock.value
        layers.forEachIndexed { i, (topColor, bottomColor, shift) ->
            val p = SmoothEasing.transform(((progress - i * 0.11f) / 0.78f).coerceIn(0f, 1f))
            if (p <= 0.001f) return@forEachIndexed
            val top = h * (1.1f - 1.22f * p)
            val amp = h * (0.03f + 0.012f * i) * (1f - 0.8f * p) + h * 0.004f
            fun y(x: Float) = top +
                amp * sin(TAU * 1.1f * x / w + t * (0.9f + 0.15f * i) + shift) +
                amp * 0.38f * sin(TAU * 2.4f * x / w - t * 1.4f + shift * 1.7f)
            path.reset()
            path.moveTo(0f, h)
            var x = 0f
            while (x <= w) {
                path.lineTo(x, y(x))
                x += 6f
            }
            path.lineTo(w, y(w))
            path.lineTo(w, h)
            path.close()
            drawPath(path, Brush.verticalGradient(listOf(topColor, bottomColor), startY = top.coerceAtLeast(0f) - amp, endY = h))

            // Bordo luminoso dello strato davanti mentre sale (sfuma quando ha coperto tutto)
            if (i == layers.lastIndex && p < 0.995f) {
                edge.reset()
                x = 0f
                edge.moveTo(0f, y(0f))
                while (x <= w) {
                    edge.lineTo(x, y(x))
                    x += 6f
                }
                val fade = 1f - p
                val brush = Brush.horizontalGradient(listOf(VegaColors.Blue.copy(alpha = 0f), VegaColors.Cyan.copy(alpha = fade), VegaColors.Violet.copy(alpha = 0f)))
                drawPath(edge, brush, alpha = 0.25f, style = Stroke(14.dp.toPx(), cap = StrokeCap.Round))
                drawPath(edge, brush, alpha = 0.5f, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                drawPath(edge, brush, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}

// ======================================================================
// Onde mentre ascolta
// ======================================================================

/**
 * L'animazione mentre parli: anelli ondulati concentrici attorno all'orb che si deformano con la voce,
 * cerchi che si allargano e particelle che girano a spirale.
 * [center] è la posizione dell'orb in frazioni dello schermo (0..1).
 */
@Composable
fun ListeningWaves(level: Float, modifier: Modifier = Modifier, center: Offset = Offset(0.5f, 0.5f)) {
    val clock = rememberClock()
    val energy by animateFloatAsState(level, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessVeryLow), label = "energy")
    val reduced = remember { reducedMotion() }
    val particles = remember { List(if (reduced) 0 else 70) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }
    val ring = remember { Path() }
    val colors = listOf(VegaColors.Cyan, VegaColors.Blue, VegaColors.Violet, VegaColors.Cyan, VegaColors.Magenta, VegaColors.Blue)

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w < 4f || h < 4f) return@Canvas
        val t = clock.value
        val time = t * TAU / 7f
        val c = Offset(w * center.x, h * center.y)
        val base = minOf(w, h) * 0.26f

        // Cerchi che si allargano, lenti
        for (k in 0..3) {
            val p = frac(t / 4.2f + k / 4f)
            val e = SmoothEasing.transform(p)
            val r = (base * 0.9f + e * w * 0.75f) * (0.92f + energy * 0.25f)
            drawCircle(
                VegaColors.Cyan.copy(alpha = (1f - p) * (1f - p) * (0.12f + energy * 0.2f)),
                radius = r.coerceAtLeast(1f), center = c,
                style = Stroke((1f + energy * 1.4f).dp.toPx()),
            )
        }

        // Anelli ondulati
        val rings = if (reduced) 3 else 6
        for (k in 0 until rings) {
            ring.reset()
            val radius = base * (1.05f + k * 0.2f)
            val amp = base * (0.012f + 0.1f * energy) * (1f - k * 0.1f) + base * 0.01f
            val lobes = 3f + k * 2f
            val speed = time * (if (k % 2 == 0) 1f else -1f) * (1f + k * 0.2f)
            val steps = 160
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * TAU
                val rr = radius + amp * sin(theta * lobes + speed) + amp * 0.4f * sin(theta * (lobes + 3f) - speed * 1.3f)
                val x = c.x + rr * cos(theta)
                val y = c.y + rr * sin(theta)
                if (i == 0) ring.moveTo(x, y) else ring.lineTo(x, y)
            }
            ring.close()
            val color = colors[k]
            val brush = Brush.sweepGradient(
                listOf(color.copy(alpha = 0f), color.copy(alpha = 0.75f - k * 0.08f), Color.Transparent, color.copy(alpha = 0.55f), color.copy(alpha = 0f)),
                center = c,
            )
            drawPath(ring, brush, alpha = 0.25f, style = Stroke(width = (7f - k * 0.6f).dp.toPx()))
            drawPath(ring, brush, style = Stroke(width = (2.2f - k * 0.25f).dp.toPx()))
        }

        // Particelle che girano a spirale
        particles.forEach { (pa, pr, ps) ->
            val angle = (pa + t / 14f * (0.3f + ps * 0.7f)) * TAU
            val dist = base * (1.2f + pr * 2.6f) * (1f + 0.08f * sin(time * 2f + ps * 9f))
            val p = Offset(c.x + dist * cos(angle), c.y + dist * sin(angle))
            val alpha = (0.1f + 0.5f * energy) * (0.4f + ps * 0.6f) * (1f - pr * 0.6f)
            drawCircle(Color.White.copy(alpha = alpha.coerceIn(0f, 1f)), radius = (0.7f + ps * 1.7f).dp.toPx(), center = p)
        }
    }
}

// ======================================================================
// DNA: elica che si forma, perde pezzi, li riprende
// ======================================================================

private class Segment(
    val order: Float,
    val period: Float,
    val offset: Float,
    val detaches: Boolean,
    val drift: Float,
    val spin: Float,
)

private class Fragment(val angle: Float, val radius: Float, val speed: Float, val tumble: Float, val size: Float, val phase: Float)

private const val SEGMENTS = 18
private const val POINTS_PER_SEGMENT = 8

private fun DrawScope.drawDna(
    c: Offset,
    r: Float,
    t: Float,
    assemble: Float,
    energy: Float,
    primary: Color,
    secondary: Color,
    segments: List<Segment>,
    fragments: List<Fragment>,
    reduced: Boolean,
) {
    if (assemble <= 0.001f) return
    val twist = 6f
    val rot = t * 0.35f
    val span = TAU / SEGMENTS
    val ringRadius = r * 1.58f
    val amp = r * (0.15f + 0.1f * energy)
    val thin = 1.1.dp.toPx()

    segments.forEachIndexed { j, seg ->
        // Formazione: i pezzi arrivano da fuori e si incastrano uno dopo l'altro.
        val f = smooth((assemble - seg.order * 0.45f) / 0.55f)
        if (f <= 0.01f) return@forEachIndexed
        val scatter = 1f - f
        // Distacco: ogni tanto un pezzo si stacca, galleggia fuori e torna al suo posto.
        val d = if (seg.detaches && assemble > 0.97f && !reduced) {
            val cyc = frac(t / seg.period + seg.offset)
            if (cyc < 0.34f) sin(cyc / 0.34f * PI.toFloat()).let { it * it } else 0f
        } else 0f

        val radialOut = scatter * scatter * r * 1.5f + d * r * 0.55f
        val angularDrift = scatter * seg.drift * 0.9f + d * seg.drift * 0.22f
        val localSpin = scatter * seg.spin * 1.6f + d * seg.spin * 0.9f
        val alpha = f * (1f - 0.3f * d)
        val th0 = j * span + rot + angularDrift
        val mid = th0 + span / 2f
        val segCenter = c + Offset(cos(mid), sin(mid)) * (ringRadius + radialOut)
        val cs = cos(localSpin)
        val sn = sin(localSpin)
        fun spinAround(p: Offset): Offset {
            if (localSpin == 0f) return p
            val v = p - segCenter
            return segCenter + Offset(v.x * cs - v.y * sn, v.x * sn + v.y * cs)
        }

        var prevA: Offset? = null
        var prevB: Offset? = null
        for (k in 0..POINTS_PER_SEGMENT) {
            val theta = th0 + span * k / POINTS_PER_SEGMENT
            val phaseA = (j * span + span * k / POINTS_PER_SEGMENT) * twist + t * 2.4f
            val off = amp * sin(phaseA)
            val depth = (cos(phaseA) + 1f) / 2f
            val dir = Offset(cos(theta), sin(theta))
            val base = ringRadius + radialOut
            val a = spinAround(c + dir * (base + off))
            val b = spinAround(c + dir * (base - off))
            val u = (j * POINTS_PER_SEGMENT + k).toFloat() / (SEGMENTS * POINTS_PER_SEGMENT)
            val colorA = lerp(primary, secondary, u)
            val colorB = lerp(secondary, primary, u)

            // Pioli tra i due filamenti
            if (k % 2 == 0) {
                drawLine(
                    Brush.linearGradient(listOf(colorA.copy(alpha = 0.5f * alpha), Color.White.copy(alpha = 0.25f * alpha), colorB.copy(alpha = 0.5f * alpha)), a, b),
                    a, b, strokeWidth = thin, cap = StrokeCap.Round,
                )
            }
            if (prevA != null && prevB != null) {
                val wA = (1.2f + 1.6f * depth).dp.toPx()
                val wB = (1.2f + 1.6f * (1f - depth)).dp.toPx()
                if (!reduced) {
                    drawLine(colorA.copy(alpha = 0.16f * alpha), prevA, a, strokeWidth = wA * 3.2f, cap = StrokeCap.Round)
                    drawLine(colorB.copy(alpha = 0.16f * alpha), prevB, b, strokeWidth = wB * 3.2f, cap = StrokeCap.Round)
                }
                drawLine(colorA.copy(alpha = (0.55f + 0.45f * depth) * alpha), prevA, a, strokeWidth = wA, cap = StrokeCap.Round)
                drawLine(colorB.copy(alpha = (0.55f + 0.45f * (1f - depth)) * alpha), prevB, b, strokeWidth = wB, cap = StrokeCap.Round)
            }
            prevA = a
            prevB = b
        }
        // Scintilla quando un pezzo si riattacca
        if (d in 0.02f..0.25f && seg.detaches) {
            drawCircle(Color.White.copy(alpha = 0.35f * (0.25f - d) * 4f * alpha), radius = r * 0.08f, center = segCenter)
        }
    }

    // Frammenti liberi che fluttuano attorno, si avvicinano e si allontanano dall'elica
    if (!reduced) {
        fragments.forEach { fr ->
            val angle = fr.angle + t * fr.speed
            val breathe = 0.5f + 0.5f * sin(t * 0.7f + fr.phase)
            val dist = r * (fr.radius - 0.55f * breathe)
            val center = c + Offset(cos(angle), sin(angle)) * dist
            val tilt = t * fr.tumble
            val len = r * 0.11f * fr.size
            val along = Offset(cos(tilt), sin(tilt)) * len
            val across = Offset(-sin(tilt), cos(tilt)) * len * 0.55f
            val a1 = center - along + across
            val a2 = center + along + across
            val b1 = center - along - across
            val b2 = center + along - across
            val alpha = assemble * (0.25f + 0.45f * breathe)
            drawLine(primary.copy(alpha = alpha), a1, a2, strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(secondary.copy(alpha = alpha), b1, b2, strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Color.White.copy(alpha = alpha * 0.45f), a1, b1, strokeWidth = thin, cap = StrokeCap.Round)
            drawLine(Color.White.copy(alpha = alpha * 0.45f), a2, b2, strokeWidth = thin, cap = StrokeCap.Round)
        }
    }
}

/** Anelli d'onda che scorrono sopra (più all'esterno) dell'elica. */
private fun DrawScope.drawFlowRings(c: Offset, r: Float, t: Float, show: Float, energy: Float, primary: Color, secondary: Color, path: Path) {
    if (show <= 0.01f) return
    // Bagliore morbido
    drawCircle(
        Brush.radialGradient(listOf(Color.Transparent, primary.copy(alpha = 0.10f * show), Color.Transparent), c, r * 2.6f),
        radius = r * 2.6f, center = c,
    )
    for (k in 0 until 3) {
        path.reset()
        val radius = r * (2.0f + k * 0.2f) * (0.9f + 0.1f * show)
        val amp = r * (0.03f + 0.07f * energy) * (1f - k * 0.15f)
        val lobes = 5f + k * 2f
        val speed = t * (if (k % 2 == 0) 0.9f else -0.7f)
        val steps = 150
        for (i in 0..steps) {
            val theta = (i.toFloat() / steps) * TAU
            val rr = radius + amp * sin(theta * lobes + speed * 2f) + amp * 0.5f * sin(theta * (lobes - 2f) - speed * 3f)
            val x = c.x + rr * cos(theta)
            val y = c.y + rr * sin(theta)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        val color = if (k == 1) secondary else primary
        val brush = Brush.sweepGradient(
            listOf(color.copy(alpha = 0f), color.copy(alpha = 0.7f), Color.White.copy(alpha = 0.25f), color.copy(alpha = 0.5f), color.copy(alpha = 0f)),
            c,
        )
        drawPath(path, brush, alpha = 0.22f * show, style = Stroke((8f - k * 2f).dp.toPx()))
        drawPath(path, brush, alpha = show, style = Stroke((1.8f - k * 0.3f).dp.toPx()))
    }
}

/**
 * L'orb da tenere premuto: mentre premi si ingrandisce con una molla morbida, il nucleo diventa una goccia viva,
 * l'elica di DNA si forma pezzo per pezzo (e ogni tanto perde e riprende dei frammenti) e sopra scorrono onde.
 * Quando rilasci il DNA si scioglie, l'orb fa "pop" con tre anelli d'urto e torna normale mentre inizia a pensare.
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
    val assemble = remember { Animatable(0f) }
    val bursts = remember { List(3) { Animatable(0f) } }
    var wasPressed by remember { mutableStateOf(false) }
    val clock = rememberClock()
    val reduced = remember { reducedMotion() }
    val segments = remember {
        List(SEGMENTS) {
            Segment(
                order = Random.nextFloat(),
                period = 5f + Random.nextFloat() * 6f,
                offset = Random.nextFloat(),
                detaches = Random.nextFloat() > 0.5f,
                drift = Random.nextFloat() * 2f - 1f,
                spin = Random.nextFloat() * 2f - 1f,
            )
        }
    }
    val fragments = remember {
        List(7) {
            Fragment(
                angle = Random.nextFloat() * TAU,
                radius = 2.35f + Random.nextFloat() * 0.5f,
                speed = (0.15f + Random.nextFloat() * 0.25f) * (if (Random.nextBoolean()) 1f else -1f),
                tumble = (0.6f + Random.nextFloat()) * (if (Random.nextBoolean()) 1f else -1f),
                size = 0.7f + Random.nextFloat() * 0.6f,
                phase = Random.nextFloat() * TAU,
            )
        }
    }
    val ringPath = remember { Path() }
    val morph by animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessVeryLow), label = "morph")
    val energy by animateFloatAsState(if (pressed) maxOf(level, 0.25f) else level, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow), label = "energy")
    val thinking = phase == Phase.THINKING || phase == Phase.TRANSCRIBING
    val primary = if (thinking) VegaColors.Magenta else VegaColors.Cyan
    val secondary = if (thinking) VegaColors.Violet else VegaColors.Violet

    LaunchedEffect(pressed) {
        if (pressed) {
            wasPressed = true
            launch { assemble.animateTo(1f, tween(950, easing = SmoothEasing)) }
            scale.animateTo(1.16f, spring(dampingRatio = 0.62f, stiffness = 170f))
        } else if (wasPressed) {
            wasPressed = false
            launch { assemble.animateTo(0f, tween(750, easing = SmoothEasing)) }
            bursts.forEachIndexed { i, b ->
                launch {
                    kotlinx.coroutines.delay(i * 120L)
                    b.snapTo(0f)
                    b.animateTo(1f, tween(900, easing = SmoothEasing))
                }
            }
            // Pop morbido: si stringe appena, rimbalza e si posa
            scale.animateTo(0.86f, tween(170, easing = SmoothEasing))
            scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 240f))
        }
    }

    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val r0 = size.minDimension / 2f * 0.42f
            bursts.forEachIndexed { i, b ->
                val p = b.value
                if (p > 0f && p < 1f) {
                    val color = if (i == 1) VegaColors.Violet else VegaColors.Cyan
                    val radius = (r0 * (1f + p * (1.5f + i * 0.4f))).coerceAtLeast(1f)
                    drawCircle(color.copy(alpha = (1f - p) * 0.25f), radius = radius, style = Stroke(((1f - p) * 14f + 1f).dp.toPx()))
                    drawCircle(color.copy(alpha = (1f - p) * 0.8f), radius = radius, style = Stroke(((1f - p) * 3f + 0.5f).dp.toPx()))
                }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
        ) {
            Orb(phase = phase, level = energy, modifier = Modifier.fillMaxSize(), compact = compact, morph = morph, helix = 0f)
            Canvas(Modifier.fillMaxSize()) {
                if (size.minDimension < 4f) return@Canvas
                val r = size.minDimension / 2f * 0.42f
                val t = clock.value
                drawDna(center, r, t, assemble.value, energy, primary, secondary, segments, fragments, reduced)
                drawFlowRings(center, r, t, assemble.value, energy, primary, secondary, ringPath)
            }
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

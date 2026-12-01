package com.blazebaal.vega.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType
import kotlin.math.PI
import kotlin.math.sin

/**
 * L'overlay a schermo intero:
 * - ascolto: onda luminosa dal bordo inferiore, orb sopra il tasto home, quello che dici scritto sopra;
 * - pensiero: l'orb gira, la tua domanda resta visibile;
 * - risposta: lo schermo si scurisce e la risposta occupa tutto lo spazio.
 */
@Composable
fun OverlayScreen(app: VegaApp, shownAt: Long, bottomInsetPx: Int, onDismiss: () -> Unit) {
    val phase by app.assistant.phase.collectAsState()
    val caption by app.voice.caption.collectAsState()
    val micLevel by app.voice.level.collectAsState()
    val voiceLevel by app.speaker.level.collectAsState()
    val conversation by app.assistant.currentConversation.collectAsState()
    val error by app.assistant.error.collectAsState()

    val sessionTurns = conversation?.turns.orEmpty().filter { it.time >= shownAt }
    val question = sessionTurns.lastOrNull { it.fromUser }?.text
    val answer = sessionTurns.lastOrNull { !it.fromUser }?.text?.takeIf { a ->
        // La risposta vale solo se è arrivata dopo l'ultima domanda.
        val qTime = sessionTurns.lastOrNull { it.fromUser }?.time ?: 0L
        (sessionTurns.lastOrNull { !it.fromUser }?.time ?: 0L) >= qTime
    }
    val listening = phase == Phase.LISTENING || phase == Phase.TRANSCRIBING
    val answerMode = !listening && phase != Phase.THINKING && (answer != null || error != null)
    val level = if (phase == Phase.SPEAKING) voiceLevel else micLevel

    val density = LocalDensity.current
    val bottomInset = with(density) { bottomInsetPx.toDp() }

    // Comparsa: l'onda sale dal basso.
    // Lineare: la morbidezza la aggiungono le singole parti (le onde salgono una dopo l'altra).
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(1_500, easing = LinearEasing)) }
    val shown = SmoothEasing.transform((appear.value * 1.35f).coerceIn(0f, 1f))
    val awaiting by app.assistant.awaitingPress.collectAsState()

    val scrim by animateFloatAsState(if (answerMode) 0.55f else 0f, tween(600, easing = SmoothEasing), label = "scrim")
    val orbSize by animateDpAsState(if (answerMode) 100.dp else 172.dp, tween(650, easing = SmoothEasing), label = "orb")
    val pushToTalk by app.assistant.pushToTalk.collectAsState()

    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
    ) {
        // Onda blu che sale dal basso e copre tutto lo schermo
        WaveCurtain(progress = appear.value, modifier = Modifier.fillMaxSize())

        // Velo più scuro per leggere la risposta
        Box(Modifier.fillMaxSize().background(Color(0xFF02040C).copy(alpha = scrim)))

        // Onde e particelle mentre parli
        androidx.compose.animation.AnimatedVisibility(listening, enter = fadeIn(tween(700, easing = SmoothEasing)), exit = fadeOut(tween(500))) {
            ListeningWaves(
                level = micLevel,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown },
                center = androidx.compose.ui.geometry.Offset(0.5f, 0.78f),
            )
        }

        // Bagliore dal bordo inferiore
        GlowWave(phase = phase, level = level, progress = shown, modifier = Modifier.fillMaxSize())

        // Risposta a tutto schermo
        AnimatedVisibility(
            visible = answerMode,
            enter = fadeIn(tween(600, easing = SmoothEasing)) + slideInVertically(tween(750, easing = SmoothEasing)) { it / 10 },
            exit = fadeOut(tween(250)),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(top = 72.dp, start = 28.dp, end = 28.dp, bottom = bottomInset + orbSize + 72.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (question != null) {
                    Text(question, style = VegaType.BodyDim.copy(fontSize = 16.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(18.dp))
                }
                Text(
                    error?.message ?: answer.orEmpty(),
                    style = VegaType.Answer.copy(fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight.Light),
                )
                if (error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(error?.detail.orEmpty(), style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Muted))
                }
            }
        }

        // Testo dettato (sopra l'orb) mentre ascolta o pensa
        if (!answerMode) {
            val live = when (phase) {
                Phase.LISTENING -> if (awaiting) "Tieni premuto l'orb e parla" else caption.ifBlank { "Ti ascolto…" }
                Phase.TRANSCRIBING -> caption.ifBlank { "…" }
                Phase.THINKING -> question ?: caption.ifBlank { "…" }
                else -> ""
            }
            AnimatedContent(
                targetState = live,
                transitionSpec = { fadeIn(tween(220, easing = SmoothEasing)) togetherWith fadeOut(tween(160)) },
                label = "live",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 28.dp, end = 28.dp, bottom = bottomInset + 210.dp + 24.dp)
                    .graphicsLayer {
                        alpha = shown
                        translationY = (1f - shown) * 40.dp.toPx()
                    },
            ) { text ->
                Text(
                    text,
                    style = VegaType.Caption.copy(fontSize = 26.sp, lineHeight = 34.sp, color = Color.White),
                    textAlign = TextAlign.Center,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Orb sopra il tasto home
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomInset + 18.dp)
                .graphicsLayer {
                    alpha = shown
                    scaleX = 0.7f + 0.3f * shown
                    scaleY = 0.7f + 0.3f * shown
                    translationY = (1f - shown) * 60.dp.toPx()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
        ) {
            TalkOrb(
                phase = phase,
                level = level,
                pressed = pushToTalk,
                modifier = Modifier
                    .size(orbSize)
                    .pressToTalk(onPress = { app.assistant.pushToTalkStart() }, onRelease = { app.assistant.pushToTalkEnd() }),
                compact = true,
            )
            if (listening) {
                Text(
                    if (pushToTalk) "Rilascia per inviare" else if (awaiting) "Ti ascolto mentre lo tieni premuto" else "Tieni premuto l'orb per parlare",
                    style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.TextDim),
                )
            }
            if (answerMode) {
                Text(
                    if (phase == Phase.IDLE) "Tieni premuto l'orb per continuare · indietro per chiudere" else "Indietro per chiudere",
                    style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Muted),
                )
            }
        }
    }
}

/** Onda di luce in stile Gemini lungo il bordo inferiore: respira, segue la voce e cambia colore con la fase. */
@Composable
private fun GlowWave(phase: Phase, level: Float, progress: Float, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "wave")
    val time by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(5_000, easing = LinearEasing)), label = "time")
    val energy by animateFloatAsState(
        when (phase) {
            Phase.LISTENING -> 0.35f + level * 0.65f
            Phase.SPEAKING -> 0.3f + level * 0.5f
            Phase.TRANSCRIBING, Phase.THINKING -> 0.45f
            Phase.IDLE -> 0.15f
        },
        tween(180), label = "energy",
    )
    val a by animateColorAsState(
        when (phase) {
            Phase.TRANSCRIBING, Phase.THINKING -> VegaColors.Magenta
            Phase.SPEAKING -> VegaColors.Violet
            else -> VegaColors.Blue
        },
        tween(600), label = "a",
    )
    val b by animateColorAsState(
        when (phase) {
            Phase.TRANSCRIBING, Phase.THINKING -> VegaColors.Violet
            Phase.SPEAKING -> VegaColors.Amber
            else -> VegaColors.Cyan
        },
        tween(600), label = "b",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // Al primo fotogramma l'onda è ancora a zero: niente da disegnare (un raggio 0 manda in crash Android).
        if (progress < 0.02f || w <= 0f || h <= 0f) return@Canvas
        // Sfumatura generale dal basso
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.55f to Color.Transparent,
                1f to Color(0xFF05060A).copy(alpha = 0.75f * progress),
            ),
        )
        val baseRadius = h * (0.22f + 0.16f * energy) * progress
        val blobs = listOf(
            Triple(0.18f, a, 0f),
            Triple(0.5f, b, 2.1f),
            Triple(0.82f, a, 4.2f),
            Triple(0.35f, VegaColors.Violet, 1.0f),
            Triple(0.68f, b, 3.3f),
        )
        blobs.forEach { (x, color, phaseShift) ->
            val cx = w * (x + 0.08f * sin(time + phaseShift))
            val r = (baseRadius * (0.85f + 0.25f * sin(time * 1.4f + phaseShift))).coerceAtLeast(1f)
            val center = Offset(cx, h + r * 0.35f)
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = 0.55f * progress), color.copy(alpha = 0.18f * progress), Color.Transparent), center, r),
                radius = r,
                center = center,
            )
        }
        // Filo di luce sul bordo
        drawRect(
            Brush.horizontalGradient(listOf(a.copy(alpha = 0.0f), b.copy(alpha = 0.9f * progress), a.copy(alpha = 0.0f))),
            topLeft = Offset(0f, h - 3.dp.toPx()),
            size = androidx.compose.ui.geometry.Size(w, 3.dp.toPx()),
        )
    }
}

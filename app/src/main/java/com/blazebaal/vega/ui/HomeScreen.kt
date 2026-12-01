package com.blazebaal.vega.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.ai.Tier
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.assistant.Turn
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType
import com.blazebaal.vega.update.Updater
import kotlinx.coroutines.launch
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(app: VegaApp, onOpenHistory: () -> Unit, onOpenSettings: () -> Unit) {
    val assistant = app.assistant
    val phase by assistant.phase.collectAsState()
    val conversation by assistant.currentConversation.collectAsState()
    val caption by app.voice.caption.collectAsState()
    val micLevel by app.voice.level.collectAsState()
    val voiceLevel by app.speaker.level.collectAsState()
    val wakeOn by app.voice.listeningForWake.collectAsState()
    val error by assistant.error.collectAsState()
    val update by app.updater.state.collectAsState()
    val key by app.prefs.geminiKey.state.collectAsState()
    val accounts by app.prefs.accounts.collectAsState()
    val tier by assistant.currentTier.collectAsState()
    val pushToTalk by assistant.pushToTalk.collectAsState()
    val scope = rememberCoroutineScope()

    val turns = conversation?.turns.orEmpty()
    val empty = turns.isEmpty()
    val level = if (phase == Phase.SPEAKING) voiceLevel else micLevel
    var input by remember { mutableStateOf("") }

    val send = {
        if (input.isNotBlank()) {
            assistant.submitText(input)
            input = ""
        }
    }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(phase, Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            // ---------- Barra in alto ----------
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("vega", style = VegaType.Title.copy(fontSize = 26.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp))
                    StatusLine(phase, wakeOn)
                }
                if (!empty) {
                    IconButton(onClick = { assistant.newConversation() }) {
                        Icon(VegaIcons.NewChat, contentDescription = "Nuova conversazione", tint = VegaColors.TextDim)
                    }
                }
                IconButton(onClick = onOpenHistory) {
                    Icon(VegaIcons.History, contentDescription = "Cronologia", tint = VegaColors.TextDim)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = "Impostazioni", tint = VegaColors.TextDim)
                }
            }

            // ---------- Banner ----------
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedVisibility(key.isBlank() && app.prefs.effectiveKey().isBlank() && accounts.none { it.enabled && it.key.isNotBlank() }, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Banner("Per farmi funzionare serve la chiave Gemini.", VegaColors.Amber, "Imposta", onAction = onOpenSettings)
                }
                val available = update as? Updater.State.Available
                val downloading = update as? Updater.State.Downloading
                AnimatedVisibility(available != null || downloading != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    when {
                        downloading != null -> Banner("Scarico l'aggiornamento… ${(downloading.progress * 100).toInt()}%", VegaColors.Cyan)
                        available != null -> Banner("Nuova versione disponibile (build ${available.build})", VegaColors.Cyan, "Aggiorna", detail = available.notes.lines().firstOrNull()) {
                            scope.launch { app.updater.install() }
                        }
                    }
                }
                AnimatedVisibility(error != null && phase == Phase.IDLE, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Banner(error?.message.orEmpty(), VegaColors.Danger, action = "Diagnostica", detail = error?.detail, onAction = onOpenSettings)
                }
            }

            // ---------- Orb + conversazione ----------
            val orbSize by animateDpAsState(if (empty) 290.dp else 128.dp, tween(650), label = "orbSize")
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (empty) Spacer(Modifier.weight(0.6f))
                TalkOrb(
                    phase = phase,
                    level = level,
                    pressed = pushToTalk,
                    modifier = Modifier
                        .size(orbSize)
                        .pressToTalk(onPress = { assistant.pushToTalkStart() }, onRelease = { assistant.pushToTalkEnd() }),
                )
                if (empty) {
                    EmptyState(wakeOn) { assistant.submitText(it) }
                    Spacer(Modifier.weight(1f))
                } else {
                    ConversationList(turns, phase, tier, Modifier.weight(1f))
                }
            }

            // ---------- Sottotitoli dal vivo ----------
            val live = when (phase) {
                Phase.LISTENING -> caption.ifBlank { "Ti ascolto…" }
                Phase.TRANSCRIBING -> caption.ifBlank { "Un attimo…" }
                else -> null
            }
            AnimatedContent(
                targetState = live,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
                label = "live",
            ) { text ->
                if (text != null) {
                    Text(
                        text,
                        style = VegaType.Caption,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 10.dp),
                    )
                } else {
                    Spacer(Modifier.height(0.dp))
                }
            }

            // ---------- Barra di input ----------
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val shape = RoundedCornerShape(28.dp)
                Row(
                    Modifier
                        .weight(1f)
                        .height(56.dp)
                        .clip(shape)
                        .background(VegaColors.Glass)
                        .border(1.dp, VegaColors.Line, shape)
                        .padding(start = 20.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        textStyle = VegaType.Body.copy(fontSize = 16.sp),
                        cursorBrush = SolidColor(VegaColors.Cyan),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (input.isEmpty()) Text("Chiedi qualcosa a Vega…", style = VegaType.Body.copy(fontSize = 16.sp, color = VegaColors.Muted))
                                inner()
                            }
                        },
                    )
                    AnimatedVisibility(input.isNotBlank(), enter = fadeIn(), exit = fadeOut()) {
                        IconButton(onClick = { send() }) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Invia", tint = VegaColors.Cyan)
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                MicButton(
                    busy = phase != Phase.IDLE,
                    listening = phase == Phase.LISTENING,
                    onStop = { assistant.interrupt() },
                    onPress = { assistant.pushToTalkStart() },
                    onRelease = { assistant.pushToTalkEnd() },
                )
            }
        }

        // ---------- Schermata d'ascolto: velo blu, onde, quello che stai dicendo ----------
        AnimatedVisibility(
            visible = phase == Phase.LISTENING || phase == Phase.TRANSCRIBING,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(450, easing = SmoothEasing)),
        ) {
            val curtain = remember { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(Unit) { curtain.animateTo(1f, tween(1_400, easing = androidx.compose.animation.core.LinearEasing)) }
            val shown = SmoothEasing.transform((curtain.value * 1.35f).coerceIn(0f, 1f))
            val awaiting by assistant.awaitingPress.collectAsState()
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        assistant.interrupt()
                    },
            ) {
                WaveCurtain(curtain.value, Modifier.fillMaxSize())
                ListeningWaves(micLevel, Modifier.fillMaxSize().graphicsLayer { alpha = shown }, center = androidx.compose.ui.geometry.Offset(0.5f, 0.5f))
                Text(
                    if (awaiting) "Tieni premuto l'orb e parla" else caption.ifBlank { if (phase == Phase.TRANSCRIBING) "Un attimo…" else "Ti ascolto…" },
                    style = VegaType.Caption.copy(fontSize = 28.sp, lineHeight = 36.sp, color = Color.White),
                    textAlign = TextAlign.Center,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .systemBarsPadding()
                        .padding(top = 64.dp, start = 28.dp, end = 28.dp)
                        .graphicsLayer {
                            alpha = shown
                            translationY = (1f - shown) * -30.dp.toPx()
                        },
                )
                TalkOrb(
                    phase = phase,
                    level = micLevel,
                    pressed = pushToTalk,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(220.dp)
                        .graphicsLayer {
                            alpha = shown
                            scaleX = 0.75f + 0.25f * shown
                            scaleY = 0.75f + 0.25f * shown
                        }
                        .pressToTalk(onPress = { assistant.pushToTalkStart() }, onRelease = { assistant.pushToTalkEnd() }),
                )
                Text(
                    if (pushToTalk) "Rilascia per inviare" else "Tieni premuto l'orb per parlare · tocca fuori per fermare",
                    style = VegaType.BodyDim.copy(color = VegaColors.TextDim),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .systemBarsPadding()
                        .padding(bottom = 96.dp, start = 24.dp, end = 24.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusLine(phase: Phase, wakeOn: Boolean) {
    val (label, color) = when (phase) {
        Phase.IDLE -> (if (wakeOn) "In ascolto di «Ehi Vega»" else "Pronta") to VegaColors.Ok
        Phase.LISTENING -> "Ti ascolto" to VegaColors.Cyan
        Phase.TRANSCRIBING -> "Capisco" to VegaColors.Magenta
        Phase.THINKING -> "Penso" to VegaColors.Magenta
        Phase.SPEAKING -> "Parlo" to VegaColors.Amber
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        StatusDot(color, 6.dp)
        Spacer(Modifier.width(7.dp))
        Text(label.uppercase(), style = VegaType.Label.copy(color = color, fontSize = 10.sp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(wakeOn: Boolean, onSuggestion: (String) -> Unit) {
    val hour = LocalTime.now().hour
    val greeting = when (hour) {
        in 5..11 -> "Buongiorno."
        in 12..17 -> "Buon pomeriggio."
        in 18..22 -> "Buonasera."
        else -> "Ancora sveglio?"
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
        Text(greeting, style = VegaType.Hero, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            if (wakeOn) "Di' «Ehi Vega», tocca l'orb o scrivimi." else "Tocca l'orb per parlare, oppure scrivimi.",
            style = VegaType.BodyDim.copy(fontSize = 15.sp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            listOf(
                "Leggimi i messaggi",
                "Cosa ho domani?",
                "Che tempo fa domani?",
                "Timer di 10 minuti",
                "Che compiti ho?",
            ).forEach { s -> Pill(s, icon = VegaIcons.Sparkle) { onSuggestion(s) } }
        }
    }
}

@Composable
private fun ConversationList(turns: List<Turn>, phase: Phase, tier: Tier?, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(turns.size) {
        if (turns.isNotEmpty()) state.animateScrollToItem(turns.size - 1)
    }
    LazyColumn(
        state = state,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(turns) { turn ->
            if (turn.fromUser) UserLine(turn.text) else VegaLine(turn)
        }
        if (phase == Phase.THINKING) {
            item(key = "thinking") { ThinkingDots(tier) }
        }
    }
}

@Composable
private fun UserLine(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        val shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
        Text(
            text,
            style = VegaType.Body.copy(color = VegaColors.Text),
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(shape)
                .background(Brush.linearGradient(listOf(VegaColors.Cyan.copy(alpha = 0.16f), VegaColors.Violet.copy(alpha = 0.16f))))
                .border(1.dp, VegaColors.Cyan.copy(alpha = 0.18f), shape)
                .padding(horizontal = 16.dp, vertical = 11.dp),
        )
    }
}

@Composable
private fun VegaLine(turn: Turn) {
    Row(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .padding(top = 9.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(VegaColors.Cyan, VegaColors.Violet))),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            SelectionContainer {
                Text(turn.text, style = VegaType.Answer)
            }
            val meta = listOfNotNull(turn.model?.let { GeminiApi.shortName(it) }, turn.detail).joinToString(" · ").ifBlank { null }
            if (meta != null) {
                Spacer(Modifier.height(6.dp))
                Text(meta, style = VegaType.BodyDim.copy(fontSize = 11.sp, color = VegaColors.Muted), maxLines = 2)
            }
        }
    }
}

@Composable
private fun ThinkingDots(tier: Tier?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { StatusDot(VegaColors.Magenta.copy(alpha = 0.6f), 6.dp) }
        if (tier == Tier.DEEP) {
            Spacer(Modifier.width(6.dp))
            Text("ragionamento profondo", style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Magenta))
        }
    }
}

@Composable
private fun MicButton(busy: Boolean, listening: Boolean, onStop: () -> Unit, onPress: () -> Unit, onRelease: () -> Unit) {
    // Mentre pensa o parla il pulsante ferma tutto; altrimenti: tieni premuto per parlare (o tocca per l'ascolto automatico).
    val stopMode = busy && !listening
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(
                if (busy) Brush.linearGradient(listOf(VegaColors.SurfaceHigh, VegaColors.SurfaceHigh))
                else Brush.linearGradient(listOf(VegaColors.Cyan, VegaColors.Violet)),
            )
            .border(1.dp, if (busy) VegaColors.Cyan.copy(alpha = if (listening) 0.9f else 0.4f) else Color.Transparent, CircleShape)
            .then(if (stopMode) Modifier.clickable(onClick = onStop) else Modifier.pressToTalk(onPress, onRelease)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (stopMode) VegaIcons.Stop else VegaIcons.Mic,
            contentDescription = if (stopMode) "Ferma" else "Tieni premuto per parlare",
            tint = if (busy) VegaColors.Cyan else Color.Black,
            modifier = Modifier.size(24.dp),
        )
    }
}

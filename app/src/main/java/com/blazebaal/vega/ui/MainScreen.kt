package com.blazebaal.vega.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.blazebaal.vega.Access
import com.blazebaal.vega.BuildConfig
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.assistant.Turn
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.voice.WakeWordService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(app: VegaApp) {
    val assistant = app.assistant
    val phase by assistant.phase.collectAsState()
    val transcript by assistant.transcript.collectAsState()
    val partial by app.speech.partial.collectAsState()
    val micLevel by app.speech.level.collectAsState()

    var showSetup by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshTick++ }

    val send = {
        assistant.submitText(input)
        input = ""
    }

    Box(Modifier.fillMaxSize().background(VegaColors.Bg)) {
        Starfield(Modifier.fillMaxSize())

        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp),
        ) {
            // Intestazione
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "VEGA",
                        color = VegaColors.Text,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = 10.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    StatusChip(phase)
                }
                IconButton(onClick = { showSetup = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "Impostazioni", tint = VegaColors.Muted)
                }
            }

            // Orb
            Box(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Orb(
                    phase = phase,
                    micLevel = micLevel,
                    modifier = Modifier
                        .size(320.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { assistant.toggleVoice() },
                )
            }

            // Sottotitoli dal vivo
            val caption = when {
                phase == Phase.LISTENING && partial.isNotBlank() -> partial
                phase == Phase.LISTENING -> "Ti ascolto…"
                phase == Phase.THINKING -> "Ci penso…"
                transcript.isEmpty() -> "Tocca l'orb o di' «Ehi Vega»"
                else -> ""
            }
            AnimatedContent(
                targetState = caption,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "caption",
            ) { text ->
                Text(
                    text,
                    color = VegaColors.Text.copy(alpha = 0.9f),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Light,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }

            // Conversazione
            val listState = rememberLazyListState()
            LaunchedEffect(transcript.size) {
                if (transcript.isNotEmpty()) listState.animateScrollToItem(transcript.lastIndex)
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(transcript) { _, turn -> Bubble(turn) }
            }

            // Casella di testo
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(VegaColors.Glass)
                    .border(1.dp, VegaColors.GlassBorder, RoundedCornerShape(28.dp))
                    .padding(start = 20.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    textStyle = TextStyle(color = VegaColors.Text, fontSize = 16.sp),
                    cursorBrush = SolidColor(VegaColors.Cyan),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.weight(1f).padding(vertical = 16.dp),
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) Text("Scrivi a Vega…", color = VegaColors.Muted, fontSize = 16.sp)
                            inner()
                        }
                    },
                )
                IconButton(onClick = { send() }, enabled = input.isNotBlank()) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Invia",
                        tint = if (input.isNotBlank()) VegaColors.Cyan else VegaColors.Muted,
                    )
                }
            }
        }
    }

    if (showSetup) {
        ModalBottomSheet(
            onDismissRequest = { showSetup = false },
            containerColor = VegaColors.Surface,
        ) {
            SetupPanel(app, refreshTick)
        }
    }
}

@Composable
private fun StatusChip(phase: Phase) {
    val (label, color) = when (phase) {
        Phase.IDLE -> "PRONTA" to VegaColors.Ok
        Phase.LISTENING -> "IN ASCOLTO" to VegaColors.Cyan
        Phase.THINKING -> "ELABORO" to VegaColors.Magenta
        Phase.SPEAKING -> "PARLO" to VegaColors.Amber
    }
    val animated by animateColorAsState(color, label = "chip")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(animated))
        Spacer(Modifier.width(8.dp))
        Text(label, color = animated, fontSize = 11.sp, letterSpacing = 3.sp)
    }
}

@Composable
private fun Bubble(turn: Turn) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxWidth(),
        contentAlignment = if (turn.fromUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            turn.text,
            color = if (turn.fromUser) VegaColors.Text else VegaColors.Text.copy(alpha = 0.92f),
            fontSize = 15.sp,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(shape)
                .background(if (turn.fromUser) VegaColors.Cyan.copy(alpha = 0.10f) else VegaColors.Glass)
                .border(
                    1.dp,
                    if (turn.fromUser) VegaColors.Cyan.copy(alpha = 0.25f) else VegaColors.GlassBorder,
                    shape,
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SetupPanel(app: VegaApp, refreshTick: Int) {
    val ctx = LocalContext.current
    val wake by app.settings.wakeWord.collectAsState()
    val announce by app.settings.announceMessages.collectAsState()
    val school by app.settings.schoolApp.collectAsState()

    val notificationsOk = remember(refreshTick) { Access.notificationListener(ctx) }
    val controlOk = remember(refreshTick) { Access.accessibility(ctx) }
    val batteryOk = remember(refreshTick) { Access.unrestrictedBattery(ctx) }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Configurazione", color = VegaColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium)

        val geminiKey by app.settings.geminiKey.collectAsState()
        val hasKey = geminiKey.isNotBlank() || BuildConfig.GEMINI_API_KEY.isNotBlank()
        OutlinedTextField(
            value = geminiKey,
            onValueChange = { app.settings.setGeminiKey(it) },
            label = { Text(if (hasKey) "Chiave Gemini ✓" else "Chiave Gemini (incollala qui)") },
            placeholder = { Text("AIza…") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = VegaColors.Cyan,
                unfocusedBorderColor = if (hasKey) VegaColors.GlassBorder else VegaColors.Amber,
                focusedTextColor = VegaColors.Text,
                unfocusedTextColor = VegaColors.Text,
                focusedLabelColor = VegaColors.Cyan,
                unfocusedLabelColor = if (hasKey) VegaColors.Muted else VegaColors.Amber,
            ),
        )

        ToggleRow("«Ehi Vega» sempre in ascolto", "Notifica fissa, funziona anche a schermo spento", wake) { on ->
            app.settings.setWakeWord(on)
            if (on) WakeWordService.start(ctx) else WakeWordService.stop(ctx)
        }
        ToggleRow("Leggimi i nuovi messaggi", "Annuncia chi ti scrive; poi puoi dire «rispondi…»", announce) {
            app.settings.setAnnounce(it)
        }

        AccessRow("Accesso alle notifiche", "Per leggere e rispondere ai messaggi", notificationsOk) {
            ctx.openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        AccessRow("Controllo del telefono", "Accessibilità: leggere lo schermo e usare le app", controlOk) {
            ctx.openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        AccessRow("Batteria senza restrizioni", "Così il telefono non chiude Vega in background", batteryOk) {
            ctx.openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }

        OutlinedTextField(
            value = school,
            onValueChange = { app.settings.setSchoolApp(it) },
            label = { Text("Nome dell'app della scuola") },
            placeholder = { Text("es. ClasseViva") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = VegaColors.Cyan,
                unfocusedBorderColor = VegaColors.GlassBorder,
                focusedTextColor = VegaColors.Text,
                unfocusedTextColor = VegaColors.Text,
                focusedLabelColor = VegaColors.Cyan,
                unfocusedLabelColor = VegaColors.Muted,
            ),
        )
    }
}

@Composable
private fun GlassCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(VegaColors.Glass)
            .border(1.dp, VegaColors.GlassBorder, shape)
            .padding(16.dp),
    ) { content() }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = VegaColors.Text, fontSize = 16.sp)
                Text(subtitle, color = VegaColors.Muted, fontSize = 13.sp)
            }
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black,
                    checkedTrackColor = VegaColors.Cyan,
                    uncheckedTrackColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
private fun AccessRow(title: String, subtitle: String, granted: Boolean, onClick: () -> Unit) {
    Box(Modifier.clickable(onClick = onClick)) {
        GlassCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (granted) VegaColors.Ok else VegaColors.Amber),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = VegaColors.Text, fontSize = 16.sp)
                    Text(subtitle, color = VegaColors.Muted, fontSize = 13.sp)
                }
                Text(
                    if (granted) "ATTIVO" else "ATTIVA",
                    color = if (granted) VegaColors.Ok else VegaColors.Cyan,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp,
                )
            }
        }
    }
}

private fun Context.openSettings(action: String) {
    runCatching { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

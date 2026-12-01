package com.blazebaal.vega.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Brush
import com.blazebaal.vega.ai.Tier
import com.blazebaal.vega.ai.AiAccount
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.blazebaal.vega.Access
import com.blazebaal.vega.BuildConfig
import com.blazebaal.vega.Diagnostics
import com.blazebaal.vega.Prefs
import com.blazebaal.vega.Routine
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.assistant.WakeWord
import com.blazebaal.vega.proactive.Scheduler
import com.blazebaal.vega.service.VegaService
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType
import com.blazebaal.vega.update.Updater
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.VoskModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private class Category(val id: String, val title: String, val subtitle: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val color: Color)

private val CATEGORIES = listOf(
    Category("ai", "Intelligenza e account", "Gemini, Claude, OpenAI, ordine e richieste gratuite", VegaIcons.Sparkle, VegaColors.Cyan),
    Category("behavior", "Comportamento", "Tieni premuto o parla subito, risposte, overlay", VegaIcons.Tune, VegaColors.Violet),
    Category("listening", "Ascolto", "«Ehi Vega», sensibilità, quando ascoltare", VegaIcons.Mic, VegaColors.Blue),
    Category("voice", "Voce e personalità", "Che voce usa e come si comporta", VegaIcons.Speaker, VegaColors.Magenta),
    Category("messages", "Messaggi", "Lettura dei messaggi e regole", VegaIcons.Chat, VegaColors.Cyan),
    Category("routines", "Routine e promemoria", "Cose che Vega fa da sola", VegaIcons.History, VegaColors.Amber),
    Category("school", "Scuola", "App del registro", VegaIcons.Book, VegaColors.Blue),
    Category("memory", "Cose da ricordare", "Quello che Vega sa di te", VegaIcons.Bookmark, VegaColors.Violet),
    Category("permissions", "Permessi", "Accessibilità, notifiche, microfono…", VegaIcons.Shield, VegaColors.Magenta),
    Category("diagnostics", "Diagnostica", "Controlla rete, chiavi e voce", VegaIcons.Pulse, VegaColors.Amber),
    Category("updates", "Aggiornamenti", "Nuove versioni di Vega", VegaIcons.Download, VegaColors.Cyan),
)

/** Curva morbida in stile iOS. */
private val SmoothEase = androidx.compose.animation.core.CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

@Composable
fun SettingsScreen(app: VegaApp, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    androidx.activity.compose.BackHandler(enabled = page != null) { page = null }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Phase.IDLE, Modifier.fillMaxSize())
        androidx.compose.animation.AnimatedContent(
            targetState = page,
            transitionSpec = {
                val forward = targetState != null
                val dur = 420
                if (forward) {
                    (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(dur, easing = SmoothEase)) { it / 3 } +
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(dur, easing = SmoothEase))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(dur, easing = SmoothEase)) { -it / 6 } +
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(dur / 2)))
                } else {
                    (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(dur, easing = SmoothEase)) { -it / 6 } +
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(dur, easing = SmoothEase))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(dur, easing = SmoothEase)) { it / 3 } +
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(dur / 2)))
                }
            },
            label = "settingsPage",
        ) { current ->
            val category = CATEGORIES.firstOrNull { it.id == current }
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                TopBar(category?.title ?: "Impostazioni", { if (current == null) onBack() else page = null })
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 40.dp),
                ) {
                    when (current) {
                        null -> {
                            Spacer(Modifier.height(6.dp))
                            GlassCard {
                                CATEGORIES.forEachIndexed { i, c ->
                                    if (i > 0) RowDivider()
                                    CategoryRow(c) { page = c.id }
                                }
                            }
                            Spacer(Modifier.height(24.dp))
                            Text(
                                "Vega ${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE}",
                                style = VegaType.BodyDim.copy(color = VegaColors.Muted),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                            )
                        }
                        "ai" -> {
                            AccountsSection(app, ctx)
                            IntelligenceSection(app, ctx)
                            SavingSection(app)
                        }
                        "behavior" -> BehaviorSection(app, ctx, tick)
                        "listening" -> ListeningSection(app, ctx, tick)
                        "voice" -> {
                            VoiceSection(app)
                            PersonalitySection(app)
                        }
                        "messages" -> MessagesSection(app, ctx, tick)
                        "routines" -> RoutinesSection(app)
                        "school" -> SchoolSection(app)
                        "memory" -> MemorySection(app)
                        "permissions" -> PermissionsSection(ctx, tick) { permissionLauncher.launch(it) }
                        "diagnostics" -> DiagnosticsSection(app)
                        "updates" -> UpdatesSection(app, scope)
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(c: Category, onClick: () -> Unit) {
    SettingRow(
        title = c.title,
        subtitle = c.subtitle,
        onClick = onClick,
        leading = {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Brush.linearGradient(listOf(c.color.copy(alpha = 0.95f), c.color.copy(alpha = 0.55f)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(c.icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        },
        trailing = { Icon(VegaIcons.Chevron, null, tint = VegaColors.Muted, modifier = Modifier.size(20.dp)) },
    )
}

/** Gruppo di scelte una sotto l'altra, con la spunta su quella attiva. */
@Composable
private fun ChoiceGroup(title: String, description: String?, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Text(title, style = VegaType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(horizontal = 18.dp))
        if (description != null) {
            Spacer(Modifier.height(2.dp))
            Text(description, style = VegaType.BodyDim, modifier = Modifier.padding(horizontal = 18.dp))
        }
        Spacer(Modifier.height(4.dp))
        options.forEach { (value, label) ->
            val on = value == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(value) }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = VegaType.Body.copy(color = if (on) VegaColors.Text else VegaColors.TextDim), modifier = Modifier.weight(1f))
                androidx.compose.animation.AnimatedVisibility(on, enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                    Icon(Icons.Filled.Check, null, tint = VegaColors.Cyan, modifier = Modifier.size(20.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

// ------------------------------------------------------------------ Comportamento

@Composable
private fun BehaviorSection(app: VegaApp, ctx: Context, tick: Int) {
    val talkMode by app.prefs.wakeTalkMode.state.collectAsState()
    val followUp by app.prefs.followUp.state.collectAsState()
    val speak by app.prefs.speakReplies.state.collectAsState()
    val hide by app.prefs.overlayHide.state.collectAsState()
    val anim by app.prefs.animations.state.collectAsState()
    val overlay by app.prefs.overlay.state.collectAsState()
    val haptics by app.prefs.haptics.state.collectAsState()
    val overlayAllowed = remember(tick) { Access.overlay(ctx) }

    SectionHeader("Dopo «Ehi Vega»")
    GlassCard {
        ChoiceGroup(
            "Come parlare",
            "Con «tieni premuto» compare l'orb e Vega aspetta che lo tieni premuto: niente attivazioni a vuoto.",
            listOf(
                "auto" to "Ascolta subito, non serve toccare",
                "hold_headphones" to "Tieni premuto solo con le cuffie",
                "hold_no_headphones" to "Tieni premuto solo senza cuffie",
                "hold" to "Tieni premuto sempre",
            ),
            talkMode,
        ) { app.prefs.wakeTalkMode.set(it) }
        RowDivider()
        ChoiceGroup(
            "Dopo la risposta",
            "Se Vega resta in ascolto puoi continuare a parlare senza ridire «Ehi Vega».",
            listOf(
                "question" to "Continua ad ascoltare solo se mi fa una domanda",
                "always" to "Continua sempre (conversazione)",
                "never" to "Smetti di ascoltare",
            ),
            followUp,
        ) { app.prefs.followUp.set(it) }
    }

    SectionHeader("Risposte")
    GlassCard {
        ChoiceGroup(
            "Leggi le risposte ad alta voce",
            null,
            listOf(
                "always" to "Sempre",
                "voice" to "Solo se ho chiesto a voce",
                "headphones" to "Solo con le cuffie",
                "never" to "Mai, mostra solo il testo",
            ),
            speak,
        ) { app.prefs.speakReplies.set(it) }
    }

    SectionHeader("Sopra le altre app")
    GlassCard {
        ToggleRow("Orb sopra le altre app", "Quando parli con Vega fuori dall'app compare a schermo intero, come Gemini. Indietro per chiudere.", overlay && overlayAllowed) { on ->
            if (on && !overlayAllowed) {
                ctx.openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            }
            app.prefs.overlay.set(on)
        }
        RowDivider()
        ChoiceGroup(
            "Chiudi dopo la risposta",
            null,
            listOf("short" to "Dopo 8 secondi", "normal" to "Dopo 45 secondi", "long" to "Dopo 2 minuti"),
            hide,
        ) { app.prefs.overlayHide.set(it) }
    }

    SectionHeader("Sensazioni")
    GlassCard {
        ToggleRow("Vibrazioni", "Un tocco leggero quando premi l'orb, quando lo rilasci e quando Vega ti sente.", haptics) { app.prefs.haptics.set(it) }
        RowDivider()
        ChoiceGroup(
            "Animazioni",
            "«Ridotte» consuma meno batteria.",
            listOf("full" to "Complete", "reduced" to "Ridotte"),
            anim,
        ) { app.prefs.animations.set(it) }
    }
}

// ------------------------------------------------------------------ Diagnostica

@Composable
private fun DiagnosticsSection(app: VegaApp) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Diagnostics.Check>>(emptyList()) }
    val lastError by app.gemini.lastError.collectAsState()

    SectionHeader("Diagnostica")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            Text("Controlla rete, chiave, modelli e voce in un colpo solo.", style = VegaType.BodyDim)
            Spacer(Modifier.height(12.dp))
            PrimaryButton(if (running) "Controllo…" else "Esegui la diagnostica", enabled = !running) {
                running = true
                scope.launch {
                    results = runCatching { Diagnostics.run(app) }.getOrElse { listOf(Diagnostics.Check("Errore", false, it.message ?: "")) }
                    running = false
                }
            }
            results.forEach { c ->
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 6.dp)) { StatusDot(if (c.ok) VegaColors.Ok else VegaColors.Danger) }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(c.name, style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
                        Text(c.detail, style = VegaType.BodyDim.copy(fontSize = 12.sp))
                    }
                }
            }
            val crash = remember { app.lastCrash() }
            if (crash != null) {
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                Spacer(Modifier.height(14.dp))
                Text("Ultimo crash", style = VegaType.Body.copy(fontWeight = FontWeight.Medium, color = VegaColors.Danger))
                Text(crash.lines().take(6).joinToString("\n"), style = VegaType.BodyDim.copy(fontSize = 11.sp))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Copia") { clipboard.setText(androidx.compose.ui.text.AnnotatedString(crash)) }
                    Pill("Cancella") { app.clearCrash() }
                }
            }
            if (results.isEmpty() && lastError != null) {
                Spacer(Modifier.height(12.dp))
                Text("Ultimo errore: $lastError", style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Muted))
            }
        }
    }
}

// ------------------------------------------------------------------ Intelligenza

@Composable
private fun IntelligenceSection(app: VegaApp, ctx: Context) {
    val model by app.prefs.chatModel.state.collectAsState()

    SectionHeader("Modelli Gemini")
    GlassCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            Text("Modello", style = VegaType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(start = 18.dp, top = 10.dp))
            GeminiApi.SELECTABLE.forEach { (id, label) ->
                SettingRow(
                    title = label,
                    onClick = { app.prefs.chatModel.set(id) },
                    trailing = { if (model == id) Icon(Icons.Filled.Check, null, tint = VegaColors.Cyan) },
                )
            }
            Text(
                "In automatico: saluti e domande brevi → modello veloce; richieste normali → Flash; presentazioni, ricerche, analisi → modello più potente con ragionamento alto. Se un modello è pieno o non disponibile passa al successivo.",
                style = VegaType.BodyDim.copy(fontSize = 12.sp),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ Risparmio e quote

@Composable
private fun SavingSection(app: VegaApp) {
    val scope = rememberCoroutineScope()
    val quick by app.prefs.quickCommands.state.collectAsState()
    val local by app.prefs.localBrain.state.collectAsState()
    val nano by app.localBrain.status.collectAsState()
    val usage by app.gemini.usage.collectAsState()

    SectionHeader("Richieste gratuite")
    GlassCard {
        ToggleRow(
            "Comandi rapidi sul telefono",
            "Timer, sveglie, musica, volume, torcia, ora, apri app, chiama: istantanei e senza consumare richieste.",
            quick,
        ) { app.prefs.quickCommands.set(it) }
        RowDivider()
        ToggleRow(
            "Cervello sul telefono (Gemini Nano)",
            "Chiacchiere e domande semplici senza internet né quote; risponde anche quando le richieste gratuite finiscono.",
            local,
        ) { on ->
            app.prefs.localBrain.set(on)
            if (on) scope.launch { app.localBrain.prepare(download = false) }
        }
        if (local) {
            Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 14.dp)) {
                Text(nano, style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Cyan))
                Spacer(Modifier.height(8.dp))
                Pill("Prepara / scarica") { scope.launch { app.localBrain.prepare(download = true) } }
            }
        }
        RowDivider()
        Column(Modifier.padding(18.dp)) {
            Text("Uso di oggi", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text(
                "I limiti gratuiti valgono per progetto Google e ripartono ogni giorno alle 9 (ora italiana). I Flash-Lite ne hanno molti di più dei Flash: Vega li usa per primi.",
                style = VegaType.BodyDim,
            )
            Spacer(Modifier.height(10.dp))
            GeminiApi.ALL_MODELS.forEach { model ->
                val count = usage[model] ?: 0
                val reset = app.gemini.quotaResetAt(model)
                if (count > 0 || reset != null) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(if (reset != null) VegaColors.Danger else VegaColors.Ok, 6.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(GeminiApi.shortName(model), style = VegaType.Body.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
                        Text(
                            "$count richieste" + (reset?.let { " · finite fino alle ${GeminiApi.hhmm(it)}" } ?: ""),
                            style = VegaType.BodyDim.copy(fontSize = 12.sp),
                        )
                    }
                }
            }
            if (usage.isEmpty()) Text("Nessuna richiesta oggi.", style = VegaType.BodyDim.copy(fontSize = 12.sp))
        }
    }
}

// ------------------------------------------------------------------ Personalità

@Composable
private fun PersonalitySection(app: VegaApp) {
    val instructions by app.prefs.customInstructions.state.collectAsState()
    SectionHeader("Personalità e istruzioni")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            Text("Come deve comportarsi Vega", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Scrivi qui le tue regole, oppure dille a voce («d'ora in poi rispondimi in modo più breve»).", style = VegaType.BodyDim)
            Spacer(Modifier.height(12.dp))
            InputField(
                value = instructions,
                onChange = { app.prefs.customInstructions.set(it) },
                placeholder = "es. Chiamami capo. Rispondi in modo diretto. Quando ti chiedo ricette dammi solo ingredienti e passaggi.",
                singleLine = false,
            )
        }
    }
}

// ------------------------------------------------------------------ Voce

@Composable
private fun VoiceSection(app: VegaApp) {
    val scope = rememberCoroutineScope()
    val engine by app.prefs.voiceEngine.state.collectAsState()
    val voice by app.prefs.geminiVoice.state.collectAsState()
    val style by app.prefs.voiceStyle.state.collectAsState()
    val rate by app.prefs.systemRate.state.collectAsState()
    val inUse by app.speaker.engineInUse.collectAsState()
    val voiceError by app.speaker.lastError.collectAsState()

    SectionHeader("Voce")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Gemini · naturale", selected = engine == Prefs.ENGINE_GEMINI) { app.prefs.voiceEngine.set(Prefs.ENGINE_GEMINI) }
                Pill("Voce del telefono", selected = engine == Prefs.ENGINE_SYSTEM) { app.prefs.voiceEngine.set(Prefs.ENGINE_SYSTEM) }
            }
            if (inUse.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text("Ultima risposta letta con: $inUse", style = VegaType.BodyDim.copy(fontSize = 12.sp))
            }
            if (engine == Prefs.ENGINE_GEMINI && voiceError != null) {
                Spacer(Modifier.height(6.dp))
                Text("La voce Gemini non ha funzionato: $voiceError", style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Amber))
            }
        }
        if (engine == Prefs.ENGINE_GEMINI) {
            RowDivider()
            Column(Modifier.padding(vertical = 14.dp)) {
                Text("Scegli la voce (tocca per sentirla)", style = VegaType.BodyDim, modifier = Modifier.padding(horizontal = 18.dp))
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Speaker.VOICES.forEach { (name, description) ->
                        VoiceChip(name, description, selected = voice == name) {
                            app.prefs.geminiVoice.set(name)
                            scope.launch {
                                app.speaker.stop()
                                app.speaker.speak("Ciao, sono Vega. Ti piace questa voce?", voiceOverride = name)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column(Modifier.padding(horizontal = 18.dp)) {
                    Text("Stile", style = VegaType.BodyDim)
                    Spacer(Modifier.height(8.dp))
                    InputField(value = style, onChange = { app.prefs.voiceStyle.set(it) }, placeholder = "es. calma e rilassata")
                }
            }
        } else {
            RowDivider()
            Column(Modifier.padding(18.dp)) {
                Text("Velocità: ${"%.2f".format(rate)}×", style = VegaType.BodyDim)
                Slider(
                    value = rate,
                    onValueChange = { app.prefs.systemRate.set(it) },
                    valueRange = 0.7f..1.6f,
                    colors = SliderDefaults.colors(thumbColor = VegaColors.Cyan, activeTrackColor = VegaColors.Cyan, inactiveTrackColor = VegaColors.Line),
                )
                Pill("Prova la voce", icon = VegaIcons.Speaker) { scope.launch { app.speaker.speak("Ciao, sono Vega. Così ti sento bene?") } }
            }
        }
    }
}

@Composable
private fun VoiceChip(name: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .clip(shape)
            .background(if (selected) VegaColors.Cyan.copy(alpha = 0.14f) else VegaColors.Glass)
            .border(1.dp, if (selected) VegaColors.Cyan.copy(alpha = 0.7f) else VegaColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(name, style = VegaType.Body.copy(fontWeight = FontWeight.Medium, color = if (selected) VegaColors.Text else VegaColors.TextDim))
        Text(description, style = VegaType.BodyDim.copy(fontSize = 12.sp))
    }
}

// ------------------------------------------------------------------ Ascolto

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListeningSection(app: VegaApp, ctx: Context, tick: Int) {
    val scope = rememberCoroutineScope()
    val wake by app.prefs.wakeWord.state.collectAsState()
    val phrase by app.prefs.wakePhrase.state.collectAsState()
    val aliases by app.prefs.wakeAliases.state.collectAsState()
    val sensitivity by app.prefs.wakeSensitivity.state.collectAsState()
    val wakeInfo by app.voice.wakeInfo.collectAsState()
    val wakeWhen by app.prefs.wakeWhen.state.collectAsState()
    val overlay by app.prefs.overlay.state.collectAsState()
    val haptics by app.prefs.haptics.state.collectAsState()
    val live by app.prefs.liveTranscription.state.collectAsState()
    val pause by app.prefs.endPause.state.collectAsState()
    val modelState by app.voskModels.state.collectAsState()
    val overlayAllowed = remember(tick) { Access.overlay(ctx) }

    var training by remember { mutableStateOf(false) }
    var trainingStep by remember { mutableIntStateOf(0) }
    val heard = remember { mutableStateListOf<String>() }

    SectionHeader("Ascolto")
    GlassCard {
        ToggleRow("Parola d'attivazione", "Ascolta sempre, anche a schermo spento. Il riconoscimento avviene sul telefono.", wake) { on ->
            app.prefs.wakeWord.set(on)
            if (on) {
                scope.launch { if (app.voskModels.ensure()) VegaService.start(ctx) }
            } else {
                VegaService.stop(ctx)
            }
        }
        val status = when (val s = modelState) {
            is VoskModels.State.Downloading -> "Scarico il modello vocale offline (circa 50 MB)… ${(s.progress * 100).toInt()}%"
            VoskModels.State.Unpacking -> "Preparo il modello vocale…"
            VoskModels.State.Loading -> if (wake) "Carico il modello vocale…" else null
            is VoskModels.State.Failed -> "Errore col modello vocale: ${s.message}"
            else -> null
        }
        if (status != null) {
            Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 14.dp)) {
                Text(status, style = VegaType.BodyDim.copy(fontSize = 12.sp))
                if (modelState is VoskModels.State.Downloading) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (modelState as VoskModels.State.Downloading).progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = VegaColors.Cyan,
                        trackColor = VegaColors.Line,
                    )
                }
            }
        }
        RowDivider()
        Column(Modifier.padding(18.dp)) {
            Text("Frase", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Meglio due parole facili da distinguere, tipo «ehi vega» o «ok computer».", style = VegaType.BodyDim)
            Spacer(Modifier.height(10.dp))
            InputField(value = phrase, onChange = { app.prefs.wakePhrase.set(it.lowercase()) }, placeholder = "ehi vega")
            if (wakeInfo.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(wakeInfo, style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Cyan))
            }
            Spacer(Modifier.height(14.dp))
            Text("Quando ascoltare", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Quando non deve ascoltare, Vega spegne proprio il microfono.", style = VegaType.BodyDim)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "headphones" to "Schermo acceso o con le cuffie",
                    "screen_on" to "Solo a schermo acceso",
                    "unlocked" to "Solo da sbloccato",
                    "always" to "Sempre",
                ).forEach { (value, label) ->
                    Pill(label, selected = wakeWhen == value) {
                        app.prefs.wakeWhen.set(value)
                        app.voice.refreshWake()
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Sensibilità", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Alta: ti sente anche se la dici piano, ma può attivarsi per sbaglio.", style = VegaType.BodyDim)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.85f to "Bassa", 0.7f to "Normale", 0.55f to "Alta").forEach { (v, label) ->
                    Pill(label, selected = kotlin.math.abs(sensitivity - v) < 0.01f) { app.prefs.wakeSensitivity.set(v) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Allenamento", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text(
                "Dilla 3 volte: Vega impara come il riconoscimento offline sente la TUA voce e da lì in poi ti capisce molto meglio.",
                style = VegaType.BodyDim,
            )
            Spacer(Modifier.height(12.dp))
            if (training) {
                Text(
                    if (trainingStep == 0) "Preparo…" else "Di' «$phrase» adesso ($trainingStep di 3)",
                    style = VegaType.Caption.copy(fontSize = 18.sp, color = VegaColors.Cyan),
                )
            } else {
                PrimaryButton("Allena la parola d'attivazione") {
                    training = true
                    trainingStep = 0
                    heard.clear()
                    scope.launch {
                        if (app.voskModels.ensure()) {
                            for (i in 1..3) {
                                trainingStep = i
                                val u = app.voice.record(preRollMs = 0, endPauseMs = 700, maxMs = 4_000, noSpeechMs = 6_000)
                                val text = WakeWord.normalize(u?.localText.orEmpty())
                                if (text.length >= 4) heard.add(text)
                            }
                            if (heard.isNotEmpty()) app.prefs.wakeAliases.set((app.prefs.wakeAliases.value + heard).distinct().takeLast(12))
                        }
                        training = false
                    }
                }
            }
            if (aliases.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text("Varianti imparate", style = VegaType.BodyDim)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    aliases.forEach { a ->
                        Pill("«$a»  ✕") { app.prefs.wakeAliases.set(aliases - a) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Togli quelle troppo comuni (es. una parola che dici spesso), altrimenti Vega si attiva per sbaglio.", style = VegaType.BodyDim.copy(fontSize = 12.sp))
            }
        }
        RowDivider()
        ToggleRow(
            "Trascrizione in tempo reale",
            "Usa il modello di Google dedicato al riconoscimento vocale: capisce meglio e mostra le parole mentre parli.",
            live,
        ) { app.prefs.liveTranscription.set(it) }
        RowDivider()
        Column(Modifier.padding(18.dp)) {
            Text("Pausa prima di rispondere", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(2.dp))
            Text("Quanto silenzio aspetta per capire che hai finito.", style = VegaType.BodyDim)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(650f to "Corta", 900f to "Normale", 1400f to "Lunga").forEach { (ms, label) ->
                    Pill(label, selected = pause == ms) { app.prefs.endPause.set(ms) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Messaggi

@Composable
private fun MessagesSection(app: VegaApp, ctx: Context, tick: Int) {
    val proactive by app.prefs.proactive.state.collectAsState()
    val rules by app.prefs.messageRules.state.collectAsState()
    val mode by app.prefs.announceMode.state.collectAsState()
    val onlyHeadphones by app.prefs.announceOnlyHeadphones.state.collectAsState()
    val access = remember(tick) { Access.notificationListener(ctx) }

    SectionHeader("Messaggi")
    GlassCard {
        SettingRow(
            "Accesso ai messaggi",
            if (access) "Attivo: Vega può leggere e rispondere" else "Serve per leggere e rispondere ai messaggi",
            onClick = { ctx.openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            leading = { StatusDot(if (access) VegaColors.Ok else VegaColors.Amber) },
        )
        RowDivider()
        ToggleRow(
            "Valuta i messaggi in arrivo",
            "Vega legge ogni messaggio, decide se è importante con le tue regole e ti avvisa con un riassunto e una risposta pronta.",
            proactive,
        ) { app.prefs.proactive.set(it) }
        if (proactive) {
            Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 16.dp)) {
                Text("Le tue regole", style = VegaType.BodyDim)
                Spacer(Modifier.height(8.dp))
                InputField(
                    value = rules,
                    onChange = { app.prefs.messageRules.set(it) },
                    placeholder = "es. Se scrive mamma è sempre importante.\nIgnora il gruppo del calcetto.\nAvvisami se qualcuno chiede di vederci.",
                    singleLine = false,
                )
            }
        }
        RowDivider()
        Column(Modifier.padding(18.dp)) {
            Text("Leggimeli ad alta voce", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Dopo la lettura puoi dire «rispondi…» senza la parola d'attivazione.", style = VegaType.BodyDim)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("No", selected = mode == "off") { app.prefs.announceMode.set("off") }
                Pill("Solo importanti", selected = mode == "important") { app.prefs.announceMode.set("important") }
                Pill("Tutti", selected = mode == "all") { app.prefs.announceMode.set("all") }
            }
        }
        RowDivider()
        ToggleRow("Solo con le cuffie", "Legge ad alta voce solo se hai cuffie collegate.", onlyHeadphones) {
            app.prefs.announceOnlyHeadphones.set(it)
        }
    }
}

// ------------------------------------------------------------------ Routine

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutinesSection(app: VegaApp) {
    val routines by app.prefs.routines.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf("07:30") }
    var prompt by remember { mutableStateOf("") }
    val days = remember { mutableStateListOf<Int>() }
    val dayNames = listOf("L", "M", "M", "G", "V", "S", "D")

    SectionHeader("Routine")
    GlassCard {
        if (routines.isEmpty() && !adding) {
            Text(
                "A un orario Vega fa qualcosa da sola: «ogni mattina alle 7:30 dimmi meteo, agenda e compiti». Puoi anche chiederlo a voce.",
                style = VegaType.BodyDim,
                modifier = Modifier.padding(18.dp),
            )
        }
        routines.forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            val dayText = if (r.days.isEmpty()) "tutti i giorni" else r.days.sorted().joinToString(" ") { dayNames[it - 1] }
            SettingRow(
                title = "%02d:%02d · %s".format(r.hour, r.minute, dayText),
                subtitle = r.prompt,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VegaSwitch(r.enabled) { on ->
                            val updated = r.copy(enabled = on)
                            app.prefs.saveRoutines(routines.map { if (it.id == r.id) updated else it })
                            if (on) Scheduler.schedule(app, updated) else Scheduler.cancel(app, r.id)
                        }
                        IconButton(onClick = {
                            app.prefs.saveRoutines(routines.filter { it.id != r.id })
                            Scheduler.cancel(app, r.id)
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = "Elimina", tint = VegaColors.Muted, modifier = Modifier.size(18.dp))
                        }
                    }
                },
            )
        }
        if (adding) {
            if (routines.isNotEmpty()) RowDivider()
            Column(Modifier.padding(18.dp)) {
                Text("Orario", style = VegaType.BodyDim)
                Spacer(Modifier.height(6.dp))
                InputField(value = time, onChange = { time = it }, placeholder = "07:30")
                Spacer(Modifier.height(12.dp))
                Text("Giorni (nessuno = tutti)", style = VegaType.BodyDim)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    dayNames.forEachIndexed { idx, name ->
                        val d = idx + 1
                        Pill(name, selected = d in days) { if (d in days) days.remove(d) else days.add(d) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Cosa deve fare", style = VegaType.BodyDim)
                Spacer(Modifier.height(6.dp))
                InputField(value = prompt, onChange = { prompt = it }, placeholder = "es. Dimmi che tempo fa, cosa ho in agenda e se ho messaggi importanti", singleLine = false)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Salva") {
                        val parts = time.split(":").mapNotNull { it.trim().toIntOrNull() }
                        if (parts.isNotEmpty() && prompt.isNotBlank()) {
                            val routine = Routine(hour = parts[0].coerceIn(0, 23), minute = parts.getOrElse(1) { 0 }.coerceIn(0, 59), days = days.toSet(), prompt = prompt.trim())
                            app.prefs.saveRoutines(routines + routine)
                            Scheduler.schedule(app, routine)
                            adding = false
                            prompt = ""
                            days.clear()
                        }
                    }
                    Pill("Annulla") { adding = false }
                }
            }
        } else {
            Box(Modifier.padding(18.dp)) {
                Pill("Nuova routine", icon = VegaIcons.NewChat) { adding = true }
            }
        }
    }
}

// ------------------------------------------------------------------ Permessi

@Composable
private fun PermissionsSection(ctx: Context, tick: Int, request: (Array<String>) -> Unit) {
    val items = remember(tick) {
        listOf(
            PermItem("Microfono", "Per sentirti", Access.microphone(ctx)) { request(arrayOf(Manifest.permission.RECORD_AUDIO)) },
            PermItem("Calendario", "Leggere e creare eventi", Access.granted(ctx, Manifest.permission.READ_CALENDAR) && Access.granted(ctx, Manifest.permission.WRITE_CALENDAR)) {
                request(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            },
            PermItem("Contatti e chiamate", "«Chiama Marco»", Access.granted(ctx, Manifest.permission.READ_CONTACTS) && Access.granted(ctx, Manifest.permission.CALL_PHONE)) {
                request(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
            },
            PermItem("SMS", "Inviare SMS a voce", Access.granted(ctx, Manifest.permission.SEND_SMS)) {
                request(arrayOf(Manifest.permission.SEND_SMS))
            },
            PermItem(
                "Foto",
                "Inviare le ultime foto a voce",
                Access.granted(ctx, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE),
            ) {
                request(arrayOf(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE))
            },
            PermItem("Controllo del telefono", "Accessibilità: leggere lo schermo e usare le app", Access.accessibility(ctx)) {
                ctx.openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            PermItem("Notifiche di Vega", "Avvisi, promemoria, routine", Build.VERSION.SDK_INT < 33 || Access.granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
                if (Build.VERSION.SDK_INT >= 33) request(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            },
            PermItem("Batteria senza limiti", "Così Samsung non chiude Vega e non le toglie internet", Access.unrestrictedBattery(ctx)) {
                ctx.openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            },
            PermItem("Installare aggiornamenti", "Per l'aggiornatore automatico", Access.installUpdates(ctx)) {
                ctx.openSettings(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            },
        )
    }

    SectionHeader("Permessi")
    GlassCard {
        items.forEachIndexed { i, item ->
            if (i > 0) RowDivider()
            SettingRow(
                title = item.title,
                subtitle = item.subtitle,
                onClick = item.action,
                leading = { StatusDot(if (item.granted) VegaColors.Ok else VegaColors.Amber) },
                trailing = {
                    Text(
                        if (item.granted) "OK" else "ATTIVA",
                        style = VegaType.Label.copy(color = if (item.granted) VegaColors.Ok else VegaColors.Cyan, fontSize = 10.sp),
                    )
                },
            )
        }
        RowDivider()
        SettingRow(
            "Dati e internet di Vega",
            "Se la diagnostica dice che la rete è bloccata: consenti dati in background e con Risparmio dati",
            onClick = {
                ctx.openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
            },
            leading = { StatusDot(VegaColors.Cyan) },
        )
    }
    Text(
        "Se «Controllo del telefono» è disattivato e non si attiva: Impostazioni → App → Vega → ⋮ → «Consenti impostazioni con restrizioni».",
        style = VegaType.BodyDim.copy(fontSize = 12.sp),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
    )
}

// ------------------------------------------------------------------ Scuola

@Composable
private fun SchoolSection(app: VegaApp) {
    val school by app.prefs.schoolApp.state.collectAsState()
    SectionHeader("Scuola")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            Text("Nome dell'app della scuola", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Poi chiedi «che compiti ho per domani?».", style = VegaType.BodyDim)
            Spacer(Modifier.height(12.dp))
            InputField(value = school, onChange = { app.prefs.schoolApp.set(it) }, placeholder = "es. didUP")
        }
    }
}

// ------------------------------------------------------------------ Memoria

@Composable
private fun MemorySection(app: VegaApp) {
    val notes by app.prefs.notes.state.collectAsState()
    SectionHeader("Cose da ricordare")
    GlassCard {
        if (notes.isEmpty()) {
            Text("Di' «ricordati che…» e Vega se lo segna qui.", style = VegaType.BodyDim, modifier = Modifier.padding(18.dp))
        }
        notes.forEachIndexed { i, note ->
            if (i > 0) RowDivider()
            SettingRow(note, trailing = {
                IconButton(onClick = { app.prefs.removeNote(note) }) {
                    Icon(Icons.Filled.Close, contentDescription = "Dimentica", tint = VegaColors.Muted, modifier = Modifier.size(18.dp))
                }
            })
        }
    }
}

// ------------------------------------------------------------------ Aggiornamenti

@Composable
private fun UpdatesSection(app: VegaApp, scope: CoroutineScope) {
    val state by app.updater.state.collectAsState()
    val auto by app.prefs.autoUpdate.state.collectAsState()
    SectionHeader("Aggiornamenti")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            val text = when (val s = state) {
                Updater.State.Idle -> "Versione installata: build ${app.updater.currentBuild}"
                Updater.State.Checking -> "Controllo…"
                Updater.State.UpToDate -> "Hai l'ultima versione (build ${app.updater.currentBuild})."
                is Updater.State.Available -> "Disponibile la build ${s.build}" + (if (s.notes.isNotBlank()) ": ${s.notes.lines().first()}" else "")
                is Updater.State.Downloading -> "Scarico la build ${s.build}… ${(s.progress * 100).toInt()}%"
                Updater.State.Installing -> "Installazione: conferma sullo schermo."
                is Updater.State.Failed -> "Errore: ${s.message}"
            }
            Text(text, style = VegaType.Body)
            Spacer(Modifier.height(12.dp))
            if (state is Updater.State.Available) {
                PrimaryButton("Aggiorna ora") { scope.launch { app.updater.install() } }
            } else {
                Pill("Controlla ora", icon = VegaIcons.Download) { scope.launch { app.updater.check(force = true) } }
            }
        }
        RowDivider()
        ToggleRow("Controlla da sola", "All'apertura di Vega cerca nuove versioni.", auto) { app.prefs.autoUpdate.set(it) }
    }
}

// ------------------------------------------------------------------ Account AI

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountsSection(app: VegaApp, ctx: Context) {
    val accounts by app.prefs.accounts.collectAsState()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<String?>(null) }
    val testResult = remember { mutableStateOf<Pair<String, String>?>(null) }
    var tick by remember { mutableIntStateOf(0) }

    fun save(list: List<AiAccount>) = app.prefs.saveAccounts(list)
    fun update(acc: AiAccount) = save(accounts.map { if (it.id == acc.id) acc else it })
    fun move(index: Int, delta: Int) {
        val to = index + delta
        if (to !in accounts.indices) return
        val list = accounts.toMutableList()
        val item = list.removeAt(index)
        list.add(to, item)
        save(list)
    }

    SectionHeader("Account AI e priorità")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            Text(
                "Vega usa il primo account della lista; quando finisce le richieste o non risponde passa da solo al successivo. " +
                    "La conversazione e i ricordi restano gli stessi: cambia solo il «cervello». Metti in fondo quelli a pagamento.",
                style = VegaType.BodyDim,
            )
        }
        accounts.forEachIndexed { index, acc ->
            RowDivider()
            key(acc.id, tick) {
                val pause = app.router.pauseInfo(acc.id)
                val hasKey = app.router.hasKey(acc)
                val status = when {
                    !acc.enabled -> "disattivato"
                    !hasKey -> "manca la chiave"
                    pause != null -> "in pausa fino alle ${GeminiApi.hhmm(pause.first)} · ${pause.second}"
                    else -> "pronto"
                }
                SettingRow(
                    title = "${index + 1}. ${acc.label.ifBlank { AiAccount.providerName(acc.provider) }}",
                    subtitle = "${AiAccount.providerName(acc.provider)} · $status",
                    onClick = { open = if (open == acc.id) null else acc.id },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("▲", style = VegaType.Body.copy(color = if (index > 0) VegaColors.Cyan else VegaColors.Muted), modifier = Modifier.clickable { move(index, -1) }.padding(8.dp))
                            Text("▼", style = VegaType.Body.copy(color = if (index < accounts.lastIndex) VegaColors.Cyan else VegaColors.Muted), modifier = Modifier.clickable { move(index, 1) }.padding(8.dp))
                            VegaSwitch(acc.enabled) { update(acc.copy(enabled = it)) }
                        }
                    },
                )
                if (open == acc.id) {
                    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Nome", style = VegaType.Label)
                        InputField(acc.label, { update(acc.copy(label = it)) }, "Es. Claude di lavoro")
                        run {
                            var reveal by remember { mutableStateOf(false) }
                            Text("Chiave API", style = VegaType.Label)
                            InputField(
                                acc.key, { update(acc.copy(key = it.trim())) }, "Incolla qui la chiave", secret = !reveal,
                                trailing = {
                                    Text(
                                        if (reveal) "NASCONDI" else "MOSTRA",
                                        style = VegaType.Label.copy(color = VegaColors.Cyan, fontSize = 10.sp),
                                        modifier = Modifier.clickable { reveal = !reveal }.padding(8.dp),
                                    )
                                },
                            )
                            if (acc.provider == AiAccount.CUSTOM || acc.provider == AiAccount.OPENAI) {
                                Text("Indirizzo API (vuoto = OpenAI)", style = VegaType.Label)
                                InputField(acc.baseUrl, { update(acc.copy(baseUrl = it.trim())) }, "https://api.openai.com/v1")
                            }
                            if (acc.provider == AiAccount.GEMINI) {
                                Text("I modelli Gemini si scelgono da soli (più sotto puoi fissarne uno). Chiave da Google AI Studio: inizia con «AQ.» o «AIza».", style = VegaType.BodyDim.copy(fontSize = 12.sp))
                                return@run
                            }
                            Text("Modello per richieste semplici", style = VegaType.Label)
                            InputField(acc.light, { update(acc.copy(light = it.trim())) }, AiAccount.defaultModel(acc.provider, Tier.LIGHT).ifBlank { "nome del modello" })
                            Text("Modello per richieste normali", style = VegaType.Label)
                            InputField(acc.normal, { update(acc.copy(normal = it.trim())) }, AiAccount.defaultModel(acc.provider, Tier.NORMAL).ifBlank { "nome del modello" })
                            Text("Modello per richieste pesanti", style = VegaType.Label)
                            InputField(acc.deep, { update(acc.copy(deep = it.trim())) }, AiAccount.defaultModel(acc.provider, Tier.DEEP).ifBlank { "nome del modello" })
                            Text("Lascia vuoto per usare quello suggerito (in grigio).", style = VegaType.BodyDim.copy(fontSize = 12.sp))
                        }
                        val result = testResult.value?.takeIf { it.first == acc.id }?.second
                        if (result != null) Text(result, style = VegaType.BodyDim.copy(fontSize = 12.sp, color = VegaColors.Cyan))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("Prova") {
                                testResult.value = acc.id to "Provo…"
                                scope.launch {
                                    val msg = try {
                                        val turn = app.router.test(acc)
                                        app.router.clearPause(acc.id)
                                        "Funziona (${turn.model}): ${turn.text.take(40)}"
                                    } catch (e: Exception) {
                                        "Non funziona: ${GeminiApi.technical(e)}"
                                    }
                                    testResult.value = acc.id to msg
                                    tick++
                                }
                            }
                            if (pause != null) Pill("Riattiva ora") { app.router.clearPause(acc.id); tick++ }
                            if (acc.provider == AiAccount.ANTHROPIC) Pill("Ottieni chiave") {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.claude.com/settings/keys")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                            if (acc.provider == AiAccount.OPENAI) Pill("Ottieni chiave") {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.openai.com/api-keys")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                            if (acc.provider == AiAccount.GEMINI) Pill("Ottieni chiave") {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                            Pill("Elimina") {
                                save(accounts.filter { it.id != acc.id })
                                open = null
                            }
                        }
                    }
                }
            }
        }
        RowDivider()
        Column(Modifier.padding(18.dp)) {
            Text("Aggiungi account", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AiAccount.GEMINI to "+ Gemini", AiAccount.ANTHROPIC to "+ Claude", AiAccount.OPENAI to "+ OpenAI", AiAccount.CUSTOM to "+ Altro").forEach { (provider, label) ->
                    Pill(label) {
                        val acc = AiAccount.newAccount(provider)
                        save(accounts + acc)
                        open = acc.id
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Puoi aggiungere più account dello stesso servizio (es. un Gemini gratuito e uno con fatturazione attiva). Claude: richieste semplici con Haiku, normali con Sonnet, pesanti con Opus. Le chiavi API di Claude e OpenAI si pagano a parte (crediti prepagati), non sono incluse negli abbonamenti Claude Pro o ChatGPT. «Altro» funziona con qualsiasi servizio compatibile con OpenAI (es. Groq, OpenRouter, Mistral).",
                style = VegaType.BodyDim.copy(fontSize = 12.sp),
            )
        }
    }
}

// ------------------------------------------------------------------ Utilità

@Composable
private fun InputField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    secret: Boolean = false,
    singleLine: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0x22000000))
            .border(1.dp, VegaColors.Line, shape)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 3,
            textStyle = VegaType.Body,
            cursorBrush = SolidColor(VegaColors.Cyan),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.weight(1f).padding(vertical = 14.dp).heightIn(max = 220.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, style = VegaType.Body.copy(color = VegaColors.Muted))
                    inner()
                }
            },
        )
        trailing?.invoke()
    }
}

private fun Context.openSettings(intent: Intent) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private class PermItem(val title: String, val subtitle: String, val granted: Boolean, val action: () -> Unit)

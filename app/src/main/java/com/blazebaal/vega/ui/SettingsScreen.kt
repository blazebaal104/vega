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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.blazebaal.vega.Prefs
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.ai.ChatEngine
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.service.VegaService
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType
import com.blazebaal.vega.update.Updater
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.VoskModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun SettingsScreen(app: VegaApp, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Phase.IDLE, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            TopBar("Impostazioni", onBack)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 40.dp),
            ) {
                IntelligenceSection(app, ctx)
                VoiceSection(app)
                ListeningSection(app, ctx, tick)
                MessagesSection(app, ctx, tick)
                PermissionsSection(ctx, tick) { permissionLauncher.launch(it) }
                SchoolSection(app)
                MemorySection(app)
                UpdatesSection(app, scope)
                Spacer(Modifier.height(24.dp))
                Text(
                    "Vega ${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE}",
                    style = VegaType.BodyDim.copy(color = VegaColors.Muted),
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Intelligenza

@Composable
private fun IntelligenceSection(app: VegaApp, ctx: Context) {
    val scope = rememberCoroutineScope()
    val key by app.prefs.geminiKey.state.collectAsState()
    val model by app.prefs.chatModel.state.collectAsState()
    var reveal by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }

    SectionHeader("Intelligenza")
    GlassCard {
        Column(Modifier.padding(18.dp)) {
            Text("Chiave Gemini", style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
            Text("Resta solo su questo telefono.", style = VegaType.BodyDim)
            Spacer(Modifier.height(12.dp))
            InputField(
                value = key,
                onChange = { app.prefs.geminiKey.set(it.trim()) },
                placeholder = "Incolla qui la chiave (AIza…)",
                secret = !reveal,
                trailing = {
                    Text(
                        if (reveal) "NASCONDI" else "MOSTRA",
                        style = VegaType.Label.copy(color = VegaColors.Cyan, fontSize = 10.sp),
                        modifier = Modifier.clickable { reveal = !reveal }.padding(8.dp),
                    )
                },
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(if (testing) "Provo…" else "Prova connessione", enabled = !testing) {
                    testing = true
                    testResult = null
                    scope.launch {
                        testResult = testConnection(app)
                        testing = false
                    }
                }
                Pill("Ottieni una chiave") {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            testResult?.let { (ok, message) ->
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (ok) VegaColors.Ok else VegaColors.Danger)
                    Spacer(Modifier.width(10.dp))
                    Text(message, style = VegaType.BodyDim.copy(color = VegaColors.Text))
                }
            }
        }
        RowDivider()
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
                "Se un modello è sovraccarico o ha finito la quota gratuita, Vega passa da sola al successivo.",
                style = VegaType.BodyDim.copy(fontSize = 12.sp),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
    }
}

private suspend fun testConnection(app: VegaApp): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    val started = System.currentTimeMillis()
    try {
        val models = if (app.prefs.chatModel.value == Prefs.AUTO) GeminiApi.CHAT_MODELS
        else listOf(app.prefs.chatModel.value) + GeminiApi.CHAT_MODELS
        val body = JSONObject().put("contents", JSONArray().put(ChatEngine.userText("Rispondi solo: ok")))
        val (_, model) = app.gemini.withFallback(models) { m -> app.gemini.generate(m, body, 20_000) }
        true to "Funziona · $model · ${System.currentTimeMillis() - started} ms"
    } catch (e: Exception) {
        false to GeminiApi.friendly(e)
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

@Composable
private fun ListeningSection(app: VegaApp, ctx: Context, tick: Int) {
    val scope = rememberCoroutineScope()
    val wake by app.prefs.wakeWord.state.collectAsState()
    val overlay by app.prefs.overlay.state.collectAsState()
    val haptics by app.prefs.haptics.state.collectAsState()
    val pause by app.prefs.endPause.state.collectAsState()
    val modelState by app.voskModels.state.collectAsState()
    val overlayAllowed = remember(tick) { Access.overlay(ctx) }

    SectionHeader("Ascolto")
    GlassCard {
        ToggleRow("«Ehi Vega»", "Ascolta sempre, anche a schermo spento. Il riconoscimento avviene sul telefono.", wake) { on ->
            app.prefs.wakeWord.set(on)
            if (on) {
                scope.launch {
                    if (app.voskModels.ensure()) VegaService.start(ctx)
                }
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
        ToggleRow("Orb sopra le altre app", "Quando parli con Vega fuori dall'app compare in basso sullo schermo.", overlay && overlayAllowed) { on ->
            if (on && !overlayAllowed) {
                ctx.openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            }
            app.prefs.overlay.set(on)
        }
        RowDivider()
        ToggleRow("Vibrazione", "Un piccolo tocco quando Vega ti sente.", haptics) { app.prefs.haptics.set(it) }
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
    val announce by app.prefs.announce.state.collectAsState()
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
        ToggleRow("Leggimi i nuovi messaggi", "Annuncia chi ti scrive; poi puoi dire «rispondi…» senza «Ehi Vega».", announce) {
            app.prefs.announce.set(it)
        }
        RowDivider()
        ToggleRow("Solo con le cuffie", "Legge ad alta voce solo se hai cuffie collegate.", onlyHeadphones) {
            app.prefs.announceOnlyHeadphones.set(it)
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
            PermItem("Contatti e chiamate", "«Chiama mamma»", Access.granted(ctx, Manifest.permission.READ_CONTACTS) && Access.granted(ctx, Manifest.permission.CALL_PHONE)) {
                request(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
            },
            PermItem("Controllo del telefono", "Accessibilità: leggere lo schermo e usare le app", Access.accessibility(ctx)) {
                ctx.openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            PermItem("Notifiche di Vega", "Per la notifica «in ascolto»", Build.VERSION.SDK_INT < 33 || Access.granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
                if (Build.VERSION.SDK_INT >= 33) request(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            },
            PermItem("Batteria senza limiti", "Così Samsung non chiude Vega in background", Access.unrestrictedBattery(ctx)) {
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
            InputField(value = school, onChange = { app.prefs.schoolApp.set(it) }, placeholder = "es. ClasseViva")
        }
    }
}

// ------------------------------------------------------------------ Memoria

@Composable
private fun MemorySection(app: VegaApp) {
    val notes by app.prefs.notes.collectAsState()
    SectionHeader("Cose da ricordare")
    GlassCard {
        if (notes.isEmpty()) {
            Text(
                "Di' «ricordati che…» e Vega se lo segna qui.",
                style = VegaType.BodyDim,
                modifier = Modifier.padding(18.dp),
            )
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
private fun UpdatesSection(app: VegaApp, scope: kotlinx.coroutines.CoroutineScope) {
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

// ------------------------------------------------------------------ Utilità

@Composable
private fun InputField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    secret: Boolean = false,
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
            singleLine = true,
            textStyle = VegaType.Body,
            cursorBrush = SolidColor(VegaColors.Cyan),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.weight(1f).padding(vertical = 14.dp),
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

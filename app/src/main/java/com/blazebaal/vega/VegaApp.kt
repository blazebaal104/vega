package com.blazebaal.vega

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.blazebaal.vega.ai.ChatEngine
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.ai.ModelRouter
import com.blazebaal.vega.ai.Transcriber
import com.blazebaal.vega.assistant.Assistant
import com.blazebaal.vega.assistant.ConversationStore
import com.blazebaal.vega.device.ToolExecutor
import com.blazebaal.vega.messages.MessageRepository
import com.blazebaal.vega.proactive.Notifier
import com.blazebaal.vega.proactive.Proactive
import com.blazebaal.vega.proactive.Scheduler
import com.blazebaal.vega.service.OverlayController
import com.blazebaal.vega.update.Updater
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.VoiceEngine
import com.blazebaal.vega.voice.VoskModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Crea una volta sola tutti i pezzi di Vega e li condivide con app, servizio e overlay. */
class VegaApp : Application() {

    lateinit var prefs: Prefs
        private set
    lateinit var gemini: GeminiApi
        private set
    lateinit var chat: ChatEngine
    lateinit var router: ModelRouter
        private set
    lateinit var voskModels: VoskModels
        private set
    lateinit var voice: VoiceEngine
        private set
    lateinit var speaker: Speaker
        private set
    lateinit var conversations: ConversationStore
        private set
    lateinit var assistant: Assistant
        private set
    lateinit var updater: Updater
        private set
    lateinit var overlay: OverlayController
        private set
    lateinit var proactive: Proactive
        private set
    val localBrain = com.blazebaal.vega.ai.LocalBrain()

    val messages = MessageRepository()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var startedActivities = 0
    private val _foreground = MutableStateFlow(false)
    val foreground: StateFlow<Boolean> = _foreground
    val isInForeground: Boolean get() = _foreground.value

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashLog()
        prefs = Prefs(this)
        gemini = GeminiApi(this) { prefs.effectiveKey() }
        router = ModelRouter(this, prefs, gemini)
        chat = ChatEngine(gemini, prefs, router)
        voskModels = VoskModels(this)
        voice = VoiceEngine(this, voskModels, { prefs.wakePhrase.value }, { prefs.wakeAliases.value }, { prefs.wakeSensitivity.value }, { this::speaker.isInitialized && speaker.isActive() }, { wakeConditionsMet() })
        speaker = Speaker(this, prefs, gemini)
        conversations = ConversationStore(this)
        updater = Updater(this)
        assistant = Assistant(
            app = this,
            chat = chat,
            transcriber = Transcriber(gemini),
            tools = ToolExecutor(this),
            voice = voice,
            speaker = speaker,
            store = conversations,
        )
        overlay = OverlayController(this)
        overlay.start()

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                _foreground.value = true
            }
            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                _foreground.value = startedActivities > 0
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        // "Ehi Vega" sentito dal microfono
        appScope.launch { voice.wakeEvents.collect { assistant.onWake() } }

        // Messaggi in arrivo: valutazione con le regole dell'utente, notifiche e lettura ad alta voce.
        proactive = Proactive(this)
        appScope.launch {
            messages.incoming.collect { msg -> launch { runCatching { proactive.onMessage(msg) } } }
        }

        // Routine programmate
        Notifier.ensureChannels(this)
        runCatching { Scheduler.scheduleAll(this, prefs.routines.value) }

        // Cervello sul telefono: controlla se Gemini Nano è già pronto (senza scaricare niente).
        if (prefs.localBrain.value) appScope.launch { localBrain.prepare(download = false) }

        // Se il modello offline è già scaricato, caricalo subito in background.
        if (voskModels.isDownloaded()) appScope.launch { voskModels.ensure() }
    }

    /** Salva l'ultimo crash su file: si vede nelle impostazioni e si può copiare. */
    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val text = buildString {
                    append(java.time.LocalDateTime.now()).append(" · build ").append(BuildConfig.VERSION_CODE)
                    append(" · thread ").append(thread.name).append('\n')
                    append(android.util.Log.getStackTraceString(error).take(6_000))
                }
                java.io.File(filesDir, "last_crash.txt").writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Le condizioni scelte nelle impostazioni per ascoltare "Ehi Vega". */
    fun wakeConditionsMet(): Boolean {
        val power = getSystemService(android.os.PowerManager::class.java)
        val keyguard = getSystemService(android.app.KeyguardManager::class.java)
        val screenOn = power.isInteractive
        return when (prefs.wakeWhen.value) {
            "screen_on" -> screenOn
            "unlocked" -> screenOn && !keyguard.isKeyguardLocked
            "headphones" -> screenOn || Access.headphonesConnected(this)
            else -> true
        }
    }

    fun lastCrash(): String? = runCatching { java.io.File(filesDir, "last_crash.txt").takeIf { it.exists() }?.readText() }.getOrNull()

    fun clearCrash() {
        java.io.File(filesDir, "last_crash.txt").delete()
    }

    companion object {
        lateinit var instance: VegaApp
            private set
    }
}

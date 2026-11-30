package com.blazebaal.vega

import android.app.Application
import com.blazebaal.vega.ai.GeminiClient
import com.blazebaal.vega.assistant.Assistant
import com.blazebaal.vega.device.ToolExecutor
import com.blazebaal.vega.messages.MessageRepository
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.SpeechInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Punto d'ingresso: crea una volta sola voce, messaggi e "cervello" e li condivide con tutta l'app. */
class VegaApp : Application() {

    lateinit var settings: VegaSettings
        private set
    lateinit var speaker: Speaker
        private set
    lateinit var speech: SpeechInput
        private set
    lateinit var assistant: Assistant
        private set

    val messages = MessageRepository()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = VegaSettings(this)
        speaker = Speaker(this)
        speech = SpeechInput(this)
        assistant = Assistant(
            app = this,
            gemini = GeminiClient(
                apiKey = { settings.geminiKey.value.ifBlank { BuildConfig.GEMINI_API_KEY } },
                model = BuildConfig.GEMINI_MODEL,
            ),
            tools = ToolExecutor(this),
            speech = speech,
            speaker = speaker,
        )

        // Quando arriva un messaggio e la lettura automatica è attiva, Vega lo legge ad alta voce.
        appScope.launch {
            messages.incoming.collect { msg ->
                if (settings.announceMessages.value) assistant.announce(msg)
            }
        }
    }

    companion object {
        lateinit var instance: VegaApp
            private set
    }
}

package com.blazebaal.vega.assistant

import android.os.VibrationEffect
import android.os.Vibrator
import com.blazebaal.vega.Access
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.ai.ChatEngine
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.ai.Transcriber
import com.blazebaal.vega.device.ToolExecutor
import com.blazebaal.vega.messages.ChatMessage
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.VoiceEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

enum class Phase { IDLE, LISTENING, TRANSCRIBING, THINKING, SPEAKING }

/**
 * Il "cervello": ascolta → trascrive → ragiona con Gemini (usando gli strumenti) → risponde a voce.
 * Se alla fine fa una domanda, resta in ascolto senza bisogno di ridire "Ehi Vega".
 */
class Assistant(
    private val app: VegaApp,
    private val chat: ChatEngine,
    private val transcriber: Transcriber,
    private val tools: ToolExecutor,
    private val voice: VoiceEngine,
    private val speaker: Speaker,
    private val store: ConversationStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase

    private val _currentId = MutableStateFlow<String?>(null)
    val currentConversation: StateFlow<Conversation?> =
        combine(store.all, _currentId) { all, id -> all.firstOrNull { it.id == id } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    private val _error = MutableStateFlow<String?>(null)
    /** Ultimo errore (mostrato sotto l'orb). */
    val error: StateFlow<String?> = _error

    private val history = mutableListOf<JSONObject>()
    private val historyLock = Mutex()
    private var lastActivity = 0L

    @Volatile
    private var job: Job? = null

    val isBusy: Boolean get() = job?.isActive == true

    // ---------------- Comandi dall'esterno ----------------

    /** "Ehi Vega" sentito dal microfono. Se sta parlando, si interrompe e ti ascolta. */
    fun onWake() {
        if (isBusy) {
            if (_phase.value == Phase.SPEAKING) interrupt() else return
        }
        haptic()
        launchSession { converse(first = null, preRoll = true) }
    }

    /** Tocco sull'orb o sul microfono: avvia l'ascolto, oppure ferma tutto. */
    fun toggleVoice() {
        if (isBusy) interrupt() else launchSession { converse(first = null, preRoll = false) }
    }

    fun startVoiceSession() {
        if (!isBusy) launchSession { converse(first = null, preRoll = false) }
    }

    fun submitText(text: String) {
        if (text.isBlank()) return
        interrupt()
        launchSession { converse(first = text.trim(), preRoll = false, voiceFollowUp = false) }
    }

    fun interrupt() {
        job?.cancel()
        voice.cancelRecording()
        speaker.stop()
        _phase.value = Phase.IDLE
    }

    fun newConversation() {
        interrupt()
        _currentId.value = null
        _error.value = null
        scope.launch {
            historyLock.withLock {
                history.clear()
                chat.reset()
            }
        }
    }

    /** Riprende una conversazione dalla cronologia. */
    fun resume(id: String) {
        val conversation = store.get(id) ?: return
        interrupt()
        _currentId.value = id
        scope.launch {
            historyLock.withLock {
                history.clear()
                chat.reset()
                conversation.turns.takeLast(30).forEach { t ->
                    history += if (t.fromUser) ChatEngine.userText(t.text) else ChatEngine.modelText(t.text)
                }
                lastActivity = System.currentTimeMillis()
            }
        }
    }

    /** Legge ad alta voce un messaggio appena arrivato e lascia qualche secondo per dire "rispondi...". */
    fun announce(msg: ChatMessage) {
        if (isBusy) return
        if (app.prefs.announceOnlyHeadphones.value && !Access.headphonesConnected(app)) return
        launchSession {
            app.messages.markRead(listOf(msg.id))
            _phase.value = Phase.SPEAKING
            speaker.speak("${msg.sender} su ${msg.app}: ${msg.text}")

            _phase.value = Phase.LISTENING
            val utterance = voice.record(preRollMs = 0, endPauseMs = app.prefs.endPause.value.toInt(), noSpeechMs = 5_000)
                ?: return@launchSession
            _phase.value = Phase.TRANSCRIBING
            val heard = runCatching { transcriber.transcribe(utterance.pcm, VoiceEngine.RATE) }.getOrNull()
                ?: utterance.localText.takeIf { it.isNotBlank() }
                ?: return@launchSession
            val command = WakeWord.strip(heard)
            if (command.isBlank() || !(WakeWord.detect(heard) || WakeWord.looksLikeCommand(command))) return@launchSession
            converse(
                first = command,
                preRoll = false,
                context = "(Contesto: ti ho appena letto ad alta voce il messaggio #${msg.id} di ${msg.sender} su ${msg.app}: \"${msg.text}\")",
            )
        }
    }

    // ---------------- Sessione ----------------

    private fun launchSession(block: suspend () -> Unit) {
        voice.cancelRecording()
        _error.value = null
        val newJob = scope.launch(start = CoroutineStart.LAZY) { block() }
        newJob.invokeOnCompletion { if (job === newJob) _phase.value = Phase.IDLE }
        job = newJob
        newJob.start()
    }

    private suspend fun converse(first: String?, preRoll: Boolean, voiceFollowUp: Boolean = true, context: String? = null) {
        var input = first
        var usePreRoll = preRoll
        var extra = context
        for (round in 0 until MAX_FOLLOW_UPS) {
            val text = input ?: listen(usePreRoll) ?: return
            usePreRoll = false
            val answer = respond(text, extra)
            input = null
            extra = null
            if (!voiceFollowUp || !answer.trimEnd().endsWith("?")) return
        }
    }

    /** Registra una frase e la trascrive. null se non hai detto niente. */
    private suspend fun listen(preRoll: Boolean): String? {
        _phase.value = Phase.LISTENING
        val utterance = voice.record(
            preRollMs = if (preRoll) 1_600 else 0,
            endPauseMs = app.prefs.endPause.value.toInt(),
        ) ?: return null

        _phase.value = Phase.TRANSCRIBING
        val text: String? = try {
            transcriber.transcribe(utterance.pcm, VoiceEngine.RATE, hint = utterance.localText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Senza Gemini usa il riconoscimento offline (meno preciso), se disponibile.
            val local = utterance.localText.takeIf { it.isNotBlank() }
            if (local == null) {
                fail(GeminiApi.friendly(e))
                return null
            }
            local
        }
        return text?.let { WakeWord.strip(it) }?.takeIf { it.isNotBlank() }
    }

    private suspend fun respond(userText: String, context: String?): String {
        val conversationId = ensureConversation()
        store.append(conversationId, Turn(true, userText))
        _phase.value = Phase.THINKING

        val prompt = if (context != null) "$context\n\n$userText" else userText
        val answer = historyLock.withLock {
            lastActivity = System.currentTimeMillis()
            val mark = history.size
            history += ChatEngine.userText(prompt)
            trimHistory()
            try {
                chat.converse(history, SystemPrompt.build(app, spoken = true), tools.declarations) { name, args ->
                    tools.execute(name, args)
                }
            } catch (e: CancellationException) {
                rollback(mark)
                throw e
            } catch (e: Exception) {
                rollback(mark)
                val message = GeminiApi.friendly(e)
                _error.value = message
                message
            }
        }

        store.append(conversationId, Turn(false, answer))
        _phase.value = Phase.SPEAKING
        speaker.speak(answer)
        return answer
    }

    private suspend fun fail(message: String) {
        _error.value = message
        _phase.value = Phase.SPEAKING
        speaker.speak(message)
    }

    /** Nuova conversazione se non ce n'è una o se l'ultima è ferma da più di 15 minuti. */
    private suspend fun ensureConversation(): String {
        val current = store.get(_currentId.value)
        if (current != null && System.currentTimeMillis() - current.updated < STALE_MS) return current.id
        if (current != null && current.turns.isEmpty()) return current.id
        historyLock.withLock {
            history.clear()
            chat.reset()
        }
        return store.create().also { _currentId.value = it }
    }

    private fun rollback(mark: Int) {
        val keep = mark.coerceAtMost(history.size)
        while (history.size > keep) history.removeAt(history.lastIndex)
    }

    private fun trimHistory() {
        while (history.size > MAX_HISTORY) {
            history.removeAt(0)
            while (history.isNotEmpty() && !ChatEngine.isPlainUserText(history[0])) history.removeAt(0)
        }
    }

    private fun haptic() {
        if (!app.prefs.haptics.value) return
        runCatching {
            app.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        }
    }

    private companion object {
        const val MAX_FOLLOW_UPS = 8
        const val MAX_HISTORY = 50
        const val STALE_MS = 15 * 60 * 1000L
    }
}

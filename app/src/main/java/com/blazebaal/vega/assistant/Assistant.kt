package com.blazebaal.vega.assistant

import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.ai.GeminiClient
import com.blazebaal.vega.device.ToolExecutor
import com.blazebaal.vega.messages.ChatMessage
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.SpeechInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }

data class Turn(val fromUser: Boolean, val text: String)

/**
 * Il "cervello" di Vega: ascolta, chiede a Gemini, esegue gli strumenti, risponde a voce
 * e, se ha fatto una domanda, resta in ascolto per la risposta.
 */
class Assistant(
    private val app: VegaApp,
    private val gemini: GeminiClient,
    private val tools: ToolExecutor,
    private val speech: SpeechInput,
    private val speaker: Speaker,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase

    private val _transcript = MutableStateFlow<List<Turn>>(emptyList())
    val transcript: StateFlow<List<Turn>> = _transcript

    private val history = mutableListOf<JSONObject>()
    private val historyLock = Mutex()
    private var lastActivity = 0L

    @Volatile
    private var job: Job? = null

    val isBusy: Boolean get() = job?.isActive == true

    /** Tocco sull'orb: se sta facendo qualcosa la ferma, altrimenti inizia ad ascoltare. */
    fun toggleVoice() {
        if (isBusy) interrupt() else startVoiceSession()
    }

    /** Avvia una conversazione a voce. Se è già stato detto un comando ("Ehi Vega, metti un timer") lo usa subito. */
    fun startVoiceSession(firstCommand: String? = null) {
        if (isBusy) return
        launchSession { converse(firstCommand) }
    }

    /** Domanda scritta dalla casella di testo. */
    fun submitText(text: String) {
        if (text.isBlank()) return
        interrupt()
        launchSession { converse(text.trim(), followUpByVoice = false) }
    }

    fun interrupt() {
        job?.cancel()
        speech.cancelCurrent()
        speaker.stop()
        _phase.value = Phase.IDLE
    }

    /** Legge ad alta voce un messaggio appena arrivato e lascia qualche secondo per dire "rispondi ...". */
    fun announce(msg: ChatMessage) {
        if (isBusy) return
        launchSession {
            app.messages.markRead(listOf(msg.id))
            val line = "${msg.sender} ti ha scritto su ${msg.app}: ${msg.text}"
            addTurn(Turn(false, line))
            _phase.value = Phase.SPEAKING
            speaker.speak(line)

            _phase.value = Phase.LISTENING
            val heard = speech.listen(silenceMs = 1200, maxMs = 7000) ?: return@launchSession
            val command = WakeWord.extractCommand(heard)?.takeIf { it.isNotBlank() }
                ?: heard.takeIf { WakeWord.looksLikeCommand(it) }
                ?: return@launchSession
            converse(
                command,
                context = "(Contesto: ti ho appena letto ad alta voce il messaggio #${msg.id} " +
                    "di ${msg.sender} su ${msg.app}: \"${msg.text}\")",
            )
        }
    }

    private fun launchSession(block: suspend () -> Unit) {
        speech.cancelCurrent()
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                // Rimetti in attesa solo se nessun'altra sessione ha preso il posto di questa.
                if (job === coroutineContext[Job]) _phase.value = Phase.IDLE
            }
        }
        job = newJob
        newJob.start()
    }

    private suspend fun converse(first: String?, followUpByVoice: Boolean = true, context: String? = null) {
        var input = first
        var extra = context
        repeat(MAX_FOLLOW_UPS) {
            if (input.isNullOrBlank()) {
                _phase.value = Phase.LISTENING
                input = speech.listen()
                if (input.isNullOrBlank()) return
            }
            val answer = respond(input!!, extra)
            input = null
            extra = null
            // Se Vega ha fatto una domanda, continua ad ascoltare senza bisogno di "Ehi Vega".
            if (!followUpByVoice || !answer.trimEnd().endsWith("?")) return
        }
    }

    private suspend fun respond(userText: String, context: String?): String {
        addTurn(Turn(true, userText))
        _phase.value = Phase.THINKING

        val prompt = if (context != null) "$context\n\n$userText" else userText
        val answer = historyLock.withLock {
            val now = System.currentTimeMillis()
            if (now - lastActivity > HISTORY_TTL_MS) history.clear()
            lastActivity = now

            val mark = history.size
            history += GeminiClient.userText(prompt)
            trimHistory()
            try {
                gemini.converse(history, SystemPrompt.build(app), tools.declarations) { name, args ->
                    tools.execute(name, args)
                }
            } catch (e: CancellationException) {
                rollback(mark)
                throw e
            } catch (e: Exception) {
                rollback(mark)
                "Ho avuto un problema a collegarmi. ${e.message ?: ""}".trim()
            }
        }

        addTurn(Turn(false, answer))
        _phase.value = Phase.SPEAKING
        speaker.speak(answer)
        return answer
    }

    /** Se una richiesta viene interrotta a metà, toglie dalla cronologia i pezzi lasciati a metà. */
    private fun rollback(mark: Int) {
        val keep = mark.coerceAtMost(history.size)
        while (history.size > keep) history.removeAt(history.lastIndex)
    }

    /** Tiene la cronologia corta, tagliando sempre all'inizio di una domanda dell'utente. */
    private fun trimHistory() {
        while (history.size > MAX_HISTORY) {
            history.removeAt(0)
            while (history.isNotEmpty() && !GeminiClient.isPlainUserText(history[0])) history.removeAt(0)
        }
    }

    private fun addTurn(turn: Turn) {
        _transcript.value = (_transcript.value + turn).takeLast(MAX_TRANSCRIPT)
    }

    private companion object {
        const val MAX_FOLLOW_UPS = 6
        const val MAX_HISTORY = 40
        const val MAX_TRANSCRIPT = 40
        const val HISTORY_TTL_MS = 10 * 60 * 1000L
    }
}

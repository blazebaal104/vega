package com.blazebaal.vega.assistant

import android.os.VibrationEffect
import android.os.Vibrator
import com.blazebaal.vega.Access
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.ai.ChatEngine
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.ai.LiveTranscriber
import com.blazebaal.vega.ai.Tier
import com.blazebaal.vega.ai.Transcriber
import com.blazebaal.vega.device.ToolExecutor
import com.blazebaal.vega.messages.ChatMessage
import com.blazebaal.vega.voice.Speaker
import com.blazebaal.vega.voice.VoiceEngine
import com.blazebaal.vega.Haptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

/** Errore mostrato a schermo: frase comprensibile + dettaglio tecnico. */
data class AssistantError(val message: String, val detail: String)

/**
 * Il "cervello": ascolta → trascrive → sceglie il modello adatto → ragiona con Gemini (usando gli strumenti)
 * → risponde a voce. Se alla fine fa una domanda, resta in ascolto senza bisogno della parola d'attivazione.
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

    private val _error = MutableStateFlow<AssistantError?>(null)
    val error: StateFlow<AssistantError?> = _error

    private val _tier = MutableStateFlow<Tier?>(null)
    /** Livello scelto per la richiesta in corso (mostrato mentre pensa). */
    val currentTier: StateFlow<Tier?> = _tier

    private val history = mutableListOf<com.blazebaal.vega.ai.Msg>()
    private val historyLock = Mutex()

    @Volatile
    private var job: Job? = null

    @Volatile
    private var liveDisabledUntil = 0L

    private var cachedVocabulary: List<String>? = null

    /** Parole da riconoscere meglio: nomi dei contatti, app, nome dell'assistente. */
    private fun vocabulary(): List<String> {
        cachedVocabulary?.let { return it }
        val words = linkedSetOf("Vega", "WhatsApp", "Instagram", "Telegram", "Spotify", "YouTube", "didUP", "Argo", "Google", "Gemini")
        if (Access.granted(app, android.Manifest.permission.READ_CONTACTS)) {
            runCatching {
                app.contentResolver.query(
                    android.provider.ContactsContract.Contacts.CONTENT_URI,
                    arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                    null, null, android.provider.ContactsContract.Contacts.TIMES_CONTACTED + " DESC",
                )?.use { c ->
                    while (c.moveToNext() && words.size < 140) c.getString(0)?.trim()?.takeIf { it.length in 2..30 }?.let { words += it }
                }
            }
        }
        return words.toList().also { cachedVocabulary = it }
    }

    val isBusy: Boolean get() = job?.isActive == true

    // ---------------- Comandi dall'esterno ----------------

    /** Parola d'attivazione sentita. Se sta parlando, si interrompe e ti ascolta. */
    fun onWake() {
        if (isBusy) {
            if (_phase.value == Phase.SPEAKING || _awaitingPress.value) interrupt() else return
        }
        if (holdAfterWake()) {
            // Modalità "tieni premuto": compare l'orb e aspetta che lo tieni premuto per parlare.
            Haptics.double(app)
            launchSession {
                _awaitingPress.value = true
                _phase.value = Phase.LISTENING
                try {
                    delay(9_000)
                } finally {
                    _awaitingPress.value = false
                }
            }
            return
        }
        Haptics.click(app)
        launchSession { converse(first = null, preRoll = true) }
    }

    private val _awaitingPress = MutableStateFlow(false)
    /** Dopo la parola d'attivazione, in modalità "tieni premuto": aspetta che premi l'orb. */
    val awaitingPress: StateFlow<Boolean> = _awaitingPress

    private fun holdAfterWake(): Boolean = when (app.prefs.wakeTalkMode.value) {
        "hold" -> true
        "hold_headphones" -> Access.headphonesConnected(app)
        "hold_no_headphones" -> !Access.headphonesConnected(app)
        else -> false
    }

    /** Tocco sull'orb o sul microfono: avvia l'ascolto, oppure ferma tutto. */
    fun toggleVoice() {
        if (isBusy) interrupt() else launchSession { converse(first = null, preRoll = false) }
    }

    @Volatile
    private var pttPressedAt = 0L

    private val _pushToTalk = MutableStateFlow(false)
    /** true mentre tieni premuto per parlare. */
    val pushToTalk: StateFlow<Boolean> = _pushToTalk

    /** Hai appena premuto l'orb o il microfono: inizia subito ad ascoltare. */
    fun pushToTalkStart() {
        if (isBusy) interrupt()
        pttPressedAt = System.currentTimeMillis()
        _pushToTalk.value = true
        _awaitingPress.value = false
        Haptics.tick(app)
        launchSession { converse(first = null, preRoll = false, manual = true) }
    }

    /**
     * Hai rilasciato: se lo stavi tenendo premuto la domanda parte adesso;
     * se era un tocco veloce Vega continua ad ascoltare e capisce da sola quando hai finito.
     */
    fun pushToTalkEnd() {
        val held = System.currentTimeMillis() - pttPressedAt > 350
        _pushToTalk.value = false
        Haptics.release(app)
        if (held) voice.finishManual() else voice.switchToAuto()
    }

    fun startVoiceSession() {
        if (!isBusy) launchSession { converse(first = null, preRoll = false) }
    }

    fun submitText(text: String) {
        if (text.isBlank()) return
        interrupt()
        launchSession { converse(first = text.trim(), preRoll = false, voiceFollowUp = false, spoken = false) }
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
                    history += if (t.fromUser) com.blazebaal.vega.ai.Msg.User(t.text) else com.blazebaal.vega.ai.Msg.Assistant(t.text)
                }
            }
        }
    }

    /** Dice subito una frase (promemoria, avvisi), se non sta già facendo altro. */
    suspend fun sayNow(text: String) {
        if (isBusy) return
        _phase.value = Phase.SPEAKING
        try {
            speaker.speak(text)
        } finally {
            if (!isBusy) _phase.value = Phase.IDLE
        }
    }

    /** Frase di cortesia durante un lavoro lungo ("ci lavoro..."), senza bloccare. */
    fun sayAsync(text: String) {
        scope.launch { runCatching { speaker.speak(text) } }
    }

    /**
     * Esegue una richiesta senza conversazione visibile (routine automatiche).
     * Restituisce il testo della risposta e, se richiesto, lo legge ad alta voce.
     */
    suspend fun runHeadless(prompt: String, speak: Boolean): String {
        val local = mutableListOf<com.blazebaal.vega.ai.Msg>(com.blazebaal.vega.ai.Msg.User(prompt))
        val reply = chat.converse(
            local,
            SystemPrompt.build(app, spoken = true) + "\n\nQuesta richiesta arriva da una routine automatica programmata dall'utente: rispondi con un riepilogo parlato breve e utile.",
            tools.declarations,
            chat.classify(prompt),
        ) { name, args -> tools.execute(name, args) }
        if (speak && !isBusy && (!app.prefs.announceOnlyHeadphones.value || Access.headphonesConnected(app))) {
            sayNow(reply.text)
        }
        return reply.text
    }

    /** Legge ad alta voce un messaggio appena arrivato e lascia qualche secondo per dire "rispondi...". */
    fun announce(msg: ChatMessage, summary: String? = null, force: Boolean = false) {
        if (isBusy) return
        if (!force && app.prefs.announceOnlyHeadphones.value && !Access.headphonesConnected(app)) return
        launchSession {
            app.messages.markRead(listOf(msg.id))
            _phase.value = Phase.SPEAKING
            val body = if (msg.text.length > 220 && !summary.isNullOrBlank()) summary else msg.text
            speaker.speak("${msg.sender} su ${msg.app}: $body")

            _phase.value = Phase.LISTENING
            val utterance = voice.record(preRollMs = 0, endPauseMs = app.prefs.endPause.value.toInt(), noSpeechMs = 5_000)
                ?: return@launchSession
            _phase.value = Phase.TRANSCRIBING
            val heard = runCatching { transcriber.transcribe(utterance.pcm, VoiceEngine.RATE) }.getOrNull()
                ?: utterance.localText.takeIf { it.isNotBlank() }
                ?: return@launchSession
            val phrase = app.prefs.wakePhrase.value
            val command = WakeWord.strip(heard, phrase)
            val isCommand = WakeWord.detect(heard, phrase, app.prefs.wakeAliases.value) || WakeWord.looksLikeCommand(command)
            if (command.isBlank() || !isCommand) return@launchSession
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
        newJob.invokeOnCompletion {
            if (job === newJob) {
                _phase.value = Phase.IDLE
                _tier.value = null
            }
        }
        job = newJob
        newJob.start()
    }

    private suspend fun converse(
        first: String?,
        preRoll: Boolean,
        voiceFollowUp: Boolean = true,
        context: String? = null,
        manual: Boolean = false,
        spoken: Boolean = true,
    ) {
        var input = first
        var usePreRoll = preRoll
        var extra = context
        var manualNow = manual
        for (round in 0 until MAX_FOLLOW_UPS) {
            val byVoice = input == null || spoken
            val text = input ?: listen(usePreRoll, manualNow) ?: return
            usePreRoll = false
            manualNow = false
            requestByVoice = byVoice
            val answer = respond(text, extra)
            input = null
            extra = null
            if (!voiceFollowUp) return
            when (app.prefs.followUp.value) {
                "never" -> return
                "always" -> Unit
                else -> if (!answer.trimEnd().endsWith("?")) return
            }
        }
    }

    /** Registra una frase e la trascrive. null se non hai detto niente. */
    private suspend fun listen(preRoll: Boolean, manual: Boolean = false): String? {
        _phase.value = Phase.LISTENING
        val key = app.prefs.effectiveKey()
        val live = if (app.prefs.liveTranscription.value && key.isNotBlank() && System.currentTimeMillis() > liveDisabledUntil) {
            LiveTranscriber(app, key, vocabulary()) { text -> voice.setLiveCaption(text) }.also { it.start() }
        } else null
        val utterance = try {
            voice.record(
                preRollMs = if (preRoll) 1_600 else 0,
                endPauseMs = app.prefs.endPause.value.toInt(),
                onAudio = live?.let { l -> { frame: ShortArray, n: Int -> l.send(frame, n) } },
                manual = manual,
            )
        } catch (e: CancellationException) {
            live?.cancel()
            throw e
        }
        if (utterance == null) {
            live?.cancel()
            return null
        }

        _phase.value = Phase.TRANSCRIBING
        if (live != null) {
            val liveText = live.finish()
            if (!liveText.isNullOrBlank()) {
                return WakeWord.strip(liveText, app.prefs.wakePhrase.value).takeIf { it.isNotBlank() }
            }
            // Il modello live non è disponibile (o non ha sentito niente): per 10 minuti usa la trascrizione normale.
            if (live.isFailed) liveDisabledUntil = System.currentTimeMillis() + 10 * 60_000
        }
        val text: String? = try {
            val lastAnswer = currentConversation.value?.turns?.lastOrNull { !it.fromUser }?.text.orEmpty()
            transcriber.transcribe(utterance.pcm, VoiceEngine.RATE, hint = utterance.localText, context = lastAnswer.take(300))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Senza Gemini usa il riconoscimento offline (meno preciso), se disponibile.
            val local = utterance.localText.takeIf { it.isNotBlank() }
            if (local == null) {
                fail(e)
                return null
            }
            local
        }
        return text?.let { WakeWord.strip(it, app.prefs.wakePhrase.value) }?.takeIf { it.isNotBlank() }
    }

    private suspend fun respond(userText: String, context: String?): String {
        val conversationId = ensureConversation()
        store.append(conversationId, Turn(true, userText))
        _phase.value = Phase.THINKING
        val tier = chat.classify(userText)
        _tier.value = tier

        // 1) Comandi semplici: eseguiti sul telefono, istantanei, zero richieste.
        if (app.prefs.quickCommands.value && context == null) {
            QuickCommands.parse(userText)?.let { cmd ->
                val result = cmd.tool?.let { runCatching { tools.execute(it, cmd.args) }.getOrNull() } ?: JSONObject().put("ok", true)
                val say = cmd.reply(result).ifBlank { if (result.optBoolean("ok", true)) "" else result.optString("error") }
                store.append(conversationId, Turn(false, say.ifBlank { "Fatto." }, model = "telefono", detail = "comando rapido · 0 richieste"))
                if (say.isNotBlank()) speakReply(say, phoneVoice = true)
                return say
            }
        }

        // 2) Chiacchiere: Gemini Nano sul telefono, se c'è.
        if (tier == Tier.LIGHT && app.prefs.localBrain.value && app.localBrain.ready) {
            val local = runCatching { app.localBrain.answer(userText) }.getOrNull()
            if (!local.isNullOrBlank()) {
                store.append(conversationId, Turn(false, local, model = "Gemini Nano", detail = "sul telefono · 0 richieste"))
                speakReply(local, phoneVoice = true)
                return local
            }
        }

        val prompt = if (context != null) "$context\n\n$userText" else userText
        var detail: String? = null
        val reply = historyLock.withLock {
            val mark = history.size
            history += com.blazebaal.vega.ai.Msg.User(prompt)
            trimHistory()
            try {
                chat.converse(history, SystemPrompt.build(app, spoken = true), tools.declarations, tier) { name, args ->
                    tools.execute(name, args)
                }
            } catch (e: CancellationException) {
                rollback(mark)
                throw e
            } catch (e: Exception) {
                rollback(mark)
                // 3) Quota finita o niente internet: prova a rispondere con Gemini Nano sul telefono.
                val offline = (e is com.blazebaal.vega.ai.GeminiException && e.quota) || e is com.blazebaal.vega.ai.NetworkException || e is com.blazebaal.vega.ai.ProviderException
                val local = if (offline && app.prefs.localBrain.value && app.localBrain.ready) {
                    runCatching { app.localBrain.answer(userText, "Non hai internet o strumenti in questo momento: se ti chiedono di fare azioni sul telefono, dillo.") }.getOrNull()
                } else null
                if (!local.isNullOrBlank()) {
                    detail = "sul telefono · " + GeminiApi.friendly(e)
                    com.blazebaal.vega.ai.Reply(local, "Gemini Nano", tier)
                } else {
                    val message = GeminiApi.friendly(e)
                    detail = GeminiApi.technical(e)
                    _error.value = AssistantError(message, detail.orEmpty())
                    com.blazebaal.vega.ai.Reply(message, null, tier)
                }
            }
        }

        val meta = detail ?: buildString {
            append("%.1f s".format(reply.elapsedMs / 1000.0).replace('.', ','))
            if (reply.trace.isNotEmpty()) append(" · saltati: ").append(reply.trace.joinToString(", "))
        }
        store.append(conversationId, Turn(false, reply.text, model = reply.model, detail = meta))
        speakReply(reply.text)
        return reply.text
    }

    private suspend fun fail(e: Exception) {
        val message = GeminiApi.friendly(e)
        _error.value = AssistantError(message, GeminiApi.technical(e))
        _phase.value = Phase.SPEAKING
        speaker.speak(message)
    }

    /** Nuova conversazione se non ce n'è una o se l'ultima è ferma da più di 15 minuti. */
    private suspend fun ensureConversation(): String {
        val current = store.get(_currentId.value)
        if (current != null && (current.turns.isEmpty() || System.currentTimeMillis() - current.updated < STALE_MS)) {
            return current.id
        }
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
            while (history.isNotEmpty() && history[0] !is com.blazebaal.vega.ai.Msg.User) history.removeAt(0)
        }
    }

    @Volatile
    private var requestByVoice = true

    /** Legge la risposta ad alta voce secondo l'impostazione «Leggi le risposte». */
    private suspend fun speakReply(text: String, phoneVoice: Boolean = false) {
        val speak = when (app.prefs.speakReplies.value) {
            "headphones" -> Access.headphonesConnected(app)
            "voice" -> requestByVoice
            "never" -> false
            else -> true
        }
        if (!speak) return
        _phase.value = Phase.SPEAKING
        speaker.speak(text, phoneVoice = phoneVoice)
    }

    private companion object {
        const val MAX_FOLLOW_UPS = 8
        const val MAX_HISTORY = 50
        const val STALE_MS = 15 * 60 * 1000L
    }
}

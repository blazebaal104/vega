package com.blazebaal.vega

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Una routine: a un'ora precisa Vega esegue una richiesta (es. "dimmi meteo e agenda di oggi"). */
data class Routine(
    val id: String = UUID.randomUUID().toString().take(8),
    val hour: Int,
    val minute: Int,
    /** 1 = lunedì … 7 = domenica. Vuoto = tutti i giorni. */
    val days: Set<Int> = emptySet(),
    val prompt: String,
    val speak: Boolean = true,
    val enabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("h", hour).put("m", minute).put("d", JSONArray(days.toList()))
        .put("p", prompt).put("s", speak).put("e", enabled)

    companion object {
        fun fromJson(o: JSONObject) = Routine(
            id = o.getString("id"),
            hour = o.getInt("h"),
            minute = o.getInt("m"),
            days = o.optJSONArray("d")?.let { a -> List(a.length()) { a.getInt(it) }.toSet() } ?: emptySet(),
            prompt = o.getString("p"),
            speak = o.optBoolean("s", true),
            enabled = o.optBoolean("e", true),
        )
    }
}

/** Tutte le impostazioni di Vega, salvate sul telefono e osservabili dalla UI. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("vega", Context.MODE_PRIVATE)

    inner class Str(private val key: String, default: String) {
        private val flow = MutableStateFlow(sp.getString(key, default) ?: default)
        val state: StateFlow<String> = flow
        val value: String get() = flow.value
        fun set(v: String) {
            sp.edit().putString(key, v).apply()
            flow.value = v
        }
    }

    inner class Bool(private val key: String, default: Boolean) {
        private val flow = MutableStateFlow(sp.getBoolean(key, default))
        val state: StateFlow<Boolean> = flow
        val value: Boolean get() = flow.value
        fun set(v: Boolean) {
            sp.edit().putBoolean(key, v).apply()
            flow.value = v
        }
    }

    inner class Num(private val key: String, default: Float) {
        private val flow = MutableStateFlow(sp.getFloat(key, default))
        val state: StateFlow<Float> = flow
        val value: Float get() = flow.value
        fun set(v: Float) {
            sp.edit().putFloat(key, v).apply()
            flow.value = v
        }
    }

    inner class StrList(private val key: String) {
        private val flow = MutableStateFlow(load())
        val state: StateFlow<List<String>> = flow
        val value: List<String> get() = flow.value
        fun set(v: List<String>) {
            sp.edit().putString(key, JSONArray(v).toString()).apply()
            flow.value = v
        }
        private fun load(): List<String> = runCatching {
            val arr = JSONArray(sp.getString(key, "[]"))
            List(arr.length()) { arr.getString(it) }
        }.getOrDefault(emptyList())
    }

    // Gemini
    val geminiKey = Str("gemini_key", "")

    // Comportamento
    /** Dopo «Ehi Vega»: "auto" ascolta subito, "hold" aspetta che tieni premuto, con/senza cuffie. */
    val wakeTalkMode = Str("wake_talk_mode", "auto")
    /** Dopo la risposta: "never", "question" (solo se ti fa una domanda), "always". */
    val followUp = Str("follow_up", "question")
    /** Leggi le risposte: "always", "headphones", "voice" (solo se hai chiesto a voce), "never". */
    val speakReplies = Str("speak_replies", "always")
    /** Quanto resta aperto l'orb sopra le altre app dopo la risposta: "short", "normal", "long". */
    val overlayHide = Str("overlay_hide", "normal")
    /** Animazioni: "full" o "reduced". */
    val animations = Str("animations", "full")
    val chatModel = Str("chat_model", AUTO)

    // Personalità
    val customInstructions = Str("custom_instructions", "")

    // Voce
    val voiceEngine = Str("voice_engine", ENGINE_GEMINI)
    val geminiVoice = Str("gemini_voice", "Achird")
    val voiceStyle = Str("voice_style", "naturale, colloquiale e amichevole, ritmo sciolto")
    val systemRate = Num("system_rate", 1.05f)

    // Ascolto
    val wakeWord = Bool("wake_word", false)
    val wakePhrase = Str("wake_phrase", "ehi vega")
    val wakeAliases = StrList("wake_aliases")
    /** Sicurezza minima richiesta al riconoscimento mirato (più bassa = più sensibile). */
    val wakeSensitivity = Num("wake_sensitivity", 0.7f)
    /**
     * Quando ascoltare "Ehi Vega":
     * "always" sempre · "headphones" schermo acceso oppure cuffie collegate ·
     * "screen_on" solo schermo acceso · "unlocked" solo telefono sbloccato.
     */
    val wakeWhen = Str("wake_when", "headphones")
    val overlay = Bool("overlay", true)
    val haptics = Bool("haptics", true)
    val endPause = Num("end_pause_ms", 900f)
    /** Trascrizione in tempo reale con il modello dedicato di Google. */
    val liveTranscription = Bool("live_transcription", true)

    // Messaggi
    /** Valuta ogni messaggio in arrivo con le regole dell'utente e avvisa per quelli importanti. */
    val proactive = Bool("proactive", false)
    val messageRules = Str("message_rules", "")
    /** "off", "important" o "all": quali messaggi leggere ad alta voce. */
    val announceMode = Str("announce_mode", "off")
    val announceOnlyHeadphones = Bool("announce_headphones", true)

    // Risparmio richieste
    /** Timer, sveglie, musica, torcia... capiti sul telefono senza usare Gemini. */
    val quickCommands = Bool("quick_commands", true)
    /** Chiacchiere e domande semplici con Gemini Nano sul telefono (se disponibile) e come riserva. */
    val localBrain = Bool("local_brain", true)

    // Varie
    val schoolApp = Str("school_app", "")
    val autoUpdate = Bool("auto_update", true)

    // Cose da ricordare ("ricordati che...")
    val notes = StrList("notes")

    fun addNote(note: String) = notes.set((notes.value + note.trim()).distinct().takeLast(60))
    fun removeNote(note: String) = notes.set(notes.value.filterNot { it == note })
    fun removeNotesMatching(query: String): Int {
        val q = query.lowercase().trim()
        val keep = notes.value.filterNot { it.lowercase().contains(q) }
        val removed = notes.value.size - keep.size
        notes.set(keep)
        return removed
    }

    // Routine
    private val routinesFlow = MutableStateFlow(loadRoutines())
    val routines: StateFlow<List<Routine>> = routinesFlow

    fun saveRoutines(list: List<Routine>) {
        sp.edit().putString("routines", JSONArray(list.map { it.toJson() }).toString()).apply()
        routinesFlow.value = list
    }

    private fun loadRoutines(): List<Routine> = runCatching {
        val arr = JSONArray(sp.getString("routines", "[]"))
        List(arr.length()) { Routine.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    // Account AI (Gemini, Claude, OpenAI...) in ordine di priorità.
    private val accountsFlow = MutableStateFlow(loadAccounts())
    val accounts: StateFlow<List<com.blazebaal.vega.ai.AiAccount>> = accountsFlow

    fun saveAccounts(list: List<com.blazebaal.vega.ai.AiAccount>) {
        sp.edit().putString("ai_accounts", JSONArray(list.map { it.toJson() }).toString()).apply()
        accountsFlow.value = list
    }

    private fun loadAccounts(): List<com.blazebaal.vega.ai.AiAccount> {
        val saved = runCatching {
            val arr = JSONArray(sp.getString("ai_accounts", null) ?: return@runCatching null)
            List(arr.length()) { com.blazebaal.vega.ai.AiAccount.fromJson(arr.getJSONObject(it)) }
        }.getOrNull()
        // Prima volta: solo l'account Gemini. La chiave delle versioni precedenti va nel primo account Gemini.
        val list = saved ?: listOf(com.blazebaal.vega.ai.AiAccount.newAccount(com.blazebaal.vega.ai.AiAccount.GEMINI))
        val legacy = geminiKey.value.trim()
        val first = list.firstOrNull { it.provider == com.blazebaal.vega.ai.AiAccount.GEMINI }
        return if (legacy.isNotBlank() && first != null && first.key.isBlank()) {
            list.map { if (it.id == first.id) it.copy(key = legacy) else it }
        } else list
    }

    /** Chiave effettiva: quella incollata nell'app, altrimenti quella di local.properties. */
    fun effectiveKey(): String =
        accounts.value.firstOrNull { it.enabled && it.provider == com.blazebaal.vega.ai.AiAccount.GEMINI && it.key.isNotBlank() }?.key?.trim()
            ?: legacyGeminiKey()

    /** Chiave Gemini delle versioni precedenti (o di local.properties). */
    fun legacyGeminiKey(): String = geminiKey.value.trim().ifBlank { BuildConfig.GEMINI_API_KEY }

    companion object {
        const val AUTO = "auto"
        const val ENGINE_GEMINI = "gemini"
        const val ENGINE_SYSTEM = "system"
    }
}

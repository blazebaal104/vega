package com.blazebaal.vega

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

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

    // Gemini
    val geminiKey = Str("gemini_key", "")
    val chatModel = Str("chat_model", AUTO)

    // Voce
    val voiceEngine = Str("voice_engine", ENGINE_GEMINI)
    val geminiVoice = Str("gemini_voice", "Achird")
    val voiceStyle = Str("voice_style", "naturale, colloquiale e amichevole, ritmo sciolto")
    val systemRate = Num("system_rate", 1.05f)

    // Ascolto
    val wakeWord = Bool("wake_word", false)
    val overlay = Bool("overlay", true)
    val haptics = Bool("haptics", true)
    val endPause = Num("end_pause_ms", 900f)

    // Messaggi
    val announce = Bool("announce", false)
    val announceOnlyHeadphones = Bool("announce_headphones", true)

    // Varie
    val schoolApp = Str("school_app", "")
    val autoUpdate = Bool("auto_update", true)

    // Cose da ricordare ("ricordati che...")
    private val notesFlow = MutableStateFlow(loadNotes())
    val notes: StateFlow<List<String>> = notesFlow

    fun addNote(note: String) = saveNotes((notesFlow.value + note.trim()).distinct().takeLast(50))

    fun removeNote(note: String) = saveNotes(notesFlow.value.filterNot { it == note })

    fun removeNotesMatching(query: String): Int {
        val q = query.lowercase().trim()
        val keep = notesFlow.value.filterNot { it.lowercase().contains(q) }
        val removed = notesFlow.value.size - keep.size
        saveNotes(keep)
        return removed
    }

    private fun loadNotes(): List<String> = runCatching {
        val arr = JSONArray(sp.getString("notes", "[]"))
        List(arr.length()) { arr.getString(it) }
    }.getOrDefault(emptyList())

    private fun saveNotes(list: List<String>) {
        sp.edit().putString("notes", JSONArray(list).toString()).apply()
        notesFlow.value = list
    }

    /** Chiave effettiva: quella incollata nell'app, altrimenti quella di local.properties. */
    fun effectiveKey(): String = geminiKey.value.trim().ifBlank { BuildConfig.GEMINI_API_KEY }

    companion object {
        const val AUTO = "auto"
        const val ENGINE_GEMINI = "gemini"
        const val ENGINE_SYSTEM = "system"
    }
}

package com.blazebaal.vega

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class VegaSettings(context: Context) {
    private val prefs = context.getSharedPreferences("vega", Context.MODE_PRIVATE)

    private val _wakeWord = MutableStateFlow(prefs.getBoolean(KEY_WAKE, false))
    val wakeWord: StateFlow<Boolean> = _wakeWord

    private val _announce = MutableStateFlow(prefs.getBoolean(KEY_ANNOUNCE, false))
    val announceMessages: StateFlow<Boolean> = _announce

    private val _schoolApp = MutableStateFlow(prefs.getString(KEY_SCHOOL, "") ?: "")
    val schoolApp: StateFlow<String> = _schoolApp

    private val _geminiKey = MutableStateFlow(prefs.getString(KEY_GEMINI, "") ?: "")
    /** Chiave Gemini incollata nell'app (ha la precedenza su quella in local.properties). */
    val geminiKey: StateFlow<String> = _geminiKey

    fun setGeminiKey(key: String) {
        val clean = key.trim()
        prefs.edit().putString(KEY_GEMINI, clean).apply()
        _geminiKey.value = clean
    }

    fun setWakeWord(on: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE, on).apply()
        _wakeWord.value = on
    }

    fun setAnnounce(on: Boolean) {
        prefs.edit().putBoolean(KEY_ANNOUNCE, on).apply()
        _announce.value = on
    }

    fun setSchoolApp(name: String) {
        prefs.edit().putString(KEY_SCHOOL, name).apply()
        _schoolApp.value = name
    }

    private companion object {
        const val KEY_WAKE = "wake_word"
        const val KEY_ANNOUNCE = "announce_messages"
        const val KEY_SCHOOL = "school_app"
        const val KEY_GEMINI = "gemini_key"
    }
}

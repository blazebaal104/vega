package com.blazebaal.vega.assistant

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class Turn(
    val fromUser: Boolean,
    val text: String,
    val time: Long = System.currentTimeMillis(),
    /** Modello che ha risposto (solo per le risposte di Vega). */
    val model: String? = null,
    val detail: String? = null,
)

data class Conversation(val id: String, val started: Long, val updated: Long, val turns: List<Turn>) {
    val title: String
        get() = turns.firstOrNull { it.fromUser }?.text?.take(80) ?: turns.firstOrNull()?.text?.take(80) ?: "Conversazione"
}

/** Cronologia delle conversazioni, salvata in un file JSON sul telefono. */
class ConversationStore(context: Context) {
    private val file = File(context.filesDir, "conversations.json")
    private val writer = Executors.newSingleThreadExecutor()

    private val _all = MutableStateFlow(load())
    /** Dalla più recente alla più vecchia. */
    val all: StateFlow<List<Conversation>> = _all

    fun get(id: String?): Conversation? = id?.let { wanted -> _all.value.firstOrNull { it.id == wanted } }

    @Synchronized
    fun create(): String {
        val now = System.currentTimeMillis()
        val conversation = Conversation(UUID.randomUUID().toString(), now, now, emptyList())
        _all.value = (listOf(conversation) + _all.value).take(MAX)
        return conversation.id
    }

    @Synchronized
    fun append(id: String, turn: Turn) {
        val current = _all.value
        val existing = current.firstOrNull { it.id == id } ?: return
        val updated = existing.copy(updated = turn.time, turns = existing.turns + turn)
        _all.value = listOf(updated) + current.filter { it.id != id }
        save()
    }

    @Synchronized
    fun delete(id: String) {
        _all.value = _all.value.filter { it.id != id }
        save()
    }

    @Synchronized
    fun clear() {
        _all.value = emptyList()
        save()
    }

    private fun save() {
        val snapshot = _all.value.filter { it.turns.isNotEmpty() }
        writer.execute {
            val arr = JSONArray()
            snapshot.forEach { c ->
                val turns = JSONArray()
                c.turns.forEach { t -> turns.put(JSONObject().put("u", t.fromUser).put("x", t.text).put("t", t.time).put("m", t.model ?: "").put("d", t.detail ?: "")) }
                arr.put(JSONObject().put("id", c.id).put("s", c.started).put("up", c.updated).put("turns", turns))
            }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        }
    }

    private fun load(): List<Conversation> = runCatching {
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val turns = o.getJSONArray("turns")
            Conversation(
                id = o.getString("id"),
                started = o.getLong("s"),
                updated = o.getLong("up"),
                turns = List(turns.length()) { j ->
                    val t = turns.getJSONObject(j)
                    Turn(t.getBoolean("u"), t.getString("x"), t.getLong("t"), t.optString("m").ifBlank { null }, t.optString("d").ifBlank { null })
                },
            )
        }.sortedByDescending { it.updated }
    }.getOrDefault(emptyList())

    private companion object {
        const val MAX = 300
    }
}

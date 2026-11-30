package com.blazebaal.vega.messages

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

data class ChatMessage(
    val id: Int,
    val app: String,
    val pkg: String,
    val sender: String,
    val text: String,
    val time: Long,
    val replyAction: Notification.Action?,
)

/** Gli ultimi messaggi arrivati dalle notifiche (solo in memoria, niente viene salvato su disco). */
class MessageRepository {
    private val nextId = AtomicInteger(1)
    private val items = ArrayDeque<ChatMessage>()
    private val readIds = HashSet<Int>()

    private val _incoming = MutableSharedFlow<ChatMessage>(extraBufferCapacity = 32)
    val incoming: SharedFlow<ChatMessage> = _incoming

    fun add(app: String, pkg: String, sender: String, text: String, time: Long, reply: Notification.Action?) {
        val message = synchronized(this) {
            // WhatsApp & co. ripubblicano la stessa notifica più volte: ignora i doppioni.
            val duplicate = items.any {
                it.pkg == pkg && it.sender == sender && it.text == text && abs(it.time - time) < DUPLICATE_WINDOW_MS
            }
            if (duplicate) return
            ChatMessage(nextId.getAndIncrement(), app, pkg, sender, text, time, reply).also {
                items.addLast(it)
                while (items.size > MAX_ITEMS) {
                    val removed = items.removeFirst()
                    readIds.remove(removed.id)
                    triage.remove(removed.id)
                }
            }
        }
        _incoming.tryEmit(message)
    }

    private val triage = HashMap<Int, com.blazebaal.vega.proactive.Triage>()

    @Synchronized
    fun setTriage(id: Int, t: com.blazebaal.vega.proactive.Triage) {
        triage[id] = t
    }

    @Synchronized
    fun triageOf(id: Int): com.blazebaal.vega.proactive.Triage? = triage[id]

    @Synchronized
    fun recentFrom(pkg: String, sender: String, limit: Int): List<ChatMessage> =
        items.filter { it.pkg == pkg && it.sender == sender }.takeLast(limit)

    @Synchronized
    fun unread(): List<ChatMessage> = items.filter { it.id !in readIds }

    @Synchronized
    fun recent(limit: Int): List<ChatMessage> = items.toList().takeLast(limit)

    @Synchronized
    fun markRead(ids: Collection<Int>) {
        readIds += ids
    }

    @Synchronized
    fun find(id: Int): ChatMessage? = items.firstOrNull { it.id == id }

    /** Ultimo messaggio di un contatto, cercando il nome anche in modo approssimativo ("marco" trova "Marco Rossi"). */
    @Synchronized
    fun latestFrom(contact: String): ChatMessage? {
        val wanted = normalize(contact)
        if (wanted.isEmpty()) return null
        return items.lastOrNull { normalize(it.sender).contains(wanted) }
    }

    /** L'azione di risposta più recente della stessa chat (quelle vecchie a volte scadono). */
    @Synchronized
    fun freshestReplyAction(msg: ChatMessage): Notification.Action? =
        items.lastOrNull { it.pkg == msg.pkg && it.sender == msg.sender && it.replyAction != null }?.replyAction
            ?: msg.replyAction

    private companion object {
        const val MAX_ITEMS = 60
        const val DUPLICATE_WINDOW_MS = 10 * 60 * 1000L

        fun normalize(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").trim()
    }
}

/** Risponde usando la "risposta rapida" della notifica: funziona con WhatsApp, Telegram, Messaggi, ecc. */
object MessageReplier {
    fun reply(context: Context, action: Notification.Action, text: String): Boolean {
        val inputs = action.remoteInputs ?: return false
        if (inputs.isEmpty()) return false
        val intent = Intent()
        val results = Bundle()
        inputs.forEach { results.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(inputs, intent, results)
        return runCatching { action.actionIntent.send(context, 0, intent) }.isSuccess
    }
}

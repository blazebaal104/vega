package com.blazebaal.vega.messages

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.blazebaal.vega.VegaApp

/** Riceve le notifiche di tutte le app e tiene solo quelle che sono messaggi. */
class MessageListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val isMessage = style != null || n.category == Notification.CATEGORY_MESSAGE || sbn.packageName in KNOWN_CHAT_APPS
        if (!isMessage) return

        val sender: String
        val text: String
        if (style != null && style.messages.isNotEmpty()) {
            val last = style.messages.last()
            val person = last.person?.name?.toString()
            // Senza mittente = messaggio scritto da te (per esempio la risposta che Vega ha appena mandato).
            if (person == null || person == style.user.name?.toString()) return
            val title = style.conversationTitle?.toString()
            sender = if (style.isGroupConversation && title != null && title != person) "$person nel gruppo $title" else person
            text = last.text?.toString().orEmpty()
        } else {
            sender = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
            text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
        }
        if (text.isBlank()) return

        val appName = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)

        val replyAction = n.actions?.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true
        }

        VegaApp.instance.messages.add(appName, sbn.packageName, sender, text, sbn.postTime, replyAction)
    }

    private companion object {
        val KNOWN_CHAT_APPS = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.thunderdog.challegram",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.instagram.android",
            "com.facebook.orca",
            "org.thoughtcrime.securesms",
            "com.discord",
        )
    }
}

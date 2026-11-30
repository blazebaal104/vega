package com.blazebaal.vega.proactive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.blazebaal.vega.MainActivity
import com.blazebaal.vega.R
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.messages.ChatMessage
import com.blazebaal.vega.messages.MessageReplier

/** Le notifiche di Vega: messaggi importanti, risultati delle routine, promemoria. */
object Notifier {
    private const val CH_IMPORTANT = "vega_important"
    private const val CH_ROUTINE = "vega_routine"
    private const val CH_REMINDER = "vega_reminder"

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_IMPORTANT, "Messaggi importanti", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ROUTINE, "Routine", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_REMINDER, "Promemoria", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openApp(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun post(ctx: Context, id: Int, builder: NotificationCompat.Builder) {
        val manager = NotificationManagerCompat.from(ctx)
        if (!manager.areNotificationsEnabled()) return
        runCatching { manager.notify(id, builder.build()) }
    }

    fun important(ctx: Context, msg: ChatMessage, triage: Triage) {
        ensureChannels(ctx)
        val builder = NotificationCompat.Builder(ctx, CH_IMPORTANT)
            .setSmallIcon(R.drawable.ic_stat_vega)
            .setContentTitle("Importante · ${msg.sender}")
            .setContentText(triage.summary.ifBlank { msg.text })
            .setStyle(NotificationCompat.BigTextStyle().bigText("${triage.summary.ifBlank { msg.text }}\n\n«${msg.text}»"))
            .setSubText(msg.app)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
        if (triage.suggestedReply.isNotBlank() && msg.replyAction != null) {
            val send = Intent(ctx, ActionReceiver::class.java)
                .setAction(ActionReceiver.SEND_REPLY)
                .putExtra("id", msg.id)
                .putExtra("text", triage.suggestedReply)
            val pi = PendingIntent.getBroadcast(ctx, msg.id, send, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(0, "Invia: «${triage.suggestedReply.take(40)}»", pi)
        }
        val read = Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.READ).putExtra("id", msg.id)
        builder.addAction(0, "Leggimelo", PendingIntent.getBroadcast(ctx, 100_000 + msg.id, read, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        post(ctx, 1_000 + msg.id, builder)
    }

    fun routine(ctx: Context, title: String, text: String) {
        ensureChannels(ctx)
        post(
            ctx, 50_000 + (title.hashCode() and 0xFFFF),
            NotificationCompat.Builder(ctx, CH_ROUTINE)
                .setSmallIcon(R.drawable.ic_stat_vega)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx)),
        )
    }

    fun reminder(ctx: Context, text: String) {
        ensureChannels(ctx)
        post(
            ctx, 70_000 + (text.hashCode() and 0xFFFF),
            NotificationCompat.Builder(ctx, CH_REMINDER)
                .setSmallIcon(R.drawable.ic_stat_vega)
                .setContentTitle("Promemoria")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx)),
        )
    }

    fun cancel(ctx: Context, id: Int) = NotificationManagerCompat.from(ctx).cancel(id)
}

/** Pulsanti delle notifiche: "Invia la risposta suggerita" e "Leggimelo". */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = VegaApp.instance
        val id = intent.getIntExtra("id", -1)
        val msg = app.messages.find(id) ?: return
        when (intent.action) {
            SEND_REPLY -> {
                val text = intent.getStringExtra("text") ?: return
                val action = app.messages.freshestReplyAction(msg) ?: return
                MessageReplier.reply(context, action, text)
            }
            READ -> app.assistant.announce(msg, force = true)
        }
        Notifier.cancel(context, 1_000 + id)
    }

    companion object {
        const val SEND_REPLY = "com.blazebaal.vega.SEND_REPLY"
        const val READ = "com.blazebaal.vega.READ"
    }
}

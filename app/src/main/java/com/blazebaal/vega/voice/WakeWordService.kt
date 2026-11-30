package com.blazebaal.vega.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.blazebaal.vega.Access
import com.blazebaal.vega.MainActivity
import com.blazebaal.vega.R
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.WakeWord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Servizio sempre attivo (con notifica fissa) che ascolta "Ehi Vega" anche a schermo spento.
 *
 * Versione 1: usa il riconoscimento vocale di sistema in loop. Funziona subito ma consuma
 * batteria e su alcuni telefoni fa un "bip" a ogni giro. Il passo successivo è sostituirlo
 * con un motore di wake word dedicato (Porcupine o openWakeWord), che gira offline e consuma poco.
 */
class WakeWordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        val app = VegaApp.instance
        if (intent?.action == ACTION_TALK) app.assistant.startVoiceSession()
        if (loop?.isActive != true) loop = scope.launch { listenLoop(app) }
        return START_STICKY
    }

    private suspend fun listenLoop(app: VegaApp) {
        while (currentCoroutineContext().isActive) {
            if (app.assistant.isBusy) {
                delay(400)
                continue
            }
            val heard = app.speech.listen(silenceMs = 700, maxMs = 8000, preferOffline = true)
            if (heard.isNullOrBlank()) {
                delay(250)
                continue
            }
            val command = WakeWord.extractCommand(heard) ?: continue
            app.assistant.startVoiceSession(command.ifBlank { null })
            delay(500)
        }
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Vega in ascolto", NotificationManager.IMPORTANCE_MIN),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val talk = PendingIntent.getService(
            this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_TALK), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vega)
            .setContentTitle("Vega è in ascolto")
            .setContentText("Di' «Ehi Vega»")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Parla", talk)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        scope.cancel()
        VegaApp.instance.speech.cancelCurrent()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "vega_listening"
        private const val NOTIFICATION_ID = 1
        const val ACTION_TALK = "com.blazebaal.vega.TALK"

        fun start(context: Context) {
            if (!Access.microphone(context)) return
            ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}

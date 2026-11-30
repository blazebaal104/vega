package com.blazebaal.vega.service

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Servizio sempre attivo (con notifica silenziosa) che tiene acceso il microfono per "Ehi Vega",
 * anche a schermo spento. L'ascolto avviene sul telefono con il modello offline: niente bip, niente internet.
 */
class VegaService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    /** Schermo acceso/spento, sblocco, cuffie: ricontrolla se ascoltare. */
    private val conditionsReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            VegaApp.instance.voice.refreshWake()
        }
    }
    private var receiverRegistered = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Access.microphone(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        val app = VegaApp.instance
        when (intent?.action) {
            ACTION_TALK -> app.assistant.startVoiceSession()
            ACTION_STOP -> {
                app.prefs.wakeWord.set(false)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (!receiverRegistered) {
            val filter = android.content.IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(android.media.AudioManager.ACTION_HEADSET_PLUG)
                addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
                addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
            }
            ContextCompat.registerReceiver(this, conditionsReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
        scope.launch {
            if (app.voskModels.ensure()) app.voice.setWakeEnabled(true)
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Vega in ascolto", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                setSound(null, null)
            },
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val talk = PendingIntent.getService(
            this, 1, Intent(this, VegaService::class.java).setAction(ACTION_TALK), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, VegaService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vega)
            .setContentTitle("Vega è in ascolto")
            .setContentText("Di' «Ehi Vega» quando ti serve")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Parla", talk)
            .addAction(0, "Spegni", stop)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        if (receiverRegistered) runCatching { unregisterReceiver(conditionsReceiver) }
        receiverRegistered = false
        VegaApp.instance.voice.setWakeEnabled(false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "vega_listening"
        private const val NOTIFICATION_ID = 1
        const val ACTION_TALK = "com.blazebaal.vega.TALK"
        const val ACTION_STOP = "com.blazebaal.vega.STOP"

        fun start(context: Context) {
            if (!Access.microphone(context)) return
            ContextCompat.startForegroundService(context, Intent(context, VegaService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VegaService::class.java))
        }
    }
}

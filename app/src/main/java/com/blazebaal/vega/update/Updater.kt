package com.blazebaal.vega.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.blazebaal.vega.Access
import com.blazebaal.vega.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Aggiornatore automatico: controlla le Release del repository GitHub, scarica il nuovo APK
 * e lo installa sopra quello attuale (Android chiede solo una conferma con un tocco).
 */
class Updater(private val context: Context) {

    sealed class State {
        data object Idle : State()
        data object Checking : State()
        data object UpToDate : State()
        data class Available(val build: Int, val notes: String, val url: String) : State()
        data class Downloading(val build: Int, val progress: Float) : State()
        data object Installing : State()
        data class Failed(val message: String) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private var lastCheck = 0L

    val currentBuild: Int get() = BuildConfig.VERSION_CODE

    suspend fun check(force: Boolean = false) = withContext(Dispatchers.IO) {
        val busy = _state.value is State.Downloading || _state.value is State.Installing
        if (busy) return@withContext
        if (!force && System.currentTimeMillis() - lastCheck < 20 * 60_000) return@withContext
        lastCheck = System.currentTimeMillis()
        _state.value = State.Checking
        _state.value = try {
            val conn = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest").openConnection() as HttpURLConnection
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            val json = try {
                if (conn.responseCode !in 200..299) error("GitHub ha risposto ${conn.responseCode}")
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
            val build = json.optString("tag_name").substringAfter("build-").toIntOrNull() ?: 0
            val assets = json.optJSONArray("assets")
            var url: String? = null
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
            }
            if (build > currentBuild && url != null) {
                State.Available(build, json.optString("body").trim(), url)
            } else {
                State.UpToDate
            }
        } catch (e: Exception) {
            State.Failed(e.message ?: "Controllo non riuscito")
        }
    }

    /** Scarica e installa. Se manca il permesso "installa app sconosciute" apre la pagina per darlo. */
    suspend fun install() = withContext(Dispatchers.IO) {
        val available = _state.value as? State.Available ?: return@withContext
        if (!Access.installUpdates(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return@withContext
        }
        try {
            val file = File(context.cacheDir, "vega-update.apk")
            _state.value = State.Downloading(available.build, 0f)
            val conn = URL(available.url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            try {
                if (conn.responseCode !in 200..299) error("Download non riuscito (${conn.responseCode})")
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: 30_000_000L
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            _state.value = State.Downloading(available.build, (done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            _state.value = State.Installing
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("vega.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, InstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: "Aggiornamento non riuscito")
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            _state.value = State.Failed(message ?: "Installazione annullata")
        }
    }
}

/** Riceve l'esito dell'installazione; se Android chiede conferma, mostra la finestra di conferma. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (confirm != null) context.startActivity(confirm)
        }
        com.blazebaal.vega.VegaApp.instance.updater.onInstallResult(
            status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
        )
    }
}

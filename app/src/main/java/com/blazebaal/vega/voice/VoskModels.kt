package com.blazebaal.vega.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Modello vocale italiano offline (Vosk, ~50 MB) usato per sentire "Ehi Vega" senza internet
 * e senza i bip del riconoscitore di sistema. Si scarica una volta sola.
 */
class VoskModels(private val context: Context) {

    sealed class State {
        data object Missing : State()
        data class Downloading(val progress: Float) : State()
        data object Unpacking : State()
        data object Loading : State()
        data object Ready : State()
        data class Failed(val message: String) : State()
    }

    private val dir = File(context.filesDir, "vosk-it")
    private val mutex = Mutex()

    private val _state = MutableStateFlow<State>(if (isDownloaded()) State.Loading else State.Missing)
    val state: StateFlow<State> = _state

    @Volatile
    var model: Model? = null
        private set

    @Volatile
    private var vocab: Set<String>? = null

    /** Parole che il modello offline conosce (serve per sapere se "vega" è riconoscibile in modo mirato). */
    fun vocabulary(): Set<String> {
        vocab?.let { return it }
        val file = dir.walkTopDown().firstOrNull { it.name == "words.txt" }
        val set = file?.useLines { lines ->
            lines.map { it.substringBefore(' ').trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
        } ?: emptySet()
        vocab = set
        return set
    }

    fun isDownloaded(): Boolean = File(dir, "am").exists() && File(dir, "conf").exists()

    /** Scarica (se serve) e carica il modello. Restituisce true se è pronto. */
    suspend fun ensure(): Boolean = mutex.withLock {
        if (model != null) return@withLock true
        withContext(Dispatchers.IO) {
            try {
                if (!isDownloaded()) download()
                _state.value = State.Loading
                runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
                model = Model(dir.absolutePath)
                _state.value = State.Ready
                true
            } catch (t: Throwable) {
                _state.value = State.Failed(t.message ?: t.javaClass.simpleName)
                false
            }
        }
    }

    private fun download() {
        val zip = File(context.cacheDir, "vosk-it.zip")
        _state.value = State.Downloading(0f)
        val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode !in 200..299) error("Download non riuscito (${conn.responseCode})")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: 50_000_000L
            conn.inputStream.use { input ->
                zip.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        _state.value = State.Downloading((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        _state.value = State.Unpacking
        val tmp = File(context.filesDir, "vosk-tmp").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val target = File(tmp, entry.name)
                if (!target.canonicalPath.startsWith(tmp.canonicalPath)) continue
                if (entry.isDirectory) target.mkdirs() else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zis.copyTo(it) }
                }
            }
        }
        zip.delete()
        // Lo zip contiene una cartella "vosk-model-small-it-0.22": la spostiamo in vosk-it.
        val inner = tmp.listFiles()?.firstOrNull { it.isDirectory && File(it, "am").exists() } ?: tmp
        dir.deleteRecursively()
        if (!inner.renameTo(dir)) {
            inner.copyRecursively(dir, overwrite = true)
        }
        tmp.deleteRecursively()
        if (!isDownloaded()) error("Il modello scaricato è incompleto")
    }

    fun delete() {
        model?.close()
        model = null
        dir.deleteRecursively()
        _state.value = State.Missing
    }

    companion object {
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-it-0.22.zip"
    }
}

package com.blazebaal.vega

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.blazebaal.vega.ai.ChatEngine
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.voice.VoskModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Controlli per capire cosa non va: rete, DNS, chiave, modelli, voce, riconoscimento offline. */
object Diagnostics {
    data class Check(val name: String, val ok: Boolean, val detail: String)

    suspend fun run(app: VegaApp): List<Check> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Check>()
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork

        // 1. Rete
        if (network == null) {
            out += Check("Rete", false, "Nessuna rete attiva per Vega")
        } else {
            val caps = cm.getNetworkCapabilities(network)
            val type = when {
                caps == null -> "sconosciuta"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "dati mobili"
                else -> "altro"
            }
            val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            @Suppress("DEPRECATION")
            val state = cm.activeNetworkInfo?.detailedState?.name ?: "?"
            val blocked = state == "BLOCKED"
            out += Check(
                "Rete",
                validated && !blocked,
                "$type · stato $state" + (if (blocked) " → Android blocca internet per Vega (dati in background / batteria limitata)" else "") +
                    (if (cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) " · Risparmio dati attivo" else ""),
            )

            // 2. DNS
            val dnsStart = System.currentTimeMillis()
            out += runCatching {
                val addrs = network.getAllByName("generativelanguage.googleapis.com")
                Check("DNS Google", true, "${addrs.size} indirizzi in ${System.currentTimeMillis() - dnsStart} ms")
            }.getOrElse { Check("DNS Google", false, "${it.javaClass.simpleName}: ${it.message} (${System.currentTimeMillis() - dnsStart} ms)") }

            // 3. HTTPS
            val httpStart = System.currentTimeMillis()
            out += runCatching {
                val conn = network.openConnection(URL("https://www.google.com/generate_204")) as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                val code = conn.responseCode
                conn.disconnect()
                Check("Internet", code in 200..299, "HTTP $code in ${System.currentTimeMillis() - httpStart} ms")
            }.getOrElse { Check("Internet", false, "${it.javaClass.simpleName}: ${it.message}") }
        }

        // 4. Chiave e modello
        val key = app.prefs.effectiveKey()
        if (key.isBlank()) {
            out += Check("Chiave Gemini", false, "Non inserita")
        } else {
            val format = if (key.startsWith("AIza") || key.startsWith("AQ.")) "formato ok" else "formato insolito: deve iniziare con AQ. o AIza"
            val start = System.currentTimeMillis()
            out += runCatching {
                val body = JSONObject().put("contents", JSONArray().put(ChatEngine.userText("Rispondi solo: ok")))
                val (_, model) = app.gemini.withFallback(GeminiApi.LIGHT_MODELS) { m -> app.gemini.generate(m, body, 20_000) }
                Check("Gemini", true, "$format · risponde $model in ${System.currentTimeMillis() - start} ms")
            }.getOrElse { Check("Gemini", false, "$format · ${GeminiApi.technical(it)}") }

            // 5. Voce Gemini
            val ttsStart = System.currentTimeMillis()
            out += runCatching {
                val body = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Ciao!")))))
                    .put(
                        "generationConfig",
                        JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                            .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", app.prefs.geminiVoice.value)))),
                    )
                val (response, model) = app.gemini.withFallback(GeminiApi.TTS_MODELS) { m -> app.gemini.generate(m, body, 30_000) }
                val hasAudio = response.toString().contains("inlineData")
                Check("Voce Gemini", hasAudio, (if (hasAudio) "audio da $model" else "nessun audio da $model") + " in ${System.currentTimeMillis() - ttsStart} ms")
            }.getOrElse { Check("Voce Gemini", false, GeminiApi.technical(it)) }
        }

        // 6. Riconoscimento offline
        val vosk = app.voskModels.state.value
        out += Check(
            "Modello «Ehi Vega»",
            vosk is VoskModels.State.Ready,
            when (vosk) {
                VoskModels.State.Ready -> "caricato"
                VoskModels.State.Missing -> "non scaricato (attiva «Ehi Vega»)"
                is VoskModels.State.Failed -> "errore: ${vosk.message}"
                else -> vosk.javaClass.simpleName
            },
        )
        out
    }
}

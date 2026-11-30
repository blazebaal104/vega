package com.blazebaal.vega.ai

import android.util.Base64
import com.blazebaal.vega.voice.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Trascrizione dell'audio con Gemini: è lo stesso tipo di riconoscimento "intelligente" dei
 * grandi assistenti (capisce il contesto, la punteggiatura, i nomi), invece del riconoscitore
 * di sistema che sbagliava quasi tutto.
 */
class Transcriber(private val api: GeminiApi) {

    suspend fun transcribe(pcm: ShortArray, sampleRate: Int, hint: String = "", context: String = ""): String? = withContext(Dispatchers.IO) {
        if (pcm.size < sampleRate / 4) return@withContext null
        val wav = Wav.encode(Wav.normalize(pcm), sampleRate)
        val audio = JSONObject().put(
            "inlineData",
            JSONObject().put("mimeType", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP)),
        )
        val prompt = buildString {
            append("Trascrivi parola per parola quello che dice la persona in questo audio. ")
            append("Di solito parla italiano; se parla un'altra lingua trascrivi in quella lingua. ")
            append("Usa la punteggiatura corretta. Rispondi SOLO con la trascrizione, senza virgolette né commenti. ")
            append("Se non c'è nessuna frase comprensibile rispondi esattamente: [vuoto]")
            append("La persona sta parlando al suo assistente vocale sul telefono: può parlare piano, velocemente o con rumore di fondo. ")
            append("Trascrivi anche le parole dette sottovoce. Nomi propri e app comuni: WhatsApp, Instagram, Spotify, ClasseViva, Google.")
            if (context.isNotBlank()) append("\nUltima cosa detta dall'assistente (aiuta a capire la risposta): \"$context\"")
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)).put(audio))))
            .put("generationConfig", JSONObject().put("temperature", 0))

        val (response, _) = api.withFallback(GeminiApi.TRANSCRIBE_MODELS) { model -> api.generate(model, body, timeoutMs = 30_000) }
        val parts = response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val text = buildString {
            if (parts != null) for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("text") && !p.optBoolean("thought")) append(p.getString("text"))
            }
        }.trim().trim('"', '«', '»').trim()
        if (text.isBlank() || text.contains("[vuoto]", ignoreCase = true)) null else text
    }
}

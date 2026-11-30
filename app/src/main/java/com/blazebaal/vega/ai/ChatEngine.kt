package com.blazebaal.vega.ai

import com.blazebaal.vega.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Conversazione con Gemini usando il "function calling": il modello decide se rispondere a parole
 * o usare uno strumento; il ciclo continua finché non arriva una risposta finale.
 */
class ChatEngine(private val api: GeminiApi, private val prefs: Prefs) {

    @Volatile
    private var lastModel: String? = null

    /** Modello che ha risposto per ultimo (mostrato nelle impostazioni). */
    @Volatile
    var lastUsedModel: String? = null
        private set

    fun reset() {
        lastModel = null
    }

    private fun models(): List<String> {
        val chosen = prefs.chatModel.value
        val chain = GeminiApi.CHAT_MODELS
        return if (chosen == Prefs.AUTO) chain else listOf(chosen) + chain.filter { it != chosen }
    }

    suspend fun converse(
        history: MutableList<JSONObject>,
        systemPrompt: String,
        tools: JSONArray,
        execute: suspend (name: String, args: JSONObject) -> JSONObject,
    ): String = withContext(Dispatchers.IO) {
        var answer: String? = null
        for (step in 0 until MAX_STEPS) {
            val (response, model) = api.withFallback(models()) { model ->
                // Se cambia modello, le "firme" del ragionamento del modello precedente non valgono più.
                if (lastModel != null && model != lastModel) neutralizeSignatures(history)
                api.generate(model, request(history, systemPrompt, tools))
            }
            lastModel = model
            lastUsedModel = model

            val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
            val content = candidate?.optJSONObject("content")
            if (content == null) {
                answer = if (candidate?.optString("finishReason") == "SAFETY") {
                    "Su questa preferisco non rispondere."
                } else {
                    "Non ho ricevuto una risposta, riprova."
                }
                break
            }
            if (!content.has("role")) content.put("role", "model")
            history += content

            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = mutableListOf<JSONObject>()
            val text = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                part.optJSONObject("functionCall")?.let { calls += it }
                if (part.has("text") && !part.optBoolean("thought")) text.append(part.getString("text"))
            }

            if (calls.isEmpty()) {
                answer = text.toString().trim().ifEmpty { "Fatto." }
                break
            }

            val responses = JSONArray()
            for (call in calls) {
                val name = call.getString("name")
                val result = try {
                    execute(name, call.optJSONObject("args") ?: JSONObject())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    JSONObject().put("ok", false).put("error", e.message ?: e.toString())
                }
                val functionResponse = JSONObject().put("name", name).put("response", result)
                if (call.has("id")) functionResponse.put("id", call.getString("id"))
                responses.put(JSONObject().put("functionResponse", functionResponse))
            }
            history += JSONObject().put("role", "user").put("parts", responses)
        }
        answer ?: "Ci ho messo troppi passaggi. Prova a chiedermelo in un altro modo."
    }

    private fun request(history: List<JSONObject>, systemPrompt: String, tools: JSONArray): JSONObject =
        JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("contents", JSONArray(history))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            .put("generationConfig", JSONObject().put("temperature", 0.8))

    private fun neutralizeSignatures(history: List<JSONObject>) {
        for (content in history) {
            if (content.optString("role") != "model") continue
            val parts = content.optJSONArray("parts") ?: continue
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (part.has("thoughtSignature") || part.has("functionCall")) {
                    part.put("thoughtSignature", DUMMY_SIGNATURE)
                }
            }
        }
    }

    /** Ricerca sul web con Google Search integrato in Gemini: per meteo, notizie, ricette, orari... */
    suspend fun webAnswer(query: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("contents", JSONArray().put(userText(
                "Cerca sul web e rispondi in italiano, in modo conciso e con i dati concreti (numeri, orari, nomi). " +
                    "Domanda: $query",
            )))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        val (response, _) = api.withFallback(models()) { model -> api.generate(model, body) }
        val parts = response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        buildString {
            if (parts != null) for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("text") && !p.optBoolean("thought")) append(p.getString("text"))
            }
        }.trim()
    }

    companion object {
        private const val MAX_STEPS = 12
        private const val DUMMY_SIGNATURE = "skip_thought_signature_validator"

        fun userText(text: String): JSONObject =
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))

        fun modelText(text: String): JSONObject =
            JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", text)))

        fun isPlainUserText(content: JSONObject): Boolean =
            content.optString("role") == "user" &&
                content.optJSONArray("parts")?.optJSONObject(0)?.has("text") == true
    }
}

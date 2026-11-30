package com.blazebaal.vega.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Client minimale per l'API Gemini (REST, nessuna libreria esterna).
 *
 * Usa il "function calling": Gemini decide da solo se rispondere a parole o chiamare uno
 * strumento (timer, messaggi, schermo...). Il ciclo continua finché Gemini non dà una
 * risposta finale in testo, così può fare più passi di fila (apri app -> tocca -> leggi).
 */
class GeminiClient(
    private val apiKey: () -> String,
    private val model: String,
) {

    suspend fun converse(
        history: MutableList<JSONObject>,
        systemPrompt: String,
        tools: JSONArray,
        execute: suspend (name: String, args: JSONObject) -> JSONObject,
    ): String = withContext(Dispatchers.IO) { loop(history, systemPrompt, tools, execute) }

    private suspend fun loop(
        history: MutableList<JSONObject>,
        systemPrompt: String,
        tools: JSONArray,
        execute: suspend (String, JSONObject) -> JSONObject,
    ): String {
        val key = apiKey()
        if (key.isBlank()) {
            return "Non ho ancora una chiave Gemini. Incollala nelle impostazioni, quelle con l'ingranaggio in alto a destra."
        }

        for (step in 0 until MAX_STEPS) {
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                .put("contents", JSONArray(history))
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
                .put("generationConfig", JSONObject().put("temperature", 0.7))

            val response = post(body, key)
            val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
                ?: return "Non ho ricevuto una risposta, riprova tra un attimo."
            val content = candidate.optJSONObject("content")
                ?: return "Su questa non posso risponderti, prova a riformulare."
            if (!content.has("role")) content.put("role", "model")

            // Il contenuto del modello va rimandato così com'è (contiene anche le "thought signature").
            history += content

            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = mutableListOf<JSONObject>()
            val text = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                part.optJSONObject("functionCall")?.let { calls += it }
                if (part.has("text") && !part.optBoolean("thought")) text.append(part.getString("text"))
            }

            if (calls.isEmpty()) return text.toString().trim().ifEmpty { "Fatto." }

            val responses = JSONArray()
            for (call in calls) {
                val name = call.getString("name")
                val result = try {
                    execute(name, call.optJSONObject("args") ?: JSONObject())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    JSONObject().put("error", e.message ?: e.toString())
                }
                val functionResponse = JSONObject().put("name", name).put("response", result)
                if (call.has("id")) functionResponse.put("id", call.getString("id"))
                responses.put(JSONObject().put("functionResponse", functionResponse))
            }
            history += JSONObject().put("role", "user").put("parts", responses)
        }
        return "Ci ho messo troppi passaggi. Prova a chiedermelo in modo più semplice."
    }

    private fun post(body: JSONObject, apiKey: String): JSONObject {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(raw).getJSONObject("error").getString("message") }.getOrNull()
                throw IOException("Gemini $code: ${message ?: raw.take(200)}")
            }
            return JSONObject(raw)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val MAX_STEPS = 10

        fun userText(text: String): JSONObject =
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))

        /** true se è un normale messaggio dell'utente (non una risposta di uno strumento). */
        fun isPlainUserText(content: JSONObject): Boolean =
            content.optString("role") == "user" &&
                content.optJSONArray("parts")?.optJSONObject(0)?.has("text") == true
    }
}

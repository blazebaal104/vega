package com.blazebaal.vega.ai

import com.blazebaal.vega.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Quanto è impegnativa una richiesta: decide modello e livello di ragionamento. */
enum class Tier(val label: String) { LIGHT("veloce"), NORMAL("bilanciato"), DEEP("ragionamento") }

data class Reply(
    val text: String,
    val model: String?,
    val tier: Tier,
    val elapsedMs: Long = 0,
    val trace: List<String> = emptyList(),
)

/**
 * Conversazione con Gemini usando il "function calling": il modello decide se rispondere a parole
 * o usare uno strumento; il ciclo continua finché non arriva una risposta finale.
 *
 * In automatico sceglie il modello in base alla richiesta: "ciao come va" va al modello leggero,
 * "fammi una presentazione sui benedettini" al modello più potente con ragionamento alto.
 */
class ChatEngine(private val api: GeminiApi, private val prefs: Prefs) {

    @Volatile
    private var lastModel: String? = null

    fun reset() {
        lastModel = null
    }

    /** Sceglie il livello della richiesta con regole veloci (nessuna chiamata in più). */
    fun classify(text: String): Tier {
        val t = text.lowercase().trim()
        val deep = DEEP_HINTS.any { t.contains(it) } || t.length > 240
        if (deep) return Tier.DEEP
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        val needsTools = TOOL_HINTS.any { t.contains(it) }
        val smallTalk = SMALL_TALK.any { t.startsWith(it) || t == it }
        return if (!needsTools && (smallTalk || words.size <= 4) && t.length < 60) Tier.LIGHT else Tier.NORMAL
    }

    private fun models(tier: Tier): List<String> {
        val chosen = prefs.chatModel.value
        val chain = when (tier) {
            Tier.LIGHT -> GeminiApi.LIGHT_MODELS
            Tier.NORMAL -> GeminiApi.CHAT_MODELS
            Tier.DEEP -> GeminiApi.DEEP_MODELS
        }
        return if (chosen == Prefs.AUTO) chain else listOf(chosen) + GeminiApi.CHAT_MODELS.filter { it != chosen }
    }

    /** Modelli che non accettano il livello di ragionamento: non lo mandiamo più. */
    private val noThinking = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    suspend fun converse(
        history: MutableList<JSONObject>,
        systemPrompt: String,
        tools: JSONArray,
        tier: Tier,
        execute: suspend (name: String, args: JSONObject) -> JSONObject,
    ): Reply = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val trace = mutableListOf<String>()
        var answer: String? = null
        var usedModel: String? = null
        val timeout = when (tier) {
            Tier.LIGHT -> 15_000
            Tier.NORMAL -> 25_000
            Tier.DEEP -> 150_000
        }
        for (step in 0 until MAX_STEPS) {
            val (response, model) = api.withFallback(models(tier), trace) { model ->
                // Se cambia modello, le "firme" del ragionamento del modello precedente non valgono più.
                if (lastModel != null && model != lastModel) neutralizeSignatures(history)
                val level = if (model in noThinking) null else thinkingLevel(tier, model)
                try {
                    api.generate(model, request(history, systemPrompt, tools, level), timeoutMs = timeout)
                } catch (e: GeminiException) {
                    // Il modello non accetta il livello di ragionamento: riprova senza e ricordatelo.
                    if (level != null && e.code == 400 && e.detail.contains("think", ignoreCase = true)) {
                        noThinking += model
                        api.generate(model, request(history, systemPrompt, tools, null), timeoutMs = timeout)
                    } else throw e
                }
            }
            lastModel = model
            usedModel = model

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
        Reply(
            answer ?: "Ci ho messo troppi passaggi. Prova a chiedermelo in un altro modo.",
            usedModel, tier, System.currentTimeMillis() - started, trace,
        )
    }

    /**
     * I modelli Gemini 3 "ragionano" prima di rispondere, e di base lo fanno parecchio: per le domande
     * normali lo teniamo al minimo, così la risposta arriva in un paio di secondi.
     */
    private fun thinkingLevel(tier: Tier, model: String): String? = when (tier) {
        Tier.LIGHT -> "minimal"
        Tier.NORMAL -> if (model.contains("lite")) "minimal" else "low"
        Tier.DEEP -> "high"
    }

    /** Chiamata singola senza strumenti, con risposta JSON (per valutare i messaggi in arrivo, ecc.). */
    suspend fun jsonTask(prompt: String, tier: Tier = Tier.LIGHT): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("contents", JSONArray().put(userText(prompt)))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"))
        val (response, _) = api.withFallback(models(tier)) { model -> api.generate(model, body, 30_000) }
        JSONObject(extractText(response).trim().removePrefix("```json").removeSuffix("```").trim())
    }

    @Volatile
    private var searchUnavailableUntil = 0L

    /**
     * Ricerca sul web con Google Search integrato in Gemini. Nel piano gratuito spesso non è disponibile:
     * in quel caso lo ricorda e risponde con quello che sa, senza sprecare altre richieste.
     */
    suspend fun webAnswer(query: String): String = withContext(Dispatchers.IO) {
        val prompt = "Rispondi in italiano, in modo conciso e con i dati concreti (numeri, orari, nomi). Domanda: $query"
        if (System.currentTimeMillis() > searchUnavailableUntil) {
            val body = JSONObject()
                .put("contents", JSONArray().put(userText(prompt)))
                .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            try {
                val (response, _) = api.withFallback(GeminiApi.CHAT_MODELS.take(2)) { model -> api.generate(model, body, 30_000) }
                return@withContext extractText(response).trim()
            } catch (e: GeminiException) {
                if (e.badKey) throw e
                searchUnavailableUntil = System.currentTimeMillis() + 6 * 3_600_000L
            }
        }
        "RICERCA WEB NON DISPONIBILE con il piano gratuito: rispondi con quello che sai, dicendo che potrebbe non essere aggiornato, oppure usa open_web per aprire la ricerca nel browser."
    }

    /** Scrive un testo lungo e curato (documenti, presentazioni) con il modello più bravo disponibile. */
    suspend fun writeLong(instructions: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("contents", JSONArray().put(userText(instructions)))
        val (response, _) = api.withFallback(GeminiApi.DEEP_MODELS) { model -> api.generate(model, body, 180_000) }
        extractText(response).trim()
    }

    private fun request(history: List<JSONObject>, systemPrompt: String, tools: JSONArray, thinkingLevel: String?): JSONObject {
        val config = JSONObject().put("temperature", 0.8)
        if (thinkingLevel != null) config.put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingLevel))
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("contents", JSONArray(history))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            .put("generationConfig", config)
    }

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

    companion object {
        private const val MAX_STEPS = 14
        private const val DUMMY_SIGNATURE = "skip_thought_signature_validator"

        private val DEEP_HINTS = listOf(
            "presentazione", "slide", "documento", "relazione", "ricerca su", "fai una ricerca", "approfond",
            "analizza", "confronta", "pianifica", "organizzami", "programma di", "itinerario", "riassumi",
            "spiegami bene", "dettagliat", "scrivimi un", "scrivimi una", "crea un", "crea una", "creami",
            "tema su", "saggio", "business plan", "strategia", "risolvi", "dimostra", "esercizio",
        )
        private val TOOL_HINTS = listOf(
            "messagg", "rispondi", "scrivi a", "timer", "svegli", "calendario", "agenda", "domani", "oggi",
            "musica", "canzone", "volume", "torcia", "chiama", "apri", "meteo", "tempo fa", "compiti",
            "verific", "ricorda", "promemoria", "batteria", "portami", "naviga", "cerca",
        )
        private val SMALL_TALK = listOf(
            "ciao", "ehi", "hey", "come va", "come stai", "grazie", "buongiorno", "buonasera", "buonanotte",
            "ok", "perfetto", "chi sei", "che fai", "bravo", "brava", "va bene",
        )

        fun userText(text: String): JSONObject =
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))

        fun modelText(text: String): JSONObject =
            JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", text)))

        fun isPlainUserText(content: JSONObject): Boolean =
            content.optString("role") == "user" &&
                content.optJSONArray("parts")?.optJSONObject(0)?.has("text") == true

        fun extractText(response: JSONObject): String {
            val parts = response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: return ""
            return buildString {
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    if (p.has("text") && !p.optBoolean("thought")) append(p.getString("text"))
                }
            }
        }
    }
}

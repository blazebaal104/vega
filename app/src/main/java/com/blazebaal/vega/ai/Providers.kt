package com.blazebaal.vega.ai

import android.content.Context
import android.net.ConnectivityManager
import com.blazebaal.vega.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// ======================================================================
// Conversazione in un formato neutro: la stessa per Gemini, Claude e OpenAI.
// Così si può cambiare servizio a metà conversazione senza perdere niente.
// ======================================================================

data class ToolCall(val id: String, val name: String, val args: JSONObject, val geminiId: String? = null)

data class ToolResult(val callId: String, val name: String, val result: JSONObject, val geminiId: String? = null)

sealed class Msg {
    data class User(val text: String) : Msg()

    /** Risposta del modello. [geminiRaw] conserva il contenuto originale di Gemini (con le "firme" del ragionamento). */
    data class Assistant(
        val text: String,
        val calls: List<ToolCall> = emptyList(),
        val geminiRaw: JSONObject? = null,
        val model: String? = null,
    ) : Msg()

    data class Tools(val results: List<ToolResult>) : Msg()
}

/** Un passo del modello: testo e/o strumenti da usare. */
data class ModelTurn(
    val text: String,
    val calls: List<ToolCall>,
    val geminiRaw: JSONObject?,
    val model: String,
    val blocked: Boolean = false,
)

/** Errore di un servizio, già classificato per decidere se passare all'account successivo. */
class ProviderException(val kind: Kind, message: String, val pauseMs: Long = 0) : IOException(message) {
    enum class Kind { QUOTA, OVERLOADED, AUTH, BAD_REQUEST, NETWORK, OTHER }
}

/** Un account AI configurato dall'utente. */
data class AiAccount(
    val id: String = UUID.randomUUID().toString().take(8),
    val provider: String,
    val label: String,
    val key: String = "",
    val baseUrl: String = "",
    val enabled: Boolean = true,
    val light: String = "",
    val normal: String = "",
    val deep: String = "",
) {
    fun model(tier: Tier): String = when (tier) {
        Tier.LIGHT -> light
        Tier.NORMAL -> normal
        Tier.DEEP -> deep
    }.ifBlank { defaultModel(provider, tier) }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("provider", provider).put("label", label).put("key", key).put("baseUrl", baseUrl)
        .put("enabled", enabled).put("light", light).put("normal", normal).put("deep", deep)

    companion object {
        const val GEMINI = "gemini"
        const val ANTHROPIC = "anthropic"
        const val OPENAI = "openai"
        const val CUSTOM = "custom"

        fun fromJson(o: JSONObject) = AiAccount(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
            provider = o.optString("provider", GEMINI),
            label = o.optString("label"),
            key = o.optString("key"),
            baseUrl = o.optString("baseUrl"),
            enabled = o.optBoolean("enabled", true),
            light = o.optString("light"),
            normal = o.optString("normal"),
            deep = o.optString("deep"),
        )

        fun defaultModel(provider: String, tier: Tier): String = when (provider) {
            ANTHROPIC -> when (tier) {
                Tier.LIGHT -> "claude-haiku-5-5"
                Tier.NORMAL -> "claude-sonnet-5-5"
                Tier.DEEP -> "claude-opus-5-5"
            }
            OPENAI -> when (tier) {
                Tier.LIGHT -> "gpt-5.6-luna"
                Tier.NORMAL -> "gpt-5.6-terra"
                Tier.DEEP -> "gpt-5.6-sol"
            }
            GEMINI -> "automatico"
            else -> ""
        }

        fun providerName(provider: String): String = when (provider) {
            GEMINI -> "Google Gemini"
            ANTHROPIC -> "Claude (Anthropic)"
            OPENAI -> "OpenAI"
            else -> "Compatibile OpenAI"
        }

        fun newAccount(provider: String) = AiAccount(
            provider = provider,
            label = when (provider) {
                GEMINI -> "Gemini (gratis)"
                ANTHROPIC -> "Claude"
                OPENAI -> "OpenAI"
                else -> "Altro servizio"
            },
        )
    }
}

// ======================================================================
// HTTP comune per Claude e OpenAI (sulla rete attiva del telefono).
// ======================================================================

internal object Http {
    class HttpError(val code: Int, val body: String, val retryAfterMs: Long?) : IOException("HTTP $code: ${body.take(300)}")

    fun postJson(context: Context, url: String, headers: Map<String, String>, body: JSONObject, timeoutMs: Int): JSONObject {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: throw ProviderException(ProviderException.Kind.NETWORK, "nessuna rete attiva")
        val conn = network.openConnection(URL(url)) as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10_000
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
                val retry = conn.getHeaderField("retry-after")?.toDoubleOrNull()?.let { (it * 1000).toLong() }
                throw HttpError(code, err, retry)
            }
            return JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (e: UnknownHostException) {
            throw ProviderException(ProviderException.Kind.NETWORK, "server non raggiungibile (DNS)")
        } catch (e: ConnectException) {
            throw ProviderException(ProviderException.Kind.NETWORK, "connessione rifiutata")
        } catch (e: NoRouteToHostException) {
            throw ProviderException(ProviderException.Kind.NETWORK, "nessuna rete")
        } finally {
            conn.disconnect()
        }
    }

    fun newCallId(): String = "call_" + UUID.randomUUID().toString().replace("-", "").take(20)
}

/** Converte gli schemi degli strumenti (stile Gemini, tipi in MAIUSCOLO) in JSON Schema standard. */
internal fun toJsonSchema(params: JSONObject?): JSONObject {
    if (params == null) return JSONObject().put("type", "object").put("properties", JSONObject())
    fun convert(any: Any?): Any? = when (any) {
        is JSONObject -> JSONObject().also { out ->
            any.keys().forEach { k ->
                val v = any.get(k)
                out.put(k, if (k == "type" && v is String) v.lowercase() else convert(v))
            }
        }
        is JSONArray -> JSONArray().also { out -> for (i in 0 until any.length()) out.put(convert(any.get(i))) }
        else -> any
    }
    return convert(params) as JSONObject
}

// ======================================================================
// Gemini
// ======================================================================

internal class GeminiAdapter(private val api: GeminiApi, private val prefs: Prefs) {
    private val noThinking = ConcurrentHashMap.newKeySet<String>()

    private fun models(tier: Tier): List<String> {
        val chosen = prefs.chatModel.value
        val chain = when (tier) {
            Tier.LIGHT -> GeminiApi.LIGHT_MODELS
            Tier.NORMAL -> GeminiApi.CHAT_MODELS
            Tier.DEEP -> GeminiApi.DEEP_MODELS
        }
        return if (chosen == Prefs.AUTO) chain else listOf(chosen) + GeminiApi.CHAT_MODELS.filter { it != chosen }
    }

    private fun thinkingLevel(tier: Tier, model: String): String? = when (tier) {
        Tier.LIGHT -> "minimal"
        Tier.NORMAL -> if (model.contains("lite")) "minimal" else "low"
        Tier.DEEP -> "high"
    }

    suspend fun generate(history: List<Msg>, system: String, tools: JSONArray, tier: Tier, trace: MutableList<String>): ModelTurn =
        withContext(Dispatchers.IO) {
            val timeout = when (tier) {
                Tier.LIGHT -> 15_000
                Tier.NORMAL -> 25_000
                Tier.DEEP -> 150_000
            }
            val (response, model) = api.withFallback(models(tier), trace) { model ->
                val contents = toContents(history, model)
                val level = if (model in noThinking) null else thinkingLevel(tier, model)
                try {
                    api.generate(model, body(contents, system, tools, level), timeoutMs = timeout)
                } catch (e: GeminiException) {
                    if (level != null && e.code == 400 && e.detail.contains("think", ignoreCase = true)) {
                        noThinking += model
                        api.generate(model, body(contents, system, tools, null), timeoutMs = timeout)
                    } else throw e
                }
            }
            val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
            val content = candidate?.optJSONObject("content")
                ?: return@withContext ModelTurn(
                    if (candidate?.optString("finishReason") == "SAFETY") "Su questa preferisco non rispondere." else "Non ho ricevuto una risposta, riprova.",
                    emptyList(), null, model, blocked = true,
                )
            if (!content.has("role")) content.put("role", "model")
            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = mutableListOf<ToolCall>()
            val text = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                part.optJSONObject("functionCall")?.let { fc ->
                    calls += ToolCall(
                        id = Http.newCallId(),
                        name = fc.getString("name"),
                        args = fc.optJSONObject("args") ?: JSONObject(),
                        geminiId = fc.optString("id").ifBlank { null },
                    )
                }
                if (part.has("text") && !part.optBoolean("thought")) text.append(part.getString("text"))
            }
            ModelTurn(text.toString().trim(), calls, content, model)
        }

    private fun toContents(history: List<Msg>, model: String): JSONArray {
        val out = JSONArray()
        for (m in history) when (m) {
            is Msg.User -> out.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", m.text))))
            is Msg.Assistant -> {
                val raw = m.geminiRaw
                if (raw != null) {
                    val copy = JSONObject(raw.toString())
                    // Le "firme" del ragionamento valgono solo per lo stesso modello.
                    if (m.model != model) neutralize(copy)
                    out.put(copy)
                } else {
                    val parts = JSONArray()
                    if (m.text.isNotBlank()) parts.put(JSONObject().put("text", m.text))
                    m.calls.forEach { c ->
                        parts.put(
                            JSONObject()
                                .put("functionCall", JSONObject().put("name", c.name).put("args", c.args))
                                .put("thoughtSignature", DUMMY_SIGNATURE),
                        )
                    }
                    if (parts.length() == 0) parts.put(JSONObject().put("text", "…"))
                    out.put(JSONObject().put("role", "model").put("parts", parts))
                }
            }
            is Msg.Tools -> {
                val parts = JSONArray()
                m.results.forEach { r ->
                    val fr = JSONObject().put("name", r.name).put("response", r.result)
                    if (r.geminiId != null) fr.put("id", r.geminiId)
                    parts.put(JSONObject().put("functionResponse", fr))
                }
                out.put(JSONObject().put("role", "user").put("parts", parts))
            }
        }
        return out
    }

    private fun neutralize(content: JSONObject) {
        val parts = content.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.has("thoughtSignature") || part.has("functionCall")) part.put("thoughtSignature", DUMMY_SIGNATURE)
        }
    }

    private fun body(contents: JSONArray, system: String, tools: JSONArray, thinkingLevel: String?): JSONObject {
        val config = JSONObject().put("temperature", 0.8)
        if (thinkingLevel != null) config.put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingLevel))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", config)
        if (tools.length() > 0) body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
        return body
    }

    companion object {
        private const val DUMMY_SIGNATURE = "skip_thought_signature_validator"
    }
}

// ======================================================================
// Claude (Anthropic Messages API)
// ======================================================================

internal class AnthropicAdapter(private val context: Context) {

    suspend fun generate(acc: AiAccount, history: List<Msg>, system: String, tools: JSONArray, tier: Tier): ModelTurn =
        withContext(Dispatchers.IO) {
            val model = acc.model(tier)
            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", if (tier == Tier.DEEP) 8_000 else 2_048)
                .put("system", system)
                .put("messages", toMessages(history))
            if (tools.length() > 0) {
                val list = JSONArray()
                for (i in 0 until tools.length()) {
                    val t = tools.getJSONObject(i)
                    list.put(
                        JSONObject().put("name", t.getString("name")).put("description", t.optString("description"))
                            .put("input_schema", toJsonSchema(t.optJSONObject("parameters"))),
                    )
                }
                body.put("tools", list)
            }
            val response = try {
                Http.postJson(
                    context, "https://api.anthropic.com/v1/messages",
                    mapOf("x-api-key" to acc.key.trim(), "anthropic-version" to "2023-06-01"),
                    body, if (tier == Tier.DEEP) 180_000 else 60_000,
                )
            } catch (e: Http.HttpError) {
                throw classify(e)
            }
            val content = response.optJSONArray("content") ?: JSONArray()
            val text = StringBuilder()
            val calls = mutableListOf<ToolCall>()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                when (block.optString("type")) {
                    "text" -> text.append(block.optString("text"))
                    "tool_use" -> calls += ToolCall(block.getString("id"), block.getString("name"), block.optJSONObject("input") ?: JSONObject())
                }
            }
            ModelTurn(text.toString().trim(), calls, null, model, blocked = response.optString("stop_reason") == "refusal" && calls.isEmpty() && text.isBlank())
        }

    private fun toMessages(history: List<Msg>): JSONArray {
        val list = mutableListOf<Pair<String, JSONArray>>()
        for (m in history) {
            val (role, blocks) = when (m) {
                is Msg.User -> "user" to JSONArray().put(JSONObject().put("type", "text").put("text", m.text.ifBlank { "…" }))
                is Msg.Assistant -> {
                    val b = JSONArray()
                    if (m.text.isNotBlank()) b.put(JSONObject().put("type", "text").put("text", m.text))
                    m.calls.forEach { c ->
                        b.put(JSONObject().put("type", "tool_use").put("id", c.id).put("name", c.name).put("input", c.args))
                    }
                    if (b.length() == 0) b.put(JSONObject().put("type", "text").put("text", "…"))
                    "assistant" to b
                }
                is Msg.Tools -> {
                    val b = JSONArray()
                    m.results.forEach { r ->
                        b.put(JSONObject().put("type", "tool_result").put("tool_use_id", r.callId).put("content", r.result.toString()))
                    }
                    "user" to b
                }
            }
            // Messaggi consecutivi dello stesso ruolo vanno uniti.
            if (list.isNotEmpty() && list.last().first == role) {
                val prev = list.last().second
                for (i in 0 until blocks.length()) prev.put(blocks.get(i))
            } else {
                list += role to blocks
            }
        }
        while (list.isNotEmpty() && list.first().first != "user") list.removeAt(0)
        val out = JSONArray()
        list.forEach { (role, blocks) -> out.put(JSONObject().put("role", role).put("content", blocks)) }
        return out
    }

    private fun classify(e: Http.HttpError): ProviderException {
        val body = e.body.lowercase()
        return when {
            e.code == 401 || e.code == 403 -> ProviderException(ProviderException.Kind.AUTH, "chiave non valida", 6 * 3_600_000L)
            e.code == 400 && body.contains("credit balance") -> ProviderException(ProviderException.Kind.QUOTA, "crediti esauriti", 6 * 3_600_000L)
            e.code == 429 -> ProviderException(ProviderException.Kind.QUOTA, "limite di richieste", e.retryAfterMs ?: 60_000L)
            e.code == 529 || e.code >= 500 -> ProviderException(ProviderException.Kind.OVERLOADED, "servizio sovraccarico", 60_000L)
            e.code == 404 -> ProviderException(ProviderException.Kind.BAD_REQUEST, "modello non trovato", 3_600_000L)
            else -> ProviderException(ProviderException.Kind.BAD_REQUEST, "richiesta rifiutata (${e.code}): ${e.body.take(120)}", 10 * 60_000L)
        }
    }
}

// ======================================================================
// OpenAI e servizi compatibili (Chat Completions)
// ======================================================================

internal class OpenAiAdapter(private val context: Context) {
    private val noReasoning = ConcurrentHashMap.newKeySet<String>()

    suspend fun generate(acc: AiAccount, history: List<Msg>, system: String, tools: JSONArray, tier: Tier): ModelTurn =
        withContext(Dispatchers.IO) {
            val model = acc.model(tier)
            val base = acc.baseUrl.ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
            val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
            for (m in history) when (m) {
                is Msg.User -> messages.put(JSONObject().put("role", "user").put("content", m.text))
                is Msg.Assistant -> {
                    val o = JSONObject().put("role", "assistant").put("content", m.text.ifBlank { JSONObject.NULL })
                    if (m.calls.isNotEmpty()) {
                        val calls = JSONArray()
                        m.calls.forEach { c ->
                            calls.put(
                                JSONObject().put("id", c.id).put("type", "function")
                                    .put("function", JSONObject().put("name", c.name).put("arguments", c.args.toString())),
                            )
                        }
                        o.put("tool_calls", calls)
                    }
                    messages.put(o)
                }
                is Msg.Tools -> m.results.forEach { r ->
                    messages.put(JSONObject().put("role", "tool").put("tool_call_id", r.callId).put("content", r.result.toString()))
                }
            }
            val body = JSONObject().put("model", model).put("messages", messages)
            if (tools.length() > 0) {
                val list = JSONArray()
                for (i in 0 until tools.length()) {
                    val t = tools.getJSONObject(i)
                    list.put(
                        JSONObject().put("type", "function").put(
                            "function",
                            JSONObject().put("name", t.getString("name")).put("description", t.optString("description"))
                                .put("parameters", toJsonSchema(t.optJSONObject("parameters"))),
                        ),
                    )
                }
                body.put("tools", list)
            }
            val wantsReasoning = acc.provider == AiAccount.OPENAI && tier == Tier.DEEP && model !in noReasoning
            if (wantsReasoning) body.put("reasoning_effort", "high")

            val headers = mapOf("Authorization" to "Bearer ${acc.key.trim()}")
            val timeout = if (tier == Tier.DEEP) 180_000 else 60_000
            val response = try {
                Http.postJson(context, "$base/chat/completions", headers, body, timeout)
            } catch (e: Http.HttpError) {
                if (wantsReasoning && e.code == 400 && e.body.contains("reasoning", ignoreCase = true)) {
                    noReasoning += model
                    body.remove("reasoning_effort")
                    try {
                        Http.postJson(context, "$base/chat/completions", headers, body, timeout)
                    } catch (e2: Http.HttpError) {
                        throw classify(e2)
                    }
                } else throw classify(e)
            }
            val message = response.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: JSONObject()
            val text = if (message.isNull("content")) "" else message.optString("content")
            val calls = mutableListOf<ToolCall>()
            message.optJSONArray("tool_calls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONObject(i)
                    val fn = c.optJSONObject("function") ?: continue
                    val args = runCatching { JSONObject(fn.optString("arguments", "{}")) }.getOrDefault(JSONObject())
                    calls += ToolCall(c.optString("id").ifBlank { Http.newCallId() }, fn.getString("name"), args)
                }
            }
            ModelTurn(text.trim(), calls, null, model)
        }

    private fun classify(e: Http.HttpError): ProviderException {
        val body = e.body.lowercase()
        return when {
            e.code == 401 || e.code == 403 -> ProviderException(ProviderException.Kind.AUTH, "chiave non valida", 6 * 3_600_000L)
            e.code == 429 && body.contains("insufficient_quota") -> ProviderException(ProviderException.Kind.QUOTA, "crediti esauriti", 6 * 3_600_000L)
            e.code == 429 -> ProviderException(ProviderException.Kind.QUOTA, "limite di richieste", e.retryAfterMs ?: 30_000L)
            e.code >= 500 -> ProviderException(ProviderException.Kind.OVERLOADED, "servizio sovraccarico", 60_000L)
            e.code == 404 -> ProviderException(ProviderException.Kind.BAD_REQUEST, "modello non trovato", 3_600_000L)
            else -> ProviderException(ProviderException.Kind.BAD_REQUEST, "richiesta rifiutata (${e.code}): ${e.body.take(120)}", 10 * 60_000L)
        }
    }
}

// ======================================================================
// Smistamento: prova gli account in ordine, passa al successivo quando uno finisce.
// ======================================================================

class ModelRouter(private val context: Context, private val prefs: Prefs, private val gemini: GeminiApi) {
    private val geminiAdapter = GeminiAdapter(gemini, prefs)
    /** Account Gemini in più: ognuno ha la sua chiave, i suoi contatori e le sue pause. */
    private val extraGemini = ConcurrentHashMap<String, Pair<String, GeminiAdapter>>()

    private fun geminiFor(acc: AiAccount): GeminiAdapter {
        val key = keyOf(acc)
        if (key == prefs.effectiveKey()) return geminiAdapter
        val cached = extraGemini[acc.id]
        if (cached != null && cached.first == key) return cached.second
        val adapter = GeminiAdapter(GeminiApi(context) { keyOf(acc) }, prefs)
        extraGemini[acc.id] = key to adapter
        return adapter
    }

    private fun keyOf(acc: AiAccount): String {
        if (acc.key.isNotBlank()) return acc.key.trim()
        val firstGemini = prefs.accounts.value.firstOrNull { it.provider == AiAccount.GEMINI }
        return if (acc.provider == AiAccount.GEMINI && firstGemini?.id == acc.id) prefs.legacyGeminiKey() else ""
    }
    private val anthropic = AnthropicAdapter(context)
    private val openai = OpenAiAdapter(context)
    private val pausedUntil = ConcurrentHashMap<String, Long>()
    private val pauseReason = ConcurrentHashMap<String, String>()

    fun hasKey(acc: AiAccount): Boolean = keyOf(acc).isNotBlank()

    fun activeAccounts(): List<AiAccount> = prefs.accounts.value.filter { it.enabled && hasKey(it) }

    /** Se un account è in pausa: fino a quando e perché. */
    fun pauseInfo(id: String): Pair<Long, String>? {
        val until = pausedUntil[id] ?: return null
        if (until < System.currentTimeMillis()) return null
        return until to (pauseReason[id] ?: "")
    }

    fun clearPause(id: String) {
        pausedUntil.remove(id)
        pauseReason.remove(id)
    }

    /** Prova un solo account (pulsante "Prova" nelle impostazioni). */
    suspend fun test(acc: AiAccount): ModelTurn = call(acc, listOf(Msg.User("Rispondi solo: ok")), "Sei un test.", JSONArray(), Tier.LIGHT, mutableListOf())

    suspend fun generate(history: List<Msg>, system: String, tools: JSONArray, tier: Tier, trace: MutableList<String>): Pair<ModelTurn, AiAccount> {
        val accounts = activeAccounts()
        if (accounts.isEmpty()) throw GeminiException(401, "NO_KEY", "Nessun account AI configurato")
        val now = System.currentTimeMillis()
        var last: Exception? = null
        for (acc in accounts) {
            if ((pausedUntil[acc.id] ?: 0L) > now) {
                trace += "${acc.label}: in pausa (${pauseReason[acc.id] ?: ""})"
                continue
            }
            try {
                return call(acc, history, system, tools, tier, trace) to acc
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                val (pause, reason) = pauseFor(e)
                if (pause > 0) {
                    pausedUntil[acc.id] = System.currentTimeMillis() + pause
                    pauseReason[acc.id] = reason
                }
                trace += "${acc.label}: $reason"
                // Senza rete è inutile provare gli altri.
                if (e is NetworkException || (e is ProviderException && e.kind == ProviderException.Kind.NETWORK)) throw e
            }
        }
        // Con un solo account mostriamo il suo errore; con più account un riepilogo.
        if (accounts.size == 1 && last != null) throw last
        throw ProviderException(ProviderException.Kind.QUOTA, "Tutti gli account sono esauriti o in pausa")
    }

    private suspend fun call(acc: AiAccount, history: List<Msg>, system: String, tools: JSONArray, tier: Tier, trace: MutableList<String>): ModelTurn =
        when (acc.provider) {
            AiAccount.GEMINI -> geminiFor(acc).generate(history, system, tools, tier, trace)
            AiAccount.ANTHROPIC -> anthropic.generate(acc, history, system, tools, tier)
            else -> openai.generate(acc, history, system, tools, tier)
        }

    private fun pauseFor(e: Exception): Pair<Long, String> = when (e) {
        is ProviderException -> e.pauseMs to (e.message ?: "errore")
        is GeminiException -> when {
            e.badKey -> 3_600_000L to "chiave non valida"
            e.quota -> 5 * 60_000L to "quota finita"
            e.transient -> 60_000L to "server pieni"
            else -> 5 * 60_000L to "errore ${e.code}"
        }
        is java.net.SocketTimeoutException -> 60_000L to "troppo lento"
        else -> 0L to (e.message ?: e.javaClass.simpleName)
    }
}

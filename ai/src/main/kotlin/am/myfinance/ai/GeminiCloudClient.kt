package am.myfinance.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Gemini API `generateContent` over HTTPS. The API key is supplied at runtime by [apiKeyProvider]
 * (decrypted from Android Keystore-protected storage) — it is never part of the source or the APK.
 * When [AiSettings.proxyBaseUrl] is set, requests go to the user's proxy instead and no key is attached
 * unless the proxy expects one.
 */
class GeminiCloudClient(
    private val settings: () -> AiSettings,
    private val apiKeyProvider: () -> String?,
    private val timeoutMs: Int = 60_000,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val getter: (url: String, headers: Map<String, String>, timeoutMs: Int) -> Pair<Int, String> = UrlConnectionTransport::get,
) : LlmClient {
    override val kind = LlmClient.Kind.CLOUD

    override suspend fun isAvailable(): Boolean {
        val s = settings()
        return s.cloudAllowed && (s.proxyBaseUrl.isNotBlank() || !apiKeyProvider().isNullOrBlank())
    }

    override suspend fun generate(request: LlmRequest): LlmResponse {
        val s = settings()
        if (!s.cloudAllowed) throw AiException.NotPermitted("Cloud AI is disabled or consent/paid-tier confirmation missing")
        val key = apiKeyProvider()
        val base = s.proxyBaseUrl.trim().trimEnd('/').ifBlank { "https://generativelanguage.googleapis.com" }
        if (s.proxyBaseUrl.isBlank() && key.isNullOrBlank()) throw AiException.Unavailable("No Gemini API key configured")
        val url = "$base/v1beta/models/${s.model}:generateContent"
        val lowThinking = !minimalThinking(s.model) && thinkingLevelRejected[s.model] != true
        fun body(withLevel: Boolean) = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", request.system) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", request.user) } }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", request.temperature)
                // Gemini 2.5+/3 "thinking" tokens count against maxOutputTokens; without headroom a short limit
                // (e.g. 300 for the assistant plan) is spent on thinking and the answer comes back empty.
                put("maxOutputTokens", request.maxOutputTokens + THINKING_HEADROOM)
                if (minimalThinking(s.model)) putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
                // Newer models (Gemini 3+) take a thinking level; "low" keeps short finance answers fast.
                else if (withLevel) putJsonObject("thinkingConfig") { put("thinkingLevel", "low") }
                if (request.jsonOutput) put("responseMimeType", "application/json")
            }
        }.toString()
        val headers = buildMap {
            put("Content-Type", "application/json; charset=utf-8")
            if (!key.isNullOrBlank()) put("x-goog-api-key", key)
        }
        var (code, text) = withContext(Dispatchers.IO) { transport.post(url, headers, body(lowThinking), timeoutMs) }
        if (lowThinking && code == 400 && text.contains("thinking", ignoreCase = true)) {
            // This model does not accept a thinking level: remember and retry once without it.
            thinkingLevelRejected[s.model] = true
            val retry = withContext(Dispatchers.IO) { transport.post(url, headers, body(false), timeoutMs) }
            code = retry.first; text = retry.second
        }
        when {
            code == 429 -> throw AiException.RateLimited("Gemini rate limit reached: ${errorMessage(text)}")
            code !in 200..299 -> throw AiException.Http(code, "Gemini HTTP $code: ${errorMessage(text)}")
        }
        return parseResponse(text)
    }

    /** Lists models usable with generateContent for this key (or proxy). */
    suspend fun listModels(): List<String> {
        val s = settings()
        val key = apiKeyProvider()
        val base = s.proxyBaseUrl.trim().trimEnd('/').ifBlank { "https://generativelanguage.googleapis.com" }
        if (s.proxyBaseUrl.isBlank() && key.isNullOrBlank()) throw AiException.Unavailable("No Gemini API key configured")
        val headers = if (key.isNullOrBlank()) emptyMap() else mapOf("x-goog-api-key" to key)
        val (code, text) = withContext(Dispatchers.IO) { getter("$base/v1beta/models?pageSize=200", headers, timeoutMs) }
        if (code !in 200..299) throw AiException.Http(code, "Gemini HTTP $code: ${errorMessage(text)}")
        return parseModelList(text)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        const val THINKING_HEADROOM = 2048
        private val thinkingLevelRejected = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        /** Flash / Flash-Lite 2.5 accept a zero thinking budget; Pro and other families keep their default. */
        fun minimalThinking(model: String) = model.contains("2.5-flash")

        /** Google's error text (never contains the key). */
        fun errorMessage(raw: String): String =
            runCatching { json.parseToJsonElement(raw).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content }.getOrNull()
                ?.take(300) ?: raw.take(200).ifBlank { "no details" }

        fun parseModelList(raw: String): List<String> {
            val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { throw AiException.InvalidResponse("Malformed model list") }
            return root["models"]?.jsonArray.orEmpty().mapNotNull { m ->
                val o = m.jsonObject
                val methods = o["supportedGenerationMethods"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                o["name"]?.jsonPrimitive?.content?.removePrefix("models/")?.takeIf { "generateContent" in methods }
            }
        }

        fun parseResponse(raw: String): LlmResponse {
            val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { throw AiException.InvalidResponse("Malformed Gemini response") }
            val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw AiException.InvalidResponse("No candidates (blocked: ${root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.content ?: "unknown"})")
            // Thought parts (thought=true) are not part of the answer.
            val text = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
                ?.filter { it.jsonObject["thought"]?.jsonPrimitive?.content != "true" }
                ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
                ?.takeIf { it.isNotBlank() }
                ?: throw AiException.InvalidResponse("Empty response (finishReason=${candidate["finishReason"]?.jsonPrimitive?.content ?: "?"})")
            val usage = root["usageMetadata"] as? JsonObject
            return LlmResponse(
                text,
                usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull ?: 0,
                usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull ?: 0,
            )
        }
    }
}

fun interface HttpTransport {
    /** Returns (status, body). */
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): Pair<Int, String>
}

class UrlConnectionTransport : HttpTransport {
    companion object {
        fun get(url: String, headers: Map<String, String>, timeoutMs: Int): Pair<Int, String> {
            val conn = (URL(url).openConnection() as HttpURLConnection)
            try {
                conn.requestMethod = "GET"; conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                return code to stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } catch (e: SocketTimeoutException) {
                throw AiException.Timeout("Gemini request timed out")
            } catch (e: IOException) {
                throw AiException.Network("Network error: ${e.javaClass.simpleName}: ${e.message?.take(120)}", e)
            } finally { conn.disconnect() }
        }
    }

    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } catch (e: SocketTimeoutException) {
            throw AiException.Timeout("Gemini request timed out")
        } catch (e: IOException) {
            throw AiException.Network("Network error: ${e.javaClass.simpleName}: ${e.message?.take(120)}", e)
        } finally {
            conn.disconnect()
        }
    }
}

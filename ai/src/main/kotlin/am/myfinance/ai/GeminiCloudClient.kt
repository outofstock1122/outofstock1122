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
    private val timeoutMs: Int = 30_000,
    private val transport: HttpTransport = UrlConnectionTransport(),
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
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", request.system) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", request.user) } }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", request.temperature)
                put("maxOutputTokens", request.maxOutputTokens)
                if (request.jsonOutput) put("responseMimeType", "application/json")
            }
        }.toString()
        val headers = buildMap {
            put("Content-Type", "application/json; charset=utf-8")
            if (!key.isNullOrBlank()) put("x-goog-api-key", key)
        }
        val (code, text) = withContext(Dispatchers.IO) { transport.post(url, headers, body, timeoutMs) }
        when {
            code == 429 -> throw AiException.RateLimited("Gemini rate limit reached")
            code !in 200..299 -> throw AiException.Http(code, "Gemini HTTP $code")
        }
        return parseResponse(text)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parseResponse(raw: String): LlmResponse {
            val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { throw AiException.InvalidResponse("Malformed Gemini response") }
            val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw AiException.InvalidResponse("No candidates (possibly blocked)")
            val text = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
                ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
                ?.takeIf { it.isNotBlank() } ?: throw AiException.InvalidResponse("Empty response")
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
            throw AiException.Network("Network error: ${e.javaClass.simpleName}", e)
        } finally {
            conn.disconnect()
        }
    }
}

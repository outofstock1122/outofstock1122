package am.myfinance.app.service

import am.myfinance.ai.LlmClient
import am.myfinance.ai.LlmRequest
import am.myfinance.ai.LlmResponse

/** Records AI engine availability, timing and errors in the diagnostic log. Prompts and answers are never logged. */
class LoggingLlmClient(private val inner: LlmClient) : LlmClient {
    override val kind get() = inner.kind
    @Volatile private var lastAvailable: Boolean? = null

    override suspend fun isAvailable(): Boolean {
        val r = try { inner.isAvailable() } catch (e: Exception) {
            CrashLog.log("ai $kind isAvailable error ${e.javaClass.name}: ${e.message?.take(300)}"); throw e
        }
        if (r != lastAvailable) { lastAvailable = r; CrashLog.log("ai $kind available=$r") }
        return r
    }

    override suspend fun generate(request: LlmRequest): LlmResponse {
        val t0 = System.currentTimeMillis()
        return try {
            inner.generate(request).also { CrashLog.log("ai $kind ok ${System.currentTimeMillis() - t0}ms in~${it.inputTokens} out~${it.outputTokens} tokens, json=${request.jsonOutput}") }
        } catch (e: Exception) {
            CrashLog.log("ai $kind FAILED after ${System.currentTimeMillis() - t0}ms: ${e.javaClass.name}: ${e.message?.take(300)}${e.cause?.let { c -> " / cause ${c.javaClass.name}: ${c.message?.take(200)}" } ?: ""}")
            throw e
        }
    }
}

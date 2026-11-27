package am.myfinance.app.service

import am.myfinance.ai.AiException
import am.myfinance.ai.LlmClient
import am.myfinance.ai.LlmRequest
import am.myfinance.ai.LlmResponse
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemini Nano via ML Kit GenAI Prompt API (on-device; nothing leaves the phone). Availability depends on the
 * device, AICore and model download state — when unavailable, the gateway falls back to cloud (if permitted)
 * or to purely local logic.
 */
@Singleton
class OnDeviceGeminiClient @Inject constructor() : LlmClient {
    override val kind = LlmClient.Kind.ON_DEVICE
    private val model: GenerativeModel? by lazy {
        runCatching { Generation.getClient() }.onFailure { CrashLog.log("ai on-device getClient error ${it.javaClass.name}: ${it.message?.take(300)}") }.getOrNull()
    }

    /** Last status-check problem, shown in AI settings so "not available" has a reason. */
    @Volatile var lastStatusError: String? = null
        private set

    suspend fun status(): Int {
        val m = model ?: return FeatureStatus.UNAVAILABLE.also { lastStatusError = "ML Kit GenAI client could not be created" }
        return try {
            m.checkStatus().also { lastStatusError = null; CrashLog.log("ai on-device status=$it") }
        } catch (e: Exception) {
            lastStatusError = "${e.javaClass.simpleName}: ${e.message?.take(200)}"
            CrashLog.log("ai on-device checkStatus error ${e.javaClass.name}: ${e.message?.take(300)}")
            FeatureStatus.UNAVAILABLE
        }
    }

    override suspend fun isAvailable(): Boolean = status() == FeatureStatus.AVAILABLE

    /** Starts the model download where the device supports it (user-initiated from AI settings). */
    suspend fun download(onProgress: (String) -> Unit) {
        val m = model ?: throw AiException.Unavailable("On-device AI not supported on this device")
        try {
            m.download().collect { CrashLog.log("ai on-device download $it"); onProgress(it.toString()) }
        } catch (e: Exception) {
            CrashLog.log("ai on-device download error ${e.javaClass.name}: ${e.message?.take(300)}")
            throw AiException.Unavailable("Model download failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun generate(request: LlmRequest): LlmResponse {
        val m = model ?: throw AiException.Unavailable("On-device AI not supported")
        if (!isAvailable()) throw AiException.Unavailable("On-device model not downloaded or unavailable")
        val prompt = request.system + "\n\n" + request.user
        val text = try {
            withTimeout(60_000) { m.generateContent(prompt).candidates.firstOrNull()?.text }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AiException.Timeout("On-device generation timed out")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw AiException.Unavailable("On-device AI error: ${e.message?.take(160) ?: e.javaClass.simpleName}")
        } ?: throw AiException.InvalidResponse("Empty on-device response")
        return LlmResponse(text, prompt.length / 4, text.length / 4)
    }
}

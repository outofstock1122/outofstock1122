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
    private val model: GenerativeModel? by lazy { runCatching { Generation.getClient() }.getOrNull() }

    suspend fun status(): Int = runCatching { model?.checkStatus() ?: FeatureStatus.UNAVAILABLE }.getOrDefault(FeatureStatus.UNAVAILABLE)

    override suspend fun isAvailable(): Boolean = status() == FeatureStatus.AVAILABLE

    /** Starts the model download where the device supports it (user-initiated from AI settings). */
    suspend fun download(onProgress: (String) -> Unit) {
        val m = model ?: throw AiException.Unavailable("On-device AI not supported on this device")
        m.download().collect { onProgress(it.toString()) }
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
            throw AiException.Unavailable("On-device AI error: ${e.javaClass.simpleName}")
        } ?: throw AiException.InvalidResponse("Empty on-device response")
        return LlmResponse(text, prompt.length / 4, text.length / 4)
    }
}

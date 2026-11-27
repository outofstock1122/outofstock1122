package am.myfinance.ai

/** Abstraction over Gemini (cloud) and Gemini Nano (on-device). */
interface LlmClient {
    val kind: Kind
    enum class Kind { CLOUD, ON_DEVICE }

    suspend fun isAvailable(): Boolean

    /** Must return JSON text when [LlmRequest.jsonOutput] is set. Throws [AiException] on failure. */
    suspend fun generate(request: LlmRequest): LlmResponse
}

data class LlmRequest(
    val system: String,
    val user: String,
    val jsonOutput: Boolean = true,
    val maxOutputTokens: Int = 2048,
    val temperature: Double = 0.1,
)

data class LlmResponse(val text: String, val inputTokens: Int, val outputTokens: Int)

sealed class AiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unavailable(message: String) : AiException(message)
    class NotPermitted(message: String) : AiException(message)
    class BudgetExceeded(message: String) : AiException(message)
    class RateLimited(message: String) : AiException(message)
    class Network(message: String, cause: Throwable? = null) : AiException(message, cause)
    class Timeout(message: String) : AiException(message)
    class InvalidResponse(message: String) : AiException(message)
    class Http(val code: Int, message: String) : AiException(message)
}

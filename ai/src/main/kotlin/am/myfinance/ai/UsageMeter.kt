package am.myfinance.ai

/** Persisted usage for the current month (stored by the data layer). */
data class UsageState(
    val monthKey: String,
    val requestsToday: Int,
    val dayKey: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val costMicroUsd: Long,
)

/** Cost estimation and enforcement of request/budget limits. Pure; the caller persists [UsageState]. */
object UsageMeter {
    fun cost(settings: AiSettings, inputTokens: Long, outputTokens: Long): Long =
        (inputTokens * settings.inputPricePerMillionMicroUsd + outputTokens * settings.outputPricePerMillionMicroUsd) / 1_000_000

    /** Rough pre-flight token estimate: ~4 characters per token. */
    fun estimateTokens(text: String): Long = (text.length / 4L) + 1

    fun rollover(state: UsageState, monthKey: String, dayKey: String): UsageState {
        var s = state
        if (s.monthKey != monthKey) s = UsageState(monthKey, 0, dayKey, 0, 0, 0)
        if (s.dayKey != dayKey) s = s.copy(dayKey = dayKey, requestsToday = 0)
        return s
    }

    /** Throws if the request would break a limit. Called BEFORE every cloud request. */
    fun checkAllowed(settings: AiSettings, state: UsageState, request: LlmRequest) {
        if (state.requestsToday >= settings.dailyRequestLimit) throw AiException.RateLimited("Daily AI request limit (${settings.dailyRequestLimit}) reached")
        val worst = cost(settings, estimateTokens(request.system + request.user), request.maxOutputTokens.toLong())
        if (state.costMicroUsd + worst > settings.monthlyBudgetMicroUsd) {
            throw AiException.BudgetExceeded("Monthly AI budget would be exceeded")
        }
    }

    fun record(settings: AiSettings, state: UsageState, response: LlmResponse): UsageState = state.copy(
        requestsToday = state.requestsToday + 1,
        inputTokens = state.inputTokens + response.inputTokens,
        outputTokens = state.outputTokens + response.outputTokens,
        costMicroUsd = state.costMicroUsd + cost(settings, response.inputTokens.toLong(), response.outputTokens.toLong()),
    )

    fun budgetExhausted(settings: AiSettings, state: UsageState): Boolean = state.costMicroUsd >= settings.monthlyBudgetMicroUsd
}

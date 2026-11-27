package am.myfinance.ai

import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

/** Persistence needed by the gateway (implemented by the data layer). */
interface AiStore {
    suspend fun settings(): AiSettings
    suspend fun setDisabledByBudget(disabled: Boolean)
    suspend fun usage(): UsageState?
    suspend fun saveUsage(state: UsageState)
    suspend fun cached(key: String): String?
    suspend fun putCache(key: String, value: String)
}

/**
 * Single entry point for all model calls. Enforces: settings & consent, on-device preference,
 * response cache, daily request limit, monthly budget (auto-disable when reached), usage accounting.
 */
class AiGateway(
    private val store: AiStore,
    private val cloud: LlmClient?,
    private val onDevice: LlmClient?,
    private val zone: ZoneId = ZoneId.of("Asia/Yerevan"),
    private val today: () -> LocalDate = { LocalDate.now(zone) },
) {
    suspend fun canUseAi(): Boolean = selectClient() != null

    suspend fun selectClient(): LlmClient? {
        resetBudgetPauseOnNewMonth()
        val s = store.settings()
        if (!s.enabled) return null
        val local = onDevice
        if (s.onDeviceAllowed && local != null && runCatching { local.isAvailable() }.getOrDefault(false)) return local
        val remote = cloud
        if (s.cloudAllowed && remote != null && runCatching { remote.isAvailable() }.getOrDefault(false)) return remote
        return null
    }

    private fun monthKey(): String = today().let { "%04d-%02d".format(it.year, it.monthValue) }

    /** A budget pause lasts until the next calendar month. */
    private suspend fun resetBudgetPauseOnNewMonth() {
        val s = store.settings()
        if (!s.disabledByBudget) return
        val u = store.usage()
        if (u == null || u.monthKey != monthKey()) store.setDisabledByBudget(false)
    }

    suspend fun request(req: LlmRequest): LlmResponse {
        val s = store.settings()
        val client = selectClient() ?: throw AiException.Unavailable(
            when {
                !s.enabled -> "AI is disabled"
                s.disabledByBudget -> "AI paused: monthly budget reached"
                s.cloudEnabled && !s.dataSharingConsent -> "Data sharing consent not given"
                s.cloudEnabled && !s.paidTierConfirmed -> "Paid Gemini API tier not confirmed"
                else -> "No AI engine available"
            },
        )
        val key = cacheKey(s.model + client.kind, req)
        store.cached(key)?.let { return LlmResponse(it, 0, 0) }

        if (client.kind == LlmClient.Kind.CLOUD) {
            val day = today().toString()
            val month = monthKey()
            val usage = UsageMeter.rollover(store.usage() ?: UsageState(month, 0, day, 0, 0, 0), month, day)
            try {
                UsageMeter.checkAllowed(s, usage, req)
            } catch (e: AiException.BudgetExceeded) {
                store.saveUsage(usage)
                store.setDisabledByBudget(true)
                throw e
            }
            val resp = client.generate(req)
            val updated = UsageMeter.record(s, usage, resp)
            store.saveUsage(updated)
            if (UsageMeter.budgetExhausted(s, updated)) store.setDisabledByBudget(true)
            store.putCache(key, resp.text)
            return resp
        }
        val resp = client.generate(req)
        store.putCache(key, resp.text)
        return resp
    }

    companion object {
        fun cacheKey(prefix: String, req: LlmRequest): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(prefix.toByteArray()); md.update(0)
            md.update(req.system.toByteArray()); md.update(0)
            md.update(req.user.toByteArray())
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

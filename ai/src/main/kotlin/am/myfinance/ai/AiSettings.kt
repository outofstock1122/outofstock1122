package am.myfinance.ai

/**
 * All AI switches. Everything is OFF by default; nothing is sent anywhere until the user enables AI,
 * reads the data-sharing explanation and gives consent.
 */
data class AiSettings(
    val enabled: Boolean = false,
    val cloudEnabled: Boolean = false,
    val onDeviceEnabled: Boolean = false,
    /** User accepted the data-sharing explanation (what is sent, to whom). */
    val dataSharingConsent: Boolean = false,
    /**
     * User confirmed their API key belongs to a billing-enabled (paid) Gemini API project.
     * Under Google's terms, unpaid (free-tier) API traffic may be used to improve Google products;
     * MyFinance refuses to send financial data to the cloud until this is confirmed.
     */
    val paidTierConfirmed: Boolean = false,
    val manualRequestsEnabled: Boolean = true,
    val autoAuditFrequency: AuditFrequency = AuditFrequency.MANUAL_ONLY,
    val model: String = "gemini-2.5-flash",
    /** Optional user-operated proxy base URL. Blank = Google endpoint directly with the user's key. */
    val proxyBaseUrl: String = "",
    val monthlyBudgetMicroUsd: Long = 2_000_000, // $2.00
    val dailyRequestLimit: Int = 50,
    /** Pricing used for cost estimates (USD per 1M tokens, in micro-USD). User-editable; verify against current pricing. */
    val inputPricePerMillionMicroUsd: Long = 300_000,   // $0.30
    val outputPricePerMillionMicroUsd: Long = 2_500_000, // $2.50
    /** Set automatically when the monthly budget is exhausted. */
    val disabledByBudget: Boolean = false,
) {
    /** Cloud requests are permitted only with every gate satisfied. */
    val cloudAllowed: Boolean get() = enabled && cloudEnabled && dataSharingConsent && paidTierConfirmed && !disabledByBudget
    val onDeviceAllowed: Boolean get() = enabled && onDeviceEnabled
}

enum class AuditFrequency { MANUAL_ONLY, DAILY, WEEKLY, MONTHLY }

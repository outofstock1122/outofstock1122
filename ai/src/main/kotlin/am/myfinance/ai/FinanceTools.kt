package am.myfinance.ai

/**
 * Deterministic, database-backed functions the assistant may call. Implemented by the data layer with SQL.
 * Every number the user sees in an assistant answer originates here.
 */
interface FinanceTools {
    suspend fun execute(call: ToolCall): ToolResult
}

data class ToolCall(val tool: Tool, val args: Map<String, String>)

enum class Tool(val description: String, val params: String) {
    SPENDING_SUMMARY("Total expenses, income, net cash flow and transaction count for a period", "period"),
    SPENDING_BY_CATEGORY("Expenses per category for a period, largest first", "period"),
    CATEGORY_SPENDING("Expenses for one category (by name) in a period", "period, category"),
    COMPARE_PERIODS("Compare totals and per-category expenses of two periods", "period, period2"),
    GROUP_SPENDING("Expenses of an expense group (Personal, Family, Children, Car, Household or custom) in a period", "period, group"),
    TOP_MERCHANTS("Merchants with the highest expenses in a period", "period"),
    RECURRING_PAYMENTS("Detected recurring payments with expected amounts", ""),
    SUSPICIOUS_TRANSACTIONS("Deterministically detected anomalies (large purchases, repeated charges) in a period", "period"),
    CATEGORY_TRENDS("Monthly expenses per category over the last N months, with increasing categories", "months"),
}

/**
 * @param facts numeric values (as plain decimal strings, e.g. "125000" or "12.5") that the answer may quote.
 * @param text a deterministic, human-readable rendering — shown when the AI is off or its answer is rejected.
 */
data class ToolResult(val tool: Tool, val payloadJson: String, val facts: Set<String>, val text: String)

object PeriodSpec {
    /** Accepted period values; anything else is rejected before execution. */
    val PRESETS = setOf("today", "yesterday", "last_7_days", "last_30_days", "this_month", "last_month", "this_year", "last_year", "last_12_months")
    private val explicit = Regex("\\d{4}-\\d{2}-\\d{2}\\.\\.\\d{4}-\\d{2}-\\d{2}")
    private val month = Regex("\\d{4}-\\d{2}")
    fun isValid(p: String) = p in PRESETS || explicit.matches(p) || month.matches(p)
}

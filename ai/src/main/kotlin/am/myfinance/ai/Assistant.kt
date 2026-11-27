package am.myfinance.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class AssistantAnswer(
    val text: String,
    val results: List<ToolResult>,
    /** True when the wording came from the AI model and passed grounding validation. */
    val aiWorded: Boolean,
    val warning: String? = null,
)

/**
 * Natural-language financial assistant.
 *
 * With AI: model plans tool calls → app executes them locally → model words an answer from the results →
 * every number in the answer is checked against the results ([NumberGrounding]); otherwise the deterministic
 * text is shown instead.
 * Without AI: [LocalIntentRouter] picks tools by keywords (EN/RU/HY) and shows deterministic results.
 */
class Assistant(
    private val tools: FinanceTools,
    private val gateway: AiGateway?,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class PlannedCall(val tool: String, val args: Map<String, String> = emptyMap())
    @Serializable private data class Plan(val calls: List<PlannedCall> = emptyList())
    @Serializable private data class Worded(val answer: String)

    suspend fun ask(question: String): AssistantAnswer {
        val q = question.trim().take(500)
        val gw = gateway
        if (gw != null && gw.canUseAi()) {
            try {
                return askWithAi(q, gw)
            } catch (e: AiException) {
                val local = askLocally(q)
                return local.copy(warning = am.myfinance.core.i18n.tr("AI unavailable (%1\$s); showing results computed on the device.", e.message))
            }
        }
        return askLocally(q)
    }

    suspend fun askLocally(question: String): AssistantAnswer {
        val calls = LocalIntentRouter.route(question)
        if (calls.isEmpty()) {
            return AssistantAnswer(
                am.myfinance.core.i18n.tr("I can answer questions about spending, categories, groups, merchants, recurring payments and suspicious transactions. Try: “How much did I spend on groceries this month?”"),
                emptyList(), aiWorded = false,
            )
        }
        val results = calls.map { tools.execute(it) }
        return AssistantAnswer(results.joinToString("\n\n") { it.text }, results, aiWorded = false)
    }

    private suspend fun askWithAi(question: String, gw: AiGateway): AssistantAnswer {
        val toolList = Tool.entries.joinToString("\n") { "- ${it.name}(${it.params}): ${it.description}" }
        val planReq = LlmRequest(
            system = "You plan calls to a personal finance app's local query functions. Never answer from your own knowledge.\n" +
                "Functions:\n$toolList\nperiod values: ${PeriodSpec.PRESETS.joinToString()} or YYYY-MM or YYYY-MM-DD..YYYY-MM-DD.\n" +
                "Respond ONLY with JSON {\"calls\":[{\"tool\":\"NAME\",\"args\":{\"period\":\"this_month\"}}]} with at most 3 calls.",
            user = question,
            maxOutputTokens = 300,
        )
        // Engine errors (unavailable, network, budget…) propagate with their real message; only bad JSON becomes "Invalid plan".
        val planText = gw.request(planReq).text
        val plan = runCatching { json.decodeFromString(Plan.serializer(), ResponseValidator.stripFences(planText)) }
            .getOrElse { throw AiException.InvalidResponse("Invalid plan: ${planText.take(80)}") }
        val calls = plan.calls.take(3).mapNotNull { validateCall(it.tool, it.args) }
        if (calls.isEmpty()) return askLocally(question)
        val results = calls.map { tools.execute(it) }

        val wordReq = LlmRequest(
            system = "Answer the user's question using ONLY the data below, computed by the app from its database. " +
                "Quote numbers exactly as given; do not compute new totals or percentages that are not present. " +
                "If the data does not answer the question, say so. Be concise. Respond ONLY with JSON {\"answer\":\"...\"}.",
            user = "Question: $question\nData:\n" + results.joinToString("\n") { "${it.tool.name}: ${it.payloadJson}" },
            maxOutputTokens = 600,
        )
        val wordText = gw.request(wordReq).text
        val worded = runCatching { json.decodeFromString(Worded.serializer(), ResponseValidator.stripFences(wordText)).answer }
            .getOrElse { throw AiException.InvalidResponse("Invalid answer format") }
        // Every number present in the data handed to the model (amounts, counts, dates, years) may be quoted.
        val allFacts = results.flatMap { it.facts }.toSet() + results.flatMap { NumberGrounding.numbersIn(it.payloadJson) + NumberGrounding.numbersIn(it.text) }
        val ungrounded = NumberGrounding.ungrounded(worded, allFacts)
        return if (ungrounded.isEmpty()) {
            AssistantAnswer(worded, results, aiWorded = true)
        } else {
            AssistantAnswer(
                results.joinToString("\n\n") { it.text }, results, aiWorded = false,
                warning = am.myfinance.core.i18n.tr("The AI answer contained numbers not found in your data (%1\$s), so verified results are shown instead.", ungrounded.take(3).joinToString()),
            )
        }
    }

    private fun validateCall(name: String, args: Map<String, String>): ToolCall? {
        val tool = Tool.entries.firstOrNull { it.name == name } ?: return null
        val clean = args.mapValues { it.value.trim().take(60) }
        listOfNotNull(clean["period"], clean["period2"]).forEach { if (!PeriodSpec.isValid(it)) return null }
        if (tool == Tool.CATEGORY_TRENDS) clean["months"]?.let { if (it.toIntOrNull() !in 1..36) return null }
        return ToolCall(tool, clean)
    }
}

/** Verifies that numbers quoted by the model exist in tool results. */
object NumberGrounding {
    private val number = Regex("\\d[\\d,\\s\\u00A0]*(?:\\.\\d+)?")

    fun normalize(s: String): String {
        val t = s.replace(Regex("[,\\s\\u00A0]"), "")
        return if (t.contains('.')) t.trimEnd('0').trimEnd('.') else t
    }

    fun numbersIn(text: String): List<String> = number.findAll(text).map { it.value.trim() }.toList() +
        Regex("\\d+").findAll(text).map { it.value }.toList()

    fun ungrounded(answer: String, facts: Set<String>): List<String> {
        val allowed = facts.map { normalize(it) }.toSet()
        return number.findAll(answer).map { it.value.trim() }
            .filter { it.replace(Regex("\\D"), "").length >= 2 } // single digits (e.g. "3 categories") are tolerated
            .filter { normalize(it) !in allowed && !isYear(it) && !(isDate(it) && it.split('.').all { part -> normalize(part) in allowed || part.isBlank() }) }
            .toList()
    }

    private fun isDate(s: String) = Regex("\\d{1,2}\\.\\d{1,2}(\\.\\d{2,4})?").matches(s.trim().trimEnd(','))

    private fun isYear(s: String) = s.length == 4 && s.toIntOrNull() in 2000..2100
}

/** Offline keyword routing for common questions (English, Russian, Armenian). */
object LocalIntentRouter {
    private fun has(q: String, vararg w: String) = w.any { q.contains(it) }

    fun period(q: String): String = when {
        has(q, "last month", "previous month", "прошл", "անցյալ ամս", "նախորդ ամս") -> "last_month"
        has(q, "this year", "annual", "annually", "per year", "year", "этом году", "год", "տար") -> if (has(q, "last year", "прошлом году", "անցյալ տար")) "last_year" else "this_year"
        has(q, "today", "сегодня", "այսօր") -> "today"
        has(q, "week", "недел", "շաբաթ") -> "last_7_days"
        else -> "this_month"
    }

    fun route(question: String): List<ToolCall> {
        val q = question.lowercase()
        val p = period(q)
        return when {
            has(q, "suspicious", "anomal", "unusual", "подозр", "странн", "կասկածել") -> listOf(ToolCall(Tool.SUSPICIOUS_TRANSACTIONS, mapOf("period" to "last_30_days")))
            has(q, "recurring", "subscription", "регуляр", "подписк", "կրկնվող", "բաժանորդ") -> listOf(ToolCall(Tool.RECURRING_PAYMENTS, emptyMap()))
            has(q, "compare", "why", "increase", "сравн", "почему", "вырос", "համեմատ", "ինչու") ->
                listOf(ToolCall(Tool.COMPARE_PERIODS, mapOf("period" to "this_month", "period2" to "last_month")))
            has(q, "child", "kid", "son", "daughter", "ребен", "дет", "երեխ") -> listOf(ToolCall(Tool.GROUP_SPENDING, mapOf("period" to p, "group" to "Children")))
            has(q, "family", "семь", "ընտանի") -> listOf(ToolCall(Tool.GROUP_SPENDING, mapOf("period" to p, "group" to "Family")), ToolCall(Tool.CATEGORY_TRENDS, mapOf("months" to "6")))
            has(" $q ", " car ", " car?", "машин", "авто", "մեքեն") -> listOf(ToolCall(Tool.GROUP_SPENDING, mapOf("period" to p, "group" to "Car")))
            has(q, "trend", "increasing", "тренд", "растут", "միտում") -> listOf(ToolCall(Tool.CATEGORY_TRENDS, mapOf("months" to "6")))
            has(q, "reduce", "save", "сократ", "сэконом", "կրճատ", "խնայ") ->
                listOf(ToolCall(Tool.SPENDING_BY_CATEGORY, mapOf("period" to p)), ToolCall(Tool.RECURRING_PAYMENTS, emptyMap()))
            has(q, "merchant", "where", "магазин", "где", "որտեղ") -> listOf(ToolCall(Tool.TOP_MERCHANTS, mapOf("period" to p)))
            has(q, "categor", "категор", "կատեգոր") -> listOf(ToolCall(Tool.SPENDING_BY_CATEGORY, mapOf("period" to p)))
            categoryWord(q) != null -> listOf(ToolCall(Tool.CATEGORY_SPENDING, mapOf("period" to p, "category" to categoryWord(q)!!)))
            has(q, "spend", "spent", "expense", "income", "how much", "потрат", "расход", "доход", "сколько", "ծախս", "որքան", "եկամուտ") ->
                listOf(ToolCall(Tool.SPENDING_SUMMARY, mapOf("period" to p)))
            else -> emptyList()
        }
    }

    private val categoryWords = mapOf(
        "Groceries" to listOf("grocer", "продукт", "մթերք"),
        "Restaurants and Cafes" to listOf("restaurant", "cafe", "ресторан", "кафе", "ռեստորան", "սրճարան"),
        "Fuel" to listOf("fuel", "petrol", "бензин", "топлив", "վառելիք", "բենզին"),
        "Transportation" to listOf("taxi", "transport", "такси", "транспорт", "տաքսի"),
        "Healthcare" to listOf("health", "doctor", "здоров", "врач", "բժիշկ"),
        "Pharmacy" to listOf("pharmac", "аптек", "դեղատ"),
        "Utilities" to listOf("utilit", "коммунал", "կոմունալ"),
        "Subscriptions" to listOf("netflix", "spotify"),
        "Clothing" to listOf("cloth", "одежд", "հագուստ"),
        "Entertainment" to listOf("entertain", "развлеч", "ժամանց"),
    )

    private fun categoryWord(q: String): String? = categoryWords.entries.firstOrNull { (_, ws) -> ws.any { q.contains(it) } }?.key
}

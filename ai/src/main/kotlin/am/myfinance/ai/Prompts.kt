package am.myfinance.ai

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

object Prompts {
    private val json = Json { encodeDefaults = true }

    val AUDIT_SYSTEM = """
        You are a careful financial data auditor inside a personal finance app. You receive anonymized transactions.
        Report only issues supported by the data. Do not invent transactions, amounts or facts. Never propose changing
        amounts or dates, deleting, or merging records. If unsure, use LOW severity and lower confidence. Return an empty
        list if nothing is wrong. Normal recurring payments (subscriptions, utilities, loans) are NOT anomalies.
        Respond ONLY with JSON: {"findings":[{"transactionRef":"T1","issue":"<IssueType>","suggestedField":"CATEGORY|TYPE|MERCHANT_DISPLAY_NAME|RECURRING|NONE",
        "suggestedValue":"<value or null>","relatedRef":"<other ref or null>","explanation":"<short>","confidence":0-100,
        "severity":"LOW|MEDIUM|HIGH","recommendedAction":"<RecommendedAction>"}]}
        IssueType: ${IssueType.entries.joinToString("|")}
        RecommendedAction: ${RecommendedAction.entries.joinToString("|")}
    """.trimIndent()

    fun audit(txns: List<AiTransaction>, categories: List<String>, types: List<String>): String =
        "Allowed categories: ${categories.joinToString(", ")}\nAllowed types: ${types.joinToString(", ")}\nTransactions:\n" +
            json.encodeToString(ListSerializer(AiTransaction.serializer()), txns)

    val CATEGORIZE_SYSTEM = """
        You classify uncategorized personal transactions into one of the allowed categories (exact names).
        Use merchant name, description, amount and the user's existing rules/examples. If you are not reasonably sure,
        give a low confidence. Respond ONLY with JSON: {"suggestions":[{"transactionRef":"T1","category":"<exact name>","confidence":0-100,"explanation":"<short>"}]}
    """.trimIndent()

    fun categorize(txns: List<AiTransaction>, categories: List<String>, examples: List<String>): String =
        "Allowed categories: ${categories.joinToString(", ")}\nUser rules/examples:\n${examples.take(40).joinToString("\n")}\nTransactions:\n" +
            json.encodeToString(ListSerializer(AiTransaction.serializer()), txns)
}

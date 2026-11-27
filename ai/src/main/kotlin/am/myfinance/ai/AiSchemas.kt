package am.myfinance.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class IssueType {
    INCORRECT_CATEGORY, POSSIBLE_DUPLICATE, SUSPICIOUS_AMOUNT, INCORRECT_MERCHANT, POSSIBLE_INTERNAL_TRANSFER,
    UNMATCHED_REFUND, INCORRECT_TYPE, UNUSUAL_SPENDING, POSSIBLE_RECURRING,
}

enum class Severity { LOW, MEDIUM, HIGH }

enum class RecommendedAction { CHANGE_CATEGORY, REVIEW_DUPLICATE, VERIFY_AMOUNT, RENAME_MERCHANT, MARK_INTERNAL_TRANSFER, LINK_REFUND, CHANGE_TYPE, REVIEW, MARK_RECURRING }

/** Fields an AI suggestion may propose changing. Amounts, dates, deletions and merges are deliberately absent. */
enum class SuggestionField { CATEGORY, TYPE, MERCHANT_DISPLAY_NAME, RECURRING, NONE }

@Serializable
data class RawFinding(
    val transactionRef: String,
    val issue: String,
    val suggestedField: String = "NONE",
    val suggestedValue: String? = null,
    val relatedRef: String? = null,
    val explanation: String,
    val confidence: Int,
    val severity: String,
    val recommendedAction: String,
)

@Serializable
data class RawAuditResponse(val findings: List<RawFinding>)

@Serializable
data class RawCategorySuggestion(val transactionRef: String, val category: String, val confidence: Int, val explanation: String)

@Serializable
data class RawCategoryResponse(val suggestions: List<RawCategorySuggestion>)

/** A validated finding, mapped back to local ids. */
data class AiFinding(
    val transactionId: Long,
    val issue: IssueType,
    val field: SuggestionField,
    val suggestedValue: String?,
    val relatedTransactionId: Long?,
    val explanation: String,
    val confidence: Int,
    val severity: Severity,
    val action: RecommendedAction,
)

data class ValidationReport<T>(val accepted: List<T>, val rejected: List<String>)

/**
 * Strict validation of model output. Anything not matching the schema, referencing unknown transactions,
 * naming non-existent categories or targeting forbidden fields is dropped (and the reason logged).
 */
class ResponseValidator(
    private val refs: RefMap,
    private val categoryNames: Set<String>,
    private val allowedTypes: Set<String>,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    fun audit(text: String): ValidationReport<AiFinding> {
        val parsed = runCatching { json.decodeFromString(RawAuditResponse.serializer(), stripFences(text)) }
            .getOrElse { throw AiException.InvalidResponse("Audit response does not match schema: ${it.message?.take(120)}") }
        val ok = mutableListOf<AiFinding>()
        val bad = mutableListOf<String>()
        for (f in parsed.findings) {
            val why = check(f)
            if (why != null) { bad += "${f.transactionRef}: $why"; continue }
            ok += AiFinding(
                transactionId = refs.idFor(f.transactionRef)!!,
                issue = IssueType.valueOf(f.issue),
                field = SuggestionField.valueOf(f.suggestedField),
                suggestedValue = f.suggestedValue?.trim()?.take(80),
                relatedTransactionId = f.relatedRef?.let { refs.idFor(it) },
                explanation = f.explanation.trim().take(500),
                confidence = f.confidence,
                severity = Severity.valueOf(f.severity),
                action = RecommendedAction.valueOf(f.recommendedAction),
            )
        }
        return ValidationReport(ok, bad)
    }

    private fun check(f: RawFinding): String? {
        if (refs.idFor(f.transactionRef) == null) return "unknown transaction ref"
        if (f.relatedRef != null && refs.idFor(f.relatedRef) == null) return "unknown related ref"
        if (IssueType.entries.none { it.name == f.issue }) return "unknown issue '${f.issue}'"
        if (Severity.entries.none { it.name == f.severity }) return "unknown severity"
        if (RecommendedAction.entries.none { it.name == f.recommendedAction }) return "unknown action"
        if (f.confidence !in 0..100) return "confidence out of range"
        if (f.explanation.isBlank()) return "missing explanation"
        val field = SuggestionField.entries.firstOrNull { it.name == f.suggestedField } ?: return "forbidden field '${f.suggestedField}'"
        when (field) {
            SuggestionField.CATEGORY -> if (f.suggestedValue == null || f.suggestedValue !in categoryNames) return "category '${f.suggestedValue}' does not exist"
            SuggestionField.TYPE -> if (f.suggestedValue == null || f.suggestedValue !in allowedTypes) return "invalid type"
            SuggestionField.MERCHANT_DISPLAY_NAME -> if (f.suggestedValue.isNullOrBlank()) return "empty merchant name"
            SuggestionField.RECURRING, SuggestionField.NONE -> Unit
        }
        if (f.issue == IssueType.POSSIBLE_DUPLICATE.name && f.relatedRef == null) return "duplicate finding without related transaction"
        return null
    }

    fun categories(text: String): ValidationReport<Triple<Long, String, Pair<Int, String>>> {
        val parsed = runCatching { json.decodeFromString(RawCategoryResponse.serializer(), stripFences(text)) }
            .getOrElse { throw AiException.InvalidResponse("Category response does not match schema") }
        val ok = mutableListOf<Triple<Long, String, Pair<Int, String>>>()
        val bad = mutableListOf<String>()
        for (s in parsed.suggestions) {
            val id = refs.idFor(s.transactionRef)
            when {
                id == null -> bad += "${s.transactionRef}: unknown ref"
                s.category !in categoryNames -> bad += "${s.transactionRef}: unknown category '${s.category}'"
                s.confidence !in 0..100 -> bad += "${s.transactionRef}: confidence out of range"
                else -> ok += Triple(id, s.category, s.confidence to s.explanation.take(300))
            }
        }
        return ValidationReport(ok, bad)
    }

    companion object {
        /** Removes Markdown fences and any prose around the JSON object (small on-device models often add some). */
        fun stripFences(t: String): String {
            val s = t.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            if (s.startsWith("{") || s.startsWith("[")) return s
            val a = s.indexOf('{'); val b = s.lastIndexOf('}')
            return if (a >= 0 && b > a) s.substring(a, b + 1) else s
        }
    }
}

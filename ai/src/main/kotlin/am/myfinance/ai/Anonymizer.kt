package am.myfinance.ai

import kotlinx.serialization.Serializable

/**
 * The ONLY transaction shape ever sent to an AI model.
 * Excluded by construction: card numbers/suffixes, bank names, source apps, notification text, notes,
 * internal database ids, exact timestamps (date only).
 */
@Serializable
data class AiTransaction(
    val ref: String,
    val date: String,
    val amount: String,
    val currency: String,
    val merchant: String?,
    val category: String?,
    val type: String,
    val status: String,
)

/** Local-only mapping between anonymous refs ("T1") and real ids. Never leaves the device. */
class RefMap {
    private val toId = LinkedHashMap<String, Long>()
    private val toRef = HashMap<Long, String>()
    fun refFor(id: Long): String = toRef.getOrPut(id) { "T${toRef.size + 1}".also { toId[it] = id } }
    fun idFor(ref: String): Long? = toId[ref]
    val refs: Set<String> get() = toId.keys
}

object Sanitizer {
    private val longDigits = Regex("\\d{4,}")
    private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val phone = Regex("\\+\\d[\\d\\s()-]{7,}\\d")

    /** Removes digit runs (card/account/terminal numbers), emails and phone numbers from free text. */
    fun clean(text: String?): String? = text
        ?.replace(email, "[email]")
        ?.replace(phone, "[phone]")
        ?.replace(longDigits, "#")
        ?.trim()
        ?.take(80)
        ?.takeIf { it.isNotEmpty() }
}

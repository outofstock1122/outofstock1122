package am.myfinance.ai

import java.security.MessageDigest

/** A transaction considered for audit, with a fingerprint of the fields an audit depends on. */
data class AuditItem(val transactionId: Long, val fingerprint: String)

/**
 * Chooses what to audit: new transactions, changed transactions (fingerprint differs), and those with
 * unresolved findings — skipping unchanged, already-audited ones. Splits into batches to bound request size.
 */
object AuditPlanner {
    fun fingerprint(vararg fields: Any?): String {
        val md = MessageDigest.getInstance("SHA-256")
        fields.forEach { md.update(it.toString().toByteArray()); md.update(0) }
        return md.digest().take(12).joinToString("") { "%02x".format(it) }
    }

    fun select(items: List<AuditItem>, lastAudited: Map<Long, String>, unresolved: Set<Long>, force: Boolean = false): List<Long> =
        items.filter { force || lastAudited[it.transactionId] != it.fingerprint || it.transactionId in unresolved }.map { it.transactionId }

    fun batches(ids: List<Long>, size: Int = 40): List<List<Long>> = ids.chunked(size)
}

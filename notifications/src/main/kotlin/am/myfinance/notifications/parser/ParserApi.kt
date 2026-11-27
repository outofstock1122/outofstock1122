package am.myfinance.notifications.parser

import am.myfinance.domain.model.ParsedTransaction
import java.time.ZoneId

/** Text extracted from an Android notification. Only these fields are ever read. */
data class NotificationInput(
    val packageName: String,
    val title: String?,
    val text: String?,
    val bigText: String? = null,
    val subText: String? = null,
    val postedAt: Long,
    val zoneId: ZoneId = ZoneId.of("Asia/Yerevan"),
) {
    /** The most complete body text available. */
    val body: String get() = listOfNotNull(bigText?.takeIf { it.isNotBlank() } ?: text, subText).joinToString("\n")
    val fullText: String get() = listOfNotNull(title, body).joinToString("\n")
}

sealed interface ParseOutcome {
    /** A financial event was extracted. */
    data class Parsed(val transaction: ParsedTransaction) : ParseOutcome

    /** Not a financial notification (promo, chat, app status). Not stored. */
    data class NotFinancial(val reason: String) : ParseOutcome

    /** Contains OTP/credentials. Must be discarded immediately — never stored or logged. */
    data object Sensitive : ParseOutcome

    /** Looks financial but required data could not be extracted. Stored for diagnostics, no transaction created. */
    data class Failed(val reason: String, val parserId: String) : ParseOutcome
}

/**
 * A notification parser. Implementations must be pure and must never invent values:
 * a field that is not present in the text stays null.
 */
interface NotificationParser {
    val id: String
    val displayName: String

    /** Higher runs first. Specific parsers > template parsers > generic fallback. */
    val priority: Int

    fun canHandle(input: NotificationInput): Boolean

    fun parse(input: NotificationInput): ParseOutcome
}

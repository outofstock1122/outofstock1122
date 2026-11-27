package am.myfinance.notifications

/**
 * SMS/messaging apps carry personal conversations. For these packages a notification is only considered when
 * its title (the sender) matches one of the user's configured bank sender names — personal messages are never parsed.
 */
object MessagingSources {
    val PACKAGES = setOf(
        "com.samsung.android.messaging",
        "com.google.android.apps.messaging",
        "com.android.mms",
        // E-mail apps: full of newsletters and receipts from anyone — only bank senders you list are read.
        "com.google.android.gm",
        "com.samsung.android.email.provider",
        "com.microsoft.office.outlook",
        "ru.yandex.mail",
    )

    fun isMessagingApp(pkg: String) = pkg in PACKAGES

    fun senderAllowed(title: String?, allowedSenders: List<String>): Boolean {
        val t = title?.trim()?.lowercase() ?: return false
        return allowedSenders.any { s -> s.isNotBlank() && t.contains(s.trim().lowercase()) }
    }
}

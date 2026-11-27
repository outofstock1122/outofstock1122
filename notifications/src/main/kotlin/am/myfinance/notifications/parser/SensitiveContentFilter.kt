package am.myfinance.notifications.parser

/**
 * Detects one-time passwords, PINs, CVV and login/security messages in English, Russian and Armenian.
 * Such notifications are dropped before anything is persisted.
 */
object SensitiveContentFilter {

    private val patterns = listOf(
        // English
        "one-time", "one time password", "otp", "verification code", "security code", "confirmation code",
        "passcode", "password", "cvv", "cvc", " pin ", "pin code", "login code", "do not share", "never share",
        "3-d secure", "3d secure", "sign-in", "sign in attempt",
        // Russian
        "одноразов", "код подтверждения", "код для", "проверочный код", "пароль", "никому не сообщайте",
        "не сообщайте", "пин-код", "пин код", "cvv-код", "вход в",
        // Armenian
        "միանգամյա", "գաղտնաբառ", "հաստատման կոդ", "ծածկագիր", "պին կոդ", "մի փոխանցեք", "մուտքի կոդ",
    )

    fun isSensitive(text: String): Boolean {
        val t = " " + text.lowercase() + " "
        return patterns.any { t.contains(it) }
    }

    /** Removes things like "auth code 123456" from text we do store. */
    fun redact(text: String): String = text
        .replace(Regex("(?iu)(auth(orization)?\\s*code|код авторизации|approval code)\\s*[:#]?\\s*\\w+"), "$1 [redacted]")
}

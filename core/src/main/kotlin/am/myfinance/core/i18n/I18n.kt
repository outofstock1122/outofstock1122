package am.myfinance.core.i18n

import java.util.Locale

/**
 * Lightweight gettext-style localization: UI text is written in English in code and wrapped with [tr];
 * translations live in [Translations] keyed by the English template. Placeholders use %1$s, %2$s….
 * Unknown keys fall back to English, so nothing ever renders empty.
 *
 * The language follows the app locale (Android per-app language → Locale.getDefault()).
 */
object I18n {
    @Volatile var override: String? = null

    fun language(): String = override ?: Locale.getDefault().language

    fun lookup(key: String): String = when (language()) {
        "hy" -> Translations.hy[key]
        "ru" -> Translations.ru[key]
        else -> null
    } ?: key
}

fun tr(key: String, vararg args: Any?): String {
    val t = I18n.lookup(key)
    return if (args.isEmpty()) t else try { String.format(Locale.ROOT, t, *args) } catch (e: Exception) { String.format(Locale.ROOT, key, *args) }
}

package am.myfinance.core.text

import java.text.Normalizer
import java.util.Locale

/**
 * Normalizes merchant names written in English, Russian or Armenian into a comparable key.
 *
 * The original name is always preserved elsewhere; this key is only used for matching.
 * Steps: unicode NFKC → lower-case → transliterate Armenian/Cyrillic to Latin →
 * strip legal-entity suffixes and payment-processor noise → drop punctuation → collapse spaces.
 */
object MerchantNormalizer {

    private val armenian: Map<Char, String> = mapOf(
        'ա' to "a", 'բ' to "b", 'գ' to "g", 'դ' to "d", 'ե' to "e", 'զ' to "z", 'է' to "e", 'ը' to "e",
        'թ' to "t", 'ժ' to "zh", 'ի' to "i", 'լ' to "l", 'խ' to "kh", 'ծ' to "ts", 'կ' to "k", 'հ' to "h",
        'ձ' to "dz", 'ղ' to "gh", 'ճ' to "ch", 'մ' to "m", 'յ' to "y", 'ն' to "n", 'շ' to "sh", 'ո' to "o",
        'չ' to "ch", 'պ' to "p", 'ջ' to "j", 'ռ' to "r", 'ս' to "s", 'վ' to "v", 'տ' to "t", 'ր' to "r",
        'ց' to "ts", 'ւ' to "v", 'փ' to "p", 'ք' to "k", 'և' to "ev", 'օ' to "o", 'ֆ' to "f",
    )

    private val cyrillic: Map<Char, String> = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh",
        'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o",
        'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts",
        'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu",
        'я' to "ya",
    )

    /** Tokens that carry no identity: legal forms, processor prefixes, country codes. */
    private val noiseTokens = setOf(
        "llc", "ltd", "cjsc", "ojsc", "jsc", "inc", "co", "corp", "gmbh", "plc",
        "ooo", "zao", "oao", "pao", "ip",            // Russian legal forms (transliterated)
        "spy", "spe", "pbe", "bbe", "fbe", "adz", "aj", "abe",     // Armenian ՍՊԸ, ՓԲԸ, ԲԲԸ, Ա/Ձ (transliterated)
        "sp", "pb", "bb", "a", "dz",
        "pos", "www", "com", "the",
        "sq", "sumup", "izettle", "paypal",
    )

    fun transliterate(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val lower = input[i].lowercaseChar()
            // Armenian digraph "ու" is the vowel "u".
            if (lower == 'ո' && i + 1 < input.length && input[i + 1].lowercaseChar() == 'ւ') {
                sb.append('u'); i += 2; continue
            }
            sb.append(armenian[lower] ?: cyrillic[lower] ?: lower.toString())
            i++
        }
        return sb.toString()
    }

    /** Full normalization key, e.g. "SAS Supermarket LLC" → "sas supermarket", "ՍԱՍ" → "sas". */
    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val latin = transliterate(nfkc)
        val cleaned = latin
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
        val tokens = cleaned.split(' ')
            .filter { it.isNotBlank() && it !in noiseTokens }
            // drop store/terminal numbers like "#12" or long terminal ids, keep short numbers in names
            .filterNot { it.all(Char::isDigit) && it.length >= 4 }
            .toMutableList()
        // Location suffixes are noise only at the end ("SAS SUPERMARKET YEREVAN AM"), not inside names ("Yerevan City").
        while (tokens.size > 1 && tokens.last() in locationSuffixes) tokens.removeAt(tokens.size - 1)
        return tokens.joinToString(" ")
    }

    private val locationSuffixes = setOf("am", "arm", "armenia", "yerevan", "erevan", "ru", "rus", "usa", "us", "gyumri", "vanadzor")

    fun tokens(raw: String?): Set<String> = normalize(raw).split(' ').filter { it.isNotBlank() }.toSet()

    /**
     * Similarity in [0,1] between two merchant names.
     * 1.0 = identical keys; containment of one key in the other scores high (e.g. "sas" vs "sas supermarket");
     * otherwise token Jaccard. Returns null if either side is blank (unknown merchant).
     */
    fun similarity(a: String?, b: String?): Double? {
        val na = normalize(a)
        val nb = normalize(b)
        if (na.isEmpty() || nb.isEmpty()) return null
        if (na == nb) return 1.0
        val compactA = na.replace(" ", "")
        val compactB = nb.replace(" ", "")
        if (compactA == compactB) return 0.98
        val ta = na.split(' ').toSet()
        val tb = nb.split(' ').toSet()
        val inter = ta.intersect(tb).size
        if (inter > 0 && (ta.containsAll(tb) || tb.containsAll(ta))) return 0.9
        if (compactA.length >= 3 && compactB.length >= 3 && (compactA.startsWith(compactB) || compactB.startsWith(compactA))) return 0.85
        val union = ta.union(tb).size
        val jaccard = if (union == 0) 0.0 else inter.toDouble() / union
        return jaccard
    }
}

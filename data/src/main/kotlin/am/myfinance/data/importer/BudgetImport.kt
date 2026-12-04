package am.myfinance.data.importer

import am.myfinance.core.money.Money
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.BudgetPeriod
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.repo.SettingsRepository
import androidx.room.withTransaction
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import javax.xml.parsers.DocumentBuilderFactory

/** One planned line of a budget spreadsheet: "Groceries | 180000". */
data class SheetRow(val name: String, val amount: BigDecimal)

data class BudgetSheet(val income: BigDecimal?, val rows: List<SheetRow>)

/**
 * Reads a budget table from .xlsx (no external library: the file is a zip of XML parts) or CSV.
 * Expects a header row with a "category" column and a "plan/amount" column (RU/EN/HY); rows above the header
 * may contain the monthly income. Formula cells use the value Excel cached when the file was saved.
 */
object BudgetSheetReader {
    private val categoryHeader = Regex("категор|статья|название|category|item|կատեգոր|հոդված", RegexOption.IGNORE_CASE)
    private val planHeader = Regex("план|сумма|бюджет|лимит|plan|amount|budget|limit|պլան|գումար|բյուջե", RegexOption.IGNORE_CASE)
    private val incomeLabel = Regex("доход|зарплат|income|salary|եկամուտ|աշխատավարձ", RegexOption.IGNORE_CASE)
    private val totalLabel = Regex("^(итого|всего|total|ընդամենը)", RegexOption.IGNORE_CASE)

    fun read(bytes: ByteArray): BudgetSheet {
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val grids = if (isZip) readXlsx(bytes) else listOf(readCsv(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")))
        // The first sheet that has a recognizable header wins (other sheets are usually dropdown lists).
        return grids.firstNotNullOfOrNull { fromGrid(it) } ?: throw IllegalArgumentException("No budget table found: expected columns “Category” and “Plan”")
    }

    fun fromGrid(grid: List<List<String?>>): BudgetSheet? {
        val headerIdx = grid.indexOfFirst { row -> row.any { it != null && categoryHeader.containsMatchIn(it) } && row.any { it != null && planHeader.containsMatchIn(it) } }
        if (headerIdx < 0) return null
        val header = grid[headerIdx]
        val catCol = header.indexOfFirst { it != null && categoryHeader.containsMatchIn(it) }
        val planCol = header.indexOfFirst { it != null && planHeader.containsMatchIn(it) }
        val income = grid.take(headerIdx).firstNotNullOfOrNull { row ->
            if (row.any { it != null && incomeLabel.containsMatchIn(it) }) row.firstNotNullOfOrNull { c -> c?.let { parseAmount(it) } } else null
        }
        val rows = grid.drop(headerIdx + 1).mapNotNull { row ->
            val name = row.getOrNull(catCol)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (totalLabel.containsMatchIn(name)) return@mapNotNull null
            val amount = row.getOrNull(planCol)?.let { parseAmount(it) } ?: return@mapNotNull null
            SheetRow(name, amount)
        }
        return BudgetSheet(income, rows)
    }

    /** "180000", "180 000", "1,000.00", "1 000,50 ֏" → number; text → null. */
    fun parseAmount(raw: String): BigDecimal? {
        var s = raw.replace("\u00A0", "").replace(" ", "").replace("֏", "").replace("AMD", "", true).replace("драм", "", true).trim()
        if (s.isEmpty() || !Regex("^-?[0-9.,]+(E-?[0-9]+)?$").matches(s)) return null
        s = when {
            s.contains(',') && s.contains('.') -> s.replace(",", "")
            s.contains(',') -> if (Regex("^-?\\d{1,3}(,\\d{3})+$").matches(s)) s.replace(",", "") else s.replace(',', '.')
            else -> s
        }
        return s.toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP)?.stripTrailingZeros()
    }

    fun readCsv(text: String): List<List<String?>> {
        val lines = text.lines().filter { it.isNotBlank() }
        val sep = listOf(';', '\t', ',').maxBy { c -> lines.take(5).sumOf { l -> l.count { it == c } } }
        return lines.map { line ->
            val out = mutableListOf<String?>(); val cur = StringBuilder(); var quoted = false; var i = 0
            while (i < line.length) {
                val ch = line[i]
                when {
                    ch == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                    ch == '"' -> quoted = !quoted
                    ch == sep && !quoted -> { out += cur.toString(); cur.clear() }
                    else -> cur.append(ch)
                }
                i++
            }
            out += cur.toString(); out
        }
    }

    fun readXlsx(bytes: ByteArray): List<List<List<String?>>> {
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == "xl/sharedStrings.xml" || e.name.startsWith("xl/worksheets/sheet")) parts[e.name] = z.readBytes()
            }
        }
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        fun doc(b: ByteArray) = factory.newDocumentBuilder().parse(ByteArrayInputStream(b)).documentElement
        fun textOf(e: Element): String { val ts = e.getElementsByTagName("t"); return (0 until ts.length).joinToString("") { ts.item(it).textContent } }
        val shared = parts["xl/sharedStrings.xml"]?.let { b -> val si = doc(b).getElementsByTagName("si"); (0 until si.length).map { textOf(si.item(it) as Element) } }.orEmpty()
        val sheets = parts.keys.filter { it.startsWith("xl/worksheets/sheet") }.sortedBy { Regex("\\d+").find(it.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0 }
        return sheets.map { name ->
            val cells = doc(parts.getValue(name)).getElementsByTagName("c")
            val grid = sortedMapOf<Int, MutableMap<Int, String?>>()
            for (i in 0 until cells.length) {
                val c = cells.item(i) as Element
                val ref = c.getAttribute("r")
                val col = ref.takeWhile { it.isLetter() }.fold(0) { acc, ch -> acc * 26 + (ch.uppercaseChar() - 'A' + 1) } - 1
                val row = ref.dropWhile { it.isLetter() }.toIntOrNull() ?: continue
                val v = c.getElementsByTagName("v").item(0)?.textContent
                val value = when (c.getAttribute("t")) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }
                    "inlineStr" -> textOf(c)
                    else -> v
                }
                grid.getOrPut(row) { mutableMapOf() }[col] = value
            }
            grid.values.map { r -> val max = r.keys.maxOrNull() ?: -1; (0..max).map { r[it] } }
        }
    }
}

/** Where a budget line goes: an existing category or one that will be created. */
sealed interface ImportTarget {
    data class Existing(val categoryId: Long, val systemKey: String?, val name: String) : ImportTarget
    data class New(val name: String) : ImportTarget
}

data class PlannedRow(val row: SheetRow, val targets: List<ImportTarget>, val skipReason: String?)
data class PlannedBudget(val target: ImportTarget, val amount: BigDecimal, val name: String, val sourceRows: List<String>)
data class ImportPlan(val income: BigDecimal?, val rows: List<PlannedRow>, val budgets: List<PlannedBudget>) {
    val total: BigDecimal get() = budgets.fold(BigDecimal.ZERO) { a, b -> a + b.amount }
}

/**
 * Maps spreadsheet lines to categories:
 * exact category name → keyword rules (RU/EN/HY) → new category named after the line.
 * Several lines on one category are summed; a line matching two categories is split evenly.
 * Savings / "left on the card" lines are not spending and are skipped.
 */
object BudgetImportPlanner {
    /** `\b` in java.util.regex only knows ASCII letters, so word edges are written as letter look-arounds (works for Cyrillic/Armenian). */
    private fun r(p: String) = Regex(
        p.replace(Regex("""\\b(?=[\p{L}(])"""), Regex.escapeReplacement("(?<!\\p{L})")).replace("\\b", "(?!\\p{L})"),
        RegexOption.IGNORE_CASE,
    )
    private val skip = r("накоплен|сбережен|копилк|остается на карте|остаётся на карте|гасит|savings|save for|left on (the )?card|pays? (down|off)|խնայող")
    /** Checked first; a match wins alone (e.g. "Ребёнок: одежда" is children, not clothing). */
    private val exclusive = listOf(
        "children" to r("ребен|дет[иья ]|детск|child|kid|baby|подгуз|прикорм|երեխա"),
        "loans_financial" to r("кредит|долг|займ|ипотек|рассрочк|loan|mortgage|credit|վարկ"),
    )
    private val rules = listOf(
        "groceries" to r("продукт|питани|\\bеда\\b|grocer|food|մթերք"),
        "utilities" to r("коммунал|\\bгаз|свет\\b|электричеств|\\bвода|интернет|связь|utilit|կոմունալ"),
        "fuel" to r("топлив|бензин|\\bгаз на|fuel|petrol|gasoline|վառելիք"),
        "car_maintenance" to r("техобслуж|страховк|шиномонт|car insurance|(машин|авто|car).*(\\bто\\b|ремонт|шин|сервис|страх|maint|service|insur|repair|tyre|tire)"),
        "home" to r("\\bдом\\b|\\bдом:|хозяйств|household|\\bhome\\b|տուն"),
        "healthcare" to r("здоров|медиц|врач|\\bлечен|health|doctor|առողջ"),
        "pharmacy" to r("аптек|лекарств|pharm|դեղատ"),
        "clothing" to r("одежд|обув|cloth|shoes|հագուստ"),
        "restaurants" to r("кафе|ресторан|restaurant|cafe|սրճարան|ռեստորան"),
        "entertainment" to r("развлеч|отдых|кино|entertain|leisure|fun\\b|զվարճ"),
        "travel" to r("путешеств|поездк|travel|trip|ճամփորդ"),
        "subscriptions" to r("подписк|subscription"),
        "transportation" to r("транспорт|такси|метро|автобус|transport|taxi|տրանսպորտ"),
        "electronics" to r("электрон|гаджет|electronics"),
        "other" to r("непредвид|прочее|разное|другое|\\bother\\b|misc|unexpected|այլ"),
    )

    fun plan(sheet: BudgetSheet, categories: List<CategoryEntity>): ImportPlan {
        val active = categories.filter { !it.archived }
        val bySystem = active.filter { it.systemKey != null }.associateBy { it.systemKey!! }
        fun norm(s: String) = s.lowercase().replace('ё', 'е').trim()
        val byName = active.associateBy { norm(it.name) }
        fun existing(c: CategoryEntity) = ImportTarget.Existing(c.id, c.systemKey, c.name)

        val planned = sheet.rows.map { row ->
            val n = norm(row.name)
            if (row.amount.signum() <= 0) return@map PlannedRow(row, emptyList(), "zero")
            byName[n]?.let { return@map PlannedRow(row, listOf(existing(it)), null) }
            if (skip.containsMatchIn(n)) return@map PlannedRow(row, emptyList(), "savings")
            val ex = exclusive.firstOrNull { it.second.containsMatchIn(n) }?.first
            val keys = if (ex != null) listOf(ex) else rules.filter { it.second.containsMatchIn(n) }.map { it.first }
            val targets = keys.mapNotNull { bySystem[it] }.map { existing(it) }
            PlannedRow(row, targets.ifEmpty { listOf(ImportTarget.New(row.name.trim())) }, null)
        }

        // Sum per target; split multi-target lines evenly (whole units, remainder to the first).
        val sums = linkedMapOf<ImportTarget, Pair<BigDecimal, MutableList<String>>>()
        planned.filter { it.skipReason == null }.forEach { p ->
            val n = BigDecimal(p.targets.size)
            val share = p.row.amount.divide(n, 0, RoundingMode.DOWN)
            p.targets.forEachIndexed { i, t ->
                val part = if (i == 0) p.row.amount - share * (n - BigDecimal.ONE) else share
                val cur = sums[t]
                sums[t] = ((cur?.first ?: BigDecimal.ZERO) + part) to (cur?.second ?: mutableListOf()).apply { add(p.row.name) }
            }
        }
        val budgets = sums.map { (t, v) ->
            val single = v.second.size == 1 && planned.first { it.row.name == v.second[0] }.targets.size == 1
            // One whole line keeps its own name; merged or split budgets use the (localized) category name.
            PlannedBudget(t, v.first, if (single && t is ImportTarget.Existing) v.second[0] else if (t is ImportTarget.New) t.name else "", v.second)
        }
        return ImportPlan(sheet.income, planned, budgets)
    }
}

data class ImportResult(val created: Int, val updated: Int, val newCategories: Int)

@Singleton
class BudgetImporter @Inject constructor(private val db: AppDatabase, private val settings: SettingsRepository) {
    suspend fun plan(bytes: ByteArray): ImportPlan = BudgetImportPlanner.plan(BudgetSheetReader.read(bytes), db.categories().all())

    /** Creates or updates monthly budgets (an existing monthly budget of the same category is updated, not duplicated). */
    suspend fun apply(plan: ImportPlan, includeOverall: Boolean, overallName: String): ImportResult = db.withTransaction {
        val currency = settings.current().regional.primaryCurrency
        val existing = db.budgets().all().filter { it.active && it.period == BudgetPeriod.MONTHLY && it.expenseGroupId == null }
        var created = 0; var updated = 0; var newCats = 0
        val createdCats = mutableMapOf<String, Long>()
        val palette = listOf(0xFF26A69A, 0xFF7E57C2, 0xFFEC407A, 0xFF5C6BC0, 0xFF8D6E63, 0xFF66BB6A)
        suspend fun upsert(categoryId: Long?, name: String, amount: BigDecimal): Long {
            val minor = Money.of(amount, currency).minor
            val old = existing.firstOrNull { it.categoryId == categoryId }
            return if (old != null) { db.budgets().update(old.copy(name = name, limitMinor = minor, currency = currency.code)); updated++; old.id }
            else { created++; db.budgets().insert(BudgetEntity(0, name, categoryId, null, minor, currency.code, BudgetPeriod.MONTHLY, null, null, 80, true, null)) }
        }
        val reserveWord = Regex("резерв|reserve|պահուստ", RegexOption.IGNORE_CASE)
        val thisMonth = java.time.YearMonth.now(settings.current().regional.zoneId).toString()
        for (b in plan.budgets) {
            val catId = when (val t = b.target) {
                is ImportTarget.Existing -> t.categoryId
                is ImportTarget.New -> createdCats[t.name.lowercase()] ?: run {
                    newCats++
                    db.categories().insert(CategoryEntity(0, t.name, null, "more_horiz", palette[newCats % palette.size], false, false, false, 1000, null))
                        .also { createdCats[t.name.lowercase()] = it }
                }
            }
            val id = upsert(catId, b.name, b.amount)
            // Lines marked "(reserve)" become reserve budgets: unused money carries over to next month.
            if (b.sourceRows.any { reserveWord.containsMatchIn(it) } && settings.get("budget.reserve.$id") == null) settings.put("budget.reserve.$id", thisMonth)
        }
        if (includeOverall && plan.total.signum() > 0) upsert(null, overallName, plan.total)
        ImportResult(created, updated, newCats)
    }
}

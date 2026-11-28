package am.myfinance.data

import am.myfinance.data.db.BudgetPeriod
import am.myfinance.data.importer.BudgetImportPlanner
import am.myfinance.data.importer.BudgetImporter
import am.myfinance.data.importer.BudgetSheetReader
import am.myfinance.data.importer.ImportTarget
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Synthetic family budget (invented numbers) laid out like a typical spreadsheet (income on top, header row, formulas cached). */
@RunWith(RobolectricTestRunner::class)
class BudgetImportTest {
    private val lines = listOf(
        "Продукты" to 100000, "Коммунальные: газ, свет, интернет" to 30000, "Машина: топливо" to 25000,
        "Машина: ТО и страховка" to 10000, "Дом: хозяйство" to 12000, "Бытовая химия" to 8000,
        "Здоровье и аптека" to 16000, "Кредит А" to 15000, "Кредит Б" to 20000,
        "Кредитная линия: проценты" to 9000, "Ребёнок: питание" to 30000, "Ребёнок: одежда и врачи" to 10000,
        "Одежда" to 14000, "Кафе, отдых, развлечения" to 20000, "Подарки" to 9000,
        "Карманные деньги" to 6000, "Непредвиденные расходы" to 11000,
        "Остаётся на карте → гасит кредит" to 55000, "Накопления (отпуск)" to 0,
    )

    private fun xlsx(): ByteArray {
        val strings = mutableListOf("Доход в месяц (чистыми)", "Категория", "План, AMD", "Факт, AMD", "Группа") + lines.map { it.first }
        fun s(x: String) = strings.indexOf(x)
        val rows = StringBuilder()
        rows.append("""<row r="1"><c r="A1" t="s"><v>${s("Доход в месяц (чистыми)")}</v></c><c r="B1"><v>400000</v></c></row>""")
        rows.append("""<row r="6"><c r="A6" t="s"><v>1</v></c><c r="B6" t="s"><v>2</v></c><c r="C6" t="s"><v>3</v></c><c r="E6" t="s"><v>4</v></c></row>""")
        lines.forEachIndexed { i, (n, v) ->
            val r = 7 + i
            // The "left on the card" line is a formula: only its cached value is read.
            val b = if (n.startsWith("Остаётся")) """<c r="B$r"><f>B1-SUM(B7:B23)</f><v>$v</v></c>""" else """<c r="B$r"><v>$v</v></c>"""
            rows.append("""<row r="$r"><c r="A$r" t="s"><v>${s(n)}</v></c>$b</row>""")
        }
        val sst = strings.joinToString("") { "<si><t>${it.replace("&", "&amp;")}</t></si>" }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("xl/sharedStrings.xml")); z.write("""<?xml version="1.0" encoding="UTF-8"?><sst>$sst</sst>""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml")); z.write("""<?xml version="1.0" encoding="UTF-8"?><worksheet><sheetData>$rows</sheetData></worksheet>""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("xl/worksheets/sheet2.xml")); z.write("""<?xml version="1.0"?><worksheet><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Долги</t></is></c></row></sheetData></worksheet>""".toByteArray()); z.closeEntry()
        }
        return out.toByteArray()
    }

    @Test fun `reads xlsx with income, header and cached formula values`() {
        val sheet = BudgetSheetReader.read(xlsx())
        assertThat(sheet.income).isEquivalentAccordingToCompareTo(BigDecimal(400000))
        assertThat(sheet.rows).hasSize(lines.size)
        assertThat(sheet.rows.first { it.name.startsWith("Остаётся") }.amount).isEquivalentAccordingToCompareTo(BigDecimal(55000))
    }

    @Test fun `maps, merges, splits and skips lines and re-import updates`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        val importer = BudgetImporter(e.db, e.settings)
        val plan = importer.plan(xlsx())
        fun key(t: ImportTarget) = (t as? ImportTarget.Existing)?.systemKey ?: "new:" + (t as ImportTarget.New).name
        val byKey = plan.budgets.associate { key(it.target) to it.amount.toInt() }
        assertThat(byKey["groceries"]).isEqualTo(100000)
        assertThat(byKey["utilities"]).isEqualTo(30000)
        assertThat(byKey["fuel"]).isEqualTo(25000)
        assertThat(byKey["car_maintenance"]).isEqualTo(10000)
        assertThat(byKey["home"]).isEqualTo(12000)
        assertThat(byKey["loans_financial"]).isEqualTo(44000)
        assertThat(byKey["children"]).isEqualTo(40000)
        assertThat(byKey["clothing"]).isEqualTo(14000)
        assertThat(byKey["healthcare"]).isEqualTo(8000)
        assertThat(byKey["pharmacy"]).isEqualTo(8000)
        assertThat(byKey["restaurants"]).isEqualTo(10000)
        assertThat(byKey["entertainment"]).isEqualTo(10000)
        assertThat(byKey["other"]).isEqualTo(11000)
        assertThat(byKey["new:Бытовая химия"]).isEqualTo(8000)
        assertThat(byKey["new:Подарки"]).isEqualTo(9000)
        assertThat(byKey["new:Карманные деньги"]).isEqualTo(6000)
        assertThat(plan.rows.filter { it.skipReason != null }.map { it.row.name }).containsExactly("Остаётся на карте → гасит кредит", "Накопления (отпуск)")
        assertThat(plan.total).isEquivalentAccordingToCompareTo(BigDecimal(345000))

        val r1 = importer.apply(plan, includeOverall = true, overallName = "Все расходы")
        assertThat(r1.created).isEqualTo(17); assertThat(r1.newCategories).isEqualTo(3)
        // Re-importing updates the same budgets and reuses the categories created the first time.
        val r2 = importer.apply(importer.plan(xlsx()), includeOverall = true, overallName = "Все расходы")
        assertThat(r2.created).isEqualTo(0); assertThat(r2.updated).isEqualTo(17); assertThat(r2.newCategories).isEqualTo(0)
        val all = e.db.budgets().all()
        assertThat(all).hasSize(17)
        assertThat(all.all { it.period == BudgetPeriod.MONTHLY && it.currency == "AMD" }).isTrue()
        assertThat(all.first { it.categoryId == null }.limitMinor).isEqualTo(34500000L)
    }

    @Test fun `english lines map like russian ones`() {
        val csv = "Category,Plan\nCar: service & insurance,10000\nBaby: clothes and doctors,5000\nCafes & entertainment,8000\nLeft on the card - pays down the credit line,9000\nCleaning supplies,3000\n"
        val p = BudgetImportPlanner.plan(BudgetSheetReader.read(csv.toByteArray()), defaults())
        fun keys(name: String) = p.rows.first { it.row.name.startsWith(name) }.let { r -> r.skipReason ?: r.targets.joinToString { (it as? ImportTarget.Existing)?.systemKey ?: "new" } }
        assertThat(keys("Car")).isEqualTo("car_maintenance")
        assertThat(keys("Baby")).isEqualTo("children")
        assertThat(keys("Cafes")).isEqualTo("restaurants, entertainment")
        assertThat(keys("Left")).isEqualTo("savings")
        assertThat(keys("Cleaning")).isEqualTo("new")
    }

    private fun defaults() = am.myfinance.categorization.DefaultCategories.ALL.mapIndexed { i, c ->
        am.myfinance.data.db.CategoryEntity(i + 1L, c.name, c.key, c.icon, c.color, c.essential, true, false, i, null)
    }

    @Test fun `csv with semicolons and spaced numbers`() {
        val s = BudgetSheetReader.read("Category;Plan\nGroceries;\"120 000\"\nFuel;30,000\n".toByteArray())
        assertThat(s.rows.map { it.amount.toInt() }).containsExactly(120000, 30000).inOrder()
        val p = BudgetImportPlanner.plan(s, emptyList())
        assertThat(p.budgets).hasSize(2)
    }
}

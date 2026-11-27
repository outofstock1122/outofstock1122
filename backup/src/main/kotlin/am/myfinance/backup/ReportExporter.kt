package am.myfinance.backup

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.time.RegionalSettings
import am.myfinance.data.db.TransactionRow
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** CSV and XLSX (Office Open XML, written directly — no heavy libraries) exports of filtered transactions. */
object ReportExporter {
    private val headers = listOf("Date", "Time", "Merchant", "Category", "Amount", "Currency", "Amount (primary)", "Type", "Status", "Card", "Counted as", "Notes")

    private fun row(t: TransactionRow, rs: RegionalSettings): List<Any?> = listOf(
        rs.formatDate(t.occurredAt), rs.formatTime(t.occurredAt), t.merchantDisplay ?: t.merchantRaw, t.categoryName ?: "Uncategorized",
        Money(t.amountMinor, CurrencyCode.of(t.currency)).decimal, t.currency,
        t.primaryAmountMinor?.let { Money(it, rs.primaryCurrency).decimal }, t.type, t.status,
        listOfNotNull(t.cardName, t.cardSuffix?.let { "•$it" }).joinToString(" "), if (t.excluded) "EXCLUDED" else t.accountingKind, t.notes,
    )

    fun csv(rows: List<TransactionRow>, rs: RegionalSettings, out: OutputStream) {
        val w = out.bufferedWriter(Charsets.UTF_8)
        w.write("﻿") // BOM so Excel opens UTF-8 (Armenian/Russian) correctly
        w.write(headers.joinToString(",") { esc(it) }); w.write("\r\n")
        rows.forEach { r -> w.write(row(r, rs).joinToString(",") { esc(it?.let { v -> if (v is java.math.BigDecimal) v.toPlainString() else v.toString() } ?: "") }); w.write("\r\n") }
        w.flush()
    }

    private fun esc(s: String): String {
        val safe = if (s.isNotEmpty() && s[0] in "=+-@" && s.toBigDecimalOrNull() == null) "'$s" else s // CSV injection guard
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    fun xlsx(rows: List<TransactionRow>, rs: RegionalSettings, out: OutputStream, summary: List<Pair<String, String>> = emptyList()) {
        ZipOutputStream(out).use { z ->
            fun put(name: String, content: String) { z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Transactions" sheetId="1" r:id="rId1"/><sheet name="Summary" sheetId="2" r:id="rId2"/></sheets></workbook>""")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            put("xl/styles.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="1"><numFmt numFmtId="164" formatCode="#,##0.00"/></numFmts><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="3"><xf/><xf fontId="1" applyFont="1"/><xf numFmtId="164" applyNumberFormat="1"/></cellXfs></styleSheet>""")
            put("xl/worksheets/sheet1.xml", sheet(listOf(headers) + rows.map { row(it, rs) }))
            put("xl/worksheets/sheet2.xml", sheet(listOf(listOf("Metric", "Value")) + summary.map { listOf(it.first, it.second) }))
        }
    }

    private fun sheet(data: List<List<Any?>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        data.forEachIndexed { r, cells ->
            append("<row r=\"${r + 1}\">")
            cells.forEachIndexed { c, v ->
                val ref = col(c) + (r + 1)
                when {
                    v == null -> Unit
                    v is java.math.BigDecimal -> append("<c r=\"$ref\" s=\"2\"><v>${v.toPlainString()}</v></c>")
                    else -> append("<c r=\"$ref\" t=\"inlineStr\"${if (r == 0) " s=\"1\"" else ""}><is><t xml:space=\"preserve\">${xml(v.toString())}</t></is></c>")
                }
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun col(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val m = (n - 1) % 26; sb.insert(0, ('A' + m)); n = (n - 1) / 26 }; return sb.toString() }
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").filter { it == '\t' || it == '\n' || it >= ' ' }
}

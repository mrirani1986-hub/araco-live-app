package com.khazna.app.report

import com.khazna.app.domain.Currency
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Minimal, dependency-free Office Open XML writer. One worksheet per report, right-to-left when
 * Arabic, amounts written as real numeric cells (exact decimal text, never via Double) with
 * number formats "#,##0.00" (USD) and "#,##0" (LBP).
 */
object Xlsx {
    // style ids (see styles())
    private const val S_TEXT = 0; private const val S_USD = 1; private const val S_LBP = 2; private const val S_HEAD = 3
    private const val S_USD_B = 4; private const val S_LBP_B = 5; private const val S_BOLD = 6; private const val S_TITLE = 7

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\t' || it == '\n' || it == '\r' || it >= ' ' }

    private fun colName(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val r = (n - 1) % 26; sb.insert(0, ('A' + r)); n = (n - 1) / 26 }; return sb.toString() }

    fun write(r: Report, out: File, rtl: Boolean): File {
        val rows = mutableListOf<List<Pair<Cell, Int>>>() // cell + style
        fun textRow(s: String, style: Int = S_TEXT) { rows += listOf(Cell.T(s) to style) }
        textRow(r.title, S_TITLE)
        if (r.filters.isNotBlank()) textRow(r.filters)
        rows += emptyList<Pair<Cell, Int>>()
        r.summary.forEach { sl -> rows += listOf<Pair<Cell, Int>>(Cell.T(sl.label) to (if (sl.bold) S_BOLD else S_TEXT)) + sl.cells.map { it to styleOf(it, sl.bold) } }
        if (r.summary.isNotEmpty()) rows += emptyList<Pair<Cell, Int>>()
        var maxCols = 2
        r.tables.forEach { t ->
            maxCols = maxOf(maxCols, t.cols.size)
            t.title?.let { textRow(it, S_BOLD) }
            rows += t.cols.map { Cell.T(it.title) to S_HEAD }
            t.rows.forEach { row -> rows += row.map { it to styleOf(it, false) } }
            t.total?.let { tot -> rows += tot.map { it to styleOf(it, true) } }
            rows += emptyList<Pair<Cell, Int>>()
        }
        r.notes.forEach { textRow(it) }

        val sheet = StringBuilder()
        sheet.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sheet.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sheet.append("""<sheetViews><sheetView workbookViewId="0"${if (rtl) " rightToLeft=\"1\"" else ""}/></sheetViews>""")
        sheet.append("<cols>")
        for (i in 0 until maxCols) sheet.append("""<col min="${i + 1}" max="${i + 1}" width="${if (i == 0) 30 else 20}" customWidth="1"/>""")
        sheet.append("</cols><sheetData>")
        rows.forEachIndexed { ri, row ->
            sheet.append("""<row r="${ri + 1}">""")
            row.forEachIndexed { ci, (cell, style) ->
                val ref = colName(ci) + (ri + 1)
                when (cell) {
                    is Cell.N -> sheet.append("""<c r="$ref" s="$style"><v>${cell.excelValue()}</v></c>""")
                    is Cell.T -> if (cell.text.isNotEmpty()) sheet.append("""<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">${esc(cell.text)}</t></is></c>""")
                    Cell.E -> {}
                }
            }
            sheet.append("</row>")
        }
        sheet.append("</sheetData></worksheet>")

        ZipOutputStream(FileOutputStream(out)).use { z ->
            fun put(name: String, body: String) { z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><bookViews><workbookView/></bookViews><sheets><sheet name="${esc(sheetName(r.title))}" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            put("xl/styles.xml", styles())
            put("xl/worksheets/sheet1.xml", sheet.toString())
        }
        return out
    }

    private fun sheetName(title: String) = title.replace(Regex("[\\\\/?*\\[\\]:]"), " ").take(31).ifBlank { "Report" }

    private fun styleOf(c: Cell, bold: Boolean): Int = when (c) {
        is Cell.N -> if (c.currency == Currency.USD) (if (bold || c.bold) S_USD_B else S_USD) else (if (bold || c.bold) S_LBP_B else S_LBP)
        is Cell.T -> if (bold || c.bold) S_BOLD else S_TEXT
        Cell.E -> S_TEXT
    }

    private fun styles() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="2"><numFmt numFmtId="164" formatCode="#,##0.00"/><numFmt numFmtId="165" formatCode="#,##0"/></numFmts><fonts count="3"><font><sz val="11"/><name val="Arial"/></font><font><b/><sz val="11"/><name val="Arial"/></font><font><b/><sz val="14"/><name val="Arial"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFDBE8EC"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="8"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/><xf numFmtId="164" fontId="1" fillId="2" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1"/><xf numFmtId="165" fontId="1" fillId="2" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/><xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""
}

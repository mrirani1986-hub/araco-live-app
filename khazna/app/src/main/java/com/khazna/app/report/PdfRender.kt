package com.khazna.app.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.khazna.app.data.AppSettings
import com.khazna.app.ui.Fmt
import com.khazna.app.ui.Lang
import java.io.File
import java.io.FileOutputStream

/** Where pages go: a PdfDocument, or bitmaps (for image sharing and previews). */
interface PageSink {
    fun begin(): Canvas
    fun end()
}

class PdfSink(private val w: Int, private val h: Int) : PageSink {
    val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var n = 0
    override fun begin(): Canvas { n++; page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create()); return page!!.canvas }
    override fun end() { page?.let { doc.finishPage(it) }; page = null }
    fun writeTo(f: File) { FileOutputStream(f).use { doc.writeTo(it) }; doc.close() }
}

class BitmapSink(private val w: Int, private val h: Int, private val scale: Float) : PageSink {
    val pages = mutableListOf<Bitmap>()
    override fun begin(): Canvas {
        val b = Bitmap.createBitmap((w * scale).toInt(), (h * scale).toInt(), Bitmap.Config.ARGB_8888)
        pages += b
        return Canvas(b).apply { drawColor(Color.WHITE); scale(scale, scale) }
    }
    override fun end() {}
}

/** Shared drawing helpers: every string goes through StaticLayout so Arabic letters join and run right-to-left. */
private val PHONE = Regex("""\+\d[\d ]{5,}\d""")

class Ink(ctx: Context) {
    val regular: Typeface = ResourcesCompat.getFont(ctx, com.khazna.app.R.font.plex_arabic_400) ?: Typeface.DEFAULT
    val bold: Typeface = ResourcesCompat.getFont(ctx, com.khazna.app.R.font.plex_arabic_600) ?: Typeface.DEFAULT_BOLD
    val rtl = Lang.isAr

    fun paint(size: Float, bold: Boolean = false, color: Int = Color.BLACK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; typeface = if (bold) this@Ink.bold else regular; this.color = color
    }

    /** [number] = left-to-right amount aligned to the cell's end. [center] centres the text. */
    fun layout(text: String, p: TextPaint, width: Int, number: Boolean = false, center: Boolean = false, opposite: Boolean = false): StaticLayout {
        val dir = when {
            number -> TextDirectionHeuristics.LTR
            rtl -> TextDirectionHeuristics.FIRSTSTRONG_RTL
            else -> TextDirectionHeuristics.FIRSTSTRONG_LTR
        }
        val align = when {
            center -> Layout.Alignment.ALIGN_CENTER
            number -> if (rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
            opposite -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val t = if (number) text else isolateNumbers(text)
        return StaticLayout.Builder.obtain(t, 0, t.length, p, maxOf(1, width))
            .setAlignment(align).setTextDirection(dir).setIncludePad(false).setLineSpacing(0f, 1.05f).build()
    }

    /** Keeps phone numbers like "+961 1 234 567" in their written order inside Arabic text. */
    private fun isolateNumbers(s: String) = PHONE.replace(s) { "\u2066${it.value}\u2069" }

    fun draw(c: Canvas, l: StaticLayout, x: Float, y: Float) { c.save(); c.translate(x, y); l.draw(c); c.restore() }

    fun logo(ctx: Context, s: AppSettings): Bitmap? = s.logoPath?.let { File(ctx.filesDir, it) }?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
}

/**
 * Draws a [Report] on A4 pages (595×842 pt): letterhead with company name, logo and phone,
 * the summary block, tables with repeated headers on each page, notes and signature lines.
 */
class ReportPdf(private val ctx: Context, private val r: Report, private val settings: AppSettings) {
    private val W = 595; private val H = 842; private val M = 36f
    private val ink = Ink(ctx)
    private val cw = W - 2 * M
    private val gray = Color.rgb(90, 99, 105)
    private val petrol = Color.rgb(11, 74, 90)
    private val line = Paint().apply { color = Color.rgb(205, 212, 216); strokeWidth = 0.7f }
    private val shade = Paint().apply { color = Color.rgb(238, 242, 244) }
    private val headBg = Paint().apply { color = Color.rgb(219, 232, 236) }

    private lateinit var sink: PageSink
    private lateinit var c: Canvas
    private var y = 0f
    private var pageNo = 0

    fun render(into: PageSink) {
        sink = into
        newPage()
        if (r.summary.isNotEmpty()) summary()
        r.balanced?.let { ok ->
            val p = ink.paint(10f, true, if (ok) Color.rgb(27, 122, 67) else Color.rgb(180, 35, 24))
            text(if (ok) Lang.t("✓ المعادلة متوازنة", "✓ The equation balances") else Lang.t("✗ المعادلة غير متوازنة — راجع الحركات", "✗ Does not balance — check movements"), p)
            y += 6f
        }
        r.tables.forEach { table(it) }
        if (r.notes.isNotEmpty()) { y += 6f; r.notes.forEach { text("• $it", ink.paint(8.5f, color = gray)) } }
        if (r.signatures) signatures()
        footer()
        sink.end()
    }

    private fun xFor(left: Float, width: Float) = if (ink.rtl) M + cw - (left - M) - width else left

    private fun newPage() {
        if (pageNo > 0) { footer(); sink.end() }
        pageNo++
        c = sink.begin()
        y = M
        // letterhead
        val logo = ink.logo(ctx, settings)
        val logoW = if (logo != null) 54f else 0f
        if (logo != null) {
            val h = 54f * logo.height / logo.width.coerceAtLeast(1)
            c.drawBitmap(logo, null, RectF(xFor(M, logoW), y, xFor(M, logoW) + logoW, y + minOf(h, 54f)), null)
        }
        val textW = (cw - logoW - 8).toInt()
        val nameL = ink.layout(settings.companyName.ifBlank { Lang.t("الخزنة", "Khazna") }, ink.paint(15f, true, petrol), textW, opposite = false)
        val tx = if (ink.rtl) M else M + logoW + 8
        ink.draw(c, nameL, if (ink.rtl) M + 0f else tx, y)
        var hy = y + nameL.height
        if (settings.companyPhone.isNotBlank()) {
            val pl = ink.layout(settings.companyPhone, ink.paint(9f, color = gray), textW)
            ink.draw(c, pl, if (ink.rtl) M else tx, hy); hy += pl.height
        }
        y = maxOf(hy, y + if (logo != null) 54f else 0f) + 8
        c.drawRect(M, y, W - M, y + 2f, Paint().apply { color = petrol })
        y += 10
        val tl = ink.layout(r.title, ink.paint(14f, true), cw.toInt())
        ink.draw(c, tl, M, y); y += tl.height + 2
        val sub = listOf(r.filters, Lang.t("أُنشئ في ", "Generated ") + Fmt.dateTime(System.currentTimeMillis())).filter { it.isNotBlank() }.joinToString("  ·  ")
        val sl = ink.layout(sub, ink.paint(8.5f, color = gray), cw.toInt())
        ink.draw(c, sl, M, y); y += sl.height + 10
    }

    private fun footer() {
        val p = ink.paint(8f, color = gray)
        val l = ink.layout(Lang.t("صفحة $pageNo", "Page $pageNo") + "  ·  " + Lang.t("الخزنة", "Khazna"), p, cw.toInt(), center = true)
        ink.draw(c, l, M, H - M + 8)
    }

    private fun ensure(h: Float): Boolean { if (y + h > H - M - 10) { newPage(); return true }; return false }

    private fun text(s: String, p: TextPaint) {
        val l = ink.layout(s, p, cw.toInt()); ensure(l.height.toFloat()); ink.draw(c, l, M, y); y += l.height + 3
    }

    private fun summary() {
        r.summary.forEach { sl ->
            val p = ink.paint(10f, sl.bold)
            val valW = if (sl.cells.isEmpty()) 0f else cw * 0.5f
            val lab = ink.layout(sl.label, p, (cw - valW).toInt())
            val vals = sl.cells.map { it.display() }.joinToString("     ")
            val vl = if (sl.cells.isEmpty()) null else ink.layout(vals, ink.paint(10f, sl.bold || sl.cells.any { (it as? Cell.N)?.bold == true }), valW.toInt(), number = true)
            val h = maxOf(lab.height, vl?.height ?: 0).toFloat() + 6
            ensure(h)
            ink.draw(c, lab, xFor(M, cw - valW), y + 3)
            if (vl != null) ink.draw(c, vl, xFor(M + cw - valW, valW), y + 3)
            c.drawLine(M, y + h, W - M, y + h, line)
            y += h
        }
        y += 10
    }

    private fun table(t: Table) {
        val total = t.cols.sumOf { it.weight.toDouble() }.toFloat()
        val widths = t.cols.map { cw * it.weight / total }
        val lefts = widths.runningFold(M) { a, w -> a + w }.dropLast(1)
        val pad = 4f
        val body = ink.paint(8.5f)
        val bold = ink.paint(8.5f, true)
        fun cellLayouts(cells: List<Cell>, head: Boolean): List<StaticLayout> = cells.mapIndexed { i, cell ->
            val w = (widths.getOrElse(i) { 40f } - 2 * pad).toInt()
            val num = cell is Cell.N
            val p = when { head -> ink.paint(8.5f, true, petrol); cell is Cell.T && cell.bold -> bold; cell is Cell.N && cell.bold -> bold; else -> body }
            ink.layout(cell.display(), p, w, number = num, opposite = head && t.cols.getOrNull(i)?.numeric == true)
        }
        fun drawRow(ls: List<StaticLayout>, bg: Paint?, topBorder: Boolean = false) {
            val h = (ls.maxOfOrNull { it.height } ?: 10).toFloat() + 2 * pad
            if (bg != null) c.drawRect(M, y, W - M, y + h, bg)
            ls.forEachIndexed { i, l -> ink.draw(c, l, xFor(lefts[i], widths[i]) + pad, y + pad) }
            if (topBorder) c.drawRect(M, y, W - M, y + 1.2f, Paint().apply { color = petrol })
            c.drawLine(M, y + h, W - M, y + h, line)
            y += h
        }
        val header = cellLayouts(t.cols.map { Cell.T(it.title) }, true)
        val headH = (header.maxOfOrNull { it.height } ?: 10) + 2 * pad
        ensure(headH + 40f + if (t.title != null) 18f else 0f)
        if (t.title != null) { val tl = ink.layout(t.title, ink.paint(10.5f, true), cw.toInt()); ink.draw(c, tl, M, y); y += tl.height + 4 }
        drawRow(header, headBg)
        if (t.rows.isEmpty()) {
            text(Lang.t("لا توجد بيانات لهذه الفترة.", "No data for this period."), ink.paint(8.5f, color = gray))
        }
        t.rows.forEachIndexed { idx, row ->
            val ls = cellLayouts(row, false)
            val h = (ls.maxOfOrNull { it.height } ?: 10) + 2 * pad
            if (ensure(h)) drawRow(header, headBg)
            drawRow(ls, if (idx % 2 == 1) shade else null)
        }
        t.total?.let { tot ->
            val ls = cellLayouts(tot, false)
            ensure((ls.maxOfOrNull { it.height } ?: 10) + 2 * pad)
            drawRow(ls, headBg, topBorder = true)
        }
        y += 14
    }

    private fun signatures() {
        ensure(80f)
        y = maxOf(y + 20, y)
        val half = cw / 2 - 20
        val p = ink.paint(9.5f)
        listOf(Lang.t("توقيع أمين الصندوق", "Cashier signature"), Lang.t("توقيع المدير", "Manager signature")).forEachIndexed { i, label ->
            val left = M + i * (half + 40)
            val x = xFor(left, half)
            c.drawLine(x, y + 40, x + half, y + 40, Paint().apply { color = Color.DKGRAY; strokeWidth = 0.8f })
            ink.draw(c, ink.layout(label, p, half.toInt(), center = true), x, y + 44)
        }
        y += 70
    }

    companion object {
        fun pdf(ctx: Context, r: Report, s: AppSettings, out: File): File {
            val sink = PdfSink(595, 842)
            ReportPdf(ctx, r, s).render(sink)
            sink.writeTo(out)
            return out
        }

        fun bitmaps(ctx: Context, r: Report, s: AppSettings, scale: Float = 2f): List<Bitmap> {
            val sink = BitmapSink(595, 842, scale)
            ReportPdf(ctx, r, s).render(sink)
            return sink.pages
        }
    }
}

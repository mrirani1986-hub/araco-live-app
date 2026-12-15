package com.khazna.app.report

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.khazna.app.data.AppSettings
import com.khazna.app.data.PartyType
import com.khazna.app.data.VoucherEntity
import com.khazna.app.data.VoucherStatus
import com.khazna.app.data.VoucherType
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import com.khazna.app.ui.Fmt
import com.khazna.app.ui.Lang
import com.khazna.app.ui.Snapshot
import com.khazna.app.ui.components.Photos
import com.khazna.app.ui.displayName
import com.khazna.app.ui.label
import com.khazna.app.ui.screens.voucherParty
import java.io.File
import java.io.FileOutputStream

/** Share helper: files go to cache/share and leave through FileProvider (no network). */
object Share {
    fun dir(c: Context) = File(c.cacheDir, "share").apply { mkdirs() }
    fun file(c: Context, f: File, mime: String) {
        val uri = Photos.uri(c, f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        c.startActivity(Intent.createChooser(i, Lang.t("مشاركة", "Share")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9\\-_.]"), "_")
}

/** A clean single-page voucher (A5, 420×595 pt) for PDF or a PNG image to send on WhatsApp. */
object VoucherPrint {
    private const val W = 420
    private const val H = 595

    fun pdf(ctx: Context, v: VoucherEntity, s: Snapshot): File {
        val sink = PdfSink(W, H)
        draw(ctx, sink.begin(), v, s); sink.end()
        return File(Share.dir(ctx), Share.safeName(v.number) + ".pdf").also { sink.writeTo(it) }
    }

    fun bitmap(ctx: Context, v: VoucherEntity, s: Snapshot, scale: Float = 1080f / W): Bitmap {
        val sink = BitmapSink(W, H, scale)
        draw(ctx, sink.begin(), v, s)
        return sink.pages.first()
    }

    fun png(ctx: Context, v: VoucherEntity, s: Snapshot): File {
        val f = File(Share.dir(ctx), Share.safeName(v.number) + ".png")
        FileOutputStream(f).use { bitmap(ctx, v, s).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    /** Customer balance right after this voucher (sum of entries up to and including it). */
    private fun customerBalanceAfter(v: VoucherEntity, s: Snapshot, c: Currency): Long =
        s.parties.filter { it.partyType == PartyType.CUSTOMER && it.customerId == v.customerId && it.currency == c && it.voucherId <= v.id }.sumOf { it.amount }

    fun draw(ctx: Context, c: Canvas, v: VoucherEntity, s: Snapshot) {
        val ink = Ink(ctx)
        val st: AppSettings = s.settings
        val m = 28f
        val cw = W - 2 * m
        val petrol = Color.rgb(11, 74, 90)
        val gray = Color.rgb(90, 99, 105)
        c.drawColor(Color.WHITE)
        c.drawRect(0f, 0f, W.toFloat(), 6f, Paint().apply { color = petrol })
        var y = m
        val logo = ink.logo(ctx, st)
        if (logo != null) {
            val x = if (ink.rtl) W - m - 44f else m
            c.drawBitmap(logo, null, RectF(x, y, x + 44f, y + 44f * logo.height / logo.width.coerceAtLeast(1)), null)
        }
        val tw = (cw - if (logo != null) 52 else 0).toInt()
        val nx = if (ink.rtl) m else m + if (logo != null) 52 else 0
        val name = ink.layout(st.companyName.ifBlank { Lang.t("الخزنة", "Khazna") }, ink.paint(14f, true, petrol), tw)
        ink.draw(c, name, nx, y); var hy = y + name.height
        if (st.companyPhone.isNotBlank()) { val p = ink.layout(st.companyPhone, ink.paint(8.5f, color = gray), tw); ink.draw(c, p, nx, hy); hy += p.height }
        y = maxOf(hy, y + if (logo != null) 44f else 0f) + 14

        // title + number
        val title = ink.layout(v.type.label(), ink.paint(18f, true), cw.toInt(), center = true)
        ink.draw(c, title, m, y); y += title.height + 2
        val num = ink.layout("${v.number}   ·   ${Fmt.dateTime(v.createdAt)}", ink.paint(9f, color = gray), cw.toInt(), center = true)
        ink.draw(c, num, m, y); y += num.height + 14

        // amount box
        val boxH = 64f
        c.drawRoundRect(RectF(m, y, W - m, y + boxH), 10f, 10f, Paint().apply { color = Color.rgb(230, 240, 243) })
        val amt = ink.layout(Money.format(v.amount, v.currency, Lang.isAr), ink.paint(24f, true, petrol), cw.toInt(), center = true)
        ink.draw(c, amt, m, y + (boxH - amt.height) / 2); y += boxH + 14

        val rows = mutableListOf<Pair<String, String>>()
        when (v.type) {
            VoucherType.RECEIPT -> rows += Lang.t("استلمنا من", "Received from") to (voucherParty(v, s) ?: "")
            VoucherType.PAYMENT, VoucherType.BANK_DEPOSIT, VoucherType.HANDOVER -> rows += Lang.t("دُفع إلى", "Paid to") to (v.payee ?: s.category(v.categoryId)?.name ?: "")
            VoucherType.ADVANCE, VoucherType.FLOAT_ISSUE, VoucherType.SALARY, VoucherType.ADVANCE_REPAY, VoucherType.ADVANCE_DEDUCT, VoucherType.FLOAT_SETTLE ->
                rows += Lang.t("الموظف", "Employee") to (s.employee(v.employeeId)?.name ?: "")
            else -> voucherParty(v, s)?.let { rows += Lang.t("الطرف", "Party") to it }
        }
        s.category(v.categoryId)?.let { rows += Lang.t("الفئة", "Category") to it.name }
        s.box(v.boxId)?.let { rows += Lang.t("الصندوق", "Box") to it.displayName() }
        s.box(v.toBoxId)?.let { rows += Lang.t("إلى صندوق", "To box") to it.displayName() }
        if (v.amount2 != null && v.currency2 != null && v.amount2 != 0L) rows += when (v.type) {
            VoucherType.RECEIPT -> Lang.t("قُيِّد على الحساب", "Credited to account")
            VoucherType.EXCHANGE -> Lang.t("المبلغ المستلم", "Received")
            VoucherType.SALARY -> Lang.t("خصم من السلفة", "Advance deducted")
            VoucherType.FLOAT_SETTLE -> Lang.t("مُعاد / فرق", "Returned / extra")
            else -> Lang.t("مبلغ ثانٍ", "Second amount")
        } to Money.format(v.amount2, v.currency2, Lang.isAr)
        if (v.currency2 != null && v.currency2 != v.currency || v.type == VoucherType.EXCHANGE)
            rows += Lang.t("سعر الصرف", "Rate") to "${Money.number(v.rate, Currency.LBP)} ${Lang.t("ل.ل للدولار", "LBP per USD")}"
        v.invoiceRef?.let { rows += Lang.t("رقم الفاتورة", "Invoice") to it }
        v.description?.let { rows += Lang.t("البيان", "Description") to it }
        if (v.customerId != null && v.type in listOf(VoucherType.RECEIPT, VoucherType.CUSTOMER_DUE)) {
            val parts = Currency.entries.map { it to customerBalanceAfter(v, s, it) }.filter { it.second != 0L || it.first == Currency.USD }
            rows += Lang.t("رصيد الزبون بعد السند", "Customer balance after") to parts.joinToString("  ·  ") { Money.format(it.second, it.first, Lang.isAr) }
        }
        v.voidReason?.let { rows += Lang.t("سبب الإلغاء", "Void reason") to it }

        val labelW = cw * 0.36f
        val line = Paint().apply { color = Color.rgb(215, 221, 224); strokeWidth = 0.6f }
        rows.forEach { (k, value) ->
            val kl = ink.layout(k, ink.paint(9.5f, color = gray), labelW.toInt())
            val isNum = value.firstOrNull()?.let { it.isDigit() || it == '$' || it == '−' } == true
            val vl = ink.layout(value, ink.paint(10.5f, true), (cw - labelW).toInt(), number = false)
            val h = maxOf(kl.height, vl.height) + 10f
            val kx = if (ink.rtl) W - m - labelW else m
            val vx = if (ink.rtl) m else m + labelW
            ink.draw(c, kl, kx, y + 5); ink.draw(c, vl, vx, y + 5)
            c.drawLine(m, y + h, W - m, y + h, line)
            y += h
            if (isNum) Unit
        }

        if (v.status == VoucherStatus.VOIDED || v.type == VoucherType.VOID) {
            c.save(); c.rotate(-24f, W / 2f, H / 2f)
            val wm = ink.layout(if (v.type == VoucherType.VOID) Lang.t("سند إلغاء", "VOID ENTRY") else Lang.t("ملغى", "VOIDED"),
                ink.paint(64f, true, Color.argb(60, 180, 35, 24)), W, center = true)
            ink.draw(c, wm, 0f, H / 2f - wm.height / 2f); c.restore()
        }

        // signatures
        val sy = H - m - 56f
        val half = cw / 2 - 16
        listOf(if (v.type == VoucherType.RECEIPT) Lang.t("توقيع الدافع", "Payer") else Lang.t("توقيع المستلم", "Recipient"), Lang.t("أمين الصندوق", "Cashier"))
            .forEachIndexed { i, label ->
                val x = if (ink.rtl) W - m - half - i * (half + 32) else m + i * (half + 32)
                c.drawLine(x, sy + 30, x + half, sy + 30, Paint().apply { color = Color.DKGRAY; strokeWidth = 0.7f })
                ink.draw(c, ink.layout(label, ink.paint(9f, color = gray), half.toInt(), center = true), x, sy + 34)
            }
    }
}

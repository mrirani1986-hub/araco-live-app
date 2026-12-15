package com.khazna.app

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.domain.CashService
import com.khazna.app.report.ReportFilter
import com.khazna.app.report.ReportKind
import com.khazna.app.report.ReportPdf
import com.khazna.app.report.Reports
import com.khazna.app.report.VoucherPrint
import com.khazna.app.report.Xlsx
import com.khazna.app.ui.Lang
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * Builds every report from the scenario data, checks the balancing equation, and writes
 * the PDF pages (as PNG), the PDF file and the Excel file to build/khazna-out for inspection.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "ar")
class ExportTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Asia/Beirut")
    private var now = LocalDateTime.of(2026, 6, 1, 8, 0).atZone(zone).toInstant().toEpochMilli()
    private val out = File(System.getProperty("user.dir"), "build/khazna-out").apply { mkdirs() }

    @Test fun everyReportBalancesAndExports() = runBlocking<Unit> {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))
        Lang.init(ctx)
        val db = Room.inMemoryDatabaseBuilder(ctx, KhaznaDatabase::class.java)
            .setQueryExecutor(Executors.newSingleThreadExecutor()).setTransactionExecutor(Executors.newSingleThreadExecutor()).build()
        val svc = CashService(db, { now.also { now += 60_000 } }, zone)
        runScenario(svc, db)
        val s = loadSnapshot(db, svc)
        val log = db.dao().logFlow().first()
        val mainSession = s.sessions.first { it.boxId == s.mainBox!!.id }

        for (kind in ReportKind.entries) {
            val f = if (kind == ReportKind.DAILY) ReportFilter(sessionId = mainSession.id) else ReportFilter(periodLabel = "كل الفترات")
            val r = Reports.build(kind, f, s, log)
            assertNotEquals("report ${kind.name} has a title", "", r.title)
            if (r.balanced != null) assertTrue("report ${kind.name} balances", r.balanced!!)
            ReportPdf.bitmaps(ctx, r, s.settings, 1.5f).forEachIndexed { i, b ->
                File(out, "report-${kind.name.lowercase()}-p${i + 1}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            Xlsx.write(r, File(out, "report-${kind.name.lowercase()}.xlsx"), rtl = true)
            runCatching { ReportPdf.pdf(ctx, r, s.settings, File(out, "report-${kind.name.lowercase()}.pdf")) }
                .onFailure { println("PDF writer not available off-device: $it") }
        }
        for (v in s.vouchers.take(3) + s.vouchers.filter { it.type.name == "VOID" }) {
            File(out, "voucher-${v.number}.png").outputStream().use { VoucherPrint.bitmap(ctx, v, s, 2f).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals(true, Reports.build(ReportKind.WHERE, ReportFilter(), s).balanced)
        db.close()
    }
}

package com.khazna.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.khazna.app.backup.Backup
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.domain.CashService
import com.khazna.app.domain.Currency.LBP
import com.khazna.app.domain.Currency.USD
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

/** Backup → change data → restore gives back exactly the balances at backup time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BackupTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Asia/Beirut")
    private var now = LocalDateTime.of(2026, 6, 1, 8, 0).atZone(zone).toInstant().toEpochMilli()

    private fun openDb(): Pair<KhaznaDatabase, CashService> {
        val db = Room.databaseBuilder(ctx, KhaznaDatabase::class.java, KhaznaDatabase.NAME)
            .addMigrations(*KhaznaDatabase.MIGRATIONS)
            .setQueryExecutor(Executors.newSingleThreadExecutor())
            .setTransactionExecutor(Executors.newSingleThreadExecutor())
            .build()
        return db to CashService(db, { now.also { now += 60_000 } }, zone)
    }

    private suspend fun fingerprint(db: KhaznaDatabase): List<String> {
        val d = db.dao()
        val out = mutableListOf<String>()
        for (b in d.boxes()) out += "box ${b.name} ${d.boxBalance(b.id, USD)} ${d.boxBalance(b.id, LBP)}"
        for (c in d.customers()) out += "cust ${c.name} ${d.customerBalance(c.id, USD)} ${d.customerBalance(c.id, LBP)}"
        for (e in d.employees()) out += "emp ${e.name} ${d.advanceBalance(e.id, USD)} ${d.advanceBalance(e.id, LBP)}"
        out += "vouchers " + d.vouchers().joinToString { it.number + ":" + it.status }
        return out
    }

    @Test fun backupThenRestoreGivesIdenticalBalances() = runBlocking<Unit> {
        ctx.deleteDatabase(KhaznaDatabase.NAME)
        val photos = File(ctx.filesDir, "photos").apply { mkdirs() }
        val photo = File(photos, "IMG_1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        var (db, svc) = openDb()
        runScenario(svc, db)
        val before = fingerprint(db)

        val file = ByteArrayOutputStream()
        Backup.write(ctx, db, ctx.getDatabasePath(KhaznaDatabase.NAME), "secret-pass", includePhotos = true, out = file)
        val bytes = file.toByteArray()
        assertTrue(Backup.isEncrypted(bytes))

        // wrong password is refused and changes nothing
        try { Backup.open(bytes, "nope"); fail() } catch (_: Backup.WrongPassword) {}
        try { Backup.open("hello world".toByteArray(), null); fail() } catch (_: Backup.BadFile) {}

        // more work happens after the backup
        val main = db.dao().boxes()[0].id
        svc.openSession(main, usd(1045), 27_900_000, null)
        svc.receive("after", main, db.dao().customers()[0].id, usd(999), USD)
        photo.writeBytes(byteArrayOf(9))
        assertTrue(fingerprint(db) != before)

        // restore
        val zip = Backup.open(bytes, "secret-pass")
        val insp = Backup.inspect(zip, File(ctx.cacheDir, "restore"))
        assertEquals(KhaznaDatabase.VERSION, insp.schemaVersion)
        assertEquals("شركة الأمانة للتجارة", insp.company)
        assertEquals(1, insp.photos)
        assertEquals(usd(1045), insp.boxes[0].usd)
        assertEquals(27_900_000L, insp.boxes[0].lbp)
        db.close()
        Backup.install(ctx, insp, ctx.getDatabasePath(KhaznaDatabase.NAME))

        val reopened = openDb(); db = reopened.first
        assertEquals(before, fingerprint(db))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), photo.readBytes())

        // the restored database keeps working and numbering continues without gaps
        reopened.second.openSession(main, usd(1045), 27_900_000, null)
        val v = reopened.second.receive("post-restore", main, db.dao().customers()[0].id, usd(1), USD)
        assertEquals("REC-2026-0004", v.number)
        db.close()
    }
}

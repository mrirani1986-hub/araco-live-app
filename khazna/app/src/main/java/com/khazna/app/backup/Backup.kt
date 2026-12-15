package com.khazna.app.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.khazna.app.data.KhaznaDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup file format (.khz):
 *   "KHZ1" + salt(16) + iv(12) + AES-256-GCM(zip)   — password-encrypted (manual backups)
 *   "KHZ0" + zip                                     — automatic daily backups
 * The zip holds: manifest.txt, khazna.db (checkpointed), photos/..., logo files.
 */
object Backup {
    private const val ENC = "KHZ1"
    private const val PLAIN = "KHZ0"
    private const val ITER = 120_000

    class WrongPassword : Exception("wrong password")
    class BadFile(msg: String) : Exception(msg)

    data class BoxBal(val name: String, val usd: Long, val lbp: Long)
    data class Inspection(
        val dir: File,
        val db: File,
        val createdAt: Long,
        val schemaVersion: Int,
        val vouchers: Int,
        val customers: Int,
        val employees: Int,
        val photos: Int,
        val boxes: List<BoxBal>,
        val lastVoucher: String?,
        val company: String?,
    )

    /** Flushes the WAL so the main database file is complete, then returns it. */
    fun checkpoint(db: KhaznaDatabase) {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    fun zip(ctx: Context, db: KhaznaDatabase, dbFile: File, includePhotos: Boolean, out: OutputStream) {
        checkpoint(db)
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("manifest.txt"))
            z.write("khazna-backup\ncreated=${System.currentTimeMillis()}\nschema=${KhaznaDatabase.VERSION}\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("khazna.db")); dbFile.inputStream().use { it.copyTo(z) }; z.closeEntry()
            if (includePhotos) ctx.filesDir.listFiles()?.forEach { f ->
                if (f.isDirectory && f.name == "photos") f.listFiles()?.forEach { p ->
                    z.putNextEntry(ZipEntry("photos/${p.name}")); p.inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
                if (f.isFile && f.name.startsWith("logo")) { z.putNextEntry(ZipEntry("files/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            }
        }
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, ITER, 256)).encoded
        return SecretKeySpec(raw, "AES")
    }

    /** Writes a complete backup file. A null/blank password writes the plain automatic format. */
    fun write(ctx: Context, db: KhaznaDatabase, dbFile: File, password: String?, includePhotos: Boolean, out: OutputStream) {
        val buf = ByteArrayOutputStream()
        zip(ctx, db, dbFile, includePhotos, buf)
        if (password.isNullOrBlank()) {
            out.write(PLAIN.toByteArray()); out.write(buf.toByteArray())
        } else {
            val rnd = SecureRandom()
            val salt = ByteArray(16).also(rnd::nextBytes)
            val iv = ByteArray(12).also(rnd::nextBytes)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            out.write(ENC.toByteArray()); out.write(salt); out.write(iv); out.write(c.doFinal(buf.toByteArray()))
        }
        out.flush()
    }

    fun isEncrypted(bytes: ByteArray) = bytes.size > 4 && String(bytes, 0, 4) == ENC

    /** Decrypts (if needed) and returns the zip bytes. */
    fun open(bytes: ByteArray, password: String?): ByteArray {
        if (bytes.size < 8) throw BadFile("too small")
        return when (String(bytes, 0, 4)) {
            PLAIN -> bytes.copyOfRange(4, bytes.size)
            ENC -> {
                if (password.isNullOrBlank()) throw WrongPassword()
                val salt = bytes.copyOfRange(4, 20); val iv = bytes.copyOfRange(20, 32)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
                try { c.doFinal(bytes, 32, bytes.size - 32) } catch (e: Exception) { throw WrongPassword() }
            }
            else -> throw BadFile("not a Khazna backup")
        }
    }

    /** Extracts into [dir] and checks the database before anything is replaced. */
    fun inspect(zipBytes: ByteArray, dir: File): Inspection {
        dir.deleteRecursively(); dir.mkdirs()
        var created = 0L
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val target = File(dir, e.name).canonicalFile
                if (!target.path.startsWith(dir.canonicalPath + File.separator)) throw BadFile("bad entry")
                if (e.isDirectory) target.mkdirs() else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { z.copyTo(it) }
                }
                if (e.name == "manifest.txt") created = target.readLines().firstOrNull { it.startsWith("created=") }?.substringAfter('=')?.toLongOrNull() ?: 0L
                e = z.nextEntry
            }
        }
        val dbf = File(dir, "khazna.db")
        if (!dbf.exists()) throw BadFile("no database in file")
        val sql = SQLiteDatabase.openDatabase(dbf.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            sql.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst(); if (c.getString(0) != "ok") throw BadFile("database is damaged") }
            val version = sql.rawQuery("PRAGMA user_version", null).use { it.moveToFirst(); it.getInt(0) }
            if (version > KhaznaDatabase.VERSION) throw BadFile("backup is from a newer app version")
            fun count(t: String) = sql.rawQuery("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); it.getInt(0) }
            val boxes = sql.rawQuery(
                "SELECT b.name, COALESCE(SUM(CASE WHEN m.currency='USD' THEN m.amount END),0), COALESCE(SUM(CASE WHEN m.currency='LBP' THEN m.amount END),0) " +
                    "FROM boxes b LEFT JOIN cash_movements m ON m.boxId = b.id GROUP BY b.id ORDER BY b.sortOrder, b.id", null
            ).use { c -> buildList { while (c.moveToNext()) add(BoxBal(c.getString(0), c.getLong(1), c.getLong(2))) } }
            val last = sql.rawQuery("SELECT number FROM vouchers ORDER BY id DESC LIMIT 1", null).use { if (it.moveToFirst()) it.getString(0) else null }
            val company = sql.rawQuery("SELECT value FROM settings WHERE `key`='company_name'", null).use { if (it.moveToFirst()) it.getString(0) else null }
            return Inspection(dir, dbf, created, version, count("vouchers"), count("customers"), count("employees"),
                File(dir, "photos").listFiles()?.size ?: 0, boxes, last, company)
        } finally { sql.close() }
    }

    /**
     * Replaces the live data with an inspected backup. The caller must have closed Room and
     * made a safety backup first. Photos and logo are replaced too.
     */
    fun install(ctx: Context, i: Inspection, dbFile: File) {
        File(dbFile.path + "-wal").delete(); File(dbFile.path + "-shm").delete(); File(dbFile.path + "-journal").delete()
        i.db.copyTo(dbFile, overwrite = true)
        val photos = File(ctx.filesDir, "photos")
        val newPhotos = File(i.dir, "photos")
        if (newPhotos.exists()) { photos.deleteRecursively(); newPhotos.copyRecursively(photos, overwrite = true) }
        File(i.dir, "files").listFiles()?.forEach { it.copyTo(File(ctx.filesDir, it.name), overwrite = true) }
    }

    fun readAll(input: InputStream): ByteArray = input.use { it.readBytes() }
}

package com.khazna.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.khazna.app.data.KhaznaDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Builds a database exactly as every exported schema version describes it (app/schemas),
 * puts data in it, then opens it with the current app and its hand-written migrations.
 * Room refuses to open if a migration is missing or the result does not match the entities,
 * so this fails the build before an update could ever lose data.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MigrationTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val schemaDir = File(System.getProperty("user.dir"), "schemas/com.khazna.app.data.KhaznaDatabase")

    private fun createFromSchema(version: Int, name: String): SQLiteDatabase {
        ctx.deleteDatabase(name)
        val json = JSONObject(File(schemaDir, "$version.json").readText()).getJSONObject("database")
        val db = SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        val entities = json.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)) }
        }
        val setup = json.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = version
        return db
    }

    @Test fun everyExportedSchemaOpensWithTheCurrentApp() = runBlocking<Unit> {
        val versions = schemaDir.listFiles()!!.mapNotNull { it.nameWithoutExtension.toIntOrNull() }.sorted()
        assertEquals("schema file for the current version is exported", KhaznaDatabase.VERSION, versions.last())
        for (v in versions) {
            val name = "migrate-from-$v.db"
            createFromSchema(v, name).apply {
                execSQL("INSERT INTO boxes (name, kind, active, sortOrder, pettyTargetUsd, pettyTargetLbp, createdAt) VALUES ('Main', 'MAIN', 1, 0, 0, 0, 0)")
                close()
            }
            val db = Room.databaseBuilder(ctx, KhaznaDatabase::class.java, name).addMigrations(*KhaznaDatabase.MIGRATIONS).build()
            assertEquals("data kept when upgrading from v$v", "Main", db.dao().boxes().single().name)
            db.close()
        }
    }
}

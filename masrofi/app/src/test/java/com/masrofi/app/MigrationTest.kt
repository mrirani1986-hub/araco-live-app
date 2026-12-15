package com.masrofi.app

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.masrofi.app.data.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Installing v1.1 over v1.0 must keep every bill (they stay monthly). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun v1ToV3KeepsData() {
        helper.createDatabase("mig.db", 1).apply {
            execSQL("INSERT INTO categories (id, `key`, name, emoji, color, sortOrder) VALUES (1, 'rent', NULL, '🏠', 0, 0)")
            execSQL("INSERT INTO bills (id, name, amount, currency, categoryId, dueDay, active) VALUES (7, 'Rent', 300.0, 'USD', 1, 5, 1)")
            close()
        }
        helper.runMigrationsAndValidate("mig.db", 3, true, AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3).close()
        val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, "mig.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3).allowMainThreadQueries().build()
        val bill = runBlocking { db.dao().billsNow().single() }
        assertEquals("Rent", bill.name)
        assertEquals(5, bill.dueDay)
        assertNull(bill.dueDate)
        val cat = runBlocking { db.dao().categoriesNow().single() }
        assertEquals("rent", cat.key)
        assertNull(cat.budget)
        db.close()
    }
}

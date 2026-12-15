package com.masrofi.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Category::class, Cycle::class, Income::class, Expense::class, Bill::class, BillPayment::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MasrofiDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "masrofi.db")
                .addMigrations(MIGRATION_1_2)
                .build()

        /** v2: bills can have a one-time due date. Existing bills stay monthly. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN dueDate INTEGER DEFAULT NULL")
            }
        }
    }
}

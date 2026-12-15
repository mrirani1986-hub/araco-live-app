package com.khazna.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        BoxEntity::class, SessionEntity::class, SessionCountEntity::class, VoucherEntity::class,
        VoucherSeqEntity::class, CashMovementEntity::class, PartyEntryEntity::class,
        ExpenseLineEntity::class, FloatEntity::class, CustomerEntity::class, EmployeeEntity::class,
        CategoryEntity::class, SettingEntity::class, ActivityLogEntity::class,
    ],
    version = KhaznaDatabase.VERSION,
    exportSchema = true,
)
abstract class KhaznaDatabase : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        const val VERSION = 1
        const val NAME = "khazna.db"

        /**
         * Every schema change MUST add a hand-written [Migration] here and a test in
         * MigrationTest. Destructive migration is never enabled: an update must never lose data.
         */
        val MIGRATIONS: Array<Migration> = arrayOf()

        fun build(context: Context): KhaznaDatabase =
            Room.databaseBuilder(context.applicationContext, KhaznaDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}

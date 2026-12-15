package com.masrofi.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Category::class, Cycle::class, Income::class, Expense::class, Bill::class, BillPayment::class,
        RecurringIncome::class, SavingsGoal::class, SavingsDeposit::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MasrofiDao

    companion object {
        const val NAME = "masrofi.db"

        fun build(context: Context, name: String = NAME): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()

        /** v2: bills can have a one-time due date. Existing bills stay monthly. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN dueDate INTEGER DEFAULT NULL")
            }
        }

        /** v3: optional monthly budget per category. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN budget REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE categories ADD COLUMN budgetCurrency TEXT DEFAULT NULL")
            }
        }

        /** v4: recurring income and savings goals. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE incomes ADD COLUMN recurringId INTEGER DEFAULT NULL")
                MIGRATION_3_4_SQL.forEach { db.execSQL(it) }
            }
        }
        private val MIGRATION_3_4_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `recurring_incomes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `dayOfMonth` INTEGER NOT NULL, `autoAdd` INTEGER NOT NULL, `active` INTEGER NOT NULL, `lastCycleId` INTEGER)",
            "CREATE TABLE IF NOT EXISTS `savings_goals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `emoji` TEXT NOT NULL, `target` REAL NOT NULL, `currency` TEXT NOT NULL, `deadline` INTEGER, `createdAt` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `savings_deposits` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `goalId` INTEGER NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `day` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`goalId`) REFERENCES `savings_goals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_savings_deposits_goalId` ON `savings_deposits` (`goalId`)",
            "CREATE INDEX IF NOT EXISTS `index_savings_deposits_day` ON `savings_deposits` (`day`)",
        )
    }
}

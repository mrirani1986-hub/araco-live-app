package com.khazna.app.data

import com.khazna.app.domain.Currency
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Typed view over the key/value `settings` table (backed up together with the data). */
data class AppSettings(val map: Map<String, String>) {
    val companyName: String get() = map[Settings.COMPANY_NAME].orEmpty()
    val companyPhone: String get() = map[Settings.COMPANY_PHONE].orEmpty()
    val logoPath: String? get() = map[Settings.LOGO_PATH]?.takeIf { it.isNotBlank() }
    val rate: Long get() = map[Settings.RATE]?.toLongOrNull() ?: Settings.DEFAULT_RATE
    val setupDone: Boolean get() = map[Settings.SETUP_DONE] == "1"
    val reminderTime: String get() = map[Settings.REMINDER_TIME] ?: "18:00"
    val autoLockMinutes: Int get() = map[Settings.AUTOLOCK_MIN]?.toIntOrNull() ?: 5
    val biometric: Boolean get() = map[Settings.BIOMETRIC] == "1"
    val backupFolder: String? get() = map[Settings.BACKUP_FOLDER]?.takeIf { it.isNotBlank() }
    val lastBackupAt: Long get() = map[Settings.LAST_BACKUP_AT]?.toLongOrNull() ?: 0L
    val pettyLowPercent: Int get() = map[Settings.PETTY_LOW_PCT]?.toIntOrNull() ?: 25
    val floatAlertDays: Int get() = map[Settings.FLOAT_ALERT_DAYS]?.toIntOrNull() ?: 7
    val hasPin: Boolean get() = !map[Settings.PIN_HASH].isNullOrBlank()
    val hasManagerPin: Boolean get() = !map[Settings.MGR_HASH].isNullOrBlank()

    /** Denominations in minor units, largest first. */
    fun denominations(c: Currency): List<Long> {
        val raw = map[Settings.denomKey(c)] ?: Settings.defaultDenoms(c)
        return raw.split(',').mapNotNull { it.trim().toLongOrNull() }.filter { it > 0 }
            .map { it * c.factor }.sortedDescending()
    }
}

class Settings(private val dao: LedgerDao) {
    val flow: Flow<AppSettings> = dao.settingsFlow().map { list -> AppSettings(list.associate { it.key to it.value }) }

    suspend fun snapshot(): AppSettings = AppSettings(dao.settings().associate { it.key to it.value })
    suspend fun get(key: String): String? = dao.setting(key)
    suspend fun put(key: String, value: String) = dao.putSetting(SettingEntity(key, value))
    suspend fun rate(): Long = get(RATE)?.toLongOrNull() ?: DEFAULT_RATE

    companion object {
        const val DEFAULT_RATE = 89_500L
        const val COMPANY_NAME = "company_name"
        const val COMPANY_PHONE = "company_phone"
        const val LOGO_PATH = "logo_path"
        const val RATE = "rate"
        const val SETUP_DONE = "setup_done"
        const val REMINDER_TIME = "reminder_time"
        const val AUTOLOCK_MIN = "autolock_min"
        const val BIOMETRIC = "biometric"
        const val PIN_HASH = "pin_hash"
        const val MGR_HASH = "mgr_hash"
        const val BACKUP_FOLDER = "backup_folder"
        const val LAST_BACKUP_AT = "last_backup_at"
        const val PETTY_LOW_PCT = "petty_low_pct"
        const val FLOAT_ALERT_DAYS = "float_alert_days"

        fun denomKey(c: Currency) = "denoms_${c.name}"
        fun defaultDenoms(c: Currency) = when (c) {
            Currency.USD -> "100,50,20,10,5,1"
            Currency.LBP -> "100000,50000,20000,10000,5000,1000"
        }

        val DEFAULT_CATEGORIES = listOf(
            "محروقات", "صيانة وقطع غيار", "مواد", "نقل", "ضيافة", "قرطاسية",
            "كهرباء ومولد", "اتصالات", "رواتب وأجور", "رسوم ومعاملات", "أخرى",
        )
        const val SALARY_CATEGORY = "رواتب وأجور"
    }
}

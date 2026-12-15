package com.masrofi.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.core.content.edit

data class AppSettings(
    val onboarded: Boolean = false,
    val language: String = "ar",
    val mainCurrency: String = Currency.USD,
    val rate: Double = 89_500.0,
    val salaryAmount: Double = 0.0,
    val salaryCurrency: String = Currency.USD,
    val payday: Int = 1,
    val notificationsEnabled: Boolean = true,
    val notifyOnDueDay: Boolean = true,
    val notifyDaysBefore: Int = 1,
    val notifyHour: Int = 9,
    val lockEnabled: Boolean = false,
    val pinHash: String = "",
    val pinSalt: String = "",
    val pinLength: Int = 0,
    val biometricEnabled: Boolean = false,
    val widgetHideAmounts: Boolean = false,
    val lastCategoryId: Long = 0,
    val lastCurrency: String = Currency.USD,
) {
    /** Convert [amount] in [currency] to [target]. */
    fun convert(amount: Double, currency: String, target: String): Double = when {
        currency == target -> amount
        currency == Currency.USD -> amount * rate
        else -> amount / rate
    }

    fun toMain(amount: Double, currency: String) = convert(amount, currency, mainCurrency)
    val otherCurrency get() = Currency.other(mainCurrency)
}

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val current: AppSettings get() = _state.value

    private fun read(): AppSettings = AppSettings(
        onboarded = prefs.getBoolean("onboarded", false),
        language = prefs.getString("language", "ar") ?: "ar",
        mainCurrency = prefs.getString("mainCurrency", Currency.USD) ?: Currency.USD,
        rate = prefs.getString("rate", null)?.toDoubleOrNull() ?: 89_500.0,
        salaryAmount = prefs.getString("salaryAmount", null)?.toDoubleOrNull() ?: 0.0,
        salaryCurrency = prefs.getString("salaryCurrency", Currency.USD) ?: Currency.USD,
        payday = prefs.getInt("payday", 1),
        notificationsEnabled = prefs.getBoolean("notificationsEnabled", true),
        notifyOnDueDay = prefs.getBoolean("notifyOnDueDay", true),
        notifyDaysBefore = prefs.getInt("notifyDaysBefore", 1),
        notifyHour = prefs.getInt("notifyHour", 9),
        lockEnabled = prefs.getBoolean("lockEnabled", false),
        pinHash = prefs.getString("pinHash", "") ?: "",
        pinSalt = prefs.getString("pinSalt", "") ?: "",
        pinLength = prefs.getInt("pinLength", 0),
        biometricEnabled = prefs.getBoolean("biometricEnabled", false),
        widgetHideAmounts = prefs.getBoolean("widgetHideAmounts", false),
        lastCategoryId = prefs.getLong("lastCategoryId", 0),
        lastCurrency = prefs.getString("lastCurrency", Currency.USD) ?: Currency.USD,
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val s = block(_state.value)
        prefs.edit(commit = true) {
            putBoolean("onboarded", s.onboarded)
            putString("language", s.language)
            putString("mainCurrency", s.mainCurrency)
            putString("rate", s.rate.toString())
            putString("salaryAmount", s.salaryAmount.toString())
            putString("salaryCurrency", s.salaryCurrency)
            putInt("payday", s.payday)
            putBoolean("notificationsEnabled", s.notificationsEnabled)
            putBoolean("notifyOnDueDay", s.notifyOnDueDay)
            putInt("notifyDaysBefore", s.notifyDaysBefore)
            putInt("notifyHour", s.notifyHour)
            putBoolean("lockEnabled", s.lockEnabled)
            putString("pinHash", s.pinHash)
            putString("pinSalt", s.pinSalt)
            putInt("pinLength", s.pinLength)
            putBoolean("biometricEnabled", s.biometricEnabled)
            putBoolean("widgetHideAmounts", s.widgetHideAmounts)
            putLong("lastCategoryId", s.lastCategoryId)
            putString("lastCurrency", s.lastCurrency)
        }
        _state.value = s
    }

    /** Small key/value store for notification de-duplication. */
    fun wasNotified(key: String) = prefs.getBoolean("n_$key", false)
    fun markNotified(key: String) = prefs.edit { putBoolean("n_$key", true) }

    companion object {
        /** Read the language synchronously (used before the UI exists). */
        fun language(context: Context): String =
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("language", "ar") ?: "ar"
    }
}

package com.masrofi.app.util

import android.content.Context
import android.content.res.Configuration
import com.masrofi.app.data.SettingsStore

object LocaleHelper {
    /** Returns a context whose resources use the language chosen in settings (Arabic by default). */
    fun wrap(base: Context): Context {
        val lang = SettingsStore.language(base)
        val locale = Fmt.locale(lang)
        java.util.Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

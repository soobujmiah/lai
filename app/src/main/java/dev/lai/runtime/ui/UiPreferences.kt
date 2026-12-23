package dev.lai.runtime.ui

import android.content.Context
import dev.lai.runtime.ui.theme.ThemeMode

/** Small, private, no-backup store for presentation preferences (currently only the theme). */
class UiPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var themeMode: ThemeMode
        get() = prefs.getString(KEY_THEME, null)
            ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
            ?: ThemeMode.SYSTEM
        set(value) {
            prefs.edit().putString(KEY_THEME, value.name).apply()
        }

    private companion object {
        const val FILE = "lai_ui_preferences"
        const val KEY_THEME = "theme_mode"
    }
}

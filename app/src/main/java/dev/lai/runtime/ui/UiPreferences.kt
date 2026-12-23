package dev.lai.runtime.ui

import android.content.Context
import dev.lai.runtime.ui.theme.Appearance
import dev.lai.runtime.ui.theme.ThemeMode
import kotlinx.serialization.json.Json

/** Small, private, no-backup store for presentation preferences. */
class UiPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var themeMode: ThemeMode
        get() = prefs.getString(KEY_THEME, null)
            ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
            ?: ThemeMode.SYSTEM
        set(value) {
            prefs.edit().putString(KEY_THEME, value.name).apply()
        }

    /** The full custom look. Stored as JSON; a damaged value falls back to the default look. */
    var appearance: Appearance
        get() = prefs.getString(KEY_APPEARANCE, null)
            ?.let { stored -> runCatching { json.decodeFromString(Appearance.serializer(), stored) }.getOrNull() }
            ?.sanitized()
            ?: Appearance()
        set(value) {
            prefs.edit().putString(KEY_APPEARANCE, json.encodeToString(Appearance.serializer(), value.sanitized())).apply()
        }

    /**
     * Accelerator backend whose load or first reply is in progress. It is written before the
     * native call and cleared after a successful reply, so if the process dies in the vendor
     * driver (a native crash cannot be caught) the next launch knows which backend to block.
     * Written with commit() because the crash may follow immediately.
     */
    var acceleratorAttempt: String?
        get() = prefs.getString(KEY_ACCELERATOR_ATTEMPT, null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_ACCELERATOR_ATTEMPT) else putString(KEY_ACCELERATOR_ATTEMPT, value)
            }.commit()
        }

    /** Accelerator backends that crashed or hung on this phone; never offered again automatically. */
    var blockedAccelerators: Set<String>
        get() = prefs.getStringSet(KEY_BLOCKED_ACCELERATORS, emptySet()).orEmpty().toSet()
        set(value) {
            prefs.edit().putStringSet(KEY_BLOCKED_ACCELERATORS, value.toSet()).commit()
        }

    private companion object {
        const val FILE = "lai_ui_preferences"
        const val KEY_THEME = "theme_mode"
        const val KEY_APPEARANCE = "appearance_v1"
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        const val KEY_ACCELERATOR_ATTEMPT = "accelerator_attempt"
        const val KEY_BLOCKED_ACCELERATORS = "blocked_accelerators"
    }
}

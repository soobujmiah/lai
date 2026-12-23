package dev.lai.runtime.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** The language LAI shows itself in, independent of the phone's language. */
enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    BANGLA("bn"),
    ENGLISH("en"),
}

/**
 * One-tap in-app language switching.
 *
 * Android 13+ has a per-app language API: the choice is stored by the system, shown in the
 * phone's own app-language page, and every screen is re-created in the new language at once.
 * Older phones keep the choice in LAI's private preferences and LAI applies it itself to the
 * application and every activity context ([wrap]); the caller re-creates the activity.
 */
object AppLanguageController {
    private const val FILE = "lai_language"
    private const val KEY = "language_tag"

    fun current(context: Context): AppLanguage {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (locales == null || locales.isEmpty) "" else locales[0].language
        } else {
            storedTag(context)
        }
        return AppLanguage.entries.firstOrNull { it.tag == tag } ?: AppLanguage.SYSTEM
    }

    /** Applies [language]. Returns true when the caller must re-create the activity itself. */
    fun apply(context: Context, language: AppLanguage): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (language == AppLanguage.SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
            return false
        }
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY, language.tag).commit()
        // Update the application's own resources so messages built outside an activity (status
        // notices, notifications) switch too, without restarting the app.
        val app = context.applicationContext
        val locale = localeFor(language) ?: Locale.getDefault()
        val config = Configuration(app.resources.configuration).apply { setLocale(locale) }
        @Suppress("DEPRECATION")
        app.resources.updateConfiguration(config, app.resources.displayMetrics)
        return true
    }

    /** Wraps a base context in the stored language on phones older than Android 13. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val locale = AppLanguage.entries.firstOrNull { it.tag == storedTag(base) }?.let(::localeFor) ?: return base
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }

    private fun localeFor(language: AppLanguage): Locale? =
        if (language == AppLanguage.SYSTEM) null else Locale.forLanguageTag(language.tag)

    private fun storedTag(context: Context): String =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
}

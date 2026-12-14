package com.mtprotofinder

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/** App languages: English is the default; the user may pick another one. */
object AppLanguage {

    const val EN = "en"
    const val FA = "fa"
    const val RU = "ru"
    const val ZH = "zh"
    const val ES = "es"

    /** (code, label shown in its own language) */
    val OPTIONS: List<Pair<String, String>> = listOf(
        EN to "English",
        FA to "فارسی",
        RU to "Русский",
        ZH to "简体中文",
        ES to "Español"
    )

    private const val PREFS = "app_language"
    private const val KEY = "language"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Tag saved by the user, or null when they never picked (use system/English). */
    fun savedTag(context: Context): String? =
        prefs(context).getString(KEY, null)?.takeIf { it.isNotBlank() }

    /**
     * Applies the saved language. Must run before setContentView.
     * Uses the platform per-app language API on Android 13+ and the
     * AppCompat equivalent below that, so one code path covers all phones.
     */
    fun apply(context: Context) {
        val tag = savedTag(context) ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            // Platform per-app language (Android 13+): the system picker stays in sync.
            runCatching {
                val lm = context.applicationContext
                    .getSystemService(android.app.LocaleManager::class.java)
                lm.applicationLocales = android.os.LocaleList.forLanguageTags(tag)
            }
        }
        // AppCompat path for older Android versions; on 33+ this is a no-op
        // mirror of the same choice, never a second source of truth.
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    fun saveAndApply(context: Context, tag: String) {
        prefs(context).edit().putString(KEY, tag).apply()
        // AppCompat recreates activities with the new locales on every version;
        // on Android 13+ the system LocaleManager mirrors the same choice.
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val lm = context.applicationContext
                    .getSystemService(android.app.LocaleManager::class.java)
                lm.applicationLocales = android.os.LocaleList.forLanguageTags(tag)
            }
        }
    }

    /** Label for the picker button, in the language the user picked. */
    fun currentLabel(context: Context): String {
        val tag = savedTag(context) ?: EN
        return OPTIONS.firstOrNull { it.first == tag }?.second ?: "English"
    }

    fun localeOf(tag: String): Locale = Locale.forLanguageTag(tag)
}

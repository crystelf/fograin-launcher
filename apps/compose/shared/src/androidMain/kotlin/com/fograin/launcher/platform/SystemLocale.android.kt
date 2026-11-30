package com.fograin.launcher.platform

import android.app.LocaleManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.fograin.launcher.settings.AppLanguage
import java.util.Locale

private val systemLocale: Locale = Locale.getDefault()

actual fun currentSystemLanguageTag(): String = runCatching {
    systemLocale.toLanguageTag()
}.getOrDefault("")

actual fun applyAppLanguage(language: AppLanguage) {
    val tag = language.localeTag ?: systemLocale.toLanguageTag()
    val locale = Locale.forLanguageTag(tag)
    Locale.setDefault(locale)
    runCatching { LocaleList.setDefault(LocaleList(locale)) }

    // Compose resolves strings through the Activity's resources. Update both
    // the Activity and the application context: the application context covers
    // services/background reads, while the Activity is the one Compose uses and
    // is the one the system rewrites on a configuration change.
    val contexts = listOfNotNull(
        AndroidPlatform.activityContextOrNull(),
        AndroidPlatform.contextOrNull(),
    ).distinct()
    contexts.forEach { context ->
        runCatching {
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocale(locale)
            @Suppress("DEPRECATION")
            context.resources.updateConfiguration(configuration, context.resources.displayMetrics)
        }
    }
}

/**
 * Registers the per-app locale with the platform. The request only happens
 * after the language was persisted; the configuration change it may trigger
 * then reads the new value back, so it cannot ping-pong against a stale
 * in-process snapshot.
 */
actual fun registerPlatformLocale(language: AppLanguage) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = AndroidPlatform.contextOrNull() ?: return
    runCatching {
        val manager = context.getSystemService(LocaleManager::class.java) ?: return@runCatching
        val requested = language.localeTag
            ?.let { LocaleList.forLanguageTags(it) }
            ?: LocaleList.getEmptyLocaleList()
        if (manager.applicationLocales != requested) {
            manager.applicationLocales = requested
        }
    }
}

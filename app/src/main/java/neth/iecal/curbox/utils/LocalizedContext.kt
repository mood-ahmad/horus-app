package neth.iecal.curbox.utils

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate

/**
 * Context whose resources follow the language the user picked inside the app. Services and overlay
 * windows do not get the per-app locale on older Android versions, so resolve it explicitly.
 */
object LocalizedContext {
    fun forApp(context: Context): Context {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return context
        val locale = locales[0] ?: return context
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config)
    }
}

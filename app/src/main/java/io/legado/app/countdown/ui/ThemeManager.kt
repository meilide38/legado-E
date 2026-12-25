package io.legado.app.countdown.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import io.legado.app.help.config.AppConfig

object ThemeManager {
    enum class AppTheme {
        SYSTEM,
        LIGHT,
        DARK,
    }

    private const val PREFS_NAME = "countaway_ui"
    private const val KEY_THEME = "theme"

    fun wrap(context: Context): Context {
        val configuration = Configuration(context.resources.configuration)
        val nightMode = when (currentTheme(context)) {
            AppTheme.SYSTEM -> configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            AppTheme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            AppTheme.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        configuration.uiMode =
            (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        return context.createConfigurationContext(configuration)
    }

    fun currentTheme(context: Context): AppTheme {
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME, null)
        // 默认跟随阅读侧主题模式（暗色主题 / 亮色主题 / E-Ink），仍允许倒数日内单独覆盖
        return stored?.let { name -> AppTheme.entries.firstOrNull { it.name == name } }
            ?: if (AppConfig.isNightTheme) AppTheme.DARK else AppTheme.LIGHT
    }

    fun setTheme(activity: Activity, theme: AppTheme) {
        if (currentTheme(activity) == theme) return
        activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, theme.name)
            .apply()
        activity.recreate()
    }
}

package com.dwk.flowmoney

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class PennyThemeMode { System, Light, Dark }

@Composable
internal fun PennyThemeMode.isDark(): Boolean =
    when (this) {
        PennyThemeMode.System -> isSystemInDarkTheme()
        PennyThemeMode.Light -> false
        PennyThemeMode.Dark -> true
    }

internal data class PennySettings(
    val themeMode: PennyThemeMode = PennyThemeMode.System,
    val hideWidgetAmounts: Boolean = false,
)

/** Device-level display settings. `settings.value` is also the synchronous read for widgets. */
internal class PennyPreferences private constructor(
    private val preferences: SharedPreferences,
) {
    private val state = MutableStateFlow(read())
    val settings: StateFlow<PennySettings> = state.asStateFlow()

    fun setThemeMode(mode: PennyThemeMode) {
        preferences.edit().putString(KEY_THEME_MODE, mode.name).apply()
        state.update { it.copy(themeMode = mode) }
    }

    @Volatile private var unsavedHide = false

    /**
     * Amounts stay hidden when the change cannot be saved. Placed widgets follow only through
     * [PennyWidgetProvider.setAmountsHidden]. Call off the main thread.
     */
    fun setHideWidgetAmounts(hidden: Boolean) {
        val saved = preferences.edit().putBoolean(KEY_HIDE_WIDGET_AMOUNTS, hidden).commit()
        unsavedHide = !saved
        state.update { it.copy(hideWidgetAmounts = hidden || !saved) }
    }

    /** Tries again after a change that could not be saved, so that a restart does not show the amounts. */
    fun retryUnsavedHide() {
        if (unsavedHide) setHideWidgetAmounts(true)
    }

    private fun read(): PennySettings {
        val storedMode = preferences.getString(KEY_THEME_MODE, null)
        return PennySettings(
            themeMode = PennyThemeMode.entries.firstOrNull { it.name == storedMode } ?: PennyThemeMode.System,
            hideWidgetAmounts = preferences.getBoolean(KEY_HIDE_WIDGET_AMOUNTS, false),
        )
    }

    companion object {
        private const val FILE_NAME = "penny_preferences"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_HIDE_WIDGET_AMOUNTS = "hide_widget_amounts"

        @Volatile private var instance: PennyPreferences? = null

        fun get(context: Context): PennyPreferences =
            instance ?: synchronized(this) {
                instance ?: PennyPreferences(
                    context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE),
                ).also { instance = it }
            }
    }
}

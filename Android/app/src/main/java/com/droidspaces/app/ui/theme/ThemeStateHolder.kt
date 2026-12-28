package com.droidspaces.app.ui.theme

import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.droidspaces.app.util.PreferencesManager

@Immutable
internal data class ThemeState(
    val followSystemTheme: Boolean,
    val darkTheme: Boolean,
    val amoledMode: Boolean,
    val useDynamicColor: Boolean,
    val themePalette: ThemePalette,
    val customHue: Int?,
    val highContrast: Boolean,
    val showAddresses: Boolean,
    val showDetails: Boolean,
    val rowSpacing: Int
)

internal val LocalAppearance = compositionLocalOf<ThemeState> { error("Missing DroidspacesTheme") }

private fun PreferencesManager.appearance() = ThemeState(
    followSystemTheme, darkTheme, amoledMode, Build.VERSION.SDK_INT >= 31 && useDynamicColor,
    ThemePalette.fromName(themePalette), customHue.takeIf { it in 0..359 },
    highContrast, showAddresses, showDetails, rowSpacing.coerceIn(6, 20)
)

/** One listener supplies the entire navigation graph, including open sheets. */
@Composable
internal fun rememberThemeState(): ThemeState {
    val prefs = PreferencesManager.getInstance(LocalContext.current)
    var state by remember(prefs) { mutableStateOf(prefs.appearance()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in PreferencesManager.appearanceKeys) state = prefs.appearance()
        }
        prefs.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return if (state.followSystemTheme) state.copy(darkTheme = isSystemInDarkTheme()) else state
}

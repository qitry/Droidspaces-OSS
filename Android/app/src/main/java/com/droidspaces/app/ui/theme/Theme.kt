package com.droidspaces.app.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.google.android.material.color.MaterialColors
import com.droidspaces.app.util.AnimationUtils

/**
 * Blend two colors by the given ratio.
 * ratio=0 → returns this, ratio=1 → returns other.
 */
@Suppress("NOTHING_TO_INLINE")
private inline fun Color.blend(other: Color, ratio: Float): Color {
    val inv = 1f - ratio
    return Color(
        red = red * inv + other.red * ratio,
        green = green * inv + other.green * ratio,
        blue = blue * inv + other.blue * ratio,
        alpha = 1f
    )
}

/**
 * Create a complete dark color scheme from the given [ThemePalette].
 * Derives tinted surfaces, containers, and on-colors from the palette primaries
 * to mimic Android's Monet-style full-scheme generation.
 */
private fun darkColorSchemeFor(palette: ThemePalette): ColorScheme {
    palette.fixedDark?.let { return it }
    val p = palette.primaryDark
    val s = palette.secondaryDark
    val t = palette.tertiaryDark
    val base = Color(0xFF121212) // M3 dark baseline

    return darkColorScheme(
        primary = p,
        onPrimary = p.blend(Color.Black, 0.70f),
        primaryContainer = p.blend(Color.Black, 0.40f),
        onPrimaryContainer = p.blend(Color.White, 0.75f),

        secondary = s,
        onSecondary = s.blend(Color.Black, 0.70f),
        secondaryContainer = s.blend(Color.Black, 0.40f),
        onSecondaryContainer = s.blend(Color.White, 0.75f),

        tertiary = t,
        onTertiary = t.blend(Color.Black, 0.70f),
        tertiaryContainer = t.blend(Color.Black, 0.40f),
        onTertiaryContainer = t.blend(Color.White, 0.75f),

        background = base.blend(p, 0.15f), // Heavier tint for "soul"
        onBackground = Color(0xFFE2E2E6),
        surface = base.blend(p, 0.15f),
        onSurface = Color(0xFFE2E2E6),
        surfaceVariant = Color(0xFF2B2B2F).blend(p, 0.25f), // More vibrant variant
        onSurfaceVariant = Color(0xFFC6C6CA),

        surfaceContainer = Color(0xFF1E1E22).blend(p, 0.20f),
        surfaceContainerHigh = Color(0xFF282830).blend(p, 0.22f),
        surfaceContainerHighest = Color(0xFF333338).blend(p, 0.25f),
        surfaceContainerLow = Color(0xFF1A1A1E).blend(p, 0.18f),
        surfaceContainerLowest = Color(0xFF0F0F13).blend(p, 0.15f),

        outline = Color(0xFF8E8E93).blend(p, 0.35f),
        outlineVariant = Color(0xFF46464A).blend(p, 0.30f),
        inverseSurface = Color(0xFFE2E2E6),
        inverseOnSurface = Color(0xFF303034),
        inversePrimary = palette.primaryLight
    )
}

/**
 * Create a complete light color scheme from the given [ThemePalette].
 * Derives tinted surfaces, containers, and on-colors from the palette primaries
 * to mimic Android's Monet-style full-scheme generation.
 */
private fun lightColorSchemeFor(palette: ThemePalette): ColorScheme {
    palette.fixedLight?.let { return it }
    // Raw swatches like Catppuccin blue are too pale for labels on a light canvas.
    fun ink(seed: Color) = Color(MaterialColors.getColorRoles(seed.toArgb(), true).accent)
    val p = ink(palette.primaryLight)
    val s = ink(palette.secondaryLight)
    val t = ink(palette.tertiaryLight)
    val base = Color(0xFFFFFBFF) // M3 light baseline

    return lightColorScheme(
        primary = p,
        onPrimary = Color.White,
        primaryContainer = p.blend(Color.White, 0.55f),
        onPrimaryContainer = p.blend(Color.Black, 0.55f),

        secondary = s,
        onSecondary = Color.White,
        secondaryContainer = s.blend(Color.White, 0.55f),
        onSecondaryContainer = s.blend(Color.Black, 0.55f),

        tertiary = t,
        onTertiary = Color.White,
        tertiaryContainer = t.blend(Color.White, 0.55f),
        onTertiaryContainer = t.blend(Color.Black, 0.55f),

        background = base.blend(p, 0.06f),
        onBackground = Color(0xFF1B1B1F),
        surface = base.blend(p, 0.06f),
        onSurface = Color(0xFF1B1B1F),
        surfaceVariant = Color(0xFFE4E1E6).blend(p, 0.15f),
        onSurfaceVariant = Color(0xFF46464A),

        surfaceContainer = Color(0xFFF0EDF1).blend(p, 0.10f),
        surfaceContainerHigh = Color(0xFFEAE7EB).blend(p, 0.12f),
        surfaceContainerHighest = Color(0xFFE4E1E6).blend(p, 0.14f),
        surfaceContainerLow = Color(0xFFF6F3F7).blend(p, 0.08f),
        surfaceContainerLowest = base.blend(p, 0.04f),

        outline = Color(0xFF767680).blend(p, 0.22f),
        outlineVariant = Color(0xFFC6C6CA).blend(p, 0.18f),
        inverseSurface = Color(0xFF303034),
        inverseOnSurface = Color(0xFFF2F0F4),
        inversePrimary = palette.primaryDark
    )
}

/**
 * AMOLED collapses every surface to true black, so the accent has to carry the
 * hierarchy on its own. Containers are blended down hard to stay readable on it.
 */
private fun amoledSchemeFrom(dynamicScheme: ColorScheme): ColorScheme =
    dynamicScheme.copy(
        background = AMOLED_BLACK,
        surface = AMOLED_BLACK,
        surfaceVariant = AMOLED_BLACK,
        surfaceContainer = AMOLED_BLACK,
        surfaceContainerLow = AMOLED_BLACK,
        surfaceContainerLowest = AMOLED_BLACK,
        surfaceContainerHigh = AMOLED_BLACK,
        surfaceContainerHighest = AMOLED_BLACK,
        primaryContainer = dynamicScheme.primaryContainer.blend(AMOLED_BLACK, 0.7f),
        secondaryContainer = dynamicScheme.secondaryContainer.blend(AMOLED_BLACK, 0.7f),
        tertiaryContainer = dynamicScheme.tertiaryContainer.blend(AMOLED_BLACK, 0.7f)
    )

// Material derives readable foreground/background pairs from the selected hue.
private fun customScheme(hue: Int, dark: Boolean): ColorScheme {
    fun roles(offset: Int, saturation: Float) = MaterialColors.getColorRoles(
        Color.hsl(((hue + offset) % 360).toFloat(), saturation, 0.48f).toArgb(), !dark
    )
    val main = roles(0, 0.68f)
    val soft = roles(0, 0.22f)
    val extra = roles(54, 0.42f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val canvas = base.background.blend(Color(main.accent), 0.06f)
    val surface = base.surfaceContainer.blend(Color(main.accent), 0.08f)
    return base.copy(
        primary = Color(main.accent), onPrimary = Color(main.onAccent),
        primaryContainer = Color(main.accentContainer), onPrimaryContainer = Color(main.onAccentContainer),
        secondary = Color(soft.accent), onSecondary = Color(soft.onAccent),
        secondaryContainer = Color(soft.accentContainer), onSecondaryContainer = Color(soft.onAccentContainer),
        tertiary = Color(extra.accent), onTertiary = Color(extra.onAccent),
        tertiaryContainer = Color(extra.accentContainer), onTertiaryContainer = Color(extra.onAccentContainer),
        surface = canvas, background = canvas, surfaceTint = Color(main.accent), surfaceContainer = surface,
        surfaceContainerLow = canvas.blend(surface, 0.5f),
        surfaceContainerHigh = surface.blend(Color(main.accent), 0.05f),
        surfaceContainerHighest = surface.blend(Color(main.accent), 0.12f)
    )
}

private fun ColorScheme.moreContrast(dark: Boolean): ColorScheme {
    val ink = if (dark) Color.White else Color.Black
    return copy(
        onSurface = ink, onBackground = ink, onSurfaceVariant = onSurfaceVariant.blend(ink, 0.64f),
        outline = outline.blend(ink, 0.45f), outlineVariant = outlineVariant.blend(ink, 0.38f),
        primary = primary.blend(ink, 0.32f), onPrimary = if (dark) Color.Black else Color.White,
        onSecondaryContainer = onSecondaryContainer.blend(ink, 0.65f)
    )
}

@Composable
private fun ColorScheme.transitionColors(): ColorScheme {
    @Composable
    fun tone(value: Color) = animateColorAsState(value, AnimationUtils.mediumSpec(), label = "palette").value
    return copy(
        primary = tone(primary), onPrimary = tone(onPrimary), primaryContainer = tone(primaryContainer),
        onPrimaryContainer = tone(onPrimaryContainer), secondary = tone(secondary),
        onSecondary = tone(onSecondary), secondaryContainer = tone(secondaryContainer),
        onSecondaryContainer = tone(onSecondaryContainer), tertiary = tone(tertiary),
        onTertiary = tone(onTertiary), tertiaryContainer = tone(tertiaryContainer),
        onTertiaryContainer = tone(onTertiaryContainer), background = tone(background),
        onBackground = tone(onBackground), surface = tone(surface), onSurface = tone(onSurface),
        surfaceVariant = tone(surfaceVariant), onSurfaceVariant = tone(onSurfaceVariant),
        surfaceContainer = tone(surfaceContainer), surfaceContainerHigh = tone(surfaceContainerHigh),
        surfaceContainerHighest = tone(surfaceContainerHighest), surfaceContainerLow = tone(surfaceContainerLow),
        surfaceContainerLowest = tone(surfaceContainerLowest), outline = tone(outline), outlineVariant = tone(outlineVariant)
    )
}

@Composable
fun DroidspacesTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val theme = rememberThemeState()
    val darkTheme = theme.darkTheme
    val colorScheme = remember(context, darkTheme, theme.useDynamicColor, theme.themePalette,
        theme.customHue, theme.amoledMode, theme.highContrast) {
        val base = when {
            theme.useDynamicColor && Build.VERSION.SDK_INT >= 31 ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            theme.customHue != null -> customScheme(theme.customHue, darkTheme)
            darkTheme -> darkColorSchemeFor(theme.themePalette)
            else -> lightColorSchemeFor(theme.themePalette)
        }
        val colors = if (darkTheme && theme.amoledMode) amoledSchemeFrom(base) else base
        if (theme.highContrast) colors.moreContrast(darkTheme) else colors
    }

    // Transparent bars, icons matching the theme. The navigation bar is dark() or
    // light() rather than auto(): auto() hands the OS a MODE_NIGHT_AUTO style, and on
    // API 29+ that turns the navigation-bar contrast scrim back on, a grey band over
    // the app's own bar on three-button phones.
    val activity = context as? ComponentActivity
    LaunchedEffect(activity, darkTheme) {
        val transparent = Color.Transparent.toArgb()
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(transparent, transparent) { darkTheme },
            navigationBarStyle = if (darkTheme) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
        )
    }

    MaterialTheme(
        // Crossing from dark to light would briefly turn both the text and the page grey.
        colorScheme = key(darkTheme) { colorScheme.transitionColors() },
        motionScheme = MotionScheme.expressive(),
        typography = Typography
    ) {
        CompositionLocalProvider(LocalAppearance provides theme, content = content)
    }
}

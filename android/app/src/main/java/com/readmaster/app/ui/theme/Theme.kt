package com.readmaster.app.ui.theme

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class AppThemeMode(val id: String, val label: String) {
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    READING("reading", "Eye-Care");

    fun next(): AppThemeMode = when (this) {
        LIGHT -> DARK
        DARK -> READING
        READING -> LIGHT
    }

    companion object {
        fun fromId(id: String?): AppThemeMode = entries.firstOrNull { it.id == id } ?: LIGHT

        fun load(context: Context): AppThemeMode {
            val id = context.getSharedPreferences("lipi_reading_prefs", Context.MODE_PRIVATE)
                .getString("pref_app_theme_mode", LIGHT.id)
            return fromId(id)
        }

        fun save(context: Context, mode: AppThemeMode) {
            context.getSharedPreferences("lipi_reading_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("pref_app_theme_mode", mode.id)
                .apply()
        }
    }
}

data class PageLoftPalette(
    val mode: AppThemeMode,
    val background: Color,
    val surface: Color,
    val cardSurface: Color,
    val subtleSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val border: Color,
    val accent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val readerDeskBg: Color,
    val progressTrack: Color
)

val LightPageLoftPalette = PageLoftPalette(
    mode = AppThemeMode.LIGHT,
    background = Color(0xFFF8FAFC),
    surface = Color.White,
    cardSurface = Color.White,
    subtleSurface = Color(0xFFF1F5F9),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF64748B),
    border = Color(0xFFE2E8F0),
    accent = Color(0xFF4F46E5),
    accentContainer = Color(0xFFEEF2FF),
    onAccentContainer = Color(0xFF4338CA),
    readerDeskBg = Color(0xFFEBECEF),
    progressTrack = Color(0xFFE2E8F0)
)

val DarkPageLoftPalette = PageLoftPalette(
    mode = AppThemeMode.DARK,
    background = Color(0xFF0B0F17),
    surface = Color(0xFF111723),
    cardSurface = Color(0xFF161E2E),
    subtleSurface = Color(0xFF1E293B),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    border = Color(0xFF283347),
    accent = Color(0xFF818CF8),
    accentContainer = Color(0xFF27245E),
    onAccentContainer = Color(0xFFE0E7FF),
    readerDeskBg = Color(0xFF080C14),
    progressTrack = Color(0xFF263246)
)

val ReadingEyeCarePalette = PageLoftPalette(
    mode = AppThemeMode.READING,
    background = Color(0xFFF4ECDC),
    surface = Color(0xFFFAF3E4),
    cardSurface = Color(0xFFFDF8EE),
    subtleSurface = Color(0xFFEBE0CB),
    textPrimary = Color(0xFF2B2118),
    textSecondary = Color(0xFF4B3C2C),
    textMuted = Color(0xFF6F5C49),
    border = Color(0xFFDDD0B8),
    accent = Color(0xFFB45309),
    accentContainer = Color(0xFFFEF3C7),
    onAccentContainer = Color(0xFF92400E),
    readerDeskBg = Color(0xFFE3D7C1),
    progressTrack = Color(0xFFDCD0BA)
)

val LocalPageLoftPalette = staticCompositionLocalOf { LightPageLoftPalette }

val PrimaryBlue = Color(0xFF1E88E5)
val PrimaryDarkBlue = Color(0xFF1565C0)
val AccentOrange = Color(0xFFFF9800)

@Composable
fun ReadMasterTheme(
    themeMode: AppThemeMode = AppThemeMode.LIGHT,
    content: @Composable () -> Unit
) {
    val palette = when (themeMode) {
        AppThemeMode.LIGHT -> LightPageLoftPalette
        AppThemeMode.DARK -> DarkPageLoftPalette
        AppThemeMode.READING -> ReadingEyeCarePalette
    }

    val colorScheme = if (themeMode == AppThemeMode.DARK) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentContainer,
            onPrimaryContainer = palette.onAccentContainer,
            secondary = AccentOrange,
            background = palette.background,
            surface = palette.surface,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentContainer,
            onPrimaryContainer = palette.onAccentContainer,
            secondary = AccentOrange,
            background = palette.background,
            surface = palette.surface,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary
        )
    }

    CompositionLocalProvider(LocalPageLoftPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

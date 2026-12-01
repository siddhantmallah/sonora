package com.sonora.player.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sonora.player.data.AppSettings
import com.sonora.player.data.ThemeMode

/** Sonora brand colours. */
object Brand {
    /** Sonora's accent: an electric volt yellow. Black text and icons sit on it. */
    val Volt = Color(0xFFEFFF1A)
    /** The same hue, deep enough to read as text on white. */
    val VoltInk = Color(0xFF5A6400)
    val Pink = Color(0xFFFF2D6F)
    val Coral = Color(0xFFFF5A5F)
    val Violet = Color(0xFF7C4DFF)
    val Indigo = Color(0xFF4C3CFF)
    val Gold = Color(0xFFFFC94D)

    /** Signature gradient used for hero cards, Liked songs, Replay. */
    val gradient = Brush.linearGradient(listOf(Violet, Pink, Coral))

    // iOS-like system greys for grouped lists.
    val DarkBg = Color(0xFF000000)
    val DarkCell = Color(0xFF1C1C1E)
    val DarkCell2 = Color(0xFF2C2C2E)
    val DarkSeparator = Color(0xFF38383A)
    val Gray = Color(0xFF8E8E93)
    val LightBg = Color(0xFFF2F2F7)
    val LightCell = Color(0xFFFFFFFF)
    val LightCell2 = Color(0xFFE5E5EA)
    val LightSeparator = Color(0xFFC6C6C8)
}

/** Sonora's dark palette; also used for glass sheets on the player. */
val DarkScheme = darkColorScheme(
    primary = Brand.Volt,
    onPrimary = Color.Black,
    primaryContainer = Brand.Volt,
    onPrimaryContainer = Color.Black,
    secondary = Brand.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF2A1F4D),
    onSecondaryContainer = Color(0xFFE6DEFF),
    tertiary = Brand.Coral,
    background = Brand.DarkBg,
    onBackground = Color.White,
    surface = Brand.DarkBg,
    onSurface = Color.White,
    onSurfaceVariant = Brand.Gray,
    surfaceContainerLowest = Brand.DarkBg,
    surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Brand.DarkCell,
    surfaceContainerHigh = Brand.DarkCell,
    surfaceContainerHighest = Brand.DarkCell2,
    outline = Brand.DarkSeparator,
    outlineVariant = Brand.DarkSeparator,
)

private val LightScheme = lightColorScheme(
    primary = Brand.VoltInk,
    onPrimary = Color.White,
    primaryContainer = Brand.Volt,
    onPrimaryContainer = Color.Black,
    secondary = Brand.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9E1FF),
    onSecondaryContainer = Color(0xFF22005D),
    tertiary = Brand.Coral,
    background = Brand.LightBg,
    onBackground = Color.Black,
    surface = Brand.LightBg,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF6C6C70),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = Brand.LightCell,
    surfaceContainerHigh = Brand.LightCell,
    surfaceContainerHighest = Brand.LightCell2,
    outline = Brand.LightSeparator,
    outlineVariant = Brand.LightSeparator,
)

/** The fonts you can pick in Settings. "system" is the phone's own font. */
val AppFonts = listOf(
    "system" to "Match system",
    "Inter" to "Inter",
    "Manrope" to "Manrope",
    "Outfit" to "Outfit",
    "Nunito" to "Nunito",
    "DM Serif Display" to "Serif",
)

private val googleFonts = androidx.compose.ui.text.googlefonts.GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = com.sonora.player.R.array.com_google_android_gms_fonts_certs,
)

/**
 * The family for [name]. Google Fonts are downloaded and cached by Play services (no app size cost); until one
 * arrives, or without Play services, text simply shows in the system font.
 */
fun appFontFamily(name: String): androidx.compose.ui.text.font.FontFamily {
    if (name == "system") return androidx.compose.ui.text.font.FontFamily.Default
    val font = androidx.compose.ui.text.googlefonts.GoogleFont(name)
    val weights = if (name == "DM Serif Display") listOf(FontWeight.Normal)
        else listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
    return androidx.compose.ui.text.font.FontFamily(weights.map { androidx.compose.ui.text.googlefonts.Font(font, googleFonts, it) })
}

/** The app's font, for the few places with their own text styles (lyrics). */
val LocalAppFontFamily = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.text.font.FontFamily> {
    androidx.compose.ui.text.font.FontFamily.Default
}

/** Every style of [t] in [family]. */
private fun Typography.withFont(family: androidx.compose.ui.text.font.FontFamily): Typography = copy(
    displayLarge = displayLarge.copy(fontFamily = family), displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family), headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family), headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family), titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family), bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family), bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family), labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

/** iOS-flavoured type scale: heavy large titles, tight tracking, comfortable body text. */
private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineLarge = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        headlineMedium = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp),
        bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp),
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun isDark(settings: AppSettings): Boolean = when (settings.themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun SonoraTheme(settings: AppSettings, accent: Color? = null, content: @Composable () -> Unit) {
    val dark = isDark(settings)
    val context = LocalContext.current
    var scheme: ColorScheme = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkScheme
        else -> LightScheme
    }
    // "Pure black" only matters for Material You; the Sonora dark theme is already true black.
    if (dark && settings.amoled && settings.dynamicColor) {
        scheme = scheme.copy(background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black)
    }
    // The music tints the app: the accent, the selected tab's drop, toggles and rings flow to the colours of the
    // song that's playing (Sonora's own volt when nothing is), over a second and a half.
    if (accent != null && !settings.dynamicColor) scheme = tintScheme(scheme, accent, dark)
    scheme = animateScheme(scheme)
    val family = androidx.compose.runtime.remember(settings.fontStyle) { appFontFamily(settings.fontStyle) }
    val typography = androidx.compose.runtime.remember(family) {
        if (settings.fontStyle == "system") AppTypography else AppTypography.withFont(family)
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalAppFontFamily provides family) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

/**
 * Sonora's scheme in the colours of [accent]: a vivid tone of its hue for highlights (bright on dark, deep for text
 * on light), with ink chosen for contrast. Greys and near-blacks keep Sonora's own volt.
 */
fun tintScheme(base: ColorScheme, accent: Color, dark: Boolean): ColorScheme {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(accent.toArgb(), hsv)
    if (hsv[1] < 0.18f || hsv[2] < 0.12f) return base
    val sat = hsv[1].coerceIn(0.5f, 0.88f)
    fun tone(s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], s, v)))
    fun ink(c: Color) = if (c.luminance() > 0.45f) Color.Black else Color.White
    val container = tone(sat * 0.92f, 1f)
    val primary = if (dark) container else tone(sat, 0.46f)
    return base.copy(
        primary = primary, onPrimary = ink(primary),
        primaryContainer = container, onPrimaryContainer = ink(container),
    )
}

@Composable
private fun animateScheme(s: ColorScheme): ColorScheme {
    val spec = androidx.compose.animation.core.tween<Color>(1500)
    @Composable fun a(c: Color) = androidx.compose.animation.animateColorAsState(c, spec, label = "scheme").value
    return s.copy(
        primary = a(s.primary), onPrimary = a(s.onPrimary),
        primaryContainer = a(s.primaryContainer), onPrimaryContainer = a(s.onPrimaryContainer),
    )
}

package com.mshemur.lingqfix

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Colours of the whole app (Settings → Чтение → «Цвета приложения»): "" = the system's (Material You on Android 12+),
 * else one of [APP_COLORS], a scheme built from its hue. Light / dark: «Тема приложения» ("" = as the system).
 */
class AppColor(val key: String, val name: String, val hue: Float, val sat: Float = 0.55f)

val APP_COLORS = listOf(
    AppColor("blue", "Синие", 215f),
    AppColor("teal", "Бирюзовые", 180f, 0.45f),
    AppColor("green", "Зелёные", 135f, 0.40f),
    AppColor("orange", "Оранжевые", 28f, 0.70f),
    AppColor("red", "Красные", 355f, 0.60f),
    AppColor("pink", "Розовые", 330f, 0.50f),
    AppColor("violet", "Фиолетовые", 265f, 0.45f),
    AppColor("grey", "Серые", 220f, 0.06f),
)

fun appColorOf(key: String): AppColor? = APP_COLORS.firstOrNull { it.key == key }

/** A tone of the hue: lightness 0..1 (as Material tones 0..100), saturation scaled by [s]. */
private fun tone(c: AppColor, l: Float, s: Float = 1f): Color = Color.hsl(c.hue, (c.sat * s).coerceIn(0f, 1f), l)

/** A full Material scheme from the colour's hue: primary, secondary (less saturated), tertiary (hue + 60°), surfaces. */
fun seedScheme(c: AppColor, dark: Boolean): ColorScheme {
    val t3 = AppColor(c.key, c.name, (c.hue + 60f) % 360f, c.sat)
    fun n(l: Float) = tone(c, l, 0.18f)          // neutral surfaces with a hint of the hue
    fun nv(l: Float) = tone(c, l, 0.30f)
    return if (!dark) lightColorScheme(
        primary = tone(c, 0.40f), onPrimary = Color.White,
        primaryContainer = tone(c, 0.90f), onPrimaryContainer = tone(c, 0.12f),
        secondary = tone(c, 0.40f, 0.4f), onSecondary = Color.White,
        secondaryContainer = tone(c, 0.90f, 0.5f), onSecondaryContainer = tone(c, 0.12f, 0.5f),
        tertiary = tone(t3, 0.40f), onTertiary = Color.White,
        tertiaryContainer = tone(t3, 0.90f), onTertiaryContainer = tone(t3, 0.12f),
        background = n(0.98f), onBackground = n(0.10f),
        surface = n(0.98f), onSurface = n(0.10f),
        surfaceVariant = nv(0.90f), onSurfaceVariant = nv(0.30f),
        surfaceTint = tone(c, 0.40f),
        outline = nv(0.50f), outlineVariant = nv(0.80f),
        surfaceBright = n(0.98f), surfaceDim = n(0.87f),
        surfaceContainerLowest = Color.White, surfaceContainerLow = n(0.96f), surfaceContainer = n(0.94f),
        surfaceContainerHigh = n(0.92f), surfaceContainerHighest = n(0.90f),
        inverseSurface = n(0.20f), inverseOnSurface = n(0.95f), inversePrimary = tone(c, 0.80f),
    ) else darkColorScheme(
        primary = tone(c, 0.80f), onPrimary = tone(c, 0.20f),
        primaryContainer = tone(c, 0.30f), onPrimaryContainer = tone(c, 0.90f),
        secondary = tone(c, 0.80f, 0.4f), onSecondary = tone(c, 0.20f, 0.4f),
        secondaryContainer = tone(c, 0.30f, 0.5f), onSecondaryContainer = tone(c, 0.90f, 0.5f),
        tertiary = tone(t3, 0.80f), onTertiary = tone(t3, 0.20f),
        tertiaryContainer = tone(t3, 0.30f), onTertiaryContainer = tone(t3, 0.90f),
        background = n(0.06f), onBackground = n(0.90f),
        surface = n(0.06f), onSurface = n(0.90f),
        surfaceVariant = nv(0.30f), onSurfaceVariant = nv(0.80f),
        surfaceTint = tone(c, 0.80f),
        outline = nv(0.60f), outlineVariant = nv(0.30f),
        surfaceBright = n(0.24f), surfaceDim = n(0.06f),
        surfaceContainerLowest = n(0.04f), surfaceContainerLow = n(0.10f), surfaceContainer = n(0.12f),
        surfaceContainerHigh = n(0.17f), surfaceContainerHighest = n(0.22f),
        inverseSurface = n(0.90f), inverseOnSurface = n(0.20f), inversePrimary = tone(c, 0.40f),
    )
}

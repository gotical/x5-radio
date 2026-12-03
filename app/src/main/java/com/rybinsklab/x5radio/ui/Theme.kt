package com.rybinsklab.x5radio.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.rybinsklab.x5radio.AppSettings

// Фирменные цвета РыбинскLAB (rybinsklab.ru)
val RyblabNeon = Color(0xFF00FF84)   // неоновый зелёный
val RyblabBlue = Color(0xFF4A7CFF)   // сине-фиолетовый
val RyblabViolet = Color(0xFF7B4AFF) // фиолет для градиентов
val RyblabBg = Color(0xFF0F172A)     // тёмный фон
val RyblabSurface = Color(0xFF16223C)
val RyblabSurfaceHi = Color(0xFF1D2B4F)
val RyblabAmber = Color(0xFFF59E0B)

/** Градиент hero-блоков (карточка частоты, шапки экранов) — как в современных дашбордах. */
val HeroGradient = Brush.linearGradient(listOf(RyblabBlue, RyblabViolet))

// семантические тинты для чипов иконок (читаемы и на тёмном, и на светлом)
val TintBlue = Color(0xFF4A7CFF)
val TintGreen = Color(0xFF00C46A)
val TintPink = Color(0xFFFF5D8F)
val TintAmber = Color(0xFFF59E0B)
val TintViolet = Color(0xFF9B6BFF)

/** Единая система скруглений: карточки 20, плитки/кнопки 16, чипы 12. */
private val RyblabShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Акцентный цвет режима приёмника: FM синий, AM неон, SSB янтарный (для тёмного фона/hero). */
fun modeColor(mode: String?): Color = when (mode) {
    "FM" -> RyblabBlue
    "AM" -> RyblabNeon
    "LSB", "USB" -> RyblabAmber
    else -> RyblabNeon
}

/**
 * Акцент режима, читаемый в ТЕКУЩЕЙ теме: неон и яркий синий на белом
 * разваливаются, поэтому в светлой теме — приглушённые варианты.
 */
@Composable
fun modeAccent(mode: String?): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) modeColor(mode) else when (mode) {
        "FM" -> Color(0xFF3B62E0)
        "AM" -> Color(0xFF00A85C)
        "LSB", "USB" -> Color(0xFFD97706)
        else -> Color(0xFF00A85C)
    }
}

private val DarkScheme = darkColorScheme(
    primary = RyblabNeon,
    onPrimary = Color(0xFF04240F),
    secondary = RyblabBlue,
    onSecondary = Color.White,
    background = RyblabBg,
    onBackground = Color(0xFFE8EEF9),
    surface = RyblabSurface,
    onSurface = Color(0xFFE8EEF9),
    surfaceVariant = RyblabSurfaceHi,
    onSurfaceVariant = Color(0xFF9DB2D6),
    error = Color(0xFFFF5D5D),
    outline = Color(0xFF31456E),
)

/** AMOLED: чистый чёрный фон, карточки чуть светлее — экономит OLED и выглядит глубже. */
private val AmoledScheme = darkColorScheme(
    primary = RyblabNeon,
    onPrimary = Color(0xFF04240F),
    secondary = RyblabBlue,
    onSecondary = Color.White,
    background = Color(0xFF000000),
    onBackground = Color(0xFFE8EEF9),
    surface = Color(0xFF0C0F16),
    onSurface = Color(0xFFE8EEF9),
    surfaceVariant = Color(0xFF161B26),
    onSurfaceVariant = Color(0xFF939FC0),
    error = Color(0xFFFF5D5D),
    outline = Color(0xFF28304A),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF00A85C),
    onPrimary = Color.White,
    secondary = Color(0xFF3B62E0),
    onSecondary = Color.White,
    background = Color(0xFFF6F9FF),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE4ECFB),
    onSurfaceVariant = Color(0xFF44536F),
    error = Color(0xFFD93636),
    outline = Color(0xFFB9C6DE),
)

@Composable
fun RyblabTheme(settings: AppSettings? = null, content: @Composable () -> Unit) {
    val scheme = when (settings?.theme ?: AppSettings.THEME_DARK) {
        AppSettings.THEME_AMOLED -> AmoledScheme
        AppSettings.THEME_SYSTEM -> if (isSystemInDarkTheme()) DarkScheme else LightScheme
        else -> DarkScheme
    }
    MaterialTheme(colorScheme = scheme, shapes = RyblabShapes, content = content)
}

package com.rybinsklab.x5radio.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Фирменные цвета РыбинскLAB (rybinsklab.ru)
val RyblabNeon = Color(0xFF00FF84)   // неоновый зелёный
val RyblabBlue = Color(0xFF4A7CFF)   // сине-фиолетовый
val RyblabBg = Color(0xFF0F172A)     // тёмный фон
val RyblabSurface = Color(0xFF16223C)
val RyblabSurfaceHi = Color(0xFF1D2B4F)
val RyblabAmber = Color(0xFFF59E0B)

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
)

@Composable
fun RyblabTheme(content: @Composable () -> Unit) {
    // радио — всегда тёмная тема
    MaterialTheme(colorScheme = DarkScheme, content = content)
}

package com.rybinsklab.x5radio.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.Bands
import com.rybinsklab.x5radio.Haptics
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Band-лента — логарифмическая шкала эфира 0.15–108 МГц.
 *
 * Диапазоны приёмника (без ALL) нарисованы цветами своих режимов
 * (FM синий, AM неон, SSB янтарный), узкие полосы поверх широких.
 * Маркер — текущая частота, плавно скользит. Тап — сразу настроиться
 * на эту частоту (диапазон подберёт goToHz), драг — плавно съехать
 * по шкале и настроиться на отпускании. Слева направо: ДВ/СВ/КВ/FM.
 */
@Composable
fun BandRibbon(
    freqHz: Long,
    mode: String,
    onHz: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onHero: Boolean = false,
) {
    val textMeasurer = rememberTextMeasurer()
    val ctx = LocalContext.current
    // на градиентном hero текст ленты светлый, дорожка полупрозрачно-белая
    val labelColor = if (onHero) Color.White.copy(alpha = 0.75f)
    else MaterialTheme.colorScheme.onSurfaceVariant
    val inkColor = if (onHero) Color.White else MaterialTheme.colorScheme.onSurface

    val accent = if (onHero) modeColor(mode) else modeAccent(mode)
    // палитру сегментов считаем ЗАРАНЕЕ: modeAccent composable-ный,
    // внутри Canvas его вызывать нельзя
    val segAm = if (onHero) modeColor("AM") else modeAccent("AM")
    val segFm = if (onHero) modeColor("FM") else modeAccent("FM")
    val segSsb = if (onHero) modeColor("LSB") else modeAccent("LSB")
    val segColorFor = { m: String ->
        when (m) { "FM" -> segFm; "AM" -> segAm; else -> segSsb }
    }
    val markerX by animateFloatAsState(
        targetValue = fToX(freqHz.toFloat()),
        animationSpec = tween(280),
        label = "ribbonMarker"
    )

    // локальное смещение при драге: пока тянем — маркер на пальце, на отпускании тюнинг
    var dragHz by remember { mutableStateOf<Long?>(null) }
    var lastTickX by remember { mutableFloatStateOf(0f) }
    val shownHz = dragHz ?: freqHz

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { pos ->
                        val hz = snapToBand(
                            xToHz(pos.x.coerceIn(0f, size.width.toFloat()), size.width.toFloat())
                        )
                        Haptics.tick(ctx)
                        onHz(hz)
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        dragHz = xToHz(pos.x.coerceIn(0f, size.width.toFloat()), size.width.toFloat())
                        lastTickX = pos.x
                    },
                    onDragEnd = {
                        dragHz?.let {
                            if (abs(it - freqHz) > 500) {
                                Haptics.tick(ctx)
                                onHz(snapToBand(it))
                            }
                        }
                        dragHz = null
                    },
                    onDragCancel = { dragHz = null },
                    onDrag = { change, _ ->
                        val w = size.width.toFloat()
                        val x = change.position.x.coerceIn(0f, w)
                        dragHz = xToHz(x, w)
                        // тик хаптикой каждые ~5% шкалы
                        if (abs(x - lastTickX) > w * 0.05f) {
                            Haptics.tick(ctx)
                            lastTickX = x
                        }
                    }
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val trackTop = 6.dp.toPx()
        val trackBottom = h - 16.dp.toPx()
        val trackH = trackBottom - trackTop

        // дорожка-фон
        drawRoundRect(
            color = Color.White.copy(alpha = if (onHero) 0.14f else 0.05f),
            topLeft = Offset(0f, trackTop),
            size = Size(w, trackH),
            cornerRadius = CornerRadius(10.dp.toPx())
        )

        // сегменты диапазонов: широкие снизу, узкие поверх.
        // fToX даёт ДОЛЮ 0..1 — в DrawScope координатах умножаем на ширину.
        val segments = Bands.bands
            .filter { it.name != "ALL" }
            .sortedByDescending { it.maxHz - it.minHz }
        for (b in segments) {
            val x1 = fToX(b.minHz.toFloat()) * w
            val x2 = fToX(b.maxHz.toFloat()) * w
            if (x2 - x1 < 1.5f) continue
            val isCurrent = shownHz >= b.minHz && shownHz <= b.maxHz
            val base = segColorFor(b.defaultMode)
            // на градиенте осветляем цвет сегмента, иначе синий тонет в синем
            val fill = if (onHero) lerpColor(base, Color.White, 0.45f) else base
            drawRoundRect(
                color = fill.copy(alpha = if (isCurrent) (if (onHero) 0.85f else 0.62f) else (if (onHero) 0.45f else 0.30f)),
                topLeft = Offset(x1, trackTop),
                size = Size(x2 - x1, trackH),
                cornerRadius = CornerRadius(4.dp.toPx())
            )
            // подпись диапазона, если влезает (текст уже самого сегмента не рисуем)
            if (x2 - x1 > 44.dp.toPx()) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = if (Bands.bandsByName(b.name).size > 1) "${b.name} ${b.defaultMode.take(1)}" else b.name,
                    topLeft = Offset(x1 + 3.dp.toPx(), trackTop + trackH / 2 - 9.sp.toPx() / 2 - 2.sp.toPx()),
                    style = TextStyle(fontSize = 9.sp, color = inkColor.copy(alpha = 0.9f))
                )
            }
        }

        // деления лог-шкалы
        for (t in listOf(200_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L, 10_000_000L, 20_000_000L, 50_000_000L, 100_000_000L)) {
            val x = fToX(t.toFloat()) * w
            drawLine(
                color = labelColor.copy(alpha = 0.5f),
                start = Offset(x, trackBottom),
                end = Offset(x, trackBottom + 5.dp.toPx()),
                strokeWidth = 1.dp.toPx()
            )
            val label = if (t >= 1_000_000) "${t / 1_000_000}" else "${t / 100_000}"
            drawText(
                textMeasurer = textMeasurer,
                text = if (t >= 1_000_000) label else "0.$label",
                topLeft = Offset(
                    (x - 8.dp.toPx()).coerceIn(0f, w - 18.dp.toPx()),
                    trackBottom + 5.dp.toPx()
                ),
                style = TextStyle(fontSize = 8.sp, color = labelColor)
            )
        }

        // маркер текущей частоты
        val mx = (if (dragHz != null) fToX(shownHz.toFloat()) else markerX) * w
        drawLine(
            color = accent,
            start = Offset(mx, trackTop - 3.dp.toPx()),
            end = Offset(mx, trackBottom + 2.dp.toPx()),
            strokeWidth = 2.5.dp.toPx()
        )
        drawCircle(
            color = accent,
            radius = 5.dp.toPx(),
            center = Offset(mx, trackTop)
        )
    }
}


/** Частота вне всех диапазонов (зазор 30–64 МГц) → край ближайшего диапазона. */
private fun snapToBand(hz: Long): Long {
    if (Bands.bandFor(hz, null) != null) return hz
    val nearest = Bands.bands.filter { it.name != "ALL" }.minByOrNull { b ->
        minOf(kotlin.math.abs(b.minHz - hz), kotlin.math.abs(b.maxHz - hz))
    } ?: return hz
    return if (kotlin.math.abs(nearest.minHz - hz) < kotlin.math.abs(nearest.maxHz - hz))
        nearest.minHz else nearest.maxHz
}

// лог-шкала 0.15–108 МГц
private const val F_MIN = 150_000f
private const val F_MAX = 108_000_000f
private val L_MIN = log10(F_MIN)
private val L_MAX = log10(F_MAX)

/** Смешать два цвета (t = 0..1 → от a к b). */
private fun lerpColor(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha
)

private fun fToX(f: Float): Float =
    ((log10(max(f, F_MIN)) - L_MIN) / (L_MAX - L_MIN)).toFloat()

/** Обратное преобразование: абсолютные пиксели + ширина канвы → частота, Гц. */
private fun xToHz(xPx: Float, widthPx: Float): Long {
    val frac = (xPx / widthPx).coerceIn(0f, 1f)
    return (F_MIN * 10f.pow((L_MAX - L_MIN) * frac)).toLong()
}

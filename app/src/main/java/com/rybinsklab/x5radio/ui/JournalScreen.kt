package com.rybinsklab.x5radio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.LogRow
import com.rybinsklab.x5radio.RadioViewModel
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Локальный журнал эфира: что, когда и на каком сигнале слушали.
 * Плюс спектрограмма (waterfall) последнего скана.
 */
@Composable
fun JournalScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val rows by vm.logRows.collectAsState()
    val count by vm.logCount.collectAsState()
    val ctx = LocalContext.current

    var section by rememberSaveable { mutableStateOf(0) }
    var csv by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val data = csv
        if (uri != null && data != null) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(data.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { vm.notify("Лог сохранён в CSV") }
                .onFailure { vm.notify("Не удалось сохранить: ${it.message}") }
        }
        csv = null
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 8.dp)
        ) {
            FilterChip(
                selected = section == 0,
                onClick = { section = 0 },
                label = { Text("История") },
                leadingIcon = { if (section == 0) Icon(Icons.Rounded.History, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = section == 1,
                onClick = { section = 1 },
                label = { Text("Спектрограмма") },
                leadingIcon = { if (section == 1) Icon(Icons.Rounded.GraphicEq, null, Modifier.size(16.dp)) }
            )
        }

        when (section) {
            0 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionTile(Icons.Rounded.Refresh, "Обновить", Modifier.weight(1f)) { vm.refreshLog() }
                    ActionTile(Icons.Rounded.FileDownload, "CSV", Modifier.weight(1f)) {
                        csv = vm.buildLogCsv()
                        exportLauncher.launch("ryblab-radio-log.csv")
                    }
                    ActionTile(Icons.Rounded.Delete, "Очистить", Modifier.weight(1f)) { vm.clearLog() }
                }
                Text(
                    "Записей: $count",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rows.isEmpty()) {
                    Card(shape = RoundedCornerShape(20.dp)) {
                        Text(
                            "Журнал пуст.\n\nЗдесь появляется каждая смена частоты или режима — " +
                                    "со временем, уровнем сигнала и напряжением батареи. " +
                                    "Потом можно посмотреть статистику или отдать CSV.",
                            modifier = Modifier.padding(14.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(rows) { r -> LogRowCard(r) { vm.goToKhz(r.freqKhz) } }
                }
            }
            1 -> WaterfallSection(vm)
        }
    }
}

@Composable
fun LogRowCard(r: LogRow, onClick: () -> Unit) {
    val fmt = remember { SimpleDateFormat("dd.MM HH:mm:ss", Locale.US) }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${r.freqKhz}",
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                modifier = Modifier.width(64.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    listOfNotNull(
                        r.band.ifBlank { null },
                        r.mode.ifBlank { null },
                        "S${r.rssi}",
                        if (r.snr > 0) "SNR${r.snr}" else null
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    fmt.format(java.util.Date(r.ts)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "%.2f V".format(r.volt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Спектрограмма (waterfall) последнего скана: частота по X, время по Y,
 * цвет — уровень сигнала.
 */
@Composable
fun WaterfallSection(vm: RadioViewModel) {
    val points by vm.waterfall.collectAsState()
    val ctx = LocalContext.current
    var csv by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val data = csv
        if (uri != null && data != null) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(data.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { vm.notify("Спектрограмма сохранена") }
                .onFailure { vm.notify("Не удалось сохранить: ${it.message}") }
        }
        csv = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(Icons.Rounded.FileDownload, "CSV", Modifier.weight(1f)) {
                csv = vm.buildWaterfallCsv()
                exportLauncher.launch("ryblab-radio-waterfall.csv")
            }
            ActionTile(Icons.Rounded.Refresh, "Очистить", Modifier.weight(1f)) {
                vm.clearWaterfall()
            }
        }

        if (points.isEmpty()) {
            Card(shape = RoundedCornerShape(20.dp)) {
                Text(
                    "Спектрограмма пуста.\n\nЗапустите скан в разделе «Эфир» — точки измерений " +
                            "накапливаются здесь по мере прохода по диапазону. " +
                            "По горизонтали — частота, по вертикали — время, цвет — уровень сигнала.",
                    modifier = Modifier.padding(14.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            WaterfallCanvas(points)
            Text(
                "Накоплено точек: ${points.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Рисунок спектрограммы: X — частота, Y — порядок измерений, цвет — RSSI. */
@Composable
fun WaterfallCanvas(points: List<Triple<Int, Int, Int>>) {
    if (points.isEmpty()) return
    val minF = points.minOf { it.first }
    val maxF = points.maxOf { it.first }
    val spanF = (maxF - minF).coerceAtLeast(1)

    val bmp: ImageBitmap = remember(points) {
        // столбцы — частота, строки — время (сверху свежее)
        val cols = 160
        val rows = 120
        val img = android.graphics.Bitmap.createBitmap(cols, rows, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(img)
        canvas.drawColor(android.graphics.Color.BLACK)
        val paint = android.graphics.Paint()
        val perCol = points.groupBy { it.first }
        val ordered = points.sortedBy { it.second }
        ordered.forEachIndexed { idx, p ->
            val col = ((p.first - minF) * (cols - 1) / spanF).coerceIn(0, cols - 1)
            val row = rows - 1 - (idx * (rows - 1) / ordered.size.coerceAtLeast(1))
            // RSSI 0..127 → синий..зелёный..жёлтый
            val v = p.third.coerceIn(0, 127) / 127f
            val c = when {
                v < 0.5f -> Color.Blue.copy(alpha = 0.25f + v).toArgb()
                v < 0.8f -> Color(0xFF00FF84.toInt()).copy(alpha = 0.4f + (v - 0.5f) * 2f).toArgb()
                else -> Color(0xFFFFC107.toInt()).copy(alpha = 0.8f + (v - 0.8f) * 5f).toArgb()
            }
            paint.color = c
            canvas.drawPoint(col.toFloat(), row.toFloat(), paint)
        }
        img.asImageBitmap()
    }

    Card(shape = RoundedCornerShape(12.dp)) {
        androidx.compose.foundation.Image(
            bitmap = bmp,
            contentDescription = "Спектрограмма",
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .padding(6.dp)
        )
    }
    Text(
        "Диапазон: $minF – $maxF кГц",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(),
    (red * 255).toInt(),
    (green * 255).toInt(),
    (blue * 255).toInt()
)

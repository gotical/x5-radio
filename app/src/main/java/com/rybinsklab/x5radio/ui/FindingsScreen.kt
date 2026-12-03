package com.rybinsklab.x5radio.ui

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.FindingsApi
import com.rybinsklab.x5radio.RadioViewModel
import java.util.TimeZone

/**
 * Диалог «Находка»: сердечко на главном экране.
 *
 * Порядок работы:
 *  1) выбрать слот в памяти приёмника (куда записать находку);
 *  2) отметить публикацию в общем онлайн-дневнике;
 *  3) приложение пишет слот в приёмник и отправляет запись на сервер.
 */
@Composable
fun FindSignalDialog(vm: RadioViewModel, onDismiss: () -> Unit) {
    val dm by vm.display.collectAsState()
    val slots by vm.slots.collectAsState()
    val ctx = LocalContext.current

    var slot by remember { mutableIntStateOf(1) }
    var publish by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    val tz = remember { TimeZone.getDefault().id }
    val hasCoords = vm.lat != 58.053199 || vm.lon != 38.762105

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Favorite, contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Найден сигнал")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${dm.freqHz / 1000} кГц · ${dm.mode} · ${dm.band}",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "Записать в память приёмника и/или опубликовать в общий дневник находок.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider()

                // выбор слота
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Слот:", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(10.dp))
                    FilledTonalIconButton(
                        onClick = { if (slot > 1) slot-- },
                        enabled = !busy,
                        modifier = Modifier.size(34.dp)
                    ) { Icon(Icons.Rounded.Remove, null, Modifier.size(16.dp)) }
                    Text(
                        "%02d".format(slot),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                    FilledTonalIconButton(
                        onClick = { if (slot < 99) slot++ },
                        enabled = !busy,
                        modifier = Modifier.size(34.dp)
                    ) { Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)) }
                }

                // публикация
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = publish,
                        onCheckedChange = { publish = it },
                        enabled = !busy
                    )
                    Column {
                        Text("Опубликовать в онлайн-дневник", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Частота, модуляция, координаты и часовой пояс ($tz)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!hasCoords) {
                    Text(
                        "Координаты не определены — будет использована точка по умолчанию (Рыбинск). " +
                                "Нажмите GPS в разделе «Эфир».",
                        style = MaterialTheme.typography.labelSmall,
                        color = RyblabAmber
                    )
                }

                status?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    status = "Сохраняю…"
                    vm.recordFinding(
                        slotIndex = slot,
                        publishOnline = publish,
                        onResult = { ok, msg ->
                            busy = false
                            status = msg
                            if (ok) {
                                // публикуем слот и закрываем диалог с задержкой
                                vm.notify(msg)
                            }
                        }
                    )
                }
            ) { Text(if (busy) "…" else "Записать") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Отмена") }
        }
    )
}

/**
 * Онлайн-журнал находок: общий для всех пользователей приложения.
 * По координатам открывается любая установленная карта, по частоте —
 * приёмник настраивается на эту частоту.
 */
@Composable
fun OnlineJournalScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val findings by vm.onlineFindings.collectAsState()
    val loading by vm.onlineLoading.collectAsState()
    val onlineTotal by vm.onlineTotal.collectAsState()

    LaunchedEffect(Unit) { vm.refreshOnlineFindings() }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Card(shape = RoundedCornerShape(20.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Public, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Общий дневник находок",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (onlineTotal > 0) "Записей в журнале: $onlineTotal"
                        else "Записей пока нет",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { vm.refreshOnlineFindings() }, enabled = !loading) {
                    if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, "Обновить")
                }
            }
        }

        Text(
            "Координаты открывают карту, частота — настраивает приёмник.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(findings) { f ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${f.freq_khz}",
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                modifier = Modifier
                                    .clickable { vm.goToKhz(f.freq_khz) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                listOfNotNull(
                                    f.mode.ifBlank { null },
                                    f.band.ifBlank { null },
                                    "S${f.rssi}",
                                    if (f.snr > 0) "SNR${f.snr}" else null
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                formatFindingTime(f),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // координаты → карта
                            if (f.lat != 0.0 || f.lon != 0.0) {
                                AssistChip(
                                    onClick = { vm.openMap(ctx, f.lat, f.lon) },
                                    label = {
                                        Text(
                                            "%.4f, %.4f".format(f.lat, f.lon),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Place, null, Modifier.size(14.dp))
                                    }
                                )
                            }
                            // частота → приёмник
                            AssistChip(
                                onClick = { vm.goToKhz(f.freq_khz) },
                                label = {
                                    Text("Настроить", style = MaterialTheme.typography.labelSmall)
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Radio, null, Modifier.size(14.dp))
                                }
                            )
                            AssistChip(
                                onClick = { vm.publishFindingFromOnline(f) },
                                label = {
                                    Text("В слот", style = MaterialTheme.typography.labelSmall)
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.SdStorage, null, Modifier.size(14.dp))
                                }
                            )
                        }
                        if (f.tz.isNotBlank()) {
                            Text(
                                "Часовой пояс: ${f.tz}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Время записи: локальное для пользователя + часовой пояс автора. */
private fun formatFindingTime(f: FindingsApi.Finding): String {
    val tz = runCatching { TimeZone.getTimeZone(f.tz) }.getOrNull()
    val fmt = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.US)
    if (tz != null) fmt.timeZone = tz
    return runCatching { fmt.format(java.util.Date(f.created_at * 1000)) }.getOrDefault("")
}

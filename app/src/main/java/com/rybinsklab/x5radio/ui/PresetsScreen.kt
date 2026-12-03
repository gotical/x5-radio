package com.rybinsklab.x5radio.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.Preset
import com.rybinsklab.x5radio.RadioViewModel

/**
 * Пресеты пользователя: в отличие от слотов приёмника (9 символов, латиница)
 * здесь можно писать нормальные названия, ставить теги и отмечать избранное.
 */
@Composable
fun PresetsScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val presets by vm.presets.collectAsState()
    val ctx = LocalContext.current

    var query by rememberSaveable { mutableStateOf("") }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Preset?>(null) }
    var adding by remember { mutableStateOf(false) }
    var qrData by remember { mutableStateOf<String?>(null) }
    var showCloud by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refreshPresets() }

    val filtered = remember(presets, query, onlyFav) {
        presets.filter { p ->
            (if (onlyFav) p.fav else true) &&
                (query.isBlank() ||
                    p.name.contains(query, true) ||
                    p.tags.contains(query, true) ||
                    p.freqKhz.toString().contains(query) ||
                    p.notes.contains(query, true))
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(vm.exportPresetsText().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { vm.notify("Пресеты сохранены") }
                .onFailure { vm.notify("Не удалось сохранить: ${it.message}") }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { bytes ->
                    vm.importPresetsText(bytes.toString(Charsets.UTF_8))
                }
            }.onFailure { vm.notify("Не удалось прочитать: ${it.message}") }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(Icons.Rounded.Add, "Добавить", Modifier.weight(1f), tint = TintGreen) { adding = true }
            ActionTile(Icons.Rounded.QrCode2, "QR", Modifier.weight(1f), tint = TintBlue) {
                qrData = vm.exportPresetsText()
            }
            ActionTile(Icons.Rounded.CloudSync, "Облако", Modifier.weight(1f), tint = TintViolet) {
                showCloud = true
                vm.cloudRefreshList()
            }
            ActionTile(Icons.Rounded.FileDownload, "Экспорт", Modifier.weight(1f), tint = TintAmber) {
                exportLauncher.launch("ryblab-radio-presets.json")
            }
            ActionTile(Icons.Rounded.FileUpload, "Импорт", Modifier.weight(1f), tint = TintPink) {
                importLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Поиск: имя, тег, частота") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            FilterChip(
                selected = onlyFav,
                onClick = { onlyFav = !onlyFav },
                label = { Text("Избранное") },
                leadingIcon = {
                    Icon(
                        if (onlyFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        null, Modifier.size(16.dp)
                    )
                }
            )
        }

        if (presets.isEmpty()) {
            Card(shape = RoundedCornerShape(20.dp)) {
                Text(
                    "Пресетов пока нет.\n\nЭто ваши личные станции: здесь можно писать полные названия " +
                            "(в отличие от слотов приёмника, где лимит 9 символов латиницей), " +
                            "задавать теги и отмечать избранное.\n\n" +
                            "«Добавить» — создать пресет из текущей частоты.",
                    modifier = Modifier.padding(14.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered) { p ->
                PresetCard(
                    p = p,
                    onGo = { vm.goToKhz(p.freqKhz) },
                    onFav = { vm.togglePresetFav(p) },
                    onEdit = { editing = p },
                    onDelete = { vm.deletePreset(p.id) }
                )
            }
        }
    }

    if (adding) {
        PresetEditDialog(
            preset = null,
            onOk = { freq, band, mode, name, tags, fav, notes ->
                adding = false
                vm.savePreset(null, freq, band, mode, name, tags, fav, notes)
            },
            onDismiss = { adding = false }
        )
    }
    editing?.let { p ->
        PresetEditDialog(
            preset = p,
            onOk = { freq, band, mode, name, tags, fav, notes ->
                editing = null
                vm.savePreset(p.id, freq, band, mode, name, tags, fav, notes)
            },
            onDismiss = { editing = null }
        )
    }

    qrData?.let { data ->
        QrDialog(data = data, onDismiss = { qrData = null })
    }
    if (showCloud) {
        CloudDialog(vm = vm, onDismiss = { showCloud = false })
    }
}

@Composable
fun PresetCard(
    p: Preset,
    onGo: () -> Unit,
    onFav: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${p.freqKhz}",
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                modifier = Modifier.width(64.dp)
            )
            Column(Modifier.weight(1f).clickable(onClick = onGo)) {
                Text(
                    p.name.ifBlank { "(без имени)" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    listOfNotNull(
                        p.band.ifBlank { null },
                        p.mode.ifBlank { null },
                        p.tags.ifBlank { null }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(onClick = onFav, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (p.fav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    "Избранное",
                    tint = if (p.fav) RyblabAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onGo, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.PlayArrow, "Перейти", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Edit, "Править", modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Delete, "Удалить", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun PresetEditDialog(
    preset: Preset?,
    onOk: (Int, String, String, String, String, Boolean, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var freq by remember { mutableStateOf((preset?.freqKhz ?: 0).toString()) }
    var name by remember { mutableStateOf(preset?.name ?: "") }
    var tags by remember { mutableStateOf(preset?.tags ?: "") }
    var notes by remember { mutableStateOf(preset?.notes ?: "") }
    var fav by remember { mutableStateOf(preset?.fav ?: false) }
    var mode by remember { mutableStateOf(preset?.mode ?: "AM") }
    val modes = listOf("AM", "FM", "LSB", "USB")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (preset == null) "Новый пресет" else "Пресет") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = freq,
                    onValueChange = { freq = it.filter { c -> c.isDigit() } },
                    label = { Text("Частота, кГц") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes.forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m) })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название (любые символы)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Теги через запятую: вещание, dx, маяк") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Заметка (необязательно)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = fav, onCheckedChange = { fav = it })
                    Text("В избранное")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val f = freq.toIntOrNull() ?: return@TextButton
                val band = com.rybinsklab.x5radio.Bands.bandFor(f * 1000L, mode)?.name ?: ""
                onOk(f, band, mode, name, tags, fav, notes)
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/** Диалог с QR-кодом набора пресетов. */
@Composable
fun QrDialog(data: String, onDismiss: () -> Unit) {
    val bmp = remember(data) { QrCodec.encode(data, 640) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QR пресетов") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (bmp != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "QR пресетов",
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .padding(8.dp)
                    )
                } else {
                    Text("Не удалось построить QR-код")
                }
                Text(
                    "Отсканируйте камерой на другом телефоне — пресеты перейдут в приложение.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Размер данных: ${data.length} символов",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

/**
 * Облачный бэкап: отправить снапшот (пресеты + слоты) на сервер и
 * скачать чужой — так пресеты переносятся между телефонами.
 */
@Composable
fun CloudDialog(vm: RadioViewModel, onDismiss: () -> Unit) {
    val snaps by vm.cloudSnaps.collectAsState()
    val busy = vm.cloudBusy
    val ctx = LocalContext.current
    val settings = remember { com.rybinsklab.x5radio.AppSettings.get(ctx) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Облако") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Снапшот: пресеты + слоты одним архивом на rybinsklab.ru. " +
                            "Это устройство: ${if (settings.deviceName.isBlank()) settings.deviceId else settings.deviceName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { vm.cloudPush() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.CloudUpload, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Отправить на сервер")
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
                Text(
                    "Снапшоты устройств",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                )
                if (snaps.isEmpty()) {
                    Text(
                        "Пока пусто — сначала отправь свой снапшот.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (s in snaps) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        s.deviceName.ifBlank { s.deviceId },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault())
                                            .format(java.util.Date(s.updatedAt)) +
                                                " · записей: ${s.count}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    onClick = { vm.cloudPull(s.deviceId); onDismiss() },
                                    enabled = !busy
                                ) { Text("Загрузить") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

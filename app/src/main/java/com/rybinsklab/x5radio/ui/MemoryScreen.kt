package com.rybinsklab.x5radio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.Protocol
import com.rybinsklab.x5radio.RadioViewModel

@Composable
fun MemoryScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val slots by vm.slots.collectAsState()
    val ctx = LocalContext.current

    var showSave by remember { mutableStateOf(false) }
    var editSlot by remember { mutableStateOf<Protocol.MemorySlot?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    // поиск: имя слота, частота, диапазон, режим, номер
    val shownSlots = remember(slots, query) {
        val q = query.trim()
        if (q.isBlank()) slots
        else slots.filter { s ->
            s.name.contains(q, true) ||
                    s.band.contains(q, true) ||
                    s.mode.contains(q, true) ||
                    (s.freqHz / 1000).toString().contains(q) ||
                    s.index.toString().contains(q)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(vm.exportSlotsText().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { vm.clearToast(); vm.notify("Бэкап сохранён") }
                .onFailure { vm.notify("Не удалось сохранить: ${it.message}") }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { bytes ->
                    vm.importSlotsText(bytes.toString(Charsets.UTF_8))
                }
            }.onFailure { vm.notify("Не удалось прочитать: ${it.message}") }
        }
    }

    LaunchedEffect(Unit) { vm.requestSlotsOnce() }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(Icons.Rounded.Refresh, "Считать", Modifier.weight(1f), tint = TintBlue) { vm.refreshMemories() }
            ActionTile(Icons.Rounded.FileDownload, "Бэкап", Modifier.weight(1f), tint = TintGreen) {
                exportLauncher.launch("ryblab-radio-slots.json")
            }
            ActionTile(Icons.Rounded.FileUpload, "Восстановить", Modifier.weight(1f), tint = TintAmber) {
                importLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
            }
        }

        // поиск по 99 слотам: имя / частота / диапазон / режим / номер
        if (slots.size > 8) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Поиск: имя, частота, 41M…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (slots.isEmpty()) {
            Card(shape = RoundedCornerShape(20.dp)) {
                Text(
                    "Слоты приёмника пусты.\n\nНажмите «Прочитать» — забрать список из приёмника.\n" +
                            "«Записать» — сохранить текущую настройку в слот.\n" +
                            "«Бэкап» — выгрузить станции в JSON-файл на телефон.",
                    modifier = Modifier.padding(14.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shownSlots) { s ->
                SlotCard(
                    s = s,
                    onGo = { vm.goToSlot(s) },
                    onEdit = { editSlot = s },
                    onDelete = { vm.deleteSlot(s.index, s.band, s.mode) }
                )
            }
        }

        Button(
            onClick = { showSave = true },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
        ) {
            Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Записать текущую настройку", maxLines = 1)
        }
    }

    if (showSave) {
        SaveSlotDialog(
            onOk = { idx, name -> showSave = false; vm.saveSlot(idx, name) },
            onDismiss = { showSave = false }
        )
    }
    editSlot?.let { s ->
        EditSlotDialog(
            slot = s,
            onOk = { _, freqKhz, mode, name ->
                editSlot = null
                vm.editSlot(s, freqKhz, mode, name)
            },
            onDismiss = { editSlot = null }
        )
    }
}

@Composable
fun SlotCard(s: Protocol.MemorySlot, onGo: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "%02d".format(s.index),
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).clickable(onClick = onGo)) {
                Text(
                    if (s.name.isNotBlank()) s.name else "(без имени)",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold
                )
                Text(
                    "${s.band} · ${s.freqHz / 1000} кГц · ${s.mode}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
fun EditSlotDialog(slot: Protocol.MemorySlot, onOk: (Int, Int, String, String) -> Unit, onDismiss: () -> Unit) {
    var freq by remember { mutableStateOf((slot.freqHz / 1000).toString()) }
    var mode by remember { mutableStateOf(slot.mode) }
    var name by remember { mutableStateOf(slot.name) }
    val modes = listOf("AM", "FM", "LSB", "USB")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Слот ${slot.index}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = freq, onValueChange = { freq = it.filter { c -> c.isDigit() } },
                    label = { Text("Частота, кГц") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes.forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m) })
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(9) },
                    label = { Text("Имя (до 9, латиница)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val f = freq.toIntOrNull() ?: return@TextButton
                onOk(slot.index, f, mode, name)
            }) { Text("Сохранить в приёмник") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

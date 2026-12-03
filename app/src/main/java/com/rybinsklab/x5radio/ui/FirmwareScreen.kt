package com.rybinsklab.x5radio.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rybinsklab.x5radio.Firmware
import com.rybinsklab.x5radio.LinkState
import com.rybinsklab.x5radio.RadioViewModel

/** "v2.48" → 248, "v2.4" → 204, "" → 0. */
fun parseTag(tag: String): Int {
    val digits = tag.trim().removePrefix("v").removePrefix("V")
    val parts = digits.split('.').map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    return (parts.getOrNull(0) ?: 0) * 100 + (parts.getOrNull(1) ?: 0)
}

/** Анимированный статус-бар прошивки: градиент + бегущий блеск. */
@Composable
fun FlashBar(progress: Int, modifier: Modifier = Modifier) {
    val inf = rememberInfiniteTransition(label = "shine")
    val x by inf.animateFloat(
        initialValue = -0.4f, targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "x"
    )
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(12.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (progress > 0) {
            Box(
                Modifier
                    .fillMaxWidth(progress / 100f)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(listOf(RyblabBlue, RyblabNeon)))
            )
        } else {
            // неопределённая фаза: медленно идущая полоска
            Box(
                Modifier
                    .fillMaxWidth(0.3f)
                    .fillMaxHeight()
                    .offset(x = androidx.compose.ui.unit.Dp(x * 340f))
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, RyblabNeon, Color.Transparent)))
            )
        }
        // бегущий блеск
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.30f),
                            Color.Transparent
                        ),
                        start = androidx.compose.ui.geometry.Offset(x * 1200f - 300f, 0f),
                        end = androidx.compose.ui.geometry.Offset(x * 1200f + 300f, 0f)
                    )
                )
        )
    }
}

@Composable
fun FirmwareScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val releases by vm.releases.collectAsState()
    val busy by vm.fwBusy.collectAsState()
    val progress by vm.fwProgress.collectAsState()
    val status by vm.status.collectAsState()
    val savedFw by vm.savedFw.collectAsState()
    val dlBusy by vm.dlBusy.collectAsState()
    val dlProgress by vm.dlProgress.collectAsState()
    val usbBusy by vm.usbBusy.collectAsState()
    val usbProgress by vm.usbProgress.collectAsState()
    val usbLog by vm.usbLog.collectAsState()
    val bleState by vm.linkState.collectAsState()
    val ctx = LocalContext.current

    val prefs = remember { ctx.getSharedPreferences("ryblab_fw", Context.MODE_PRIVATE) }
    var ip by rememberSaveable { mutableStateOf(prefs.getString("ip", "192.168.1.99") ?: "192.168.1.99") }
    var variant by rememberSaveable { mutableStateOf(prefs.getString("variant", "ospi") ?: "ospi") }
    var showAllVariants by rememberSaveable { mutableStateOf(false) }
    var releaseQuery by rememberSaveable { mutableStateOf("") }
    var confirmFlash by remember { mutableStateOf<Pair<RadioViewModel.SavedFw, String>?>(null) }
    var suggestDialog by remember { mutableStateOf<RadioViewModel.SavedFw?>(null) }

    fun savePrefs() {
        prefs.edit().putString("ip", ip).putString("variant", variant).apply()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.importFwFromUri(uri) }

    LaunchedEffect(Unit) {
        if (releases.isEmpty()) vm.loadReleases()
        vm.refreshSavedFw()
    }

    // после успешного скачивания — диалог прошивки с автоопределением способа
    var prevDlBusy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(dlBusy) {
        if (prevDlBusy != null && dlBusy == null) {
            vm.refreshSavedFw()
            suggestDialog = vm.savedFw.value.firstOrNull()
        }
        prevDlBusy = dlBusy
    }

    val currentFw = status?.fw
    val flashing = busy != null || usbBusy != null

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ---- статус прошивки приёмника ----
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Прошивка приёмника",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        if (currentFw != null && currentFw > 0)
                            "ATS Mini v${currentFw / 100}.${"%02d".format(currentFw % 100)}"
                        else "не подключён",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = if (currentFw != null && currentFw > 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AssistChip(onClick = {}, label = { Text("плата: $variant") })
            }
        }

        // ---- анимированный процесс прошивки ----
        if (flashing) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bolt, null, tint = RyblabAmber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            (usbBusy ?: busy ?: "Прошивка…"),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    FlashBar(usbBusy?.let { usbProgress } ?: progress)
                    if (usbLog.isNotEmpty() && usbBusy != null) {
                        Text(
                            usbLog.takeLast(6).joinToString("\n"),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.heightIn(max = 140.dp)
                        )
                    }
                }
            }
        }

        // ---- шаг 1: репозиторий → скачать в библиотеку ----
        SectionHeader(
            num = "1",
            title = "Загрузить прошивку",
            subtitle = "из репозитория в библиотеку телефона",
            trailing = {
                FilterChip(
                    selected = showAllVariants,
                    onClick = { showAllVariants = !showAllVariants },
                    label = { Text("все") }
                )
                IconButton(onClick = { vm.loadReleases() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                }
            }
        )
        OutlinedTextField(
            value = releaseQuery,
            onValueChange = { releaseQuery = it },
            label = { Text("Поиск версии (напр. 2.4)") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        if (releases.isEmpty() && dlBusy == null) {
            Text("Загружаю релизы…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val latest = releases.firstOrNull()
        val latestVer = latest?.let { parseTag(it.tagName) } ?: 0
        val curVer = currentFw ?: 0
        if (latest != null && curVer in 1 until latestVer) {
            val updAsset = latest.assets.firstOrNull { it.name.contains("ota.bin") && it.name.contains(variant) }
            if (updAsset != null) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Доступно обновление  v${curVer / 100}.${"%02d".format(curVer % 100)}  →  ${latest.tagName}",
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary
                        )
                        Button(
                            onClick = { vm.downloadFirmware(updAsset.url, updAsset.name) },
                            enabled = dlBusy == null,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Скачать ${updAsset.name}", maxLines = 1)
                        }
                    }
                }
            }
        } else if (latest != null && curVer >= latestVer && curVer > 0) {
            Text(
                "✓ Установлена актуальная прошивка (v${curVer / 100}.${"%02d".format(curVer % 100)})",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary
            )
        }

        if (dlBusy != null) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Download, null, tint = RyblabBlue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(dlBusy!!, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                    FlashBar(dlProgress)
                }
            }
        }

        val shownReleases = releases.filter { r ->
            val q = releaseQuery.trim()
            q.isEmpty() || r.tagName.contains(q, true) || (r.name ?: "").contains(q, true) ||
                    r.assets.any { it.name.contains(q, true) }
        }
        shownReleases.forEach { r ->
            val rVer = parseTag(r.tagName)
            val otaAssets = r.assets.filter { a ->
                a.name.contains("ota.bin") && (showAllVariants || a.name.contains(variant))
            }
            if (otaAssets.isEmpty()) return@forEach
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            r.tagName,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(8.dp))
                        when {
                            curVer > 0 && rVer == curVer -> AssistChip(onClick = {}, label = { Text("установлена") })
                            r == releases.firstOrNull() -> AssistChip(onClick = {}, label = { Text("новейшая") })
                        }
                    }
                    otaAssets.forEach { a ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(
                                    "${a.size / 1024} КБ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (vm.savedFwExists(a.name)) {
                                Icon(
                                    Icons.Rounded.CheckCircle, "уже скачана",
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Button(
                                    onClick = { vm.downloadFirmware(a.url, a.name) },
                                    enabled = dlBusy == null,
                                    modifier = Modifier.height(34.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                ) {
                                    Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Скачать", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- шаг 2: библиотека → прошивка ----
        SectionHeader(
            num = "2",
            title = "Прошить сохранённую",
            subtitle = "USB — кабель · WiFi — сеть приёмника",
            trailing = {
                TextButton(onClick = { vm.refreshSavedFw() }) { Text("Обновить") }
            }
        )

        if (savedFw.isEmpty()) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Text(
                    "Библиотека пуста — скачайте прошивку выше или добавьте свой .bin.",
                    modifier = Modifier.padding(14.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        savedFw.forEach { f ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Description, null, tint = RyblabBlue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            f.name,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${f.size / 1024} КБ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(onClick = { vm.deleteSavedFw(f) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Delete, "Удалить", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { confirmFlash = f to "usb" },
                            enabled = !flashing,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Rounded.Usb, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("По USB", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { confirmFlash = f to "wifi" },
                            enabled = !flashing,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Wifi, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("По WiFi", maxLines = 1)
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = { importLauncher.launch(arrayOf("application/octet-stream", "*/*")) },
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.FileOpen, null, Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("Добавить свой .bin в библиотеку", maxLines = 1)
        }

        // ---- параметры WiFi-OTA ----
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Wifi, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Параметры WiFi-OTA", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    "Приёмник и телефон в одной WiFi-сети; адрес — на экране приёмника (Wi-Fi → Connect).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it },
                    label = { Text("IP или хост приёмника") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                // поиск приёмника в сети: mDNS + скан подсети
                val netScanning by vm.netScanning.collectAsState()
                val netFound by vm.netFound.collectAsState()
                Button(
                    onClick = { vm.scanNetwork() },
                    enabled = !netScanning,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                ) {
                    if (netScanning) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSecondary)
                        Spacer(Modifier.width(8.dp))
                        Text("Ищу в сети…", maxLines = 1)
                    } else {
                        Icon(Icons.Rounded.Radar, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Найти приёмник в сети", maxLines = 1)
                    }
                }
                if (netFound.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        netFound.forEach { h ->
                            FilterChip(
                                selected = ip == h.ip,
                                onClick = { ip = h.ip },
                                label = { Text(h.ip) },
                                leadingIcon = { Icon(Icons.Rounded.Check, null, Modifier.size(14.dp)) }
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Firmware.variants.forEach { v ->
                        FilterChip(selected = variant == v, onClick = { variant = v; savePrefs() }, label = { Text(v) })
                    }
                }
                Text(
                    "ospi — 16 МБ flash (N16R8), qspi — 8 МБ. Не уверены — смотрите чип памяти.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---- инструкция по прошивке ----
        var showGuide by rememberSaveable { mutableStateOf(false) }
        var guideTab by rememberSaveable { mutableStateOf(0) }
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showGuide = !showGuide }
                ) {
                    Icon(Icons.Rounded.HelpOutline, null, tint = RyblabBlue, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Как прошить приёмник — инструкция", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Icon(
                        if (showGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        null, tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showGuide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = guideTab == 0, onClick = { guideTab = 0 }, label = { Text("USB (рекомендуется)") })
                        FilterChip(selected = guideTab == 1, onClick = { guideTab = 1 }, label = { Text("WiFi") })
                    }
                    if (guideTab == 0) {
                        Text(
                            "Прошивка по USB-кабелю (type-C↔type-C). WiFi не нужен, BLE-соединение не мешает.\n\n" +
                                    "1. Скачайте прошивку (шаг 1) — файл появится в библиотеке.\n" +
                                    "2. Подключите приёмник кабелем к телефону. Телефон спросит разрешение на USB — разрешите.\n" +
                                    "3. Нажмите «По USB» → «Согласен, прошивать».\n" +
                                    "4. Приложение само переведёт приёмник в режим загрузчика, сотрёт и запишет прошивку.\n" +
                                    "5. Дождитесь «Готово» — приёмник перезагрузится сам (1–3 минуты).\n\n" +
                                    "Если «Загрузчик не отвечает»: выключите и включите приёмник, удерживая кнопку BOOT " +
                                    "на плате, и сразу повторите. Либо просто повторите ещё раз — первый sync иногда " +
                                    "не проходит (это нормально для ESP32).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "Прошивка по WiFi (OTA). Важно: приёмник НЕ может держать Bluetooth и WiFi одновременно — " +
                                    "сначала переключите его на WiFi.\n\n" +
                                    "1. На приёмнике: Настройки → Bluetooth → Off.\n" +
                                    "2. На приёмнике: Wi-Fi → Connect → выберите вашу сеть. Адрес (напр. 192.168.1.99) появится на экране.\n" +
                                    "3. Убедитесь, что телефон в той же WiFi-сети.\n" +
                                    "4. Впишите этот адрес в поле «IP или хост приёмника» выше.\n" +
                                    "5. Нажмите «По WiFi» → «Согласен, прошивать» — файл уйдёт на страницу /update/upload приёмника.\n\n" +
                                    "После прошивки приёмник перезагрузится; WiFi-настройки сохранятся, BLE можно включить снова.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    // ---- диалог после скачивания: автоопределение способа + согласие ----
    suggestDialog?.let { f ->
        val auto = vm.suggestedFlashMethod()
        var method by remember(f.name) { mutableStateOf(if (auto == "ask") "usb" else auto) }
        val bleOn = bleState == LinkState.CONNECTED
        AlertDialog(
            onDismissRequest = { suggestDialog = null },
            title = { Text("Прошить сейчас: ${f.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when (auto) {
                            "usb" -> "Определено подключение по USB (OTG) — рекомендуемый способ: по кабелю."
                            "wifi" -> "Приёмник подключен по Bluetooth — рекомендуемый способ: OTA по WiFi."
                            else -> "Выберите способ прошивки."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                            .padding(4.dp)
                    ) {
                        Row(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (method == "usb") MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { method = "usb" }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Rounded.Usb, null, Modifier.size(18.dp),
                                tint = if (method == "usb") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "По USB",
                                color = if (method == "usb") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (method == "wifi") MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { method = "wifi" }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Rounded.Wifi, null, Modifier.size(18.dp),
                                tint = if (method == "wifi") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "По WiFi",
                                color = if (method == "wifi") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (method == "wifi") {
                        if (bleOn) {
                            Text(
                                "⚠ Важно: приёмник не может держать Bluetooth и WiFi одновременно. " +
                                        "Сейчас он подключен по BLE. Чтобы OTA прошёлся, переключите приёмник " +
                                        "на WiFi: Настройки → Bluetooth → Off, затем Wi-Fi → Connect к вашей сети. " +
                                        "Связь BLE при этом разорвётся — это нормально.",
                                style = MaterialTheme.typography.labelSmall,
                                color = RyblabAmber
                            )
                        } else {
                            Text(
                                "Убедитесь, что приёмник подключен к WiFi (адрес на его экране) и IP ниже верный.",
                                style = MaterialTheme.typography.labelSmall,
                                color = RyblabAmber
                            )
                        }
                    } else {
                        Text(
                            "Кабель type-C↔type-C подключен? Прошивка пойдёт через режим загрузчика, WiFi не нужен.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "⚠ Прошивка изменит программное обеспечение приёмника. Не отключайте питание и кабель " +
                                "во время процесса. Ответственность за возможные последствия — на вас. Согласны?",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val file = suggestDialog
                        suggestDialog = null
                        if (file != null) {
                            savePrefs()
                            vm.flashSaved(file, method, ip, variant)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("Согласен, прошивать") }
            },
            dismissButton = { TextButton(onClick = { suggestDialog = null }) { Text("Отмена") } }
        )
    }

    // ---- подтверждение ручной прошивки сохранённого файла ----
    confirmFlash?.let { (f, method) ->
        val isUsb = method == "usb"
        AlertDialog(
            onDismissRequest = { confirmFlash = null },
            title = { Text(if (isUsb) "Прошить по USB-кабелю?" else "Прошить по WiFi?") },
            text = {
                Text(
                    if (isUsb) {
                        "${f.name} будет записан по USB-кабелю через режим загрузчика (как esptool). " +
                                "Не отключайте кабель до конца. Ответственность за процесс — на вас. Согласны?"
                    } else {
                        "${f.name} будет отправлен на http://$ip/update/upload (OTA по WiFi). " +
                                "Не выключайте приёмник. Ответственность за процесс — на вас. Согласны?"
                    }
                )
            },
            confirmButton = {
                Button(onClick = {
                    val pair = confirmFlash
                    confirmFlash = null
                    if (pair != null) {
                        savePrefs()
                        vm.flashSaved(pair.first, pair.second, ip, variant)
                    }
                }) { Text("Согласен, прошивать") }
            },
            dismissButton = { TextButton(onClick = { confirmFlash = null }) { Text("Отмена") } }
        )
    }
}

/** Ровный заголовок секции: номер-плашка + заголовок/подзаголовок + хвостовые элементы. */
@Composable
fun SectionHeader(
    num: String,
    title: String,
    subtitle: String,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(30.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                num,
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        trailing()
    }
}

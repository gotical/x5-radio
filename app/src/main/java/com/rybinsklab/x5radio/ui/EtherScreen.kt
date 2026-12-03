package com.rybinsklab.x5radio.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.Bands
import com.rybinsklab.x5radio.Catalog
import com.rybinsklab.x5radio.Eibi
import com.rybinsklab.x5radio.RadioViewModel
import com.rybinsklab.x5radio.ScanPeak
import com.rybinsklab.x5radio.SdrEntry

@Composable
fun EtherScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    var section by rememberSaveable { mutableStateOf(0) }
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            FilterChip(
                selected = section == 0,
                onClick = { section = 0 },
                label = { Text("Сейчас") },
                leadingIcon = { if (section == 0) Icon(Icons.Rounded.Schedule, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = section == 1,
                onClick = { section = 1 },
                label = { Text("Сканер") },
                leadingIcon = { if (section == 1) Icon(Icons.Rounded.GraphicEq, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = section == 2,
                onClick = { section = 2 },
                label = { Text("SDR") },
                leadingIcon = { if (section == 2) Icon(Icons.Rounded.Place, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = section == 3,
                onClick = { section = 3 },
                label = { Text("Каталоги") },
                leadingIcon = { if (section == 3) Icon(Icons.Rounded.MenuBook, null, Modifier.size(16.dp)) }
            )
        }
        when (section) {
            0 -> OnAirSection(vm)
            1 -> ScannerSection(vm)
            2 -> SdrSection(vm)
            3 -> CatalogSection(vm)
        }
    }
}

// ------------------------------------------------------------- EiBi «Сейчас»

@Composable
fun OnAirSection(vm: RadioViewModel) {
    val eibi by vm.eibi.collectAsState()
    val loading by vm.eibiLoading.collectAsState()

    var onlyOnAir by rememberSaveable { mutableStateOf(true) }
    var langFilter by rememberSaveable { mutableStateOf("Все") }
    var query by rememberSaveable { mutableStateOf("") }

    var addSlotTarget by remember { mutableStateOf<Eibi.Entry?>(null) }
    var alarmTarget by remember { mutableStateOf<Eibi.Entry?>(null) }

    val nowUtcMin = remember { vm.currentUtcMinutes() }
    val (rise, set) = remember { Eibi.sunriseSunsetUtc(vm.lat, vm.lon, dayOfYear()) }
    val advice = Eibi.propagationAdvice(nowUtcMin, rise, set)
    val mskTime = remember {
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Moscow"))
        "%02d:%02d".format(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
    }
    val utcTime = "%02d:%02d".format(nowUtcMin / 60, nowUtcMin % 60)

    val langs = listOf("Все", "Русский", "English", "Chinese", "Hindi", "Arabic", "Spanish", "French", "Portuguese", "German")

    val filtered = remember(eibi, onlyOnAir, langFilter, query) {
        val now = vm.currentUtcMinutes()
        var list = eibi.asSequence()
        if (onlyOnAir) list = list.filter { it.isOnAir(now) }
        if (langFilter != "Все") {
            list = list.filter { it.language.contains(langFilter, ignoreCase = true) }
        }
        if (query.isNotBlank()) {
            val q = query.trim()
            list = list.filter {
                it.country.contains(q, true) || it.station.contains(q, true) ||
                        it.language.contains(q, true) ||
                        Eibi.countryName(it.country).contains(q, true)
            }
        }
        val ls = list.toList()
        // для txt-формата координат нет — сортирую по частоте, иначе по удалённости
        if (ls.all { it.lat == 0.0 && it.lon == 0.0 }) ls.sortedBy { it.freqKhz }
        else ls.sortedBy { Eibi.distanceKm(vm.lat, vm.lon, it.lat, it.lon) }.take(200)
    }

    // всё в одной прокрутке: карточки + фильтры + список станций
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        // прогноз-карточка
        item {
            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Insights, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Анализ эфира · UTC $utcTime · МСК $mskTime",
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Координаты: %.4f, %.4f".format(vm.lat, vm.lon),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { vm.refreshGpsLocation() }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Icon(Icons.Rounded.GpsFixed, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("GPS")
                        }
                    }
                }
            }
        }

        // умные рекомендации: что слушать прямо сейчас
        item { SmartCard(vm = vm) }

        // фильтры
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = onlyOnAir,
                    onClick = { onlyOnAir = !onlyOnAir },
                    label = { Text("В эфире") }
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.refreshEibi() }, enabled = !loading) {
                    if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (eibi.isEmpty()) "Загрузить EiBi" else "Обновить")
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                langs.forEach { l ->
                    FilterChip(selected = langFilter == l, onClick = { langFilter = l }, label = { Text(l) })
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Страна / станция / язык") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (eibi.isEmpty() && !loading) {
            item {
                Text(
                    "Расписание EiBi не загружено. Нажмите «Загрузить EiBi».\nНужен интернет (при блокировках — VPN).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(filtered) { e: Eibi.Entry ->
            StationRow(
                e = e,
                distKm = if (e.lat != 0.0 || e.lon != 0.0)
                    Eibi.distanceKm(vm.lat, vm.lon, e.lat, e.lon).toInt() else -1,
                onClick = { vm.goToKhz(e.freqKhz) },
                onAdd = { addSlotTarget = e },
                onAlarm = { alarmTarget = e }
            )
        }
    }

    // диалог записи станции EiBi в слот приёмника
    addSlotTarget?.let { e ->
        AddSlotDialog(
            title = "${e.freqKhz} кГц",
            defaultName = (if (e.station.isNotBlank()) e.station else e.country).take(9),
            defaultMode = if (e.mode == "NFM" || e.mode == "FM") "FM" else "AM",
            onOk = { idx, name, mode ->
                addSlotTarget = null
                vm.addSlot(e.freqKhz, mode, name, idx)
            },
            onDismiss = { addSlotTarget = null }
        )
    }

    // будильник: уведомить, когда станция выйдет в эфир
    alarmTarget?.let { e ->
        AlarmDialog(
            entry = e,
            onOk = {
                alarmTarget = null
                vm.addEibiAlarm(e)
            },
            onDismiss = { alarmTarget = null }
        )
    }
}

fun dayOfYear(): Int = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.DAY_OF_YEAR)

@Composable
fun StationRow(e: Eibi.Entry, distKm: Int, onClick: () -> Unit, onAdd: () -> Unit, onAlarm: () -> Unit) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${e.freqKhz}",
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (e.station.isNotBlank()) e.station else e.country,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    buildString {
                        append(Eibi.countryName(e.country))
                        if (e.language.isNotBlank() && e.language != "?") append(" · ${e.language}")
                        append(" · ${e.mode} · ${e.onText()}")
                        if (e.days.isNotBlank()) append(" · ${e.days}")
                        if (e.power > 0) append(" · ${e.power} кВт")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                if (distKm >= 0) {
                    Text(
                        "$distKm км",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onAlarm, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.Alarm, "Будильник",
                    tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.PlayArrow, "Перейти", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onAdd, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.AddCircleOutline, "В слот", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Диалог «записать частоту в слот приёмника». */
@Composable
fun AddSlotDialog(
    title: String,
    defaultName: String,
    defaultMode: String,
    onOk: (Int, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var idx by remember { mutableIntStateOf(1) }
    var name by remember { mutableStateOf(defaultName) }
    var mode by remember { mutableStateOf(defaultMode) }
    val modes = listOf("AM", "FM", "LSB", "USB")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("В слот: $title") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Слот:")
                    Spacer(Modifier.width(10.dp))
                    FilledTonalIconButton(onClick = { if (idx > 1) idx-- }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Remove, null, Modifier.size(16.dp))
                    }
                    Text(
                        "%02d".format(idx),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                    FilledTonalIconButton(onClick = { if (idx < 90) idx++ }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes.forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m) })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(9) },
                    label = { Text("Имя (до 9, латиница)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Приёмник перейдёт на частоту (подберётся диапазон) и запишет слот.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = { onOk(idx, name, mode) }) { Text("Записать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

// ------------------------------------------------------------- Сканер

@Composable
fun ScannerSection(vm: RadioViewModel) {
    val scanning by vm.scanning.collectAsState()
    val progress by vm.scanProgress.collectAsState()
    val peaks by vm.peaks.collectAsState()
    val connected = vm.linkState.collectAsState().value == com.rybinsklab.x5radio.LinkState.CONNECTED
    val context = LocalContext.current

    var from by rememberSaveable { mutableStateOf("5900") }
    var to by rememberSaveable { mutableStateOf("7300") }
    var step by rememberSaveable { mutableStateOf("5") }
    var bandName by rememberSaveable { mutableStateOf("") }
    var bandMinHz by rememberSaveable { mutableLongStateOf(0L) }
    var mode by rememberSaveable { mutableStateOf("") }
    var showBands by remember { mutableStateOf(false) }

    // границы выбранного диапазона — подставляем автоматически.
    // bandMinHz различает варианты с одним именем (15M есть и AM, и USB)
    val selected = remember(bandName, bandMinHz) {
        Bands.bands.firstOrNull { it.name.equals(bandName, true) && it.minHz == bandMinHz }
            ?: Bands.bandByName(bandName)
    }
    LaunchedEffect(selected) {
        val b = selected ?: return@LaunchedEffect
        from = (b.minHz / 1000).toString()
        to = (b.maxHz / 1000).toString()
        // шаг по умолчанию: FM — 100 кГц, остальное — 5 кГц
        step = if (b.defaultMode == "FM") "100" else "5"
        if (mode.isBlank()) mode = b.defaultMode
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Сканер по уровню сигнала",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Выберите диапазон приёмника — приложение само переключит приёмник " +
                            "на нужную полосу и режим, пройдёт её с заданным шагом и соберёт " +
                            "уровни сигнала.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // выбор диапазона
                OutlinedButton(
                    onClick = { showBands = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Radio, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (bandName.isBlank()) "Выбрать диапазон"
                        else {
                            // для вариантов с одинаковым именем (два 15M) показываем режим
                            val dup = Bands.bandsByName(bandName).size > 1
                            val suffix = if (dup) " · ${selected?.defaultMode ?: "?"}" else ""
                            val lo = selected?.let { "%.1f".format(it.minHz / 1_000_000.0) } ?: "?"
                            val hi = selected?.let { "%.1f".format(it.maxHz / 1_000_000.0) } ?: "?"
                            "$bandName$suffix · $lo–$hi МГц"
                        }
                    )
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                }

                // выбор режима
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("FM", "AM", "LSB", "USB").forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = if (mode == m) "" else m },
                            label = { Text(m) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = from, onValueChange = { from = it.filter { c -> c.isDigit() } },
                        label = { Text("от, кГц") }, singleLine = true, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = to, onValueChange = { to = it.filter { c -> c.isDigit() } },
                        label = { Text("до, кГц") }, singleLine = true, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = step, onValueChange = { step = it.filter { c -> c.isDigit() } },
                        label = { Text("шаг") }, singleLine = true, modifier = Modifier.weight(1f)
                    )
                }
                // порог чувствительности: какие уровни считать сигналом
                val threshold by vm.scanThreshold.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Порог S", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = (threshold - 10) / 60f,
                        onValueChange = { vm.scanThreshold.value = 10 + (it * 60).toInt() },
                        valueRange = 0f..1f,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(28.dp),
                        colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary)
                    )
                    Text("$threshold", fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium)
                }
                // автопоиск: после скана встать на самый громкий сигнал
                var autoTune by rememberSaveable { mutableStateOf(true) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = autoTune, onCheckedChange = { autoTune = it })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Встать на лучший сигнал",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        if (scanning) vm.stopFrequencyScan()
                        else vm.startScan(
                            from.toIntOrNull() ?: 5900,
                            to.toIntOrNull() ?: 7300,
                            step.toIntOrNull() ?: 5,
                            com.rybinsklab.x5radio.AppSettings.get(context).scanSettleMs.toLong(),
                            bandName = bandName,
                            mode = mode,
                            autoTune = autoTune
                        )
                    },
                    enabled = connected,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(if (scanning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (scanning) "Стоп" else "Скан")
                }
                if (scanning) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        if (peaks.isNotEmpty()) {
            Text("Найдено сигналов: ${peaks.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // простая Column: родитель скроллится, LazyColumn внутри вертикального
        // скролла запрещён (infinity height)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in peaks) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().clickable { vm.goToKhz(p.freqKhz) }
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${p.freqKhz}",
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            SignalBar(p.rssi)
                        }
                        Text("S${p.rssi} · SNR${p.snr}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    // диалог выбора диапазона
    if (showBands) {
        BandPickerDialog(
            selectedName = bandName,
            selectedMinHz = bandMinHz,
            onOk = { b -> bandName = b.name; bandMinHz = b.minHz; showBands = false },
            onDismiss = { showBands = false }
        )
    }
}

/**
 * Выбор диапазона сканирования — полный список диапазонов приёмника.
 * Границы подставляются автоматически, но их можно править вручную.
 * Имя «15M» встречается дважды (AM и USB) — выбор различает их по границам,
 * наружу отдаётся Band целиком.
 */
@Composable
fun BandPickerDialog(
    selectedName: String,
    selectedMinHz: Long,
    onOk: (com.rybinsklab.x5radio.Bands.Band) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val list = remember(query) {
        val q = query.trim()
        Bands.bands.filter { q.isBlank() || it.name.contains(q, true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Диапазон сканирования") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Поиск: FM, 31M, MW…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Границы подставятся автоматически. Режим выбирается ниже.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(list) { b ->
                        val isSel = b.name.equals(selectedName, true) && b.minHz == selectedMinHz
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSel) MaterialTheme.colorScheme.surfaceVariant
                                else MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.fillMaxWidth().clickable { onOk(b) }
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (Bands.bandsByName(b.name).size > 1) "${b.name} ${b.defaultMode}"
                                    else b.name,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(76.dp)
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "%.1f – %.1f МГц".format(
                                            b.minHz / 1_000_000.0, b.maxHz / 1_000_000.0
                                        ),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        "режим по умолчанию: ${b.defaultMode}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSel) {
                                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

@Composable
fun SignalBar(rssi: Int) {
    val level = rssi.coerceIn(0, 127) / 127f
    Box(
        Modifier.fillMaxWidth().height(6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(3.dp))
    ) {
        Box(
            Modifier.fillMaxWidth(level).height(6.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
        )
    }
}

// ------------------------------------------------------------- Ближние SDR

@Composable
fun SdrSection(vm: RadioViewModel) {
    val sdr by vm.sdr.collectAsState()
    val loading by vm.sdrLoading.collectAsState()
    val ctx = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Ближайшие SDR-приёмники мира",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Что ловят рядом с вашими координатами и по всему миру: откройте приёмник " +
                            "в браузере и послушайте его эфир. Каталог: websdr.org.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = { vm.refreshSdr() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                    if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (sdr.isEmpty()) "Загрузить каталог" else "Обновить")
                }
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(sdr) { s: SdrEntry ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().clickable {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url)))
                        }
                    }
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.desc.ifBlank { s.url },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold, maxLines = 1
                            )
                            Text(
                                "${s.qth} · ${com.rybinsklab.x5radio.Eibi.distanceKm(vm.lat, vm.lon, s.lat, s.lon).toInt()} км" +
                                        (com.rybinsklab.x5radio.SdrCatalog.bandRangeText(s)?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                            )
                        }
                        Text("▶ ${s.users}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------- Каталоги

@Composable
fun CatalogSection(vm: RadioViewModel, modifier: Modifier = Modifier) {
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var addItem by remember { mutableStateOf<Catalog.Item?>(null) }

    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val group = Catalog.groups.firstOrNull { it.id == openGroup }
        if (group == null) {
            Text(
                "Готовые списки частот: КВ-вещание, сигналы времени, радиолюбительские сегменты, " +
                        "маяки, CB 27 МГц. ▶ — перейти, ➕ — записать в слот приёмника.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                items(Catalog.groups) { g ->
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth().clickable { openGroup = g.id }
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.MenuBook, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.title, fontWeight = FontWeight.SemiBold)
                                Text("${g.items.size} позиций",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.ChevronRight, null)
                        }
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { openGroup = null }) {
                    Icon(Icons.Rounded.ArrowBack, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Каталоги")
                }
                Spacer(Modifier.weight(1f))
                Text(group.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                items(group.items) { item ->
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${item.freqKhz}",
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                item.name,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 2
                            )
                            IconButton(
                                onClick = { vm.goToKhz(item.freqKhz) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, "Перейти", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = { addItem = item },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.AddCircleOutline, "В слот",
                                    tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    addItem?.let { item ->
        AddSlotDialog(
            title = "${item.freqKhz} кГц",
            defaultName = item.name.take(9),
            defaultMode = item.mode,
            onOk = { idx, name, mode ->
                addItem = null
                vm.addSlot(item.freqKhz, mode, name, idx)
            },
            onDismiss = { addItem = null }
        )
    }
}

/**
 * Smart-карточка «Что слушать сейчас» — для новичков: три диапазона,
 * которые лучше всего работают прямо сейчас, с объяснением ПОЧЕМУ
 * (время суток + координаты + солнечные индексы). Кнопки:
 *  - «Слушать» — сразу на центр диапазона с правильной модуляцией;
 *  - «Скан» — автопоиск по диапазону с авто-переходом на лучший сигнал.
 */
@Composable
fun SmartCard(vm: RadioViewModel) {
    val recs by vm.smartRecs.collectAsState()
    val headline by vm.smartHeadline.collectAsState()
    val solar by vm.solar.collectAsState()
    val ctx = LocalContext.current

    LaunchedEffect(Unit) { vm.refreshSmart() }
    if (recs.isEmpty()) return

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Что слушать сейчас",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                headline,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (solar != null) {
                Text(
                    "Солнце: SFI ${solar!!.sfi} · Kp ${solar!!.kIndex} · пятна ${solar!!.sunspots}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            for (rec in recs) {
                val accent = modeAccent(rec.mode)
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${rec.bandName} · ${rec.mode}",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.width(8.dp))
                        // маленький индикатор уверенности
                        Text(
                            "${rec.score}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                // VHF: не в мёртвую середину, а на вещательный FM
                                val hz = if (rec.bandName == "VHF") 101_000_000L
                                else (rec.minHz + rec.maxHz) / 2
                                com.rybinsklab.x5radio.Haptics.tick(ctx)
                                vm.goToHz(hz)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("Слушать") }
                        TextButton(
                            onClick = {
                                val step = if (rec.mode == "FM") 100 else 5
                                val settle = com.rybinsklab.x5radio.AppSettings
                                    .get(ctx).scanSettleMs.toLong()
                                com.rybinsklab.x5radio.Haptics.tick(ctx)
                                vm.startScan(
                                    (rec.minHz / 1000).toInt(),
                                    (rec.maxHz / 1000).toInt(),
                                    step,
                                    settle,
                                    rec.bandName,
                                    rec.mode,
                                    autoTune = true
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("Скан") }
                    }
                    Text(
                        rec.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

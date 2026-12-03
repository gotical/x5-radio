package com.rybinsklab.x5radio.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rybinsklab.x5radio.FoundDevice
import com.rybinsklab.x5radio.Haptics
import com.rybinsklab.x5radio.LinkState
import com.rybinsklab.x5radio.PredictiveState
import com.rybinsklab.x5radio.Protocol
import com.rybinsklab.x5radio.RadioViewModel
import kotlinx.coroutines.delay

@Composable
fun RadioApp(vm: RadioViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val toast by vm.toast.collectAsState()

    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            vm.clearToast()
        }
    }

    val state by vm.linkState.collectAsState()
    val usbConnected by vm.usbRadioConnected.collectAsState()
    val connected = state == LinkState.CONNECTED || usbConnected

    var tab by rememberSaveable { mutableStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(
                            color = when {
                                connected -> MaterialTheme.colorScheme.primary
                                state == LinkState.CONNECTING || state == LinkState.SCANNING -> RyblabAmber
                                else -> Color(0xFF5A6B8C)
                            },
                            shape = RoundedCornerShape(5.dp)
                        )
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        "X5 РАДИО",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                    Text(
                        if (usbConnected) "РыбинскLAB · SI4732 · USB"
                        else "РыбинскLAB · SI4732 · BLE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSettings = true }) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = "Настройки",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (connected) {
                    TextButton(onClick = { vm.disconnectAll() }) { Text("Отключить") }
                }
            }
        },
        bottomBar = {
            if (connected) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    // (подпись, залитая иконка для активной, контурная для покоя)
                    val tabs = listOf(
                        Triple("Радио", Icons.Rounded.Radio, Icons.Outlined.Radio),
                        Triple("Эфир", Icons.Rounded.Podcasts, Icons.Outlined.Podcasts),
                        Triple("Слоты", Icons.Rounded.SdStorage, Icons.Outlined.SdStorage),
                        Triple("Пресет", Icons.Rounded.Bookmark, Icons.Outlined.BookmarkBorder),
                        Triple("Журнал", Icons.Rounded.History, Icons.Outlined.History),
                        Triple("Онлайн", Icons.Rounded.Groups, Icons.Outlined.Groups),
                        Triple("Прош", Icons.Rounded.Download, Icons.Outlined.Download),
                        Triple("ИИ", Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome),
                    )
                    tabs.forEachIndexed { i, item ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            // 2026-стиль: покой — контур, активная — залитая
                            // dock без подписей: иконка сама всё говорит
                            icon = {
                                Icon(
                                    if (tab == i) item.second else item.third,
                                    contentDescription = item.first,
                                    modifier = Modifier.size(26.dp)
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        )
                    }
                }
            }
        }
    ) { pad ->
        if (!connected) {
            ScannerScreen(vm, Modifier.padding(pad))
        } else {
            // плавное перелистывание вкладок вместо резкой смены
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(180)) + slideInVertically(
                        animationSpec = tween(180), initialOffsetY = { it / 24 }
                    )) togetherWith (fadeOut(animationSpec = tween(140)))
                },
                label = "tabSwitch"
            ) { t ->
                when (t) {
                    0 -> RadioScreen(vm, Modifier.padding(pad))
                    1 -> EtherScreen(vm, Modifier.padding(pad))
                    2 -> MemoryScreen(vm, Modifier.padding(pad))
                    3 -> PresetsScreen(vm, Modifier.padding(pad))
                    4 -> JournalScreen(vm, Modifier.padding(pad))
                    5 -> OnlineJournalScreen(vm, Modifier.padding(pad))
                    6 -> FirmwareScreen(vm, Modifier.padding(pad))
                    7 -> AiScreen(vm, Modifier.padding(pad))
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(onDismiss = { showSettings = false })
    }
}

// ---------------------------------------------------------------- экран сканера

@Composable
fun ScannerScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val devices by vm.foundDevices.collectAsState()
    val state by vm.linkState.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Подключение к приёмнику",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Bluetooth (основной): на приёмнике включите Bluetooth → «Ad hoc» и держите его рядом.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        if (state == LinkState.SCANNING) vm.stopScan() else vm.scan()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (state == LinkState.SCANNING) "Остановить поиск" else "Искать по Bluetooth")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text(
                    "USB-кабель (запасной): подключите type-C↔type-C. На приёмнике: Настройки → USB Port → Ad hoc.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { vm.connectUsbRadio() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Usb, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Подключить по USB-кабелем")
                }
            }
        }

        when (state) {
            LinkState.CONNECTING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Подключение…")
                }
            }
            else -> {
                if (devices.isEmpty()) {
                    Text(
                        if (state == LinkState.SCANNING) "Ищу устройства с Nordic UART…"
                        else "Нажмите «Искать приёмники»",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        devices.take(8).forEach { d ->
                            DeviceRow(d) { vm.connect(d.address) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DeviceRow(d: FoundDevice, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Radio, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, fontWeight = FontWeight.SemiBold)
                Text(
                    d.address,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "${d.rssi} dBm",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ---------------------------------------------------------------- экран радио

@Composable
fun RadioScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val st by vm.status.collectAsState()
    val dm by vm.display.collectAsState()
    val slots by vm.slots.collectAsState()

    var showMemories by remember { mutableStateOf(false) }
    var showFreqInput by remember { mutableStateOf(false) }
    var showSaveSlot by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showQuick by remember { mutableStateOf(false) }
    var showFind by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // hero: градиентный блок со статусом, частотой, лентой и тюнингом
        FrequencyCard(
            model = dm,
            band = dm.band,
            batteryPercent = vm.batteryPercent(dm.voltage),
            onUp = { vm.tuneUp() },
            onDown = { vm.tuneDown() },
            onFreqClick = { showFreqInput = true },
            onHz = { hz -> vm.goToHz(hz) },
            onSwipe = { steps -> repeat(steps) { vm.tuneUp() } },
            onLongPress = { showQuick = true },
            onDoubleTap = { vm.stepUp() },
        )

        // быстрые действия
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile(Icons.Rounded.Undo, "Назад", Modifier.weight(1f), tint = TintBlue) {
                vm.undoFrequency()
            }
            ActionTile(Icons.Rounded.Favorite, "Находка", Modifier.weight(1f), tint = TintPink) {
                showFind = true
            }
            ActionTile(Icons.Rounded.Bolt, "Авто-BFO", Modifier.weight(1f), tint = TintAmber) {
                vm.autoBfo()
            }
        }

        // сетка управления
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ControlButton(
                "Диапазон", Icons.Rounded.ChevronLeft, { vm.bandDown() },
                Icons.Rounded.ChevronRight, { vm.bandUp() }, Modifier.weight(1f)
            )
            ControlButton(
                "Режим", Icons.Rounded.ChevronLeft, { vm.modePrev() },
                Icons.Rounded.ChevronRight, { vm.modeNext() }, Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ControlButton(
                "Шаг", Icons.Rounded.ChevronLeft, { vm.stepDown() },
                Icons.Rounded.ChevronRight, { vm.stepUp() }, Modifier.weight(1f)
            )
            ControlButton(
                "Полоса", Icons.Rounded.ChevronLeft, { vm.bwDown() },
                Icons.Rounded.ChevronRight, { vm.bwUp() }, Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ControlButton(
                "AGC", Icons.Rounded.ChevronLeft, { vm.agcDown() },
                Icons.Rounded.ChevronRight, { vm.agcUp() }, Modifier.weight(1f)
            )
            ControlButton(
                "Подсветка", Icons.Rounded.BrightnessLow, { vm.backlightDown() },
                Icons.Rounded.BrightnessHigh, { vm.backlightUp() }, Modifier.weight(1f)
            )
        }

        // громкость
        VolumeCard(dm.volume, st?.volume ?: 0) { vm.setVolume(it) }

        // нижние действия
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile(Icons.Outlined.Memory, "Память", Modifier.weight(1f), tint = TintBlue) {
                vm.refreshMemories(); showMemories = true
            }
            ActionTile(Icons.Rounded.Save, "В слот", Modifier.weight(1f), tint = TintGreen) { showSaveSlot = true }
            ActionTile(Icons.Rounded.Info, "Инфо", Modifier.weight(1f), tint = TintViolet) { showAbout = true }
        }

        Spacer(Modifier.height(10.dp))
    }

    if (showMemories) {
        MemoriesDialog(
            slots = slots,
            onSelect = { showMemories = false; vm.goToSlot(it) },
            onDismiss = { showMemories = false }
        )
    }
    if (showFreqInput) {
        FreqInputDialog(
            onOk = { hz -> showFreqInput = false; vm.setFrequency(hz) },
            onDismiss = { showFreqInput = false }
        )
    }
    if (showSaveSlot) {
        SaveSlotDialog(
            onOk = { idx, name -> showSaveSlot = false; vm.saveSlot(idx, name) },
            onDismiss = { showSaveSlot = false }
        )
    }
    if (showAbout) {
        AboutDialog(vm = vm, onDismiss = { showAbout = false })
    }
    if (showQuick) {
        QuickMenuDialog(vm = vm, onDismiss = { showQuick = false })
    }
    if (showFind) {
        FindSignalDialog(vm = vm, onDismiss = { showFind = false })
    }
}

// ---------------------------------------------------------------- виджеты

@Composable
fun BatteryChip(voltage: Double, percent: Int = -1, onHero: Boolean = false) {
    val pct: Float = if (percent >= 0) percent / 100f
    else ((voltage - 3.0) / (4.2 - 3.0)).coerceIn(0.0, 1.0).toFloat()
    val color = when {
        pct > 0.5f -> if (onHero) RyblabNeon else MaterialTheme.colorScheme.primary
        pct > 0.2f -> RyblabAmber
        else -> MaterialTheme.colorScheme.error
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(
                if (onHero) Color.White.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(
            Icons.Rounded.BatteryFull, contentDescription = null, tint = color,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            if (percent >= 0) "$percent %" else "%.2f V".format(voltage),
            style = MaterialTheme.typography.labelSmall,
            color = if (onHero) Color.White else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun SignalChip(rssi: Int, snr: Int, onHero: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(
                if (onHero) Color.White.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            "S$rssi · SNR$snr",
            style = MaterialTheme.typography.labelSmall,
            color = if (onHero) Color.White.copy(alpha = 0.9f) else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Hero-карточка частоты: градиентный блок (как в современных дашбордах),
 * внутри — статус приёмника, крупная частота, band-лента, S-метр и тюнинг.
 *
 * Жесты:
 *  - горизонтальный свайп — тюнинг на N шагов;
 *  - долгий тап — быстрое меню;
 *  - двойной тап — сменить шаг;
 *  - тап — ввод частоты.
 */
@Composable
fun FrequencyCard(
    model: PredictiveState.Model,
    band: String,
    batteryPercent: Int,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onFreqClick: () -> Unit,
    onHz: (Long) -> Unit = {},
    onSwipe: (Int) -> Unit = {},
    onLongPress: () -> Unit = {},
    onDoubleTap: () -> Unit = {},
) {
    val freqText = when {
        !model.known -> "--.---"
        model.freqHz >= 1_000_000 -> "%d.%03d".format(model.freqHz / 1_000_000, model.freqHz / 1000 % 1000)
        else -> "%d kHz".format(model.freqHz / 1000)
    }
    var dragTotal by remember { mutableFloatStateOf(0f) }
    var dragSteps by remember { mutableIntStateOf(0) }
    val hctx = LocalContext.current

    Card(
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(
            Modifier
                .background(HeroGradient, RoundedCornerShape(24.dp))
                .padding(16.dp)
        ) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // статусная строка: диапазон·режим (pill) + батарея/сигнал (стекло)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .background(Color.White.copy(alpha = 0.20f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            listOf(band, model.mode).filter { it.isNotBlank() }.joinToString(" · ")
                                .ifBlank { "ожидание…" },
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (model.known) {
                        BatteryChip(model.voltage, batteryPercent, onHero = true)
                        Spacer(Modifier.width(6.dp))
                        SignalChip(model.rssi, model.snr, onHero = true)
                    }
                }

                // частота: жесты свайпа/тапа
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(model.step) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragSteps = 0 },
                                onDragEnd = {
                                    if (dragSteps != 0) {
                                        onSwipe(dragSteps)
                                        Haptics.tick(hctx)
                                    }
                                    dragSteps = 0
                                },
                                onDragCancel = { dragSteps = 0 },
                                onHorizontalDrag = { _, amount ->
                                    val perStep = 40f * density
                                    dragSteps += (amount / perStep).toInt()
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { onFreqClick() },
                                onLongPress = { onLongPress() },
                                onDoubleTap = { onDoubleTap() },
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        freqText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 56.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    listOfNotNull(
                        model.step.takeIf { it.isNotBlank() },
                        model.bw.takeIf { it.isNotBlank() },
                        if (model.mode == "LSB" || model.mode == "USB")
                            "BFO ${if (model.bfo >= 0) "+" else ""}${model.bfo} Hz" else null
                    ).joinToString("  ·  ").ifBlank { "—" },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.75f)
                )
                SMeter(model.rssi, onHero = true)

                // band-лента прямо на градиенте
                BandRibbon(
                    freqHz = model.freqHz,
                    mode = model.mode,
                    onHz = onHz,
                    onHero = true,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TuningButton(Icons.Rounded.Remove, onDown, Modifier.weight(1f), onHero = true)
                    TuningButton(Icons.Rounded.Add, onUp, Modifier.weight(1f), onHero = true)
                }
            }
        }
    }
}

@Composable
fun SMeter(rssi: Int, onHero: Boolean = false) {
    val level = rssi.coerceIn(0, 127) / 127f
    Box(
        Modifier
            .fillMaxWidth()
            .height(8.dp)
            .background(
                if (onHero) Color.White.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(4.dp)
            )
    ) {
        Box(
            Modifier
                .fillMaxWidth(level)
                .height(8.dp)
                .background(
                    Brush.horizontalGradient(
                        if (onHero) listOf(Color.White, Color.White.copy(alpha = 0.7f))
                        else listOf(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.primary)
                    ),
                    RoundedCornerShape(4.dp)
                )
        )
    }
}

/** Ровная плитка действия: иконка сверху, подпись снизу, фикс. высота. */
@Composable
fun ActionTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    onClick: () -> Unit
) {
    val ctx = LocalContext.current
    val accent = tint ?: MaterialTheme.colorScheme.primary
    Surface(
        onClick = { Haptics.tick(ctx); onClick() },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.height(72.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // иконка в цветном чипе — как в современных дашбордах
            Box(
                Modifier
                    .size(34.dp)
                    .background(accent.copy(alpha = 0.16f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(5.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/** Кнопка тюнинга: одиночный клик + автоповтор при удержании. */
@Composable
fun TuningButton(
    icon: ImageVector,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    onHero: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val ctx = LocalContext.current

    LaunchedEffect(pressed) {
        if (pressed) {
            delay(500)
            while (true) {
                onPress()
                Haptics.tick(ctx)
                delay(120)
            }
        }
    }

    Button(
        onClick = { onPress(); Haptics.tick(ctx) },
        interactionSource = interaction,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (onHero) Color.White.copy(alpha = 0.20f)
            else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (onHero) Color.White else MaterialTheme.colorScheme.primary
        )
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(30.dp))
    }
}

/** Кнопка-качалка «значение − / +» с фиксированной высотой. */
@Composable
fun ControlButton(
    label: String,
    iconLeft: ImageVector,
    onLeft: () -> Unit,
    iconRight: ImageVector,
    onRight: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.height(52.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onLeft, modifier = Modifier.size(40.dp)) {
                Icon(iconLeft, contentDescription = "$label меньше", modifier = Modifier.size(20.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1.4f)
            )
            IconButton(onClick = onRight, modifier = Modifier.size(40.dp)) {
                Icon(iconRight, contentDescription = "$label больше", modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Слайдер громкости: локальное значение отображается сразу (не ждём
 * подтверждения приёмника), после отпускания и подтверждения — возврат
 * к реальному. Во время перетаскивания синхронизация с приёмником
 * запрещена: иначе ползунок прыгает между пальцем и отстающим статусом.
 */
@Composable
fun VolumeCard(shownVolume: Int, realVolume: Int, onVolume: (Int) -> Unit) {
    var local by remember { mutableFloatStateOf(-1f) }
    var dragging by remember { mutableStateOf(false) }

    // приёмник подтвердил наше значение, но только вне жеста перетаскивания
    LaunchedEffect(realVolume, dragging) {
        if (!dragging && local >= 0 && kotlin.math.abs(realVolume - local) <= 1) local = -1f
    }

    val value = if (local >= 0f) local else (realVolume / 63f)

    Card(
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.VolumeDown, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = value.coerceIn(0f, 1f),
                onValueChange = { f ->
                    dragging = true
                    local = f
                    onVolume((f * 63).toInt())
                },
                onValueChangeFinished = { dragging = false },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            )
            Icon(
                Icons.Rounded.VolumeUp, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                "${if (local >= 0f) (local * 63).toInt() else realVolume}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

@Composable
fun MemoriesDialog(
    slots: List<Protocol.MemorySlot>,
    onSelect: (Protocol.MemorySlot) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Память приёмника") },
        text = {
            if (slots.isEmpty()) {
                Text(
                    "Слоты пусты.\nСначала нажмите «Обновить» — и пришлите список снова.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    slots.forEach { s ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(s) }
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "%02d".format(s.index),
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (s.name.isNotBlank()) s.name else "(без имени)",
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        "${s.band} · ${s.freqHz / 1000} кГц · ${s.mode}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    Icons.Rounded.PlayArrow, contentDescription = "Перейти",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        }
    )
}

@Composable
fun FreqInputDialog(onOk: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Частота") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Введите частоту в кГц (например 10790) или МГц (107.9)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("кГц / МГц") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val hz = parseFreq(text) ?: return@TextButton
                    onOk(hz)
                }
            ) { Text("Установить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/** "10790" → 10790000 Гц; "107.9" → 107900000 Гц; "6200" → 6200000 Гц. */
fun parseFreq(text: String): Long? {
    val t = text.trim().trimEnd('.')
    if (t.isEmpty()) return null
    return if (t.contains('.')) {
        val mhz = t.toDoubleOrNull() ?: return null
        (mhz * 1_000_000).toLong()
    } else {
        // «частые» FM-значения вида 5 цифр без точки считаем кГц; больше — тоже кГц
        (t.toLongOrNull() ?: return null) * 1_000
    }
}

@Composable
fun SaveSlotDialog(onOk: (Int, String) -> Unit, onDismiss: () -> Unit) {
    var idx by remember { mutableIntStateOf(1) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Записать слот") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Текущая настройка будет записана в слот приёмника.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Слот:")
                    Spacer(Modifier.width(10.dp))
                    FilledTonalIconButton(onClick = { if (idx > 1) idx-- }) {
                        Icon(Icons.Rounded.Remove, contentDescription = null)
                    }
                    Text(
                        "%02d".format(idx),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    FilledTonalIconButton(onClick = { if (idx < 99) idx++ }) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(9) },
                    label = { Text("Имя (до 9 символов, латиница)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = { onOk(idx, name) }) { Text("Записать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/**
 * Быстрое меню (долгий тап по частоте): то, что редко нужно, но удобно.
 */
@Composable
fun QuickMenuDialog(vm: RadioViewModel, onDismiss: () -> Unit) {
    val dm by vm.display.collectAsState()
    val bfoBusy by vm.bfoBusy.collectAsState()
    val autoFlee by vm.autoFleeEnabled.collectAsState()
    val autoFleeThr by vm.autoFleeThreshold.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Быстрые действия") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "${dm.band} · ${dm.mode} · ${dm.freqHz / 1000} кГц",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider()
                TextButton(onClick = { vm.calUp(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                    Text("Калибровка BFO +10 Гц")
                }
                TextButton(onClick = { vm.calDown(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Remove, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                    Text("Калибровка BFO −10 Гц")
                }
                TextButton(
                    onClick = { vm.autoBfo(); onDismiss() },
                    enabled = !bfoBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.AutoFixHigh, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (bfoBusy) "Ищу BFO…" else "Авто-BFO (перебор калибровки)")
                }
                TextButton(onClick = { vm.click(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.TouchApp, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                    Text("Клик энкодера приёмника")
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Checkbox(
                        checked = autoFlee,
                        onCheckedChange = { vm.setAutoFlee(it) }
                    )
                    Column {
                        Text("Уходить при пропадании сигнала", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Если RSSI ниже $autoFleeThr восемь секунд — приёмник уйдёт на соседнюю частоту",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = { vm.sleep(true); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Bedtime, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                    Text("Усыпить приёмник")
                }
                TextButton(onClick = { vm.sleep(true); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Bedtime, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                    Text("Усыпить приёмник")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

@Composable
fun AboutDialog(vm: com.rybinsklab.x5radio.RadioViewModel, onDismiss: () -> Unit) {
    var showLog by remember { mutableStateOf(false) }
    val diagLog by vm.diagLog.collectAsState()
    val transport by vm.activeTransport.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("X5 Радио") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Пульт для карманного приёмника X5Mmini (ESP32-S3 + SI4732) по Bluetooth LE.")
                Text(
                    "Протокол: ATS Mini «Ad hoc» через Nordic UART Service. Версия 1.7.0.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Транспорт: $transport",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "РыбинскLAB © 2026 · rybinsklab.ru",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (showLog) {
                    Text(
                        "Диагностика (${vm.link.rxBytes} байт от приёмника):",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        if (diagLog.isEmpty()) "нет событий" else diagLog.takeLast(30).joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { showLog = !showLog }) {
                Text(if (showLog) "Скрыть лог" else "Диагностика")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

package com.rybinsklab.x5radio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.rybinsklab.x5radio.ui.RadioApp
import com.rybinsklab.x5radio.ui.RyblabTheme

class MainActivity : ComponentActivity() {

    companion object {
        /** Extra: команда от плитки/виджета. */
        const val EXTRA_TILE_ACTION = "tile_action"
        const val TILE_TUNE_UP = "tune_up"
        const val TILE_TUNE_DOWN = "tune_down"
    }

    private val neededPermissions: Array<String>
        get() = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            // локация: GPS-координаты пользователя для анализа эфира и SDR
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            // уведомления для будильника по эфиру (Android 13+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toSet().toTypedArray()

    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Пульт должен быть доступен с экрана блокировки: включить приёмник
        // и переключить станцию, не разблокируя телефон.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        granted = hasPermissions()
        val settings = AppSettings.get(applicationContext)
        Haptics.enabled = settings.haptics
        setContent {
            RyblabTheme(settings) {
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { res ->
                    granted = res.values.all { it } && hasPermissions()
                }

                LaunchedEffect(Unit) {
                    if (!granted) launcher.launch(neededPermissions)
                }

                // «Не гасить экран» — флаг окна по настройке
                LaunchedEffect(settings.keepScreenOn) {
                    if (settings.keepScreenOn) {
                        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                if (granted) {
                    val vm: RadioViewModel = viewModel(
                        factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                                RadioViewModel(applicationContext) as T
                        }
                    )
                    // deep link / команда от плитки
                    LaunchedEffect(Unit) { handleIntent(vm, intent) }
                    RadioApp(vm)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Нужны разрешения Bluetooth для работы с приёмником",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Button(
                            onClick = { launcher.launch(neededPermissions) },
                            modifier = Modifier.padding(top = 16.dp)
                        ) { Text("Разрешить") }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    /**
     * Обработка входящего intent:
     *  - x5radio://freq=7185&mode=USB — открыть частоту;
     *  - EXTRA_TILE_ACTION — команда от плитки/виджета (тюнинг ±).
     */
    private fun handleIntent(vm: RadioViewModel, intent: Intent?) {
        if (intent == null) return
        val action = intent.getStringExtra(EXTRA_TILE_ACTION)
        if (action != null) {
            when (action) {
                TILE_TUNE_UP -> vm.tuneUp()
                TILE_TUNE_DOWN -> vm.tuneDown()
            }
            intent.removeExtra(EXTRA_TILE_ACTION)
            return
        }
        if (intent.action != Intent.ACTION_VIEW) return
        val data: Uri = intent.data ?: return
        parseDeepLink(vm, data)
        intent.data = null
    }

    /** Разбор deep link: freq (кГц), mode, band. */
    private fun parseDeepLink(vm: RadioViewModel, uri: Uri) {
        val freqKhz = uri.getQueryParameter("freq")?.toIntOrNull()
            ?: uri.lastPathSegment?.toIntOrNull()
        val mode = uri.getQueryParameter("mode")?.uppercase()
        if (freqKhz == null) {
            vm.notify("В ссылке нет частоты")
            return
        }
        val hz = freqKhz * 1000L
        vm.goToHz(hz)
        if (mode != null && mode in listOf("AM", "FM", "LSB", "USB")) {
            vm.notify("Частота $freqKhz кГц, режим $mode")
        } else {
            vm.notify("Частота $freqKhz кГц")
        }
    }

    private fun hasPermissions(): Boolean =
        neededPermissions.all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
}

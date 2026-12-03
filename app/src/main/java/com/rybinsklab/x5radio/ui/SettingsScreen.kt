package com.rybinsklab.x5radio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rybinsklab.x5radio.AppSettings

/**
 * Настройки приложения: тема, экран, отклик, сканер, облако.
 * Открывается шестерёнкой в шапке пульта.
 */
@Composable
fun SettingsDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { AppSettings.get(ctx) }
    var deviceName by remember { mutableStateOf(s.deviceName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- тема ---
                Text("Тема", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = s.theme == AppSettings.THEME_DARK,
                        onClick = { s.updateTheme(AppSettings.THEME_DARK) },
                        label = { Text("Тёмная") }
                    )
                    FilterChip(
                        selected = s.theme == AppSettings.THEME_AMOLED,
                        onClick = { s.updateTheme(AppSettings.THEME_AMOLED) },
                        label = { Text("AMOLED") }
                    )
                    FilterChip(
                        selected = s.theme == AppSettings.THEME_SYSTEM,
                        onClick = { s.updateTheme(AppSettings.THEME_SYSTEM) },
                        label = { Text("Системная") }
                    )
                }

                // --- экран ---
                Text("Экран", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                SettingSwitch(
                    "Не гасить экран",
                    "Пульт остаётся включённым — удобно у приёмника",
                    s.keepScreenOn
                ) { s.updateKeepScreenOn(it) }

                // --- отклик ---
                Text("Отклик", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                SettingSwitch(
                    "Виброотклик",
                    "Короткий тик на шаг тюнинга, слоты и действия",
                    s.haptics
                ) {
                    s.updateHaptics(it)
                    com.rybinsklab.x5radio.Haptics.enabled = it
                }

                // --- сканер ---
                Text("Сканер", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Пауза на частоте: ${s.scanSettleMs} мс",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = s.scanSettleMs.toFloat(),
                    onValueChange = { s.updateScanSettleMs(it.toInt()) },
                    valueRange = 200f..1500f
                )
                Text(
                    "Меньше — скан быстрее, больше — точнее уровни.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // --- облако ---
                Text("Облако", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = {
                        deviceName = it.take(24)
                        s.updateDeviceName(deviceName)
                    },
                    label = { Text("Имя устройства") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Для бэкапа пресетов и слотов: ${s.deviceId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } }
    )
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

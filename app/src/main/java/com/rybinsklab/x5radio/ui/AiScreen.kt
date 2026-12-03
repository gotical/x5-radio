package com.rybinsklab.x5radio.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rybinsklab.x5radio.AiAssistant
import com.rybinsklab.x5radio.RadioViewModel

private const val PREFS = "ryblab_ai"
private const val K_URL = "baseUrl"
private const val K_KEY = "apiKey"
private const val K_MODEL = "model"

private fun loadCfg(ctx: Context): AiAssistant.Config {
    val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    return AiAssistant.Config(
        baseUrl = p.getString(K_URL, "https://api.smartapi.pro/v1/chat/completions") ?: "",
        apiKey = p.getString(K_KEY, "") ?: "",
        model = p.getString(K_MODEL, "deepseek-v4-flash-uncensored") ?: ""
    )
}

private fun saveCfg(ctx: Context, cfg: AiAssistant.Config) {
    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        .putString(K_URL, cfg.baseUrl)
        .putString(K_KEY, cfg.apiKey)
        .putString(K_MODEL, cfg.model)
        .apply()
}

@Composable
fun AiScreen(vm: RadioViewModel, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val answer by vm.aiAnswer.collectAsState()
    val busy by vm.aiBusy.collectAsState()

    var cfg by remember { mutableStateOf(loadCfg(ctx)) }
    var question by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ИИ-советник по эфиру", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showSettings = !showSettings }) {
                        Icon(Icons.Rounded.Settings, null, Modifier.size(16.dp))
                        Text("API")
                    }
                }
                Text(
                    "ИИ получает время суток, координаты, прогноз распространения, статус приёмника " +
                            "и ближайшие станции EiBi — и подсказывает, что слушать и где искать.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            saveCfg(ctx, cfg)
                            vm.askAi(cfg, "Что сейчас стоит слушать? Дай 5 конкретных частот и почему.")
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Rounded.Lightbulb, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Что слушать?")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        label = { Text("Свой вопрос ИИ") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalIconButton(
                        onClick = { saveCfg(ctx, cfg); vm.askAi(cfg, question) },
                        enabled = !busy && question.isNotBlank()
                    ) {
                        Icon(Icons.Rounded.Send, null)
                    }
                }
            }
        }

        if (showSettings) {
            Card(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Настройки API (OpenAI-совместимый)", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = cfg.baseUrl,
                        onValueChange = { cfg = cfg.copy(baseUrl = it) },
                        label = { Text("Base URL") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = cfg.apiKey,
                        onValueChange = { cfg = cfg.copy(apiKey = it) },
                        label = { Text("API-ключ") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = cfg.model,
                        onValueChange = { cfg = cfg.copy(model = it) },
                        label = { Text("Модель") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = { saveCfg(ctx, cfg); vm.notify("Настройки сохранены") }, modifier = Modifier.fillMaxWidth()) {
                        Text("Сохранить настройки")
                    }
                }
            }
        }

        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Думаю…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        answer?.let {
            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

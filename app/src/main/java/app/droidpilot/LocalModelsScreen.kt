package app.droidpilot

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Local GGUF models: searches Hugging Face, keeps only files that fit this device,
 * downloads them in a background service with resume and lets the chat use the selected model.
 */
@Composable
fun LocalModelsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { LocalModelStore(context) }
    val settingsStore = remember(context) { LocalModelSettingsStore(context) }
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var device by remember { mutableStateOf(DeviceProfiler.profile(context)) }
    var query by remember { mutableStateOf("Qwen2.5 GGUF") }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<Pair<ModelFileInfo, ModelCompatibility>>()) }
    var status by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf(store.listInstalled()) }
    var selectedId by remember { mutableStateOf(store.selectedId()) }
    var downloadState by remember { mutableStateOf(ModelDownloadManager.state) }
    var pendingDelete by remember { mutableStateOf<InstalledLocalModel?>(null) }
    var settings by remember { mutableStateOf(settingsStore.read()) }
    var maxTokensText by remember { mutableStateOf(settings.maxTokens.toString()) }
    var speedTestingId by remember { mutableStateOf<String?>(null) }
    var speedResult by remember { mutableStateOf<String?>(null) }

    // Progress and completion of the background download service.
    LaunchedEffect(Unit) {
        var previousRunning = ModelDownloadManager.state?.running == true
        var previousError = ModelDownloadManager.state?.error
        while (true) {
            val current = ModelDownloadManager.state
            downloadState = current
            if (previousRunning && current?.running == false) {
                installed = store.listInstalled()
                selectedId = store.selectedId()
                status = when {
                    current.completed -> "Модель загружена: ${current.fileName}"
                    current.error != null -> "Загрузка не удалась: ${current.error}"
                    else -> status
                }
            } else if (current?.error != null && current.error != previousError) {
                status = "Загрузка не удалась: ${current.error}"
            }
            previousRunning = current?.running == true
            previousError = current?.error
            delay(400)
        }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Локальные модели", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Модели работают на телефоне без интернета и API-ключей. Перед загрузкой DroidPilot проверяет, хватит ли устройству памяти и места, и показывает только совместимые файлы.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Ваше устройство", style = MaterialTheme.typography.titleMedium)
                Text("Оперативная память: ${LocalModelPolicy.formatGb(device.totalRamBytes)} (свободно ${LocalModelPolicy.formatGb(device.availableRamBytes)})", style = MaterialTheme.typography.bodySmall)
                Text("Свободно для загрузки: ${LocalModelPolicy.formatGb(device.freeStorageBytes)}", style = MaterialTheme.typography.bodySmall)
                Text("Процессор: ${device.cpuCores} ядер, ABI: ${device.supportedAbis.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                if (!device.isArm64) {
                    Text(
                        "Встроенный движок поддерживает только arm64-v8a. На этом устройстве локальные модели запуститься не смогут, поэтому список будет пустым.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        "Безопасный лимит модели: около ${LocalModelPolicy.formatGb((device.totalRamBytes * 0.6).toLong())} ОЗУ с учётом кэша и накладных расходов.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Настройки локальных моделей", style = MaterialTheme.typography.titleMedium)
                Text("Размер контекста", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LocalModelSettingsStore.CONTEXT_OPTIONS.forEach { option ->
                        if (settings.contextSize == option) {
                            Button(onClick = {}) { Text(if (option >= 1024) "${option / 1024}K" else "$option") }
                        } else {
                            OutlinedButton(onClick = {
                                settingsStore.setContextSize(option)
                                settings = settingsStore.read()
                            }) { Text(if (option >= 1024) "${option / 1024}K" else "$option") }
                        }
                    }
                }
                Text(
                    "Больше контекста — длиннее диалог, но больше расход памяти. Изменение применится при следующем ответе.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = maxTokensText,
                    onValueChange = { value -> if (value.all { it.isDigit() } && value.length <= 4) maxTokensText = value },
                    label = { Text("Максимум токенов в ответе (${LocalModelSettingsStore.MIN_TOKENS}–${LocalModelSettingsStore.MAX_TOKENS})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        val value = maxTokensText.toIntOrNull()
                        if (value == null || value !in LocalModelSettingsStore.MIN_TOKENS..LocalModelSettingsStore.MAX_TOKENS) {
                            status = "Лимит ответа должен быть от ${LocalModelSettingsStore.MIN_TOKENS} до ${LocalModelSettingsStore.MAX_TOKENS} токенов."
                        } else {
                            settingsStore.setMaxTokens(value)
                            settings = settingsStore.read()
                            status = "Лимит ответа сохранён: $value токенов."
                        }
                    }) { Text("Сохранить лимит") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Скачивать только по Wi‑Fi", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = settings.wifiOnly, onCheckedChange = {
                        settingsStore.setWifiOnly(it)
                        settings = settingsStore.read()
                    })
                }
                if (settings.lastTokensPerSecond > 0f) {
                    Text(
                        "Последний замер скорости: ${"%.1f".format(settings.lastTokensPerSecond)} ток/с",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Text("Поиск совместимых моделей на Hugging Face", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Название или семейство модели") },
            placeholder = { Text("Например, Qwen2.5 GGUF") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !searching
        )
        Button(
            onClick = {
                searching = true
                status = "Ищу модели и проверяю совместимость…"
                scope.launch {
                    val currentDevice = withContext(Dispatchers.IO) { DeviceProfiler.profile(context) }
                    device = currentDevice
                    val result = withContext(Dispatchers.IO) {
                        runCatching { HuggingFaceCatalog.compatibleFiles(query, currentDevice) }
                    }
                    searching = false
                    searched = true
                    result.onSuccess { found ->
                        results = found
                        status = if (found.isEmpty()) {
                            "Совместимых моделей не найдено. Попробуйте другой запрос или модель меньшего размера."
                        } else {
                            "Найдено совместимых файлов: ${found.size}. Показаны только те, что помещаются в память и на диск."
                        }
                    }.onFailure { status = "Поиск не удался: ${it.message ?: "ошибка сети"}" }
                }
            },
            enabled = !searching && query.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (searching) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(if (searching) "Проверяю…" else "Найти совместимые модели")
        }

        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())

        if (results.isNotEmpty()) {
            Text("Подходящие файлы", style = MaterialTheme.typography.titleMedium)
            results.forEach { (file, compatibility) ->
                val key = file.repoId + "|" + file.fileName
                val alreadyInstalled = installed.any { it.repoId == file.repoId && it.fileName == file.fileName }
                val isDownloading = downloadState?.running == true && downloadState?.key == key
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(file.fileName, style = MaterialTheme.typography.bodyMedium)
                        Text(file.repoId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${file.quant} · ${LocalModelPolicy.formatGb(file.sizeBytes)} · ${compatibility.reason}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (alreadyInstalled) {
                            Text("Уже загружено", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        } else if (isDownloading) {
                            val downloaded = downloadState?.downloaded ?: 0L
                            val total = (downloadState?.total ?: file.sizeBytes).coerceAtLeast(1L)
                            val fraction = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                            Text(
                                "Загружено ${(fraction * 100).toInt()}% · ${LocalModelPolicy.formatGb(downloaded)} из ${LocalModelPolicy.formatGb(total)}",
                                style = MaterialTheme.typography.labelSmall
                            )
                            TextButton(onClick = { ModelDownloadManager.cancel() }) { Text("Отменить загрузку") }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    if (ModelDownloadManager.start(context, file)) {
                                        status = "Загрузка ${file.fileName} началась в фоне. Можно свернуть приложение."
                                    } else {
                                        status = "Уже идёт другая загрузка. Дождитесь её окончания."
                                    }
                                },
                                enabled = downloadState?.running != true
                            ) { Text(if (downloadState?.error != null && downloadState?.key == key) "Скачать снова" else "Скачать") }
                        }
                    }
                }
            }
        } else if (searched && !searching) {
            Text("Подходящих файлов нет.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Text("Загруженные модели", style = MaterialTheme.typography.titleMedium)
        if (installed.isEmpty()) {
            Text("Пока нет загруженных моделей.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            installed.forEach { model ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(model.fileName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${model.repoId} · ${model.quant} · ${LocalModelPolicy.formatGb(model.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (selectedId == model.id) {
                                Text("Выбрана для чата ✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        store.select(model.id)
                                        selectedId = model.id
                                        status = "Модель «${model.fileName}» выбрана для чата."
                                    },
                                    enabled = downloadState?.running != true
                                ) { Text("Использовать в чате") }
                            }
                            OutlinedButton(
                                onClick = {
                                    speedTestingId = model.id
                                    speedResult = null
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                if (!java.io.File(model.path).exists()) error("Файл модели не найден")
                                                LocalModelRuntime.complete(
                                                    model.path,
                                                    "Ты кратко отвечаешь.",
                                                    "Напиши одно короткое предложение о телефоне.",
                                                    maxTokens = 32,
                                                    contextSize = settingsStore.read().contextSize
                                                )
                                            }
                                        }
                                        result.onSuccess { completion ->
                                            settingsStore.setLastTokensPerSecond(completion.tokensPerSecond)
                                            settings = settingsStore.read()
                                            speedResult = "Скорость «${model.fileName}»: ${"%.1f".format(completion.tokensPerSecond)} ток/с (${completion.tokensGenerated} токенов)"
                                        }.onFailure { error ->
                                            speedResult = "Замер не удался: ${error.message ?: "ошибка"}"
                                        }
                                        speedTestingId = null
                                        mainHandler.post { }
                                    }
                                },
                                enabled = speedTestingId == null && downloadState?.running != true
                            ) { Text(if (speedTestingId == model.id) "Считаю…" else "Замерить скорость") }
                            TextButton(onClick = { pendingDelete = model }, enabled = downloadState?.running != true) {
                                Text("Удалить", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        speedResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        if (downloadState?.running == true) {
            Text(
                "Идёт загрузка: ${downloadState?.fileName}. Она продолжится в фоне; при обрыве сети файл докачается с места остановки.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        Text(
            "Модели скачиваются из Hugging Face в личную папку приложения. Файлы больше 12 ГБ не поддерживаются; составные модели из нескольких частей в списке не показываются. Бесплатная версия движка не отдаёт токены по одному, поэтому ответ появляется целиком.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    pendingDelete?.let { model ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить модель?") },
            text = { Text("Файл «${model.fileName}» (${LocalModelPolicy.formatGb(model.sizeBytes)}) будет удалён с устройства.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        val removed = withContext(Dispatchers.IO) {
                            runCatching { store.delete(model.id) }.isSuccess
                        }
                        installed = store.listInstalled()
                        selectedId = store.selectedId()
                        status = if (removed) "Модель удалена: ${model.fileName}" else "Не удалось удалить модель"
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена") } }
        )
    }
}

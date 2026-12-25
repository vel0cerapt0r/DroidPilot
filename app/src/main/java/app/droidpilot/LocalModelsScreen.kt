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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Local GGUF models: searches Hugging Face, keeps only files that fit this device,
 * downloads them into app storage and lets the chat use the selected model.
 */
@Composable
fun LocalModelsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { LocalModelStore(context) }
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
    var downloadingKey by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var pendingDelete by remember { mutableStateOf<InstalledLocalModel?>(null) }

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

        Text("Поиск совместимых моделей на Hugging Face", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Название или семейство модели") },
            placeholder = { Text("Например, Qwen2.5 GGUF") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !searching && downloadingKey == null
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
            enabled = !searching && !query.isBlank() && downloadingKey == null,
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
                val isDownloading = downloadingKey == key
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
                            LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
                            Text("Загружено ${(downloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                        } else {
                            OutlinedButton(
                                onClick = {
                                    downloadingKey = key
                                    downloadProgress = 0f
                                    status = "Загружаю ${file.fileName}…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val target = store.targetFile(file.repoId, file.fileName)
                                                if (target.exists()) target.delete()
                                                HuggingFaceCatalog.download(file, target) { done, total ->
                                                    if (total > 0) {
                                                        val fraction = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                                        mainHandler.post { downloadProgress = fraction }
                                                    }
                                                }
                                                store.registerDownloaded(file.repoId, file.fileName, file.quant)
                                            }
                                        }
                                        result.onSuccess {
                                            installed = store.listInstalled()
                                            status = "Модель загружена: ${file.fileName}"
                                        }.onFailure {
                                            store.targetFile(file.repoId, file.fileName).delete()
                                            status = "Загрузка не удалась: ${it.message ?: "ошибка сети"}"
                                        }
                                        downloadingKey = null
                                    }
                                },
                                enabled = downloadingKey == null
                            ) { Text("Скачать") }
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (selectedId == model.id) {
                                Text("Выбрана для чата ✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        store.select(model.id)
                                        selectedId = model.id
                                        status = "Модель «${model.fileName}» выбрана для чата. Откройте чат и выберите её в меню провайдера или она уже выбрана."
                                    },
                                    enabled = downloadingKey == null
                                ) { Text("Использовать в чате") }
                            }
                            TextButton(onClick = { pendingDelete = model }, enabled = downloadingKey == null) {
                                Text("Удалить", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        Text(
            "Модели скачиваются из Hugging Face в личную папку приложения. Файлы больше 12 ГБ не поддерживаются; составные модели из нескольких частей в списке не показываются.",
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

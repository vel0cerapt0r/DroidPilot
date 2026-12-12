package app.droidpilot

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppSettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settingsStore = remember(context) { AppSettingsStore(context) }
    val workspaceStore = remember(context) { WorkspaceStore(context) }
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(settingsStore.read()) }
    var items by remember { mutableStateOf(emptyList<WorkspaceItem>()) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<WorkspaceItem?>(null) }

    fun refresh() {
        scope.launch {
            items = withContext(Dispatchers.IO) { workspaceStore.list() }
            settings = settingsStore.read()
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                settingsStore.setWorkspaceTreeUri(uri.toString())
                status = "Рабочая папка выбрана."
                refresh()
            }.onFailure { status = "Не удалось сохранить доступ к папке: ${it.message}" }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Настройки приложения", style = MaterialTheme.typography.headlineMedium)
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Folder, contentDescription = null)
                    Text("Рабочая папка", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    settings.workspaceTreeUri?.let { workspaceStore.rootName() } ?: "Не выбрана",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Созданные ИИ файлы будут дополнительно сохраняться сюда. DroidPilot получит доступ только к выбранной папке и её содержимому.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { folderPicker.launch(settings.workspaceTreeUri?.let(android.net.Uri::parse)) }) {
                        Text(if (settings.workspaceTreeUri == null) "Выбрать папку" else "Изменить")
                    }
                    if (settings.workspaceTreeUri != null) {
                        OutlinedButton(onClick = {
                            settingsStore.setWorkspaceTreeUri(null)
                            settings = settingsStore.read()
                            items = emptyList()
                            status = "Рабочая папка отключена."
                        }) { Text("Отключить") }
                    }
                    IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Обновить") }
                }
                if (settings.workspaceTreeUri != null) {
                    HorizontalDivider()
                    Text("Содержимое рабочей папки", style = MaterialTheme.typography.titleMedium)
                    if (items.isEmpty()) Text("Папка пуста.", style = MaterialTheme.typography.bodySmall)
                    items.forEach { item ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (item.isDirectory) "Папка" else "${item.mimeType} · ${item.sizeBytes / 1024} КБ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!item.isDirectory) {
                                TextButton(onClick = {
                                    runCatching { workspaceStore.open(item.uri, item.mimeType) }
                                        .onFailure { status = it.message ?: "Не удалось открыть файл" }
                                }) { Text("Открыть") }
                            }
                            IconButton(onClick = { pendingDelete = item }) {
                                Icon(Icons.Default.Delete, contentDescription = "Удалить ${item.name}")
                            }
                        }
                    }
                }
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Settings, contentDescription = null)
                    Text("Уровень мышления", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "Влияет на глубину рассуждений модели, если выбранный провайдер и модель поддерживают этот параметр.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ReasoningLevel.entries.forEach { level ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(
                            selected = settings.reasoningLevel == level,
                            onClick = {
                                settingsStore.setReasoningLevel(level)
                                settings = settings.copy(reasoningLevel = level)
                            }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(level.label, style = MaterialTheme.typography.bodyMedium)
                            if (level == ReasoningLevel.AUTO) {
                                Text("Параметр не передаётся — решение остаётся за моделью.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить файл?") },
            text = { Text("Файл «${item.name}» будет удалён из рабочей папки.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) { workspaceStore.delete(item.uri) }
                        status = if (deleted) "Удалено: ${item.name}" else "Не удалось удалить: ${item.name}"
                        refresh()
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена") } }
        )
    }
}

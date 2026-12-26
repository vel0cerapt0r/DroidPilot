package app.droidpilot

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** File manager for the user-selected workspace folder (Storage Access Framework). */
@Composable
fun FilesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settingsStore = remember(context) { AppSettingsStore(context) }
    val workspaceStore = remember(context) { WorkspaceStore(context) }
    val scope = rememberCoroutineScope()
    var folderName by remember { mutableStateOf<String?>(null) }
    var hasFolder by remember { mutableStateOf(false) }
    // Breadcrumbs from the workspace root to the open subfolder; empty means the root itself.
    var path by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var items by remember { mutableStateOf(emptyList<WorkspaceItem>()) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<WorkspaceItem?>(null) }

    fun refresh() {
        scope.launch {
            val currentUri = path.lastOrNull()?.second
            val (folder, list) = withContext(Dispatchers.IO) {
                val store = WorkspaceStore(context)
                store.rootName() to store.list(currentUri)
            }
            folderName = folder
            hasFolder = AppSettingsStore(context).read().workspaceTreeUri != null
            items = list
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
                path = emptyList()
                status = "Рабочая папка выбрана."
                refresh()
            }.onFailure { status = "Не удалось сохранить доступ к папке: ${it.message}" }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Файлы", style = MaterialTheme.typography.headlineMedium)
        Text(
            "DroidPilot видит только папку, которую вы выбрали. Здесь можно открыть или удалить файл, а также перейти во вложенные папки; созданные ИИ файлы сохраняются в корень рабочей папки.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (hasFolder) "Рабочая папка: ${folderName ?: "без названия"}" else "Рабочая папка не выбрана",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { folderPicker.launch(AppSettingsStore(context).read().workspaceTreeUri?.let(Uri::parse)) }) {
                        Text(if (hasFolder) "Сменить папку" else "Выбрать папку")
                    }
                    IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Обновить") }
                }
                if (hasFolder) {
                    if (path.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(onClick = {
                                path = path.dropLast(1)
                                refresh()
                            }) { Text("Назад") }
                            Column(Modifier.weight(1f)) {
                                Text("Путь", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    (listOf(folderName ?: "Папка") + path.map { it.first }).joinToString(" / "),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2
                                )
                            }
                        }
                    }
                    if (items.isEmpty()) {
                        Text(
                            if (path.isEmpty()) "В папке нет файлов." else "В папке нет файлов.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items.forEach { item ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (item.isDirectory) "Папка" else "${item.mimeType} · ${item.sizeBytes / 1024} КБ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (item.isDirectory) {
                                TextButton(onClick = {
                                    path = path + (item.name to item.uri)
                                    refresh()
                                }) { Text("Открыть") }
                            } else {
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
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить?") },
            text = {
                Text(
                    if (item.isDirectory) "Удалить пустую папку «${item.name}»?"
                    else "Файл «${item.name}» будет удалён из рабочей папки."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            runCatching { workspaceStore.delete(item.uri) }.getOrDefault(false)
                        }
                        status = if (deleted) "Удалено: ${item.name}" else "Не удалось удалить: ${item.name}"
                        refresh()
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена") } }
        )
    }
}

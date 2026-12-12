package app.droidpilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PluginScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { PluginStore(context) }
    var plugins by remember { mutableStateOf(store.list()) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var instruction by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Плагины", style = MaterialTheme.typography.headlineMedium)
        Text("Установленные расширения и ваши собственные плагины.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(plugins, key = { it.id }) { plugin ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(plugin.name, style = MaterialTheme.typography.titleMedium)
                        Text("${plugin.description} · v${plugin.version}", style = MaterialTheme.typography.bodySmall)
                        Text(if (plugin.enabled) "Включён" else "Отключён", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                store.setEnabled(plugin.id, !plugin.enabled)
                                plugins = store.list()
                            }) { Text(if (plugin.enabled) "Отключить" else "Включить") }
                            TextButton(onClick = {
                                store.remove(plugin.id)
                                plugins = store.list()
                            }) { Text("Удалить") }
                        }
                    }
                }
            }
        }
        Text("Создать простой плагин-инструкцию", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(description, { description = it }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(instruction, { instruction = it }, label = { Text("Инструкция для ИИ") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                val id = "user." + java.util.UUID.randomUUID().toString().replace("-", "")
                val manifest = PluginManifest(id, name.trim(), "1.0.0", description.trim(), "Пользователь", PluginKind.INSTRUCTION)
                val issues = PluginManifestValidator.validate(manifest)
                if (issues.isNotEmpty() || instruction.isBlank()) {
                    error = "Заполните название, описание и инструкцию."
                } else {
                    store.install(manifest)
                    InstructionStore(context).save(
                        UserInstruction(title = name.trim(), content = instruction.trim(), scope = InstructionScope.PLUGIN, scopeId = id)
                    )
                    plugins = store.list()
                    name = ""; description = ""; instruction = ""; error = null
                }
            },
            enabled = name.isNotBlank() && description.isNotBlank() && instruction.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Создать плагин") }
        Text("Сейчас создаются безопасные плагины-инструкции. Поддержка исполняемых сторонних расширений будет добавлена отдельно.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

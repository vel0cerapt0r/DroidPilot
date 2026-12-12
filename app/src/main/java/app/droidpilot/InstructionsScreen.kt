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
fun InstructionsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { InstructionStore(context) }
    var instructions by remember { mutableStateOf(store.list()) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Мои инструкции", style = MaterialTheme.typography.headlineMedium)
        Text("Общие правила поведения ИИ. Инструкции плагинов управляются в разделе «Плагины».", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(instructions, key = { it.id }) { item ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        Text(item.content, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                store.setEnabled(item.id, !item.enabled)
                                instructions = store.list()
                            }) { Text(if (item.enabled) "Отключить" else "Включить") }
                            TextButton(onClick = {
                                store.remove(item.id)
                                instructions = store.list()
                            }) { Text("Удалить") }
                        }
                    }
                }
            }
        }
        OutlinedTextField(title, { title = it }, label = { Text("Название правила") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(content, { content = it }, label = { Text("Текст инструкции") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Button(
            onClick = {
                store.save(UserInstruction(title = title.trim(), content = content.trim()))
                instructions = store.list()
                title = ""; content = ""
            },
            enabled = title.isNotBlank() && content.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Добавить инструкцию") }
    }
}

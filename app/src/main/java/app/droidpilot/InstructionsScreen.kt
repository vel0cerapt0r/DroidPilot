package app.droidpilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun InstructionsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { InstructionStore(context) }
    var instructions by remember { mutableStateOf(store.list()) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var priorityText by remember { mutableStateOf("100") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Мои инструкции", style = MaterialTheme.typography.headlineMedium)
        Text("Правила поведения ИИ. Меньшее число означает более высокий приоритет.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(instructions, key = { it.id }) { item ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        Text(item.content, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "${if (item.enabled) "Включена" else "Отключена"} · приоритет ${item.priority}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                title = item.title
                                content = item.content
                                priorityText = item.priority.toString()
                                editingId = item.id
                                status = "Редактирование инструкции."
                            }) { Text("Изменить") }
                            TextButton(onClick = {
                                store.setEnabled(item.id, !item.enabled)
                                instructions = store.list()
                            }) { Text(if (item.enabled) "Отключить" else "Включить") }
                            TextButton(onClick = {
                                store.remove(item.id)
                                instructions = store.list()
                                if (editingId == item.id) {
                                    editingId = null; title = ""; content = ""; priorityText = "100"
                                }
                            }) { Text("Удалить") }
                        }
                    }
                }
            }
        }
        Text(if (editingId == null) "Добавить инструкцию" else "Изменить инструкцию", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(title, { title = it }, label = { Text("Название правила") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(content, { content = it }, label = { Text("Текст инструкции") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        OutlinedTextField(
            value = priorityText,
            onValueChange = { value -> if (value.all { it.isDigit() }) priorityText = value },
            label = { Text("Приоритет") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val priority = priorityText.toIntOrNull()
                    if (priority == null || priority > 100_000) {
                        status = "Укажите приоритет от 0 до 100000."
                    } else {
                        val previous = editingId?.let { id -> instructions.firstOrNull { it.id == id } }
                        store.save(
                            UserInstruction(
                                id = editingId ?: java.util.UUID.randomUUID().toString(),
                                title = title.trim(),
                                content = content.trim(),
                                scope = previous?.scope ?: InstructionScope.GLOBAL,
                                scopeId = previous?.scopeId,
                                priority = priority,
                                enabled = previous?.enabled ?: true
                            )
                        )
                        instructions = store.list()
                        title = ""; content = ""; priorityText = "100"; editingId = null
                        status = "Инструкция сохранена."
                    }
                },
                enabled = title.isNotBlank() && content.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text(if (editingId == null) "Добавить" else "Сохранить") }
            if (editingId != null) {
                OutlinedButton(onClick = {
                    title = ""; content = ""; priorityText = "100"; editingId = null; status = null
                }) { Text("Отмена") }
            }
        }
    }
}

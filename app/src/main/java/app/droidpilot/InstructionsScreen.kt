package app.droidpilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun InstructionsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { InstructionStore(context) }
    var instructions by remember { mutableStateOf(store.list()) }
    var projects by remember { mutableStateOf(store.listProjects()) }
    var projectName by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var priorityText by remember { mutableStateOf("100") }
    var scope by remember { mutableStateOf(InstructionScope.GLOBAL) }
    var scopeProjectId by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val appSettingsStore = remember(context) { AppSettingsStore(context) }

    fun scopeLabel(instruction: UserInstruction): String = when (instruction.scope) {
        InstructionScope.GLOBAL -> "Везде"
        InstructionScope.PROJECT -> "Проект: " + (projects.firstOrNull { it.id == instruction.scopeId }?.name ?: "удалён")
        InstructionScope.PLUGIN -> "Плагин"
    }

    fun resetEditor() {
        title = ""; content = ""; priorityText = "100"; editingId = null
        scope = InstructionScope.GLOBAL; scopeProjectId = null
    }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Мои инструкции", style = MaterialTheme.typography.headlineMedium)
        Text("Правила поведения ИИ. Меньшее число означает более высокий приоритет.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Проекты", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Проект — это набор правил для отдельной темы. Выберите проект в чате, и его правила добавятся к ответам ИИ.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (projects.isEmpty()) {
                            Text("Проектов пока нет.", style = MaterialTheme.typography.bodySmall)
                        }
                        projects.forEach { project ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(project.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                val selectedInChat = appSettingsStore.read().activeProjectId == project.id
                                TextButton(onClick = {
                                    appSettingsStore.setActiveProjectId(if (selectedInChat) null else project.id)
                                    status = if (selectedInChat) "Проект отключён в чате." else "Проект «${project.name}» выбран для чата."
                                }) { Text(if (selectedInChat) "В чате: выбран" else "Выбрать в чате") }
                                TextButton(onClick = {
                                    store.removeProject(project.id)
                                    projects = store.listProjects()
                                    instructions = store.list()
                                    if (scopeProjectId == project.id) { scopeProjectId = null; scope = InstructionScope.GLOBAL }
                                    if (appSettingsStore.read().activeProjectId == project.id) appSettingsStore.setActiveProjectId(null)
                                    status = "Проект удалён."
                                }) { Text("Удалить") }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                projectName,
                                { projectName = it },
                                label = { Text("Название проекта") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    val created = store.addProject(projectName)
                                    if (created == null) status = "Введите название проекта."
                                    else {
                                        projects = store.listProjects()
                                        projectName = ""
                                        status = "Проект «${created.name}» добавлен."
                                    }
                                },
                                enabled = projectName.isNotBlank()
                            ) { Text("Добавить") }
                        }
                    }
                }
            }
            items(instructions, key = { it.id }) { item ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        Text(item.content, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "${if (item.enabled) "Включена" else "Отключена"} · приоритет ${item.priority} · ${scopeLabel(item)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                title = item.title
                                content = item.content
                                priorityText = item.priority.toString()
                                scope = if (item.scope == InstructionScope.PROJECT) InstructionScope.PROJECT else InstructionScope.GLOBAL
                                scopeProjectId = if (item.scope == InstructionScope.PROJECT) item.scopeId else null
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
                                if (editingId == item.id) resetEditor()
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
        val editingPluginInstruction = editingId?.let { id -> instructions.firstOrNull { it.id == id }?.scope == InstructionScope.PLUGIN } == true
        if (!editingPluginInstruction) {
            Text("Где действует правило", style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = scope == InstructionScope.GLOBAL, onClick = { scope = InstructionScope.GLOBAL })
                Text("Везде", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(12.dp))
                RadioButton(
                    selected = scope == InstructionScope.PROJECT,
                    onClick = { scope = InstructionScope.PROJECT; if (scopeProjectId == null) scopeProjectId = projects.firstOrNull()?.id },
                    enabled = projects.isNotEmpty()
                )
                Text("Только в проекте", style = MaterialTheme.typography.bodyMedium)
            }
            if (scope == InstructionScope.PROJECT) {
                if (projects.isEmpty()) {
                    Text("Сначала создайте проект выше.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                projects.forEach { project ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = scopeProjectId == project.id, onClick = { scopeProjectId = project.id })
                        Text(project.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else {
            Text("Это правило плагина; область и привязка к плагину сохранятся.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val priority = priorityText.toIntOrNull()
                    val previous = editingId?.let { id -> instructions.firstOrNull { it.id == id } }
                    if (priority == null || priority > 100_000) {
                        status = "Укажите приоритет от 0 до 100000."
                    } else if (!editingPluginInstruction && scope == InstructionScope.PROJECT && (scopeProjectId == null || projects.none { it.id == scopeProjectId })) {
                        status = "Выберите проект для правила."
                    } else {
                        val finalScope = if (editingPluginInstruction) InstructionScope.PLUGIN else scope
                        val finalScopeId = when {
                            editingPluginInstruction -> previous?.scopeId
                            scope == InstructionScope.PROJECT -> scopeProjectId
                            else -> null
                        }
                        store.save(
                            UserInstruction(
                                id = editingId ?: java.util.UUID.randomUUID().toString(),
                                title = title.trim(),
                                content = content.trim(),
                                scope = finalScope,
                                scopeId = finalScopeId,
                                priority = priority,
                                enabled = previous?.enabled ?: true
                            )
                        )
                        instructions = store.list()
                        resetEditor()
                        status = "Инструкция сохранена."
                    }
                },
                enabled = title.isNotBlank() && content.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text(if (editingId == null) "Добавить" else "Сохранить") }
            if (editingId != null) {
                OutlinedButton(onClick = { resetEditor(); status = null }) { Text("Отмена") }
            }
        }
    }
}

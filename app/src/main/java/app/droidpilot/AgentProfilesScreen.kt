package app.droidpilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable
fun AgentProfilesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { AgentProfileStore(context) }
    var customProfiles by remember { mutableStateOf(store.list()) }
    var editing by remember { mutableStateOf<AgentProfile?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<AgentProfile?>(null) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var modelId by remember { mutableStateOf("") }
    var permissionRulesText by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(AgentMode.BUILD) }
    var status by remember { mutableStateOf<String?>(null) }

    fun beginEdit(profile: AgentProfile?) {
        editing = profile
        name = profile?.name.orEmpty()
        description = profile?.description.orEmpty()
        prompt = profile?.systemPrompt.orEmpty()
        modelId = profile?.modelId.orEmpty()
        permissionRulesText = profile?.permissionRules?.let(AgentProfilePermissionPolicy::encode).orEmpty()
        mode = profile?.mode ?: AgentMode.BUILD
        showEditor = true
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Профили агентов", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Профиль задаёт имя, назначение, инструкции и режим работы. Ограничения инструментов проверяются отдельно при каждом вызове — текст инструкции не может отменить запреты.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = { beginEdit(null) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Создать профиль")
        }
        AgentProfileCatalog.merge(customProfiles).forEach { profile ->
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(profile.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (profile.mode == AgentMode.PLAN) "Планирование · только разрешённые действия чтения"
                                else "Выполнение · с проверкой разрешений",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (profile.id !in setOf("build", "plan")) {
                            IconButton(onClick = { beginEdit(profile) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Изменить профиль")
                            }
                            IconButton(onClick = { pendingDelete = profile }) {
                                Icon(Icons.Default.Delete, contentDescription = "Удалить профиль")
                            }
                        }
                    }
                    if (profile.description.isNotBlank()) {
                        Text(profile.description, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!profile.modelId.isNullOrBlank()) {
                        Text("Модель: ${profile.modelId}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }

    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editing == null) "Новый профиль" else "Изменить профиль") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("Описание") }, minLines = 2)
                    Text("Режим", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = mode == AgentMode.BUILD,
                            onClick = { mode = AgentMode.BUILD },
                            label = { Text("Выполнение") }
                        )
                        FilterChip(
                            selected = mode == AgentMode.PLAN,
                            onClick = { mode = AgentMode.PLAN },
                            label = { Text("Планирование") }
                        )
                    }
                    OutlinedTextField(
                        prompt,
                        { prompt = it },
                        label = { Text("Системная инструкция") },
                        minLines = 4,
                        supportingText = { Text("До 20 000 символов. Инструкция не заменяет системные ограничения безопасности.") }
                    )
                    OutlinedTextField(
                        modelId,
                        { modelId = it },
                        label = { Text("Модель (необязательно)") },
                        singleLine = true,
                        supportingText = { Text("Оставьте пустым, чтобы использовать выбранную в чате модель.") }
                    )
                    OutlinedTextField(
                        permissionRulesText,
                        { permissionRulesText = it },
                        label = { Text("Разрешения инструментов (необязательно)") },
                        minLines = 4,
                        supportingText = {
                            Text("По одному правилу в строке: tool.name|resource|ALLOW, ASK или DENY. Пример: file.write|*|DENY. Без совпадения действует обычное подтверждение.")
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsedRules = runCatching { AgentProfilePermissionPolicy.decode(permissionRulesText) }
                    val profile = AgentProfile(
                        id = editing?.id ?: "custom-${UUID.randomUUID().toString().take(12)}",
                        name = name.trim(),
                        description = description.trim(),
                        mode = mode,
                        systemPrompt = prompt.trim(),
                        modelId = modelId.trim().takeIf { it.isNotEmpty() },
                        permissionRules = parsedRules.getOrDefault(emptyList())
                    )
                    val errors = AgentProfileCatalog.validateCustom(profile)
                    if (parsedRules.isFailure) {
                        status = parsedRules.exceptionOrNull()?.message ?: "Неверный формат правил разрешений."
                    } else if (errors.isNotEmpty()) {
                        status = when {
                            "name_required" in errors -> "Укажите название профиля."
                            "prompt_too_long" in errors -> "Инструкция слишком длинная."
                            else -> "Проверьте поля профиля: ${errors.joinToString()}"
                        }
                    } else {
                        runCatching { store.save(profile) }
                            .onSuccess {
                                customProfiles = store.list()
                                status = "Профиль «${profile.name}» сохранён."
                                showEditor = false
                            }
                            .onFailure { status = it.message ?: "Не удалось сохранить профиль." }
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Отмена") } }
        )
    }

    pendingDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить профиль?") },
            text = { Text("Профиль «${profile.name}» будет удалён.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { store.remove(profile.id) }
                        .onSuccess {
                            customProfiles = store.list()
                            status = "Профиль удалён."
                        }
                        .onFailure { status = it.message ?: "Не удалось удалить профиль." }
                    pendingDelete = null
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена") } }
        )
    }
}

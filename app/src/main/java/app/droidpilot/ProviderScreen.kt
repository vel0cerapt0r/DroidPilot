package app.droidpilot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProviderScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { ProviderStore(context) }
    val providers = remember(store) {
        mutableStateListOf<ProviderConfig>().apply { addAll(store.listProviders()) }
    }
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("https://api.openai.com/v1") }
    var modelId by remember { mutableStateOf("") }
    var transcriptionModelId by remember { mutableStateOf("") }
    var editingProviderId by remember { mutableStateOf<String?>(null) }
    var apiKey by remember { mutableStateOf("") }
    var apiFormat by remember { mutableStateOf(ProviderApiFormat.OPENAI) }
    var formatMenuExpanded by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(store.defaultProviderId() ?: providers.firstOrNull()?.id) }
    var defaultProviderId by remember { mutableStateOf(store.defaultProviderId()) }
    var status by remember { mutableStateOf<String?>(null) }
    var isTesting by remember { mutableStateOf(false) }
    var validationMessage by remember { mutableStateOf<String?>(null) }

    val selected = providers.firstOrNull { it.id == selectedId }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Провайдеры API", style = MaterialTheme.typography.headlineSmall)
        Text(
            "OpenAI-compatible и Anthropic Messages API. Остальные совместимые провайдеры подключаются через OpenAI-compatible. Ключ хранится зашифрованным.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Название провайдера") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        Column {
            Text("Формат API", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { formatMenuExpanded = true }) {
                Text(ProviderApiFormat.label(apiFormat))
            }
            DropdownMenu(expanded = formatMenuExpanded, onDismissRequest = { formatMenuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text("OpenAI-compatible") },
                    onClick = {
                        if (baseUrl == "https://api.anthropic.com/v1") baseUrl = "https://api.openai.com/v1"
                        apiFormat = ProviderApiFormat.OPENAI
                        formatMenuExpanded = false
                    }
                )
                DropdownMenuItem(
                    text = { Text("Anthropic Messages") },
                    onClick = {
                        if (baseUrl == "https://api.openai.com/v1") baseUrl = "https://api.anthropic.com/v1"
                        apiFormat = ProviderApiFormat.ANTHROPIC
                        formatMenuExpanded = false
                    }
                )
            }
        }
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it },
            label = { Text("Base URL") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedTextField(
            value = modelId, onValueChange = { modelId = it },
            label = { Text("ID модели") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedTextField(
            value = transcriptionModelId, onValueChange = { transcriptionModelId = it },
            label = { Text("Модель транскрибации (необязательно)") },
            placeholder = { Text("Например, whisper-1") },
            supportingText = { Text("OpenAI-compatible /audio/transcriptions. Оставьте пустым, если аудио не нужно распознавать.") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it },
            label = { Text("API-ключ") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )

        Button(
            onClick = {
                val formTranscriptionModel = transcriptionModelId.trim().takeIf { it.isNotBlank() }
                val config = providers.firstOrNull { it.id == editingProviderId }?.withFormValues(
                    name.trim(), baseUrl.trim(), modelId.trim(), apiFormat, formTranscriptionModel
                ) ?: ProviderConfig(name.trim(), baseUrl.trim(), modelId.trim(), apiFormat = apiFormat, transcriptionModelId = formTranscriptionModel)
                val errors = ProviderConfigValidator.validate(config)
                if (errors.isNotEmpty()) {
                    validationMessage = when {
                        ProviderConfigValidator.ERROR_NAME_REQUIRED in errors -> "Укажите название провайдера"
                        ProviderConfigValidator.ERROR_INVALID_URL in errors -> "Нужен корректный HTTPS URL (HTTP разрешён только для localhost)"
                        else -> "Укажите ID модели"
                    }
                } else if (apiKey.isBlank() && editingProviderId == null) {
                    validationMessage = "Укажите API-ключ"
                } else {
                    runCatching { store.saveProvider(config, apiKey.trim().takeIf { it.isNotBlank() }) }
                        .onSuccess {
                            val existingIndex = providers.indexOfFirst { it.id == config.id }
                            if (existingIndex >= 0) providers[existingIndex] = config else providers.add(config)
                            selectedId = config.id
                            editingProviderId = null
                            if (defaultProviderId == null) {
                                store.setDefaultProvider(config.id)
                                defaultProviderId = config.id
                            }
                            name = ""
                            modelId = ""
                            transcriptionModelId = ""
                            apiKey = ""
                            validationMessage = null
                            status = if (existingIndex >= 0) "Настройки провайдера обновлены" else "Провайдер сохранён"
                        }
                        .onFailure { validationMessage = "Не удалось безопасно сохранить настройки" }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (editingProviderId == null) "Сохранить провайдера" else "Сохранить изменения") }
        if (editingProviderId != null) {
            TextButton(onClick = {
                editingProviderId = null
                name = ""; baseUrl = "https://api.openai.com/v1"; modelId = ""
                transcriptionModelId = ""; apiKey = ""; apiFormat = ProviderApiFormat.OPENAI
                validationMessage = null
            }) { Text("Отменить редактирование") }
        }

        validationMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        if (providers.isNotEmpty()) {
            Text("Сохранённые провайдеры", style = MaterialTheme.typography.titleMedium)
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(providers, key = { it.id }) { provider ->
                    Card(
                        onClick = { selectedId = provider.id; status = null },
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selectedId == provider.id)
                                MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(provider.name, style = MaterialTheme.typography.titleSmall)
                                Text(provider.modelId, style = MaterialTheme.typography.bodySmall)
                                provider.transcriptionModelId?.let { Text("Аудио: $it", style = MaterialTheme.typography.labelSmall) }
                                Text(ProviderApiFormat.label(provider.apiFormat), style = MaterialTheme.typography.labelSmall)
                                Text(provider.baseUrl, style = MaterialTheme.typography.labelSmall)
                            }
                            Column {
                                TextButton(onClick = {
                                    editingProviderId = provider.id
                                    name = provider.name
                                    baseUrl = provider.baseUrl
                                    modelId = provider.modelId
                                    transcriptionModelId = provider.transcriptionModelId.orEmpty()
                                    apiFormat = provider.apiFormat
                                    apiKey = ""
                                    validationMessage = null
                                    status = "Редактирование провайдера. Пустой API-ключ сохранит текущий ключ."
                                }) { Text("Изменить") }
                                TextButton(onClick = {
                                    store.setDefaultProvider(provider.id)
                                    defaultProviderId = provider.id
                                    status = "Провайдер выбран для чата"
                                }) { Text(if (defaultProviderId == provider.id) "Для чата ✓" else "Для чата") }
                                TextButton(onClick = {
                                store.deleteProvider(provider.id)
                                if (editingProviderId == provider.id) editingProviderId = null
                                providers.removeAll { it.id == provider.id }
                                if (selectedId == provider.id) selectedId = providers.firstOrNull()?.id
                                if (defaultProviderId == provider.id) defaultProviderId = store.defaultProviderId()
                                status = "Провайдер удалён"
                            }) { Text("Удалить") }
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    val provider = selected
                    if (provider == null) {
                        status = "Сначала выберите провайдера"
                    } else {
                        isTesting = true
                        status = "Проверяю соединение…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val key = store.readApiKey(provider.id)
                                    if (key.isNullOrBlank()) {
                                        ProviderConnectionResult(false, null, "Для провайдера не найден API-ключ")
                                    } else {
                                        ProviderConnectionTester.test(provider.baseUrl, key, provider.apiFormat)
                                    }
                                }.getOrElse {
                                    ProviderConnectionResult(false, null, "Не удалось прочитать сохранённый ключ")
                                }
                            }
                            isTesting = false
                            status = result.message + (result.statusCode?.let { " (HTTP $it)" } ?: "")
                        }
                    }
                },
                enabled = !isTesting,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isTesting) CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp)
                else Text("Проверить соединение")
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        } else {
            Spacer(Modifier.height(4.dp))
            Text("Пока нет сохранённых провайдеров.", style = MaterialTheme.typography.bodyMedium)
            status?.let { Text(it) }
            Spacer(Modifier.weight(1f))
        }
        Text(
            "Проверка использует endpoint /models. У некоторых провайдеров список моделей может быть недоступен.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

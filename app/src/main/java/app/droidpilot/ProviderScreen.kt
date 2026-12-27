package app.droidpilot

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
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
    val healthStore = remember(context) { KeylessHealthStore(context) }
    val providers = remember(store) {
        KeylessProviders.sync(store, healthStore)
        mutableStateListOf<ProviderConfig>().apply { addAll(store.listProviders()) }
    }
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("https://api.openai.com/v1") }
    var modelId by remember { mutableStateOf("") }
    val modelIds = remember { mutableStateListOf<String>() }
    val availableModelIds = remember { mutableStateListOf<String>() }
    val draftModelIds = remember { mutableStateListOf<String>() }
    var modelSearch by remember { mutableStateOf("") }
    var modelPickerExpanded by remember { mutableStateOf(false) }
    var isLoadingModels by remember { mutableStateOf(false) }
    var transcriptionModelId by remember { mutableStateOf("") }
    var imageModelId by remember { mutableStateOf("") }
    var imageModelMenuExpanded by remember { mutableStateOf(false) }
    var imageModelSearch by remember { mutableStateOf("") }
    var imageModelsShowOthers by remember { mutableStateOf(false) }
    var inputPriceText by remember { mutableStateOf("") }
    var outputPriceText by remember { mutableStateOf("") }
    var cloudflareAccountId by remember { mutableStateOf("") }
    var editingProviderId by remember { mutableStateOf<String?>(null) }
    var apiKey by remember { mutableStateOf("") }
    var apiFormat by remember { mutableStateOf(ProviderApiFormat.OPENAI) }
    var formatMenuExpanded by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(store.defaultProviderId() ?: providers.firstOrNull()?.id) }
    var expandedProviderId by remember { mutableStateOf<String?>(null) }
    var defaultProviderId by remember { mutableStateOf(store.defaultProviderId()) }
    var status by remember { mutableStateOf<String?>(null) }
    var isTesting by remember { mutableStateOf(false) }
    var isCheckingKeyless by remember { mutableStateOf(false) }
    var keylessReport by remember { mutableStateOf<String?>(null) }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    var backupPassword by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var showImportConfirm by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val data = pendingExport
        pendingExport = null
        if (uri != null && data != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(data) }
                    ?: error("Не удалось создать файл")
            }.onSuccess { status = "Резервная копия сохранена" }
                .onFailure { status = "Не удалось сохранить резервную копию: ${it.message}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 2_500_000) { "Файл резервной копии слишком большой" }
                        output.write(buffer, 0, count)
                    }
                    String(output.toByteArray(), Charsets.UTF_8)
                } ?: error("Не удалось открыть файл")
            }.onSuccess { pendingImport = it; showImportConfirm = true }
                .onFailure { status = "Не удалось прочитать файл: ${it.message}" }
        }
    }

    val selected = providers.firstOrNull { it.id == selectedId }

    fun loadModels() {
        val providerId = editingProviderId
        isLoadingModels = true
        status = "Запрашиваю список моделей…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val key = apiKey.trim().takeIf { it.isNotBlank() }
                        ?: providerId?.let(store::readApiKey)
                    val keyless = providerId?.let { KeylessProviderCatalog.isKeyless(it) } == true ||
                        KeylessProviderCatalog.idForBaseUrl(baseUrl) != null
                    if (key.isNullOrBlank() && !keyless) error("Укажите API-ключ")
                    val temporary = ProviderConfig(
                        name = name.ifBlank { "Provider" },
                        baseUrl = baseUrl.trim(),
                        modelId = modelId.trim().ifBlank { "pending-model" },
                        apiFormat = apiFormat,
                        id = providerId ?: KeylessProviderCatalog.idForBaseUrl(baseUrl) ?: "draft-provider"
                    )
                    ProviderModelDiscovery.fetch(temporary, key.orEmpty())
                }
            }
            isLoadingModels = false
            result.onSuccess { discovered ->
                if (discovered.isEmpty()) {
                    status = "Сервер ответил, но список моделей пуст. Можно добавить ID вручную."
                } else {
                    val merged = ProviderModelPolicy.mergeModelIds(modelIds.toList(), discovered)
                    availableModelIds.clear()
                    availableModelIds.addAll(merged)
                    status = "Получено моделей: ${discovered.size}. Выберите их в списке моделей или в списке моделей изображений."
                }
            }.onFailure { status = "Не удалось получить модели: ${it.message}" }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Провайдеры API", style = MaterialTheme.typography.headlineSmall)
        Text(
            "OpenAI-compatible и Anthropic Messages API. Остальные совместимые провайдеры подключаются через OpenAI-compatible. Ключ хранится зашифрованным.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Резервная копия провайдеров", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Экспорт включает API-ключи, но файл будет зашифрован паролем. Используйте отдельный надёжный пароль и храните файл в безопасном месте.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = backupPassword,
                    onValueChange = { backupPassword = it },
                    label = { Text("Пароль резервной копии (от 8 символов)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = backupPassword.length >= 8,
                        onClick = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { store.exportBackup(backupPassword) }
                                }
                                result.onSuccess {
                                    pendingExport = it
                                    exportLauncher.launch("DroidPilot-backup.json")
                                }.onFailure { status = "Не удалось подготовить копию: ${it.message}" }
                            }
                        }
                    ) { Text("Экспорт") }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = backupPassword.length >= 8,
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }
                    ) { Text("Импорт") }
                }
            }
        }

        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Название провайдера") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Бесплатные провайдеры без ключа", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Встроенные OpenAI-compatible провайдеры: работают без API-ключа и регистрации. " +
                        "Если модель не отвечает, приложение само переключится на рабочую модель или другой бесплатный провайдер.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                KeylessProviderCatalog.specs.forEach { spec ->
                    Text(
                        "${spec.name}: ${spec.models.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedButton(
                    onClick = {
                        if (!KeylessNetwork.isOnline(context)) {
                            keylessReport = "Нет подключения к интернету. Проверка моделей не запущена."
                            return@OutlinedButton
                        }
                        isCheckingKeyless = true
                        keylessReport = "Проверяю бесплатные модели… Это может занять до минуты."
                        scope.launch {
                            val summary = withContext(Dispatchers.IO) {
                                runCatching {
                                    KeylessProviders.sync(store, healthStore)
                                    val result = KeylessProviders.checkAll(healthStore, store.listProviders(), probeBaseTimeoutSeconds = AppSettingsStore(context).read().keylessProbeTimeoutSeconds)
                                    KeylessProviders.sync(store, healthStore)
                                    result
                                }.getOrNull()
                            }
                            providers.clear()
                            providers.addAll(store.listProviders())
                            val statuses = runCatching { healthStore.statuses(store.listProviders()) }.getOrDefault(emptyList<KeylessModelStatus>())
                            val working = statuses.filter { it.state == KeylessModelState.WORKING }
                            if (defaultProviderId == null && working.isNotEmpty()) {
                                val id = working.first().providerId
                                store.setDefaultProvider(id)
                                defaultProviderId = id
                                selectedId = id
                            }
                            keylessReport = if (summary == null) {
                                "Не удалось выполнить проверку. Попробуйте позже."
                            } else {
                                KeylessModelReport.report(statuses)
                            }
                            isCheckingKeyless = false
                        }
                        // The coroutine above updates the state when it finishes.
                    },
                    enabled = !isCheckingKeyless,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isCheckingKeyless) CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp)
                    else Text("Проверить и выбрать рабочую модель")
                }
                keylessReport?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                // Manual status management for keyless models.
                val ks = healthStore.statuses(store.listProviders())
                if (ks.isNotEmpty()) {
                    Text("Статусы моделей", style = MaterialTheme.typography.labelMedium)
                    ks.forEach { st ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("${st.providerName.substringBefore(" (")} · ${st.modelId} — ${KeylessModelReport.stateLabel(st.state)}", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                if (st.state == KeylessModelState.WORKING) healthStore.markDisabledManual(st.providerId, st.modelId)
                                else healthStore.markWorkingManual(st.providerId, st.modelId)
                                keylessReport = KeylessModelReport.report(healthStore.statuses(store.listProviders()))
                            }) { Text(if (st.state == KeylessModelState.WORKING) "Отключить" else "Включить") }
                        }
                    }
                }
            }
        }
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
            value = cloudflareAccountId, onValueChange = { cloudflareAccountId = it.trim() },
            label = { Text("Cloudflare Account ID (необязательно)") },
            placeholder = { Text("32 символа: цифры и a–f") },
            supportingText = { Text("Для Workers AI. Account ID можно найти в панели Cloudflare → Workers & Pages → Overview.") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedButton(
            onClick = {
                if (CloudflareWorkersAi.isValidAccountId(cloudflareAccountId)) {
                    baseUrl = CloudflareWorkersAi.endpoint(cloudflareAccountId)
                    if (name.isBlank()) name = "Cloudflare Workers AI"
                } else {
                    validationMessage = "Account ID должен содержать 32 шестнадцатеричных символа"
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = cloudflareAccountId.isNotBlank()
        ) { Text("Сформировать endpoint Cloudflare Workers AI") }
        OutlinedTextField(
            value = modelId, onValueChange = { modelId = it },
            label = { Text("Выбранная модель / ID модели") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = !isLoadingModels,
                onClick = { loadModels() }
            ) {
                if (isLoadingModels) CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp)
                else Text("Получить модели")
            }
            OutlinedButton(
                onClick = {
                    val id = modelId.trim()
                    if (id.isNotBlank()) {
                        val merged = ProviderModelPolicy.normalizeModelIds(availableModelIds.toList() + id)
                        availableModelIds.clear()
                        availableModelIds.addAll(merged)
                        if (id !in modelIds) modelIds.add(id)
                        status = "Модель добавлена и выбрана"
                    }
                }
            ) { Text("Добавить ID") }
        }
        OutlinedButton(
            onClick = {
                draftModelIds.clear()
                draftModelIds.addAll(modelIds)
                modelSearch = ""
                modelPickerExpanded = true
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = availableModelIds.isNotEmpty()
        ) { Text("Выбрать модели (${modelIds.size} выбрано из ${availableModelIds.size})") }
        OutlinedTextField(
            value = transcriptionModelId, onValueChange = { transcriptionModelId = it },
            label = { Text("Модель транскрибации (необязательно)") },
            placeholder = { Text("Например, whisper-1") },
            supportingText = { Text("OpenAI-compatible /audio/transcriptions. Оставьте пустым, если аудио не нужно распознавать.") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedTextField(
            value = imageModelId, onValueChange = { imageModelId = it },
            label = { Text("Модель для генерации изображений (необязательно)") },
            placeholder = { Text("Например, gpt-image-1") },
            supportingText = { Text("OpenAI-compatible /images/generations. Если пусто, берётся выбранная модель чата.") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        Box {
            OutlinedButton(
                onClick = {
                    imageModelSearch = ""
                    imageModelMenuExpanded = true
                    if (availableModelIds.isEmpty() && !isLoadingModels) loadModels()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isLoadingModels
            ) {
                if (isLoadingModels) CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp)
                else Text("Выбрать модель изображений из списка")
            }
            DropdownMenu(expanded = imageModelMenuExpanded, onDismissRequest = { imageModelMenuExpanded = false }) {
                val query = imageModelSearch.trim()
                val matchingModels = ProviderModelPolicy.normalizeModelIds(availableModelIds.toList())
                    .filter { query.isEmpty() || it.contains(query, ignoreCase = true) }
                val (visibleImageModels, otherModels) = ProviderModelPolicy.partitionImageModels(matchingModels)
                val showOtherModels = query.isNotEmpty() || imageModelsShowOthers
                OutlinedTextField(
                    value = imageModelSearch,
                    onValueChange = { imageModelSearch = it },
                    label = { Text("Поиск моделей") },
                    singleLine = true,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).width(240.dp)
                )
                if (matchingModels.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text(if (isLoadingModels) "Загружаю модели…" else "Модели не найдены. Укажите API-ключ и Base URL.") },
                        onClick = {},
                        enabled = false
                    )
                } else {
                    if (visibleImageModels.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Модели для изображений", style = MaterialTheme.typography.labelMedium) },
                            onClick = {},
                            enabled = false
                        )
                        visibleImageModels.forEach { id ->
                            DropdownMenuItem(
                                text = { Text(id) },
                                onClick = {
                                    imageModelId = id
                                    imageModelMenuExpanded = false
                                    status = "Модель изображений: $id"
                                }
                            )
                        }
                    }
                    if (otherModels.isNotEmpty()) {
                        if (showOtherModels) {
                            DropdownMenuItem(
                                text = { Text("Остальные модели", style = MaterialTheme.typography.labelMedium) },
                                onClick = {},
                                enabled = false
                            )
                            otherModels.forEach { id ->
                                DropdownMenuItem(
                                    text = { Text(id) },
                                    onClick = {
                                        imageModelId = id
                                        imageModelMenuExpanded = false
                                        status = "Модель изображений: $id"
                                    }
                                )
                            }
                        } else {
                            DropdownMenuItem(
                                text = { Text("Показать остальные модели (${otherModels.size})") },
                                onClick = { imageModelsShowOthers = true }
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = inputPriceText,
                onValueChange = { inputPriceText = it.trim() },
                label = { Text("Цена входа, \$ / 1 млн") },
                placeholder = { Text("Например, 0.15") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            OutlinedTextField(
                value = outputPriceText,
                onValueChange = { outputPriceText = it.trim() },
                label = { Text("Цена выхода, \$ / 1 млн") },
                placeholder = { Text("Например, 0.6") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        }
        Text(
            "Необязательно. По этим ценам DroidPilot оценивает стоимость ответов в чате. 0 или пусто — стоимость не считается.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                val formImageModel = imageModelId.trim().takeIf { it.isNotBlank() }
                fun price(text: String): Double? = if (text.isBlank()) 0.0 else
                    text.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
                val inputPrice = price(inputPriceText)
                val outputPrice = price(outputPriceText)
                val configuredModels = ProviderModelPolicy.normalizeModelIds(modelIds.toList() + modelId.trim())
                .filter(String::isNotBlank)
            val config = providers.firstOrNull { it.id == editingProviderId }?.withFormValues(
                    name.trim(), baseUrl.trim(), modelId.trim(), apiFormat, formTranscriptionModel,
                    cloudflareAccountId.trim().takeIf { it.isNotBlank() }, configuredModels,
                    imageModelId = formImageModel,
                    inputPricePerMillion = inputPrice ?: 0.0,
                    outputPricePerMillion = outputPrice ?: 0.0
                ) ?: ProviderConfig(
                    name.trim(), baseUrl.trim(), modelId.trim(), apiFormat = apiFormat,
                    transcriptionModelId = formTranscriptionModel,
                    cloudflareAccountId = cloudflareAccountId.trim().takeIf { it.isNotBlank() },
                    modelIds = configuredModels,
                    imageModelId = formImageModel,
                    inputPricePerMillion = inputPrice ?: 0.0,
                    outputPricePerMillion = outputPrice ?: 0.0
                )
                val errors = ProviderConfigValidator.validate(config)
                if (inputPrice == null || outputPrice == null) {
                    validationMessage = "Цены должны быть неотрицательными числами (например, 0.15)"
                } else if (errors.isNotEmpty()) {
                    validationMessage = when {
                        ProviderConfigValidator.ERROR_NAME_REQUIRED in errors -> "Укажите название провайдера"
                        ProviderConfigValidator.ERROR_INVALID_URL in errors -> "Нужен корректный HTTPS URL (HTTP разрешён только для localhost)"
                        ProviderConfigValidator.ERROR_INVALID_CLOUDFLARE_ACCOUNT_ID in errors -> "Cloudflare Account ID должен содержать 32 шестнадцатеричных символа"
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
                            modelIds.clear()
                            availableModelIds.clear()
                            draftModelIds.clear()
                            transcriptionModelId = ""
                            imageModelId = ""
                            imageModelMenuExpanded = false
                            inputPriceText = ""
                            outputPriceText = ""
                            cloudflareAccountId = ""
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
                name = ""; baseUrl = "https://api.openai.com/v1"; modelId = ""; modelIds.clear(); availableModelIds.clear(); draftModelIds.clear()
                transcriptionModelId = ""; cloudflareAccountId = ""; apiKey = ""; apiFormat = ProviderApiFormat.OPENAI
                imageModelId = ""; imageModelMenuExpanded = false; inputPriceText = ""; outputPriceText = ""
                validationMessage = null
            }) { Text("Отменить редактирование") }
        }

        validationMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        if (providers.isNotEmpty()) {
            Text("Сохранённые провайдеры", style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                providers.forEach { provider ->
                    val expanded = expandedProviderId == provider.id
                    val isDefault = defaultProviderId == provider.id
                    Card(
                        onClick = { selectedId = provider.id; expandedProviderId = if (expanded) null else provider.id; status = null },
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = if (selectedId == provider.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Text(provider.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                        if (isDefault) Text(" · Для чата", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(provider.modelIds.take(2).joinToString(", ").ifBlank { "Модели не выбраны" } + if (provider.modelIds.size > 2) "  +${provider.modelIds.size - 2}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                TextButton(onClick = { selectedId = provider.id; expandedProviderId = if (expanded) null else provider.id }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(if (expanded) "Свернуть" else "Подробнее") }
                            }
                            if (expanded) {
                                Spacer(Modifier.height(6.dp))
                                Text(ProviderApiFormat.label(provider.apiFormat), style = MaterialTheme.typography.labelSmall)
                                Text(provider.baseUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                provider.transcriptionModelId?.let { Text("Аудио: $it", style = MaterialTheme.typography.labelSmall) }
                                provider.imageModelId?.let { Text("Изображения: $it", style = MaterialTheme.typography.labelSmall) }
                                if (provider.inputPricePerMillion > 0.0 || provider.outputPricePerMillion > 0.0) {
                                    Text(
                                        "Цена: \$${provider.inputPricePerMillion} вход / \$${provider.outputPricePerMillion} выход за 1 млн токенов",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                provider.cloudflareAccountId?.let { Text("Cloudflare Account ID: $it", style = MaterialTheme.typography.labelSmall) }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    TextButton(onClick = {
                                        editingProviderId = provider.id; name = provider.name; baseUrl = provider.baseUrl; modelId = provider.modelId
                                        modelIds.clear(); modelIds.addAll(provider.modelIds); availableModelIds.clear(); availableModelIds.addAll(provider.modelIds)
                                        transcriptionModelId = provider.transcriptionModelId.orEmpty(); imageModelId = provider.imageModelId.orEmpty(); cloudflareAccountId = provider.cloudflareAccountId.orEmpty()
                                        inputPriceText = provider.inputPricePerMillion.takeIf { it > 0.0 }?.toString().orEmpty()
                                        outputPriceText = provider.outputPricePerMillion.takeIf { it > 0.0 }?.toString().orEmpty()
                                        apiFormat = provider.apiFormat; apiKey = ""; validationMessage = null
                                        status = "Редактирование провайдера. Пустой API-ключ сохранит текущий ключ."
                                    }) { Text("Изменить") }
                                    TextButton(onClick = { store.setDefaultProvider(provider.id); defaultProviderId = provider.id; status = "Провайдер выбран для чата" }) { Text(if (isDefault) "Выбран для чата ✓" else "Для чата") }
                                    TextButton(onClick = {
                                        store.deleteProvider(provider.id); if (editingProviderId == provider.id) editingProviderId = null
                                        providers.removeAll { it.id == provider.id }; if (selectedId == provider.id) selectedId = providers.firstOrNull()?.id
                                        if (expandedProviderId == provider.id) expandedProviderId = null
                                        if (defaultProviderId == provider.id) defaultProviderId = store.defaultProviderId()
                                        status = "Провайдер удалён"
                                    }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                                }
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
                                    if (key.isNullOrBlank() && !provider.keyless) {
                                        ProviderConnectionResult(false, null, "Для провайдера не найден API-ключ")
                                    } else {
                                        ProviderConnectionTester.test(provider.baseUrl, key.orEmpty(), provider.apiFormat, provider.keyless)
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
            "Проверка соединения использует endpoint /models. Кнопка выше проверяет бесплатные модели реальным запросом в чат.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (modelPickerExpanded) {
        val visibleModels = availableModelIds.filter { it.contains(modelSearch.trim(), ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { modelPickerExpanded = false },
            title = { Text("Выбор моделей") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Отметьте галочками модели, которые будут добавлены провайдеру.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = modelSearch,
                        onValueChange = { modelSearch = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Поиск моделей") }
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${draftModelIds.size} выбрано", style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = {
                            val updated = ProviderModelPolicy.selectVisible(draftModelIds.toList(), visibleModels)
                            draftModelIds.clear()
                            draftModelIds.addAll(updated)
                        }) { Text("Выбрать все") }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().height(320.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        visibleModels.forEach { id ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(
                                    checked = id in draftModelIds,
                                    onCheckedChange = {
                                        val updated = ProviderModelPolicy.toggleSelection(draftModelIds.toList(), id)
                                        draftModelIds.clear()
                                        draftModelIds.addAll(updated)
                                    }
                                )
                                Text(id, modifier = Modifier.weight(1f).padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (visibleModels.isEmpty()) Text("Модели не найдены", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    modelIds.clear()
                    modelIds.addAll(ProviderModelPolicy.normalizeModelIds(draftModelIds.toList()))
                    if (modelId !in modelIds) modelId = modelIds.firstOrNull().orEmpty()
                    modelPickerExpanded = false
                    status = "Выбрано моделей: ${modelIds.size}"
                }) { Text("Применить") }
            },
            dismissButton = {
                TextButton(onClick = { modelPickerExpanded = false }) { Text("Отмена") }
            }
        )
    }

    if (showImportConfirm && pendingImport != null) {
        AlertDialog(
            onDismissRequest = { showImportConfirm = false; pendingImport = null },
            title = { Text("Заменить текущие настройки?") },
            text = { Text("Импорт заменит список провайдеров и ключи в DroidPilot. Продолжить?") },
            confirmButton = {
                TextButton(onClick = {
                    val backup = pendingImport
                    showImportConfirm = false
                    pendingImport = null
                    if (backup != null) {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { store.importBackup(backup, backupPassword) }
                            }
                            result.onSuccess {
                                providers.clear()
                                providers.addAll(store.listProviders())
                                defaultProviderId = store.defaultProviderId()
                                selectedId = defaultProviderId ?: providers.firstOrNull()?.id
                                editingProviderId = null
                                name = ""; modelId = ""; modelIds.clear(); availableModelIds.clear(); draftModelIds.clear(); transcriptionModelId = ""; apiKey = ""
                                status = "Резервная копия успешно импортирована"
                            }.onFailure { status = "Импорт не выполнен: ${it.message}" }
                        }
                    }
                }) { Text("Заменить") }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirm = false; pendingImport = null }) { Text("Отмена") }
            }
        )
    }
}

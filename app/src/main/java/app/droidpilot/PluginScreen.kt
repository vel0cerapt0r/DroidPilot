package app.droidpilot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PluginScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { PluginStore(context) }
    val instructionStore = remember(context) { InstructionStore(context) }
    var plugins by remember { mutableStateOf(store.list()) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var instruction by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var exportJson by remember { mutableStateOf<String?>(null) }
    var pendingEnable by remember { mutableStateOf<PluginManifest?>(null) }
    var pendingPermissionEnable by remember { mutableStateOf<PluginManifest?>(null) }
    var packageUrl by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val target = pendingPermissionEnable
        pendingPermissionEnable = null
        if (target != null) {
            val missing = missingPermissions(context, target)
            status = if (missing.isEmpty()) "Плагин «${target.name}» включён, разрешения Android выданы."
            else "Плагин «${target.name}» включён, но часть разрешений Android не выдана. Нажмите «Разрешения», чтобы запросить их снова."
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = exportJson ?: error("Нет данных для экспорта")
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                    ?: error("Не удалось открыть файл для записи")
            }.onSuccess { status = "Плагин экспортирован." }
                .onFailure { status = "Ошибка экспорта: ${it.message ?: "неизвестная ошибка"}" }
        }
        exportJson = null
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val source = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= PluginPackageCodec.MAX_PACKAGE_CHARS) { "Файл слишком большой" }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray().toString(Charsets.UTF_8)
                } ?: error("Не удалось прочитать файл")
                val packageData = PluginPackageCodec.decode(source)
                val safeManifest = packageData.manifest.copy(enabled = false)
                require(store.list().none { it.id == safeManifest.id }) {
                    "Плагин с таким идентификатором уже установлен"
                }
                store.install(safeManifest)
                if (safeManifest.kind == PluginKind.INSTRUCTION) {
                    instructionStore.save(
                        UserInstruction(
                            title = safeManifest.name,
                            content = packageData.instruction.orEmpty(),
                            scope = InstructionScope.PLUGIN,
                            scopeId = safeManifest.id
                        )
                    )
                }
                plugins = store.list()
                status = "Плагин импортирован и отключён. Проверьте его перед включением."
            }.onFailure {
                status = "Импорт отклонён: ${it.message ?: "неверный файл"}"
            }
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Плагины", style = MaterialTheme.typography.headlineMedium)
        Text("Установленные расширения и ваши собственные плагины.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json")) }) {
                Text("Из файла")
            }
        }
        OutlinedTextField(
            value = packageUrl,
            onValueChange = { packageUrl = it },
            label = { Text("HTTPS-ссылка на .droidplugin.json") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedButton(
            onClick = {
                scope.launch {
                    downloading = true
                    status = "Загружаю пакет плагина…"
                    val result = runCatching {
                        val source = withContext(Dispatchers.IO) {
                            PluginPackageDownloader.download(packageUrl.trim())
                        }
                        val packageData = PluginPackageCodec.decode(source)
                        val safeManifest = packageData.manifest.copy(enabled = false)
                        require(store.list().none { it.id == safeManifest.id }) {
                            "Плагин с таким идентификатором уже установлен"
                        }
                        store.install(safeManifest)
                        if (safeManifest.kind == PluginKind.INSTRUCTION) {
                            instructionStore.save(
                                UserInstruction(
                                    title = safeManifest.name,
                                    content = packageData.instruction.orEmpty(),
                                    scope = InstructionScope.PLUGIN,
                                    scopeId = safeManifest.id
                                )
                            )
                        }
                        plugins = store.list()
                        packageUrl = ""
                        "Плагин загружен, проверен и установлен отключённым."
                    }
                    status = result.getOrElse {
                        "Загрузка отклонена: " + (it.message ?: "ошибка сети")
                    }
                    downloading = false
                }
            },
            enabled = packageUrl.isNotBlank() && !downloading,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (downloading) "Загрузка…" else "Загрузить по HTTPS") }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            plugins.forEach { plugin ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(plugin.name, style = MaterialTheme.typography.titleMedium)
                        Text("${plugin.description} · v${plugin.version}", style = MaterialTheme.typography.bodySmall)
                        Text(if (plugin.enabled) "Включён" else "Отключён", style = MaterialTheme.typography.labelSmall)
                        if (plugin.requestedPermissions.isNotEmpty()) {
                            Text(
                                "Возможности: " + plugin.requestedPermissions.joinToString { permission ->
                                    when (permission) {
                                        PluginPermission.NETWORK -> "сеть"
                                        PluginPermission.FILES -> "файлы"
                                        PluginPermission.SCREEN_READ -> "чтение экрана"
                                        PluginPermission.DEVICE_CONTROL -> "управление устройством"
                                        PluginPermission.CALENDAR_READ -> "чтение календаря"
                                        PluginPermission.CALENDAR_WRITE -> "изменение календаря"
                                        PluginPermission.CONTACTS_READ -> "чтение контактов"
                                        PluginPermission.CONTACTS_WRITE -> "изменение контактов"
                                        PluginPermission.CODE_EXECUTION -> "выполнение кода"
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                if (!plugin.enabled && plugin.requestedPermissions.isNotEmpty()) {
                                    pendingEnable = plugin
                                } else {
                                    store.setEnabled(plugin.id, !plugin.enabled)
                                    plugins = store.list()
                                }
                            }) { Text(if (plugin.enabled) "Отключить" else "Включить") }
                            TextButton(onClick = {
                                val pluginInstruction = instructionStore.list().firstOrNull {
                                    it.scope == InstructionScope.PLUGIN && it.scopeId == plugin.id
                                }?.content
                                runCatching {
                                    PluginPackageCodec.encode(plugin, pluginInstruction)
                                }.onSuccess { json ->
                                    exportJson = json
                                    exportLauncher.launch("${plugin.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.droidplugin.json")
                                }.onFailure {
                                    status = "Этот тип плагина пока нельзя экспортировать."
                                }
                            }) { Text("Экспорт") }
                            TextButton(onClick = {
                                store.remove(plugin.id)
                                instructionStore.list().filter { it.scope == InstructionScope.PLUGIN && it.scopeId == plugin.id }
                                    .forEach { instructionStore.remove(it.id) }
                                plugins = store.list()
                                status = "Плагин удалён."
                            }) { Text("Удалить") }
                        }
                        if (plugin.integration == PluginIntegration.GITHUB) {
                            IntegrationTokenRow(
                                context = context,
                                pluginId = plugin.id,
                                tokenLabel = "Токен GitHub (personal access token)",
                                hint = "Создайте токен в GitHub: Settings → Developer settings → Personal access tokens. Нужны права на чтение и запись выбранных репозиториев (Contents, Issues). Токен хранится зашифрованным."
                            )
                        }
                        if (plugin.integration == PluginIntegration.GMAIL) {
                            IntegrationTokenRow(
                                context = context,
                                pluginId = plugin.id,
                                tokenLabel = "OAuth-токен Gmail (access token)",
                                hint = "Вход через Google в приложении пока не встроен. Вставьте краткоживущий OAuth access token с областью gmail.modify. Токен хранится зашифрованным."
                            )
                        }
                        if (androidPermissionsFor(plugin).isNotEmpty()) {
                            val missing = missingPermissions(context, plugin)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    pendingPermissionEnable = plugin
                                    permissionLauncher.launch(missing.toTypedArray())
                                }) { Text("Разрешения Android") }
                                Text(
                                    if (missing.isEmpty()) "Разрешены" else "Не выданы: ${missing.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (missing.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
        Text("Встроенные интеграции", style = MaterialTheme.typography.titleMedium)
        BuiltInPluginCatalog.all.filter { catalogItem -> plugins.none { it.id == catalogItem.id } }.forEach { catalogItem ->
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(catalogItem.name, style = MaterialTheme.typography.titleMedium)
                    Text(catalogItem.description, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        store.install(catalogItem.copy(enabled = false))
                        plugins = store.list()
                        status = "Интеграция добавлена. Перед использованием настройте подключение и разрешения."
                    }) { Text("Добавить") }
                }
            }
        }
        Text("Создать простой плагин-инструкцию", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(description, { description = it }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(instruction, { instruction = it }, label = { Text("Инструкция для ИИ") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        Button(
            onClick = {
                val id = "user." + java.util.UUID.randomUUID().toString().replace("-", "")
                val manifest = PluginManifest(id, name.trim(), "1.0.0", description.trim(), "Пользователь", PluginKind.INSTRUCTION)
                val issues = PluginManifestValidator.validate(manifest)
                if (issues.isNotEmpty() || instruction.isBlank()) {
                    status = "Заполните название, описание и инструкцию."
                } else {
                    store.install(manifest)
                    instructionStore.save(
                        UserInstruction(title = name.trim(), content = instruction.trim(), scope = InstructionScope.PLUGIN, scopeId = id)
                    )
                    plugins = store.list()
                    name = ""; description = ""; instruction = ""; status = "Плагин создан."
                }
            },
            enabled = name.isNotBlank() && description.isNotBlank() && instruction.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Создать плагин") }
        Text("Встроенные интеграции добавляются выключенными. Доступ к данным устройства и внешним сервисам будет запрашиваться отдельно; исполняемый сторонний код не запускается.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    pendingEnable?.let { plugin ->
        AlertDialog(
            onDismissRequest = { pendingEnable = null },
            title = { Text("Разрешить возможности?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Плагин «${plugin.name}» запрашивает доступ:")
                    Text(
                        plugin.requestedPermissions.joinToString(", ") { permission ->
                            when (permission) {
                                PluginPermission.NETWORK -> "сеть"
                                PluginPermission.FILES -> "файлы"
                                PluginPermission.SCREEN_READ -> "чтение экрана"
                                PluginPermission.DEVICE_CONTROL -> "управление устройством"
                                PluginPermission.CALENDAR_READ -> "чтение календаря"
                                PluginPermission.CALENDAR_WRITE -> "изменение календаря"
                                PluginPermission.CONTACTS_READ -> "чтение контактов"
                                PluginPermission.CONTACTS_WRITE -> "изменение контактов"
                                PluginPermission.CODE_EXECUTION -> "выполнение кода"
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text("Включайте только доверенные плагины. Отдельные системные подтверждения Android всё равно сохранятся.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = pendingEnable
                    pendingEnable = null
                    if (target != null) {
                        store.setEnabled(target.id, true)
                        plugins = store.list()
                        status = "Плагин «${target.name}» включён. Возможности: " + target.requestedPermissions.joinToString { it.name }
                        val needed = permissionsFor(target)
                        if (needed.isNotEmpty() && missingPermissions(context, target).isNotEmpty()) {
                            pendingPermissionEnable = target
                            permissionLauncher.launch(needed.toTypedArray())
                        }
                    }
                }) { Text("Разрешить и включить") }
            },
            dismissButton = { TextButton(onClick = { pendingEnable = null }) { Text("Отмена") } }
        )
    }
}

private fun permissionsFor(plugin: PluginManifest): List<String> = when (plugin.integration) {
    PluginIntegration.CALENDAR -> listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    PluginIntegration.CONTACTS -> listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
    else -> emptyList()
}

private fun androidPermissionsFor(plugin: PluginManifest): List<String> = permissionsFor(plugin)

private fun missingPermissions(context: Context, plugin: PluginManifest): List<String> =
    permissionsFor(plugin).filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

/** Encrypted token field for integrations that need an API token (GitHub, Gmail). */
@Composable
private fun IntegrationTokenRow(context: Context, pluginId: String, tokenLabel: String, hint: String) {
    val store = remember(context) { IntegrationStore(context) }
    var token by remember(pluginId) { mutableStateOf("") }
    var saved by remember(pluginId) { mutableStateOf(store.readToken(pluginId) != null) }
    var note by remember(pluginId) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (saved) "Токен сохранён (зашифрован)" else "Токен не задан", style = MaterialTheme.typography.labelSmall, color = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text(tokenLabel) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = token.isNotBlank(),
                onClick = {
                    store.saveToken(pluginId, token)
                    token = ""
                    saved = true
                    note = "Токен сохранён."
                }
            ) { Text("Сохранить токен") }
            if (saved) {
                TextButton(onClick = {
                    store.saveToken(pluginId, null)
                    saved = false
                    note = "Токен удалён."
                }) { Text("Удалить токен") }
            }
        }
        note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
    }
}

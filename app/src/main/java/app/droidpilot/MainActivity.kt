package app.droidpilot

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeylessCheckWorker.ensureScheduled(this)
        setContent { DroidPilotApp() }
    }
}

private enum class Section(val title: String) {
    CHAT("Чат"), DEVICE("Управление телефоном"), FILES("Файлы"),
    LOCAL_MODELS("Локальные модели"), SANDBOX("Песочница Python"),
    PLUGINS("Плагины"), INSTRUCTIONS("Инструкции"), SETTINGS("Модели и API"),
    PHONE_SETTINGS("Настройки управления"), APP_SETTINGS("Настройки приложения")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DroidPilotApp() {
    var section by remember { mutableStateOf(Section.CHAT) }
    var selectedConversationId by remember { mutableStateOf<String?>(null) }
    var historyItems by remember { mutableStateOf(emptyList<ChatConversation>()) }
    var historySearch by remember { mutableStateOf("") }
    var pendingDeleteConversation by remember { mutableStateOf<ChatConversation?>(null) }
    var pendingRenameConversation by remember { mutableStateOf<ChatConversation?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletedConversationId by remember { mutableStateOf<String?>(null) }
    var deletedRequest by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    var theme by remember { mutableStateOf(AppSettingsStore(context).read().theme) }
    var newChatRequest by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val appLockStore = remember(context) { AppLockStore(context) }
    var locked by remember { mutableStateOf(appLockStore.isEnabled()) }
    var stoppedAt by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, locked) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Lock the app again only after it stayed in the background for more than a minute,
                // so returning from the camera or a file picker does not ask for the PIN.
                Lifecycle.Event.ON_STOP -> stoppedAt = System.currentTimeMillis()
                Lifecycle.Event.ON_START -> if (appLockStore.isEnabled() && stoppedAt > 0L && System.currentTimeMillis() - stoppedAt > 60_000L) locked = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var showClearHistory by remember { mutableStateOf(false) }
    val historyExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val data = ChatHistoryStore(context).exportAll()
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(data) }
                            ?: error("Не удалось открыть файл для записи")
                    }
                }
                val message = result.fold(
                    onSuccess = { "История чатов экспортирована" },
                    onFailure = { "Не удалось экспортировать историю: ${it.message}" }
                )
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val historyImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val text = context.contentResolver.openInputStream(uri)?.use { stream ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 20_000_000) { "Файл истории слишком большой" }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray().toString(Charsets.UTF_8)
                        } ?: error("Не удалось прочитать файл")
                        ChatHistoryStore(context).importAll(text)
                    }
                }
                historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
                val message = result.fold(
                    onSuccess = { "Импортировано чатов: $it" },
                    onFailure = { "Не удалось импортировать историю: ${it.message}" }
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    LaunchedEffect(drawerState.currentValue) {
        if (drawerState.isOpen) historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
    }
    val useDark = when (theme) {
        AppTheme.DARK -> true
        AppTheme.LIGHT -> false
        AppTheme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    val colors = if (useDark) darkColors() else lightColors()

    MaterialTheme(colorScheme = colors) {
        if (locked) {
            AppLockScreen(onUnlock = { locked = false })
            return@MaterialTheme
        }
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = true,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.widthIn(max = 320.dp)
                ) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(20.dp)) {
                            Text("DroidPilot", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("Ваш ИИ-помощник", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                        Text("ЧАТ", Modifier.padding(start = 18.dp, top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        NavigationDrawerItem(
                            label = { Text("Чат") },
                            selected = section == Section.CHAT && selectedConversationId == null,
                            onClick = { section = Section.CHAT; selectedConversationId = null; drawerScope.launch { drawerState.close() } },
                            icon = { Icon(Icons.Default.Chat, null) },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                        )
                        NavigationDrawerItem(
                            label = { Text("Новый чат") },
                            selected = false,
                            onClick = {
                                section = Section.CHAT
                                selectedConversationId = null
                                newChatRequest++
                                drawerScope.launch { drawerState.close() }
                            },
                            icon = { Icon(Icons.Default.Add, contentDescription = null) },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                        )
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 12.dp, bottom = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("ИСТОРИЯ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            IconButton(onClick = { historyExportLauncher.launch("droidpilot-chats.json") }, enabled = historyItems.isNotEmpty()) { Icon(Icons.Default.Download, contentDescription = "Экспортировать историю чатов") }
                            IconButton(onClick = { historyImportLauncher.launch(arrayOf("application/json", "text/*")) }) {
                                Icon(Icons.Default.Upload, contentDescription = "Импортировать историю чатов")
                            }
                            IconButton(onClick = { showClearHistory = true }, enabled = historyItems.isNotEmpty()) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Удалить старые чаты") }
                        }
                        OutlinedTextField(
                            value = historySearch,
                            onValueChange = { historySearch = it },
                            placeholder = { Text("Поиск по чатам") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                        val visibleHistory = if (historySearch.isBlank()) historyItems else historyItems.filter {
                            it.title.contains(historySearch.trim(), ignoreCase = true) ||
                                it.messages.any { message -> message.content.contains(historySearch.trim(), ignoreCase = true) }
                        }
                        if (historyItems.isEmpty()) {
                            Text("Пока нет сохранённых чатов", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (visibleHistory.isEmpty()) {
                            Text("Ничего не найдено", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            visibleHistory.forEach { item ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    NavigationDrawerItem(
                                        label = {
                                            Column {
                                                Text(item.title.ifBlank { "Новый чат" }, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                                                Text((if (item.pinned) "Закреплён · " else "") + "${item.messages.size} сообщений", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        },
                                        selected = selectedConversationId == item.id,
                                        onClick = {
                                            section = Section.CHAT
                                            selectedConversationId = item.id
                                            drawerScope.launch { drawerState.close() }
                                        },
                                        icon = { Icon(Icons.Default.History, contentDescription = null) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = {
                                        drawerScope.launch {
                                            withContext(Dispatchers.IO) { runCatching { ChatHistoryStore(context).setPinned(item.id, !item.pinned) } }
                                            historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
                                        }
                                    }) {
                                        Icon(
                                            Icons.Default.PushPin,
                                            contentDescription = if (item.pinned) "Открепить чат" else "Закрепить чат",
                                            tint = if (item.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { pendingRenameConversation = item; renameText = item.title }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Переименовать чат")
                                    }
                                    IconButton(onClick = { pendingDeleteConversation = item }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Удалить чат")
                                    }
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("НАСТРОЙКИ И ИНСТРУМЕНТЫ", Modifier.padding(start = 18.dp, top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(
                            Section.DEVICE to Icons.Default.PhoneAndroid,
                            Section.FILES to Icons.Default.Folder,
                            Section.LOCAL_MODELS to Icons.Default.Memory,
                            Section.SANDBOX to Icons.Default.Code,
                            Section.PLUGINS to Icons.Default.Extension,
                            Section.INSTRUCTIONS to Icons.Default.Description,
                            Section.SETTINGS to Icons.Default.Tune,
                            Section.PHONE_SETTINGS to Icons.Default.Settings,
                            Section.APP_SETTINGS to Icons.Default.FolderOpen
                        ).forEach { (item, icon) ->
                            NavigationDrawerItem(
                                label = { Text(item.title) },
                                selected = section == item,
                                onClick = { section = item; drawerScope.launch { drawerState.close() } },
                                icon = { Icon(icon, contentDescription = null) },
                                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                            )
                        }
                        Text("DroidPilot · ранняя версия · v${BuildConfig.VERSION_NAME}", Modifier.padding(20.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        ) {
            Scaffold(
                topBar = {
                    if (section != Section.CHAT) {
                        TopAppBar(
                            title = { Text(section.title) },
                            navigationIcon = {
                                IconButton(onClick = { drawerScope.launch { drawerState.open() } }) {
                                    Icon(Icons.Default.Menu, contentDescription = "Открыть меню")
                                }
                            },
                            actions = {
                                IconButton(onClick = { section = Section.CHAT }) {
                                    Icon(Icons.Default.Chat, contentDescription = "Перейти в чат")
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                        )
                    }
                },
                containerColor = MaterialTheme.colorScheme.background
            ) { padding ->
                when (section) {
                    Section.CHAT -> ChatScreen(
                        Modifier.padding(padding),
                        onOpenMenu = { drawerScope.launch { drawerState.open() } },
                        newChatRequest = newChatRequest,
                        selectedConversationId = selectedConversationId,
                        deletedConversationId = deletedConversationId,
                        deletedRequest = deletedRequest
                    )
                    Section.DEVICE -> PhoneScreen(onOpenSettings = { section = Section.PHONE_SETTINGS }, modifier = Modifier.padding(padding))
                    Section.FILES -> FilesScreen(Modifier.padding(padding))
                    Section.LOCAL_MODELS -> LocalModelsScreen(Modifier.padding(padding))
                    Section.SANDBOX -> SandboxScreen(Modifier.padding(padding))
                    Section.PLUGINS -> PluginScreen(Modifier.padding(padding))
                    Section.INSTRUCTIONS -> InstructionsScreen(Modifier.padding(padding))
                    Section.SETTINGS -> ProviderScreen(Modifier.padding(padding))
                    Section.PHONE_SETTINGS -> PhoneControlSettingsScreen(Modifier.padding(padding))
                    Section.APP_SETTINGS -> AppSettingsScreen(Modifier.padding(padding), onThemeChanged = { theme = it })
                }
            }
        }

        pendingDeleteConversation?.let { item ->
            AlertDialog(
                onDismissRequest = { pendingDeleteConversation = null },
                title = { Text("Удалить чат?") },
                text = { Text("Чат «${item.title.ifBlank { "Новый чат" }}» будет удалён без возможности восстановления.") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingDeleteConversation = null
                        drawerScope.launch {
                            withContext(Dispatchers.IO) { runCatching { ChatHistoryStore(context).delete(item.id) } }
                            historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
                            if (selectedConversationId == item.id) selectedConversationId = null
                            deletedConversationId = item.id
                            deletedRequest++
                        }
                    }) { Text("Удалить") }
                },
                dismissButton = { TextButton(onClick = { pendingDeleteConversation = null }) { Text("Отмена") } }
            )
        }
        if (showClearHistory) {
            AlertDialog(
                onDismissRequest = { showClearHistory = false },
                title = { Text("Удалить старые чаты?") },
                text = { Text("Будут удалены чаты, которые не обновлялись более 30 дней. Закреплённые чаты тоже учитываются.") },
                confirmButton = {
                    TextButton(onClick = {
                        showClearHistory = false
                        drawerScope.launch {
                            withContext(Dispatchers.IO) { runCatching { ChatHistoryStore(context).clearOlderThan(30) } }
                            historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
                        }
                    }) { Text("Удалить") }
                },
                dismissButton = { TextButton(onClick = { showClearHistory = false }) { Text("Отмена") } }
            )
        }
        pendingRenameConversation?.let { item ->
            AlertDialog(
                onDismissRequest = { pendingRenameConversation = null },
                title = { Text("Переименовать чат") },
                text = {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        label = { Text("Название") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val newTitle = renameText
                        pendingRenameConversation = null
                        drawerScope.launch {
                            withContext(Dispatchers.IO) { runCatching { ChatHistoryStore(context).rename(item.id, newTitle) } }
                            historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
                        }
                    }) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { pendingRenameConversation = null }) { Text("Отмена") } }
            )
        }
    }
}

private fun darkColors() = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF80CBC4),
    onPrimary = androidx.compose.ui.graphics.Color(0xFF062B2A),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFF174B4A),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFB8F2E9),
    secondary = androidx.compose.ui.graphics.Color(0xFFB39DDB),
    onSecondary = androidx.compose.ui.graphics.Color(0xFF251A3B),
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFF40345C),
    onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFFE6D9FF),
    tertiary = androidx.compose.ui.graphics.Color(0xFFFFCC80),
    background = androidx.compose.ui.graphics.Color(0xFF101820),
    surface = androidx.compose.ui.graphics.Color(0xFF17232D),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFF243440),
    onSurface = androidx.compose.ui.graphics.Color(0xFFE5EEF2),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFB1C2CB),
    outline = androidx.compose.ui.graphics.Color(0xFF536A76)
)

private fun lightColors() = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF00695C),
    onPrimary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFB2DFDB),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF00251F),
    secondary = androidx.compose.ui.graphics.Color(0xFF5E4B8B),
    onSecondary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFFE6D9FF),
    onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFF22143B),
    tertiary = androidx.compose.ui.graphics.Color(0xFF8C5000),
    background = androidx.compose.ui.graphics.Color(0xFFF6FAFB),
    surface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFE2ECF0),
    onSurface = androidx.compose.ui.graphics.Color(0xFF17232D),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF4A5C66),
    outline = androidx.compose.ui.graphics.Color(0xFF8AA0AC)
)

@Composable
private fun PlaceholderScreen(title: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Раздел будет подключён в следующих этапах.", style = MaterialTheme.typography.labelLarge)
    }
}

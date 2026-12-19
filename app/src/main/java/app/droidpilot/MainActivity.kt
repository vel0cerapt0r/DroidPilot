package app.droidpilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { DroidPilotApp() }
    }
}

private enum class Section(val title: String) {
    CHAT("Чат"), DEVICE("Управление телефоном"), FILES("Файлы"),
    PLUGINS("Плагины"), INSTRUCTIONS("Инструкции"), SETTINGS("Модели и API"),
    PHONE_SETTINGS("Настройки управления"), APP_SETTINGS("Настройки приложения"), AGENTS("Профили агентов")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DroidPilotApp() {
    var section by remember { mutableStateOf(Section.CHAT) }
    var selectedConversationId by remember { mutableStateOf<String?>(null) }
    var historyItems by remember { mutableStateOf(emptyList<ChatConversation>()) }
    val context = LocalContext.current
    var newChatRequest by remember { mutableIntStateOf(0) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    LaunchedEffect(drawerState.currentValue) {
        if (drawerState.isOpen) historyItems = withContext(Dispatchers.IO) { ChatHistoryStore(context).list() }
    }
    val colors = darkColorScheme(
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

    MaterialTheme(colorScheme = colors) {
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
                        Text("ИСТОРИЯ", Modifier.padding(start = 18.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (historyItems.isEmpty()) {
                            Text("Пока нет сохранённых чатов", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            historyItems.forEach { item ->
                                NavigationDrawerItem(
                                    label = {
                                        Column {
                                            Text(item.title.ifBlank { "Новый чат" }, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                                            Text("${item.messages.size} сообщений", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    },
                                    selected = selectedConversationId == item.id,
                                    onClick = {
                                        section = Section.CHAT
                                        selectedConversationId = item.id
                                        drawerScope.launch { drawerState.close() }
                                    },
                                    icon = { Icon(Icons.Default.History, contentDescription = null) },
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("НАСТРОЙКИ И ИНСТРУМЕНТЫ", Modifier.padding(start = 18.dp, top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(
                            Section.DEVICE to Icons.Default.PhoneAndroid,
                            Section.FILES to Icons.Default.Folder,
                            Section.PLUGINS to Icons.Default.Extension,
                            Section.INSTRUCTIONS to Icons.Default.Description,
                            Section.SETTINGS to Icons.Default.Tune,
                            Section.PHONE_SETTINGS to Icons.Default.Settings,
                            Section.APP_SETTINGS to Icons.Default.FolderOpen,
                            Section.AGENTS to Icons.Default.Group
                        ).forEach { (item, icon) ->
                            NavigationDrawerItem(
                                label = { Text(item.title) },
                                selected = section == item,
                                onClick = { section = item; drawerScope.launch { drawerState.close() } },
                                icon = { Icon(icon, contentDescription = null) },
                                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                            )
                        }
                        Text("DroidPilot · ранняя версия", Modifier.padding(20.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Section.CHAT -> ChatScreen(Modifier.padding(padding), onOpenMenu = { drawerScope.launch { drawerState.open() } }, newChatRequest = newChatRequest, selectedConversationId = selectedConversationId)
                    Section.DEVICE -> PhoneScreen(onOpenSettings = { section = Section.PHONE_SETTINGS }, modifier = Modifier.padding(padding))
                    Section.FILES -> PlaceholderScreen("Файлы", "Здесь появится доступ к файлам телефона с разрешения пользователя.", Modifier.padding(padding))
                    Section.PLUGINS -> PluginScreen(Modifier.padding(padding))
                    Section.INSTRUCTIONS -> InstructionsScreen(Modifier.padding(padding))
                    Section.SETTINGS -> ProviderScreen(Modifier.padding(padding))
                    Section.PHONE_SETTINGS -> PhoneControlSettingsScreen(Modifier.padding(padding))
                    Section.APP_SETTINGS -> AppSettingsScreen(Modifier.padding(padding))
                    Section.AGENTS -> AgentProfilesScreen(Modifier.padding(padding))
                }
            }
        }
    }
}

@Composable
private fun PlaceholderScreen(title: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Раздел будет подключён в следующих этапах.", style = MaterialTheme.typography.labelLarge)
    }
}

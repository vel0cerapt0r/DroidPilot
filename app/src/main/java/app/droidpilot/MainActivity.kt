package app.droidpilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
    CHAT("Чат"), DEVICE("Телефон"), FILES("Файлы"), PLUGINS("Плагины"),
    INSTRUCTIONS("Инструкции"), SETTINGS("Модели"), SANDBOX("Код"), PHONE_SETTINGS("Доступ")
}

@Composable
private fun DroidPilotApp() {
    var section by remember { mutableStateOf(Section.CHAT) }
    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Section.entries.forEach { item ->
                        val icon = when (item) {
                            Section.CHAT -> Icons.Default.Chat
                            Section.DEVICE -> Icons.Default.PhoneAndroid
                            Section.FILES -> Icons.Default.Folder
                            Section.PLUGINS -> Icons.Default.Extension
                            Section.INSTRUCTIONS -> Icons.Default.Description
                            Section.SETTINGS -> Icons.Default.Tune
                            Section.SANDBOX -> Icons.Default.Code
                            Section.PHONE_SETTINGS -> Icons.Default.Settings
                        }
                        NavigationBarItem(
                            selected = section == item,
                            onClick = { section = item },
                            icon = { Icon(icon, contentDescription = item.title) },
                            label = { Text(item.title) }
                        )
                    }
                }
            }
        ) { padding ->
            when (section) {
                Section.CHAT -> ChatScreen(Modifier.padding(padding))
                Section.DEVICE -> PhoneScreen(onOpenSettings = { section = Section.PHONE_SETTINGS }, modifier = Modifier.padding(padding))
                Section.FILES -> PlaceholderScreen("Файлы", "Здесь появится доступ к файлам телефона с разрешения пользователя.", Modifier.padding(padding))
                Section.PLUGINS -> PluginScreen(Modifier.padding(padding))
                Section.INSTRUCTIONS -> InstructionsScreen(Modifier.padding(padding))
                Section.SETTINGS -> ProviderScreen(Modifier.padding(padding))
                Section.SANDBOX -> SandboxScreen(Modifier.padding(padding))
                Section.PHONE_SETTINGS -> PhoneControlSettingsScreen(Modifier.padding(padding))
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

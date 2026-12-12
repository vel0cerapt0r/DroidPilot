package app.droidpilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
    CHAT("Чат"), DEVICE("Телефон"), FILES("Файлы"), SETTINGS("Модели")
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
                            Section.SETTINGS -> Icons.Default.Tune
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
                Section.DEVICE -> PlaceholderScreen("Управление телефоном", "Здесь появятся просмотр экрана и действия через специальные возможности.", Modifier.padding(padding))
                Section.FILES -> PlaceholderScreen("Файлы", "Здесь появится доступ к файлам телефона с разрешения пользователя.", Modifier.padding(padding))
                Section.SETTINGS -> PlaceholderScreen("Провайдеры и модели", "Здесь будут облачные API, локальные модели и распределение задач.", Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun ChatScreen(modifier: Modifier = Modifier) {
    var input by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf("DroidPilot запущен. Это начальная сборка интерфейса.") }
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text("DroidPilot", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Личный ИИ-помощник", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages) { message ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(message, Modifier.padding(12.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    decorationBox = { inner -> if (input.isEmpty()) Text("Написать сообщение…", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() }
                )
            }
            Button(onClick = {
                val value = input.trim()
                if (value.isNotEmpty()) {
                    messages.add(value)
                    input = ""
                }
            }) { Text("Отправить") }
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

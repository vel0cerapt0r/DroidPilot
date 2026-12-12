package app.droidpilot

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PhoneScreen(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    var connected by remember { mutableStateOf(PhoneAccessibilityService.isConnected()) }
    Column(
        modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Управление телефоном", style = MaterialTheme.typography.headlineMedium)
        Text(
            if (connected) "DroidPilot Accessibility подключён."
            else "Чтобы DroidPilot мог нажимать, вводить текст и выполнять жесты, включите службу специальных возможностей.",
            style = MaterialTheme.typography.bodyMedium
        )
        Button(onClick = {
            val context = androidx.compose.ui.platform.LocalContext.current
        }, enabled = false) { Text("Состояние службы") }
        OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Text("Настройки управления телефоном")
        }
        OutlinedButton(onClick = { connected = PhoneAccessibilityService.isConnected() }) {
            Text("Обновить статус")
        }
        Text(
            "Все действия выполняются только после включения соответствующих разрешений в настройках DroidPilot и Android.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
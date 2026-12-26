package app.droidpilot

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PhoneControlSettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { PhoneControlSettingsStore(context) }
    var settings by remember { mutableStateOf(store.read()) }
    var accessibilityConnected by remember { mutableStateOf(PhoneAccessibilityService.isConnected()) }

    fun update(next: PhoneControlSettings) {
        settings = next
        store.update(next)
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Настройки управления телефоном", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Разрешения для встроенного MCP. Все действия, кроме чтения статуса, выключены по умолчанию.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Служба специальных возможностей", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (accessibilityConnected) "DroidPilot подключён к Android Accessibility."
                    else "Служба не подключена. Включите DroidPilot в системных настройках Android.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }) { Text("Открыть настройки Android") }
                    OutlinedButton(onClick = {
                        accessibilityConnected = PhoneAccessibilityService.isConnected()
                    }) { Text("Проверить") }
                }
            }
        }
        HorizontalDivider()
        Text("Встроенный MCP", style = MaterialTheme.typography.titleLarge)
        SettingSwitch(
            "Включить MCP-инструменты",
            "Разрешает приложению предоставлять встроенные инструменты телефона.",
            settings.mcpEnabled
        ) { update(settings.copy(mcpEnabled = it)) }
        Text("Действия телефона", style = MaterialTheme.typography.titleLarge)
        SettingSwitch(
            "Чтение текста с экрана",
            "Разрешить MCP получать текст и подписи элементов текущего окна. Поля паролей исключаются.",
            settings.allowScreenRead
        ) { update(settings.copy(allowScreenRead = it)) }
        SettingSwitch(
            "Касания и жесты",
            "Разрешить tap и swipe по координатам экрана.",
            settings.allowGestures
        ) { update(settings.copy(allowGestures = it)) }
        SettingSwitch(
            "Ввод текста",
            "Разрешить ввод в текущее активное поле.",
            settings.allowTextInput
        ) { update(settings.copy(allowTextInput = it)) }
        SettingSwitch(
            "Системные действия",
            "Разрешить системные команды: «Назад», «Домой», «Недавние приложения».",
            settings.allowGlobalActions
        ) { update(settings.copy(allowGlobalActions = it)) }
        SettingSwitch(
            "Открытие приложений",
            "Разрешить MCP открывать приложения на телефоне по названию или имени пакета.",
            settings.allowOpenApp
        ) { update(settings.copy(allowOpenApp = it)) }
        HorizontalDivider()
        SettingSwitch(
            "Требовать подтверждение действий",
            "Рекомендуется оставить включённым. Перед каждым изменяющим действием телефона DroidPilot спросит подтверждение в чате.",
            settings.requireConfirmation
        ) { update(settings.copy(requireConfirmation = it)) }
        Text(
            "MCP работает внутри процесса приложения: отдельный сетевой MCP-сервер, туннель или внешний клиент не требуются. Сейчас доступны JSON-RPC initialize, ping, tools/list и tools/call, а также инструменты статуса, чтения текста с экрана, снимка экрана, открытия настроек Android, касания, долгого нажатия, свайпа, прокрутки, ввода текста, открытия приложений, команд «Назад», «Домой» и «Недавние приложения».",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
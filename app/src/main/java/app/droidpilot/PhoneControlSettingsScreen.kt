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
    val permissionStore = remember(context) { PermissionApprovalStore(context) }
    var permissionRules by remember { mutableStateOf(permissionStore.read()) }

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
        Text("Сохранённые разрешения", style = MaterialTheme.typography.titleLarge)
        Text(
            "Здесь можно отозвать ранее сохранённое разрешение или запрет для конкретного инструмента и ресурса.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (permissionRules.isEmpty()) {
            Text("Сохранённых правил пока нет.", style = MaterialTheme.typography.bodyMedium)
        } else {
            permissionRules.forEach { rule ->
                Card {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(rule.action, style = MaterialTheme.typography.titleSmall)
                            Text(rule.resource, style = MaterialTheme.typography.bodySmall)
                            Text(
                                if (rule.effect == PermissionEffect.ALLOW) "Всегда разрешать" else "Всегда запрещать",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (rule.effect == PermissionEffect.ALLOW) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                        TextButton(onClick = {
                            permissionStore.remove(rule)
                            permissionRules = permissionStore.read()
                        }) { Text("Отозвать") }
                    }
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
            "Разрешить системные команды, например «Назад».",
            settings.allowGlobalActions
        ) { update(settings.copy(allowGlobalActions = it)) }
        HorizontalDivider()
        Text(
            "Все вызовы MCP-инструментов, включая управление телефоном, теперь проходят через единое окно подтверждения до запуска. Разрешение можно сохранить для выбранного инструмента и ресурса.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "MCP работает внутри процесса приложения: отдельный сетевой MCP-сервер, туннель или внешний клиент не требуются. Сейчас доступны JSON-RPC initialize, ping, tools/list и tools/call, а также инструменты статуса, чтения текста с экрана, открытия настроек Android, касания, свайпа, ввода текста и команды «Назад».",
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
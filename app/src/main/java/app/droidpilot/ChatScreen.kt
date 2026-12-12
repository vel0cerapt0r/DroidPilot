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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { ProviderStore(context) }
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var input by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("DroidPilot", style = MaterialTheme.typography.headlineMedium)
        val provider = store.defaultProvider()
        Text(
            provider?.let { "Модель: ${it.name} / ${it.modelId}" } ?: "Модель не выбрана. Добавьте провайдера в разделе «Модели».",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(messages) { _, message ->
                val isUser = message.role == "user"
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isUser) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(if (isUser) "Вы" else "DroidPilot", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(message.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Написать сообщение…") },
                enabled = !isSending,
                maxLines = 4
            )
            Button(
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty() && !isSending) {
                        input = ""
                        messages.add(ChatMessage("user", text))
                        status = null
                        isSending = true
                        val enabledPluginIds = PluginStore(context).list().filter { it.enabled }.map { it.id }.toSet()
                        val customInstructions = InstructionComposer.compose(
                            InstructionStore(context).list(),
                            activePluginIds = enabledPluginIds
                        )
                        val systemPrompt = buildString {
                            append("Ты — DroidPilot, русскоязычный помощник. Отвечай ясно и по делу. При необходимости используй встроенные MCP-инструменты управления телефоном. Не утверждай, что действие выполнено, если инструмент вернул ошибку.")
                            if (customInstructions.isNotBlank()) {
                                append("\n\nПользовательские инструкции:\n")
                                append(customInstructions)
                            }
                        }
                        val requestMessages = listOf(ChatMessage("system", systemPrompt)) + messages.takeLast(20)
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val activeProvider = store.defaultProvider()
                                        ?: return@runCatching ChatApiResult(false, message = "Не выбран активный провайдер")
                                    val key = store.readApiKey(activeProvider.id)
                                    if (key.isNullOrBlank()) {
                                        ChatApiResult(false, message = "Для выбранного провайдера не найден API-ключ")
                                    } else {
                                        ProviderChatClient.send(
                                            activeProvider.baseUrl,
                                            activeProvider.modelId,
                                            key,
                                            requestMessages,
                                            EmbeddedMcpRuntime(context).protocol()
                                        )
                                    }
                                }.getOrElse {
                                    ChatApiResult(false, message = "Не удалось прочитать настройки провайдера")
                                }
                            }
                            if (result.success && result.assistantText != null) {
                                messages.add(ChatMessage("assistant", result.assistantText))
                            } else {
                                status = result.message
                            }
                            isSending = false
                        }
                    }
                },
                enabled = input.isNotBlank() && !isSending,
                modifier = Modifier.padding(top = 4.dp)
            ) { Text(if (isSending) "…" else "Отправить") }
        }
    }
}

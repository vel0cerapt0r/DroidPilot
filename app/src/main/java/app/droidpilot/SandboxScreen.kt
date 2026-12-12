package app.droidpilot

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun SandboxScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var source by remember { mutableStateOf("print('Привет из песочницы!')\n\nfor i in range(3):\n    print(i)") }
    var output by remember { mutableStateOf("Результат выполнения появится здесь.") }
    var running by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf<Messenger?>(null) }
    var timeout by remember { mutableIntStateOf(5_000) }

    val incoming = remember {
        Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what == SandboxWorkerService.MSG_RESULT) {
                val raw = message.data.getString(SandboxWorkerService.KEY_RESULT).orEmpty()
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                val status = parsed?.optString("status", "error") ?: "error"
                val text = parsed?.optString("output", raw) ?: raw
                output = (if (status == "success") "Выполнено\n" else "Ошибка\n") + text
                running = false
            }
            true
        })
    }

    val connection = remember(incoming) {
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = Messenger(binder)
                connected = true
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
                connected = false
                running = false
            }
        }
    }

    DisposableEffect(context, connection) {
        val intent = Intent(context, SandboxWorkerService::class.java)
        val bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        onDispose {
            if (bound) runCatching { context.unbindService(connection) }
        }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Песочница Python", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Код запускается в отдельной Android-службе с isolatedProcess. Сетевой доступ и обычные права приложения службе не выдаются.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(if (connected) "Рабочий процесс подключён" else "Подключение к рабочему процессу…", style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(
            value = source,
            onValueChange = { source = it },
            label = { Text("Python-код") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
            minLines = 10,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        )
        Text("Максимум " + SandboxPolicy.MAX_SOURCE_CHARS + " символов · вывод " + SandboxPolicy.MAX_OUTPUT_CHARS + " символов")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Лимит времени: " + (timeout / 1000) + " сек.")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { timeout = 5_000 }, enabled = !running) { Text("Сбросить") }
        }
        Slider(
            value = timeout.toFloat(),
            onValueChange = { timeout = it.toInt() },
            valueRange = SandboxPolicy.MIN_TIMEOUT_MS.toFloat()..SandboxPolicy.MAX_TIMEOUT_MS.toFloat(),
            steps = 13,
            enabled = !running
        )
        Button(
            onClick = {
                val errors = SandboxPolicy.validate(source)
                if (errors.isNotEmpty()) {
                    output = errors.joinToString()
                } else {
                    val message = Message.obtain(null, SandboxWorkerService.MSG_RUN).apply {
                        data = Bundle().apply {
                            putString(SandboxWorkerService.KEY_SOURCE, source)
                            putInt(SandboxWorkerService.KEY_TIMEOUT, timeout)
                        }
                        replyTo = incoming
                    }
                    runCatching {
                        remote?.send(message) ?: error("Рабочий процесс ещё не подключён")
                        running = true
                        output = "Выполняется…"
                    }.onFailure { output = it.message ?: "Не удалось запустить код" }
                }
            },
            enabled = connected && !running && source.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (running) "Выполняется…" else "Запустить Python") }

        Text("Результат", style = MaterialTheme.typography.titleMedium)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium
        ) {
            Text(
                output,
                modifier = Modifier.padding(12.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            "Пока это ранняя версия: запуск Python и ограничение вывода/времени. Доступ к файлам, сохранение проектов и полноценный тестовый набор добавим отдельно.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
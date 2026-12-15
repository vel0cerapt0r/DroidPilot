package app.droidpilot

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object SandboxExecutionBridge {
    fun execute(remote: Messenger?, source: String, timeoutMs: Int): String =
        execute(remote, source, "", timeoutMs)

    fun execute(remote: Messenger?, source: String, stdin: String, timeoutMs: Int): String {
        val service = remote ?: error("Изолированная песочница ещё не подключена")
        val response = AtomicReference<String?>()
        val latch = CountDownLatch(1)
        val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what == SandboxWorkerService.MSG_RESULT) {
                response.set(message.data.getString(SandboxWorkerService.KEY_RESULT))
                latch.countDown()
            }
            true
        })
        val request = Message.obtain(null, SandboxWorkerService.MSG_RUN).apply {
            data = Bundle().apply {
                putString(SandboxWorkerService.KEY_SOURCE, source)
                putString(SandboxWorkerService.KEY_STDIN, stdin)
                putInt(SandboxWorkerService.KEY_TIMEOUT, timeoutMs)
            }
            replyTo = reply
        }
        service.send(request)
        val completed = latch.await(timeoutMs.toLong() + 7_000L, TimeUnit.MILLISECONDS)
        check(completed) { "Время ожидания песочницы истекло. Возможно, процесс был остановлен лимитом выполнения." }
        val raw = response.get() ?: error("Песочница не вернула результат")
        val result = JSONObject(raw)
        val output = result.optString("output", "Пустой результат")
        check(result.optString("status") == "success") { output.ifBlank { "Ошибка выполнения Python" } }
        return output.ifBlank { "Код выполнен без вывода." }
    }
}

package app.droidpilot

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SandboxWorkerService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val messenger by lazy {
        Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what == MSG_RUN) {
                val source = message.data.getString(KEY_SOURCE).orEmpty()
                val stdin = message.data.getString(KEY_STDIN).orEmpty()
                val timeout = message.data.getInt(KEY_TIMEOUT, SandboxPolicy.DEFAULT_TIMEOUT_MS.toInt())
                val replyTo = message.replyTo
                executor.execute {
                    val result = runCatching {
                        val errors = SandboxPolicy.validate(source)
                        require(errors.isEmpty()) { errors.joinToString() }
                        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
                        Python.getInstance().getModule("sandbox_runner").callAttr(
                            "run",
                            source,
                            SandboxPolicy.timeoutMillis(timeout).toInt(),
                            SandboxPolicy.MAX_OUTPUT_CHARS,
                            stdin
                        ).toString()
                    }.getOrElse { error ->
                        JSONObject()
                            .put("status", "error")
                            .put("output", error.message ?: "Ошибка запуска Python")
                            .toString()
                    }
                    runCatching {
                        replyTo?.send(Message.obtain(null, MSG_RESULT).apply {
                            data = Bundle().apply { putString(KEY_RESULT, result) }
                        })
                    }.onFailure { Log.w("DroidPilotSandbox", "Unable to return sandbox result", it) }
                }
            }
            true
        })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        executor.shutdownNow()
        watchdog.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val MSG_RUN = 1
        const val MSG_RESULT = 2
        const val KEY_SOURCE = "source"
        const val KEY_STDIN = "stdin"
        const val KEY_TIMEOUT = "timeout"
        const val KEY_RESULT = "result"
    }
}
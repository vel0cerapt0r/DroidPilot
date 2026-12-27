package app.droidpilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** User settings for local GGUF models: context size, answer length, Wi-Fi only download and speed test. */
data class LocalModelSettings(
    val contextSize: Int = 2048,
    val maxTokens: Int = 512,
    val wifiOnly: Boolean = true,
    val lastTokensPerSecond: Float = 0f
)

class LocalModelSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("local_model_settings", Context.MODE_PRIVATE)

    fun read(): LocalModelSettings = LocalModelSettings(
        contextSize = prefs.getInt("context_size", 2048).coerceIn(MIN_CONTEXT, MAX_CONTEXT),
        maxTokens = prefs.getInt("max_tokens", 512).coerceIn(MIN_TOKENS, MAX_TOKENS),
        wifiOnly = prefs.getBoolean("wifi_only", true),
        lastTokensPerSecond = prefs.getFloat("last_tokens_per_second", 0f)
    )

    fun setContextSize(value: Int) = prefs.edit().putInt("context_size", value.coerceIn(MIN_CONTEXT, MAX_CONTEXT)).apply()

    fun setMaxTokens(value: Int) = prefs.edit().putInt("max_tokens", value.coerceIn(MIN_TOKENS, MAX_TOKENS)).apply()

    fun setWifiOnly(value: Boolean) = prefs.edit().putBoolean("wifi_only", value).apply()

    fun setLastTokensPerSecond(value: Float) = prefs.edit().putFloat("last_tokens_per_second", value).apply()

    companion object {
        const val MIN_CONTEXT = 1024
        const val MAX_CONTEXT = 8192
        const val MIN_TOKENS = 64
        const val MAX_TOKENS = 4096
        val CONTEXT_OPTIONS = listOf(2048, 4096, 8192)
    }
}

class DownloadCancelledException : RuntimeException("Загрузка отменена")

/** Tracks the single active background model download so screens and the service share its state. */
object ModelDownloadManager {
    data class State(
        val key: String,
        val repoId: String,
        val fileName: String,
        val quant: String,
        val downloaded: Long,
        val total: Long,
        val running: Boolean,
        val completed: Boolean = false,
        val error: String? = null
    )

    @Volatile
    var state: State? = null
        private set

    @Volatile
    private var cancelRequested = false

    fun start(context: Context, file: ModelFileInfo): Boolean {
        if (state?.running == true) return false
        cancelRequested = false
        state = State(
            key = file.repoId + "|" + file.fileName,
            repoId = file.repoId,
            fileName = file.fileName,
            quant = file.quant,
            downloaded = 0,
            total = file.sizeBytes,
            running = true
        )
        val intent = Intent(context.applicationContext, ModelDownloadService::class.java).apply {
            action = ModelDownloadService.ACTION_START
            putExtra(ModelDownloadService.EXTRA_REPO, file.repoId)
            putExtra(ModelDownloadService.EXTRA_NAME, file.fileName)
            putExtra(ModelDownloadService.EXTRA_QUANT, file.quant)
            putExtra(ModelDownloadService.EXTRA_SIZE, file.sizeBytes)
            putExtra(ModelDownloadService.EXTRA_SHA256, file.sha256)
        }
        return runCatching {
            ContextCompat.startForegroundService(context.applicationContext, intent)
            true
        }.getOrElse { error ->
            state = state?.copy(running = false, error = "Не удалось запустить загрузку: ${error.message}")
            false
        }
    }

    fun cancel() {
        if (state?.running == true) cancelRequested = true
    }

    internal fun isCancelRequested(): Boolean = cancelRequested

    internal fun update(transform: (State) -> State) {
        val current = state ?: return
        state = transform(current)
    }

    fun dismiss() {
        if (state?.running != true) state = null
    }
}

/** Foreground service that keeps a model download alive while the app is in the background. */
class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastNotificationAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        val repoId = intent.getStringExtra(EXTRA_REPO)
        val fileName = intent.getStringExtra(EXTRA_NAME)
        val quant = intent.getStringExtra(EXTRA_QUANT) ?: "GGUF"
        val sizeBytes = intent.getLongExtra(EXTRA_SIZE, 0L)
        val sha256 = intent.getStringExtra(EXTRA_SHA256)
        if (repoId.isNullOrBlank() || fileName.isNullOrBlank() || sizeBytes <= 0L) {
            ModelDownloadManager.update { it.copy(running = false, error = "Некорректные данные загрузки") }
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        startForegroundCompat(buildNotification(fileName, 0L, sizeBytes))
        scope.launch {
            val store = LocalModelStore(this@ModelDownloadService)
            val destination = store.targetFile(repoId, fileName)
            val result = runCatching {
                val settings = LocalModelSettingsStore(this@ModelDownloadService).read()
                if (settings.wifiOnly && !isOnWifi()) {
                    error("Загрузка разрешена только по Wi‑Fi. Подключитесь к Wi‑Fi или отключите ограничение в разделе «Локальные модели».")
                }
                HuggingFaceCatalog.download(
                    ModelFileInfo(repoId, fileName, sizeBytes, quant, sha256),
                    destination
                ) { done, total ->
                    if (ModelDownloadManager.isCancelRequested()) throw DownloadCancelledException()
                    ModelDownloadManager.update { it.copy(downloaded = done, total = total) }
                    val now = System.currentTimeMillis()
                    if (now - lastNotificationAt > 900L) {
                        lastNotificationAt = now
                        val manager = getSystemService(NotificationManager::class.java)
                        manager?.notify(NOTIFICATION_ID, buildNotification(fileName, done, total))
                    }
                }
                store.registerDownloaded(repoId, fileName, quant)
            }
            result.onSuccess {
                ModelDownloadManager.update { it.copy(running = false, completed = true, downloaded = it.total) }
            }.onFailure { error ->
                if (error is DownloadCancelledException) {
                    File(destination.absolutePath + ".part").delete()
                }
                ModelDownloadManager.update {
                    it.copy(
                        running = false,
                        error = if (error is DownloadCancelledException) "Загрузка отменена" else (error.message ?: "Ошибка загрузки")
                    )
                }
            }
            withContext(Dispatchers.Main) {
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // If the service is destroyed before the download finishes, do not leave the
        // manager stuck in the running state: it would block every new download.
        if (ModelDownloadManager.state?.running == true) {
            ModelDownloadManager.update { it.copy(running = false, error = "Загрузка прервана") }
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun isOnWifi(): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, "Загрузка моделей", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(fileName: String, done: Long, total: Long): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Загрузка модели")
            .setContentText(fileName)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (total > 0L) {
            builder.setProgress(1000, ((done.toDouble() / total.toDouble()) * 1000).toInt().coerceIn(0, 1000), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
            if (type != 0) startForeground(NOTIFICATION_ID, notification, type)
            else startForeground(NOTIFICATION_ID, notification)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_START = "app.droidpilot.action.MODEL_DOWNLOAD_START"
        const val EXTRA_REPO = "repo"
        const val EXTRA_NAME = "name"
        const val EXTRA_QUANT = "quant"
        const val EXTRA_SIZE = "size"
        const val EXTRA_SHA256 = "sha256"
        private const val CHANNEL_ID = "model_download"
        private const val NOTIFICATION_ID = 4101
    }
}

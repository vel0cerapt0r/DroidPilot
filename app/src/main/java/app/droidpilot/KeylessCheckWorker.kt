package app.droidpilot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class KeylessCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = ProviderStore(ctx)
        val healthStore = KeylessHealthStore(ctx)
        return withContext(Dispatchers.IO) {
            runCatching {
                KeylessProviders.sync(store, healthStore)
                if (!KeylessNetwork.isOnline(ctx)) return@runCatching
                val intervalMs = AppSettingsStore(ctx).read().keylessCheckIntervalHours * 60 * 60 * 1000L
                if (!KeylessModelReport.isDue(healthStore.lastCheckAt(), System.currentTimeMillis(), KeylessNetwork.isUnmetered(ctx), intervalMs)) {
                    return@runCatching
                }
                var newModels = emptyList<String>()
                KeylessProviders.checkAll(
                    healthStore,
                    store.listProviders(),
                    probeBaseTimeoutSeconds = AppSettingsStore(ctx).read().keylessProbeTimeoutSeconds,
                    onNewWorkingModels = { newModels = it }
                )
                KeylessProviders.sync(store, healthStore)
                if (newModels.isNotEmpty()) {
                    showNotification(ctx, "Новые рабочие бесплатные модели: " + newModels.joinToString(", "))
                }
            }
            Result.success()
        }
    }

    companion object {
        private const val WORK_NAME = "keyless_model_check"
        private const val CHANNEL_ID = "keyless_check"

        fun ensureScheduled(context: Context) {
            val request = PeriodicWorkRequestBuilder<KeylessCheckWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    androidx.work.Constraints.Builder()
                        .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        private fun showNotification(context: Context, text: String) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(CHANNEL_ID, "Проверка моделей", NotificationManager.IMPORTANCE_DEFAULT)
                manager.createNotificationChannel(channel)
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("DroidPilot")
                .setContentText(text)
                .setAutoCancel(true)
                .build()
            manager.notify(1001, notification)
        }
    }
}
package app.droidpilot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PhoneAccessibilityService : AccessibilityService() {
    private val serviceHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun tap(x: Float, y: Float): Boolean = onServiceThread {
        val path = Path().apply { moveTo(x, y) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                .build(),
            null,
            null
        )
    }

    fun swipe(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMs: Long): Boolean = onServiceThread {
        val path = Path().apply {
            moveTo(fromX, fromY)
            lineTo(toX, toY)
        }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build(),
            null,
            null
        )
    }

    fun longPress(x: Float, y: Float): Boolean = onServiceThread {
        val path = Path().apply { moveTo(x, y) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 650))
                .build(),
            null,
            null
        )
    }

    /** Scrolls the screen content up (shows lower content) or down (shows upper content). */
    fun scroll(direction: String): Boolean {
        val metrics = resources.displayMetrics
        val centerX = metrics.widthPixels / 2f
        val high = metrics.heightPixels * 0.3f
        val low = metrics.heightPixels * 0.7f
        val (fromY, toY) = when (direction.lowercase()) {
            "down" -> low to high
            else -> high to low
        }
        return swipe(centerX, fromY, centerX, toY, 350L)
    }

    /** Opens an installed app by package name or by a part of its visible name. Returns the opened label. */
    fun openApp(query: String): String? {
        val text = query.trim()
        if (text.isEmpty()) return null
        var opened: String? = null
        onServiceThread {
            runCatching {
                val packageManager = packageManager
                val direct = if (text.contains('.')) packageManager.getLaunchIntentForPackage(text) else null
                if (direct != null) {
                    direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val label = runCatching {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(text, 0)).toString()
                    }.getOrDefault(text)
                    startActivity(direct)
                    opened = label
                    return@runCatching
                }
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val candidates = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
                val match = candidates.firstOrNull { info ->
                    info.loadLabel(packageManager).toString().contains(text, ignoreCase = true)
                } ?: candidates.firstOrNull { info ->
                    info.activityInfo.packageName.contains(text, ignoreCase = true)
                }
                if (match != null) {
                    val activityInfo = match.activityInfo
                    val launch = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClassName(activityInfo.packageName, activityInfo.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launch)
                    opened = match.loadLabel(packageManager).toString()
                }
            }
            opened != null
        }
        return opened
    }

    fun pressHome(): Boolean = onServiceThread { performGlobalAction(GLOBAL_ACTION_HOME) }

    fun pressRecents(): Boolean = onServiceThread { performGlobalAction(GLOBAL_ACTION_RECENTS) }

    fun readScreenText(): String? {
        var captured: String? = null
        val success = onServiceThread {
            val root = rootInActiveWindow ?: return@onServiceThread false
            try {
                val output = StringBuilder()
                collectVisibleText(root, output)
                captured = output.toString().takeIf { it.isNotBlank() }
                true
            } finally {
                root.recycle()
            }
        }
        return if (success) captured else null
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo, output: StringBuilder) {
        if (output.length >= 8_000 || node.isPassword) return
        listOf(node.text, node.contentDescription).forEach { value ->
            val text = value?.toString()?.trim().orEmpty()
            if (text.isNotBlank() && output.length < 8_000) {
                if (output.isNotEmpty()) output.append(10.toChar())
                output.append(text.take(8_000 - output.length))
            }
        }
        for (index in 0 until node.childCount) {
            if (output.length >= 8_000) break
            val child = node.getChild(index) ?: continue
            try {
                collectVisibleText(child, output)
            } finally {
                child.recycle()
            }
        }
    }

    fun typeText(text: String): Boolean = onServiceThread {
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return@onServiceThread false
        try {
            if (!node.isEditable) return@onServiceThread false
            node.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            )
        } finally {
            node.recycle()
        }
    }

    fun pressBack(): Boolean = onServiceThread { performGlobalAction(GLOBAL_ACTION_BACK) }

    /**
     * Captures the current screen with Android 11+ AccessibilityService.takeScreenshot().
     * Returns null on older Android versions or when the system refuses the capture.
     */
    fun captureScreen(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        serviceHandler.post {
            runCatching {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hardware = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            bitmap = hardware?.copy(Bitmap.Config.ARGB_8888, false)
                            hardware?.recycle()
                        } finally {
                            runCatching { screenshot.hardwareBuffer.close() }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                })
            }.onFailure { latch.countDown() }
        }
        return if (runCatching { latch.await(5, TimeUnit.SECONDS) }.getOrDefault(false)) bitmap else null
    }

    private fun onServiceThread(action: () -> Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return runCatching(action).getOrDefault(false)
        val latch = CountDownLatch(1)
        var result = false
        serviceHandler.post {
            result = runCatching(action).getOrDefault(false)
            latch.countDown()
        }
        return runCatching {
            latch.await(2, TimeUnit.SECONDS) && result
        }.getOrDefault(false)
    }

    companion object {
        @Volatile
        var instance: PhoneAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
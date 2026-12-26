package app.droidpilot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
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
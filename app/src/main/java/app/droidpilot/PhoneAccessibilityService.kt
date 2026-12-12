package app.droidpilot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
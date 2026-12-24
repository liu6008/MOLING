package com.autopilot.app.core

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

class AutomationService : AccessibilityService() {

    companion object {
        @Volatile private var instance: AutomationService? = null
        private val busy = AtomicBoolean(false)

        fun isRunning(): Boolean = instance != null
        fun get(): AutomationService? = instance

        private const val MAX_NODES = 500

        fun clickXY(x: Int, y: Int): Boolean {
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(clickPath(x, y), 0, 120)).build()
            val ok = gesture(g, 300)
            return ok
        }

        fun longClickXY(x: Int, y: Int): Boolean {
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(clickPath(x, y), 0, 900)).build()
            val ok = gesture(g, 1100)
            return ok
        }

        fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 300): Boolean {
            val p = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
            val dur = durationMs.coerceAtLeast(1)
            val ok = gesture(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, dur)).build(), dur + 200)
            return ok
        }

        private fun clickPath(x: Int, y: Int): Path =
            Path().apply { moveTo(x.toFloat(), y.toFloat()); lineTo(x.toFloat() + 0.1f, y.toFloat() + 0.1f) }

        private fun gesture(g: GestureDescription, waitMs: Long): Boolean {
            val svc = instance ?: return false
            if (!busy.compareAndSet(false, true)) return false
            val t0 = SystemClock.uptimeMillis()
            val done = AtomicBoolean(false)
            return try {
                svc.dispatchGesture(g, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { done.set(true) }
                    override fun onCancelled(gestureDescription: GestureDescription?) { done.set(true) }
                }, null)
                while (!done.get() && SystemClock.uptimeMillis() - t0 < waitMs + 1000) Thread.sleep(10)
                done.get()
            } catch (e: Exception) {
                AppLogger.log("Gesture", "dispatchGesture 异常: ${e.message}"); false
            }
            finally {
                AppLogger.log("Gesture", "手势派发结果=${done.get()} 耗时${SystemClock.uptimeMillis()-t0}ms")
                busy.set(false)
            }
        }

        fun clickByText(text: String, index: Int = 0): Boolean {
            val node = findNodeByText(text, index) ?: return false
            val r = Rect(); node.getBoundsInScreen(r)
            return clickXY(r.centerX(), r.centerY())
        }

        fun findNodeByText(text: String, index: Int = 0): AccessibilityNodeInfo? {
            val svc = instance ?: return null
            return try {
                val root = svc.rootInActiveWindow ?: return null
                val byText = root.findAccessibilityNodeInfosByText(text)
                if (byText.isNotEmpty() && index < byText.size) return byText[index]
                val queue = ArrayDeque<AccessibilityNodeInfo>()
                queue.add(root)
                var found: AccessibilityNodeInfo? = null
                var visited = 0
                try {
                    while (queue.isNotEmpty()) {
                        if (++visited > MAX_NODES) break
                        val n = queue.removeFirst()
                        val cd = n.contentDescription?.toString() ?: ""
                        if (cd.contains(text, true)) { found = n; break }
                        for (i in 0 until n.childCount) n.getChild(i)?.let { queue.addLast(it) }
                    }
                    found
                } finally {

                    while (queue.isNotEmpty()) {
                        val q = queue.removeFirst()
                        if (q !== root) { try { q.recycle() } catch (_: Exception) {} }
                    }
                }
            } catch (e: Exception) { null }
        }

        fun getScreenText(maxLen: Int = 6000): String {
            val svc = instance ?: return ""
            return try {
                val root = svc.rootInActiveWindow ?: return ""
                val sb = StringBuilder()
                val stack = ArrayDeque<AccessibilityNodeInfo>()
                stack.add(root)
                var visited = 0
                try {
                    while (stack.isNotEmpty()) {
                        if (++visited > MAX_NODES) break
                        val n = stack.removeFirst()
                        if (n.isVisibleToUser) {
                            n.text?.toString()?.takeIf { it.isNotBlank() }?.let { sb.append(it).append("\n") }
                            n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { sb.append("[描述] ").append(it).append("\n") }
                        }
                        for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
                        if (sb.length > maxLen) break
                    }
                    sb.toString()
                } finally {

                    while (stack.isNotEmpty()) {
                        val q = stack.removeFirst()
                        if (q !== root) { try { q.recycle() } catch (_: Exception) {} }
                    }
                }
            } catch (e: Exception) { "" }
        }

        fun input(text: String): Boolean {
            val svc = instance ?: return false
            return try {
                val root = svc.rootInActiveWindow
                val editable = findEditable(root)
                if (editable != null) {
                    editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
                    val ok = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    if (ok) return true
                }
                val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val old = cm.primaryClip
                cm.setPrimaryClip(ClipData.newPlainText("text", text))
                val pasteTarget = editable ?: findEditable(root)
                val ok2 = pasteTarget?.performAction(AccessibilityNodeInfo.ACTION_PASTE) ?: false
                old?.let { cm.setPrimaryClip(it) }
                ok2
            } catch (e: Exception) {
                AppLogger.log("Gesture", "input 异常: ${e.message}"); false
            }
        }

        private fun findEditable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (root == null) return null
            return try {
                val stack = ArrayDeque<AccessibilityNodeInfo>(); stack.add(root)
                var visited = 0
                try {
                    while (stack.isNotEmpty()) {
                        if (++visited > MAX_NODES) break
                        val n = stack.removeFirst()
                        if (n.isEditable || n.className?.toString()?.contains("Edit") == true) return n
                        if (n.isFocused && n.isEditable) return n
                        for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
                    }
                    null
                } finally {

                    while (stack.isNotEmpty()) {
                        val q = stack.removeFirst()
                        if (q !== root) { try { q.recycle() } catch (_: Exception) {} }
                    }
                }
            } catch (e: Exception) { null }
        }

        fun key(code: Int): Boolean {
            val svc = instance ?: return false
            return try {
                when (code) {
                    KeyEvent.KEYCODE_BACK -> svc.performGlobalAction(GLOBAL_ACTION_BACK)
                    KeyEvent.KEYCODE_HOME -> svc.performGlobalAction(GLOBAL_ACTION_HOME)
                    KeyEvent.KEYCODE_APP_SWITCH -> svc.performGlobalAction(GLOBAL_ACTION_RECENTS)
                    else -> {
                        val r = ShizukuManager.exec("input keyevent $code")
                        AppLogger.log("Gesture", "key($code) ok=${r.ok}"); r.ok
                    }
                }
            } catch (e: Exception) {
                AppLogger.log("Gesture", "key($code) 异常: ${e.message}"); false
            }
        }

        fun back() = key(KeyEvent.KEYCODE_BACK)
        fun home() = key(KeyEvent.KEYCODE_HOME)
        fun recent() = key(KeyEvent.KEYCODE_APP_SWITCH)

        fun takeScreenshotBitmap(): android.graphics.Bitmap? {
            val svc = instance ?: return null
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            return ScreenshotApi30.capture(svc)
        }
    }

    private fun hitTest(x: Float, y: Float): AccessibilityNodeInfo? {
        return try {
            val root = rootInActiveWindow ?: return null
            var best: AccessibilityNodeInfo? = null
            var bestArea = Long.MAX_VALUE
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val n = stack.removeFirst()
                val r = Rect()
                if (n.isVisibleToUser) {
                    n.getBoundsInScreen(r)
                    if (r.contains(x.toInt(), y.toInt())) {
                        val area = r.width().toLong() * r.height()
                        if (area < bestArea) { bestArea = area; best = n }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
            }
            best
        } catch (e: Exception) { null }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                val infoCls = AccessibilityServiceInfo::class.java
                val info = serviceInfo ?: infoCls.getConstructor().newInstance()
                val builderCls = Class.forName("android.accessibilityservice.AccessibilityServiceInfo\$Builder")
                val builder = builderCls.getConstructor(infoCls).newInstance(info)
                val srcTouch = infoCls.getField("SOURCE_TOUCHSCREEN").getInt(null)
                builderCls.getMethod("setMotionEventSources", Int::class.javaPrimitiveType)
                    .invoke(builder, srcTouch)
                val built = builderCls.getMethod("build").invoke(builder)
                serviceInfo = built as AccessibilityServiceInfo
            } catch (_: Exception) {}
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {

    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}

private object ScreenshotApi30 {
    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    fun capture(svc: AccessibilityService): android.graphics.Bitmap? {
        return try {
            val latch = java.util.concurrent.CountDownLatch(1)
            var bmp: android.graphics.Bitmap? = null
            val mainExecutor = svc.mainExecutor
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val buffer = result.hardwareBuffer
                            bmp = android.graphics.Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                ?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            buffer.close()
                        } catch (_: Exception) {}
                        latch.countDown()
                    }
                    override fun onFailure(errorCode: Int) { latch.countDown() }
                })
            latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
            bmp
        } catch (e: Exception) { null }
    }
}

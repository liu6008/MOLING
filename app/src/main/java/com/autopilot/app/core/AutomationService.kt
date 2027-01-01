package com.autopilot.app.core

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class AutomationService : AccessibilityService() {

    companion object {
        @Volatile private var instance: AutomationService? = null
        private val busy = AtomicBoolean(false)
        private const val MAX_SCAN_NODES = 1500
        private const val MAX_SCAN_DEPTH = 80
        private const val MAX_LEGACY_NODES = 500
        @Volatile private var lastGestureAt = 0L
        private const val SETTLE_MS = 220L
        private val mainHandler = Handler(Looper.getMainLooper())

        fun isRunning(): Boolean = instance != null
        fun get(): AutomationService? = instance

        private fun showTouchPoint(x: Int, y: Int) {
            val svc = instance ?: return
            mainHandler.post { svc.touchIndicator?.showAt(x, y) }
        }

        private fun showTouchSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) {
            val svc = instance ?: return
            mainHandler.post { svc.touchIndicator?.showSwipe(x1, y1, x2, y2, durationMs) }
        }

        private fun hideTouchPoint() {
            val svc = instance ?: return
            mainHandler.post { svc.touchIndicator?.hide() }
        }

        fun clickXY(x: Int, y: Int): Boolean {
            showTouchPoint(x, y)
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(clickPath(x, y), 0, 120)).build()
            val ok = gesture(g, 300)
            if (ok) lastGestureAt = SystemClock.uptimeMillis() else hideTouchPoint()
            return ok
        }

        fun longClickXY(x: Int, y: Int): Boolean {
            showTouchPoint(x, y)
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(clickPath(x, y), 0, 900)).build()
            val ok = gesture(g, 1100)
            if (ok) lastGestureAt = SystemClock.uptimeMillis() else hideTouchPoint()
            return ok
        }

        fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 300): Boolean {
            val dur = durationMs.coerceAtLeast(1)
            showTouchSwipe(x1, y1, x2, y2, dur)
            val p = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
            val ok = gesture(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, dur)).build(), dur + 200)
            if (ok) lastGestureAt = SystemClock.uptimeMillis() else hideTouchPoint()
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
            } finally {
                AppLogger.log("Gesture", "手势派发结果=${done.get()} 耗时${SystemClock.uptimeMillis() - t0}ms")
                busy.set(false)
            }
        }

        // ---------------- 实时界面扫描（每次读屏都重新扫，不跨调用缓存） ----------------

        private data class ScreenItem(
            val text: String,
            val desc: String,
            val hint: String,
            val role: String,
            val clickable: Boolean,
            val editable: Boolean,
            val checkable: Boolean,
            val checked: Boolean,
            val scrollable: Boolean,
            val enabled: Boolean,
            val bounds: Rect
        ) {
            val area: Long get() = bounds.width().toLong() * bounds.height()
            val actionScore: Int get() = (if (clickable) 3 else 0) +
                (if (editable) 3 else 0) + (if (checkable) 2 else 0) +
                (if (scrollable) 1 else 0)
        }

        private data class ScreenScan(
            val packageName: String,
            val items: List<ScreenItem>,
            val totalNodes: Int
        )

        private fun cleanText(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            return raw.replace(Regex("\\s+"), " ").trim()
        }

        private fun roleOf(className: String, editable: Boolean, clickable: Boolean, checkable: Boolean, scrollable: Boolean, clickableOnlyByClass: Boolean = false): String {
            val c = className.lowercase()
            return when {
                editable -> "输入框"
                c.contains("checkbox") -> "复选框"
                c.contains("switch") || c.contains("togglebutton") -> "开关"
                c.contains("radiobutton") -> "单选按钮"
                c.contains("button") -> "按钮"
                c.contains("edittext") || c.contains("autocompletetextview") -> "输入框"
                c.contains("imageview") || c.contains("imagebutton") -> "图片"
                c.contains("seekbar") || c.contains("progressbar") -> "滑块/进度"
                c.contains("textview") -> "文本"
                scrollable -> "滚动区域"
                clickable -> "可点击元素"
                checkable -> "可选元素"
                else -> "元素"
            }
        }

        private fun isActionableClass(className: String): Boolean {
            val c = className.lowercase()
            return c.contains("button") || c.contains("imageview") || c.contains("imagebutton") ||
                c.contains("checkbox") || c.contains("switch") || c.contains("togglebutton") ||
                c.contains("edittext") || c.contains("autocompletetextview") || c.contains("seekbar")
        }

        private fun scanScreenNow(): ScreenScan? {
            val svc = instance ?: return null
            val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return null
            val pkg = try { root.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
            val raw = ArrayList<ScreenItem>()
            var visited = 0

            fun visit(n: AccessibilityNodeInfo, depth: Int) {
                if (visited >= MAX_SCAN_NODES || depth > MAX_SCAN_DEPTH) return
                visited++
                val visible = try { n.isVisibleToUser } catch (_: Exception) { false }
                val b = Rect()
                try { n.getBoundsInScreen(b) } catch (_: Exception) {}
                if (visible && b.width() > 0 && b.height() > 0) {
                    val text = cleanText(try { n.text?.toString() } catch (_: Exception) { null })
                    val desc = cleanText(try { n.contentDescription?.toString() } catch (_: Exception) { null })
                    val hint = cleanText(try { n.hintText?.toString() } catch (_: Exception) { null })
                    val cls = try { n.className?.toString().orEmpty() } catch (_: Exception) { "" }
                    val editable = try { n.isEditable } catch (_: Exception) { false } ||
                        cls.lowercase().let { it.contains("edittext") || it.contains("autocompletetextview") }
                    val clickable = try { n.isClickable } catch (_: Exception) { false }
                    val checkable = try { n.isCheckable } catch (_: Exception) { false }
                    val checked = try { n.isChecked } catch (_: Exception) { false }
                    val scrollable = try { n.isScrollable } catch (_: Exception) { false }
                    val enabled = try { n.isEnabled } catch (_: Exception) { true }
                    val hasReadable = text.isNotEmpty() || desc.isNotEmpty() || hint.isNotEmpty()
                    val keepBlankActionable = (clickable && isActionableClass(cls)) || editable || checkable
                    if (hasReadable || keepBlankActionable) {
                        raw.add(ScreenItem(
                            text = text, desc = desc, hint = hint,
                            role = roleOf(cls, editable, clickable, checkable, scrollable),
                            clickable = clickable, editable = editable, checkable = checkable, checked = checked,
                            scrollable = scrollable, enabled = enabled, bounds = Rect(b)
                        ))
                    }
                }
                val count = try { n.childCount } catch (_: Exception) { 0 }
                val children = ArrayList<AccessibilityNodeInfo>(count)
                for (i in 0 until count) {
                    try { n.getChild(i)?.let { children.add(it) } } catch (_: Exception) {}
                }
                // 按屏幕从上到下、从左到右排，贴近人阅读顺序。
                children.sortWith(compareBy<AccessibilityNodeInfo>(
                    { val r = Rect(); try { it.getBoundsInScreen(r) } catch (_: Exception) {}; r.top },
                    { val r = Rect(); try { it.getBoundsInScreen(r) } catch (_: Exception) {}; r.left }
                ))
                for (c in children) visit(c, depth + 1)
            }

            try { visit(root, 0) } catch (_: Exception) {}
            return ScreenScan(pkg, dedupeNested(raw), visited)
        }

        private fun nested(a: Rect, b: Rect): Boolean {
            if (a == b) return true
            return a.contains(b) || b.contains(a)
        }

        private fun sameLabel(a: ScreenItem, b: ScreenItem): Boolean {
            val sa = listOf(a.text, a.desc, a.label()).filter { it.isNotBlank() }.map { it.lowercase() }.toSet()
            val sb = listOf(b.text, b.desc, b.label()).filter { it.isNotBlank() }.map { it.lowercase() }.toSet()
            return sa.intersect(sb).isNotEmpty()
        }

        private fun ScreenItem.label(): String {
            return when {
                editable -> {
                    val cur = text.ifEmpty { "（空）" }
                    if (hint.isNotEmpty() && hint != text) "$cur（提示：$hint）" else cur
                }
                text.isNotEmpty() && desc.isNotEmpty() && desc != text -> "$text（描述：$desc）"
                text.isNotEmpty() -> text
                desc.isNotEmpty() -> desc
                hint.isNotEmpty() -> hint
                else -> "（无可读文字）"
            }
        }

        /**
         * 只去掉父子嵌套的同一文案（比如可点按钮容器和里面的文字都叫“发送”），
         * 不同位置、不同列表项里的重复文案一律保留，确保发 10 条“你好”能看到 10 条。
         */
        private fun dedupeNested(items: List<ScreenItem>): List<ScreenItem> {
            val kept = ArrayList<ScreenItem>()
            for (item in items) {
                var merged = false
                for (i in kept.indices) {
                    val k = kept[i]
                    if (!nested(k.bounds, item.bounds)) continue
                    if (!sameLabel(k, item)) continue
                    val better = when {
                        item.actionScore > k.actionScore -> item
                        item.actionScore < k.actionScore -> k
                        item.area < k.area -> item
                        else -> k
                    }
                    kept[i] = better
                    merged = true
                    break
                }
                if (!merged) kept.add(item)
            }
            return kept
        }

        private fun lineOf(index: Int, item: ScreenItem): String {
            val sb = StringBuilder()
            sb.append("[").append(index).append("] ").append(item.role)
            val label = item.label()
            if (label.isNotBlank()) sb.append("：").append(label)
            if (item.checkable) sb.append(if (item.checked) "（已开启）" else "（已关闭）")
            if (!item.enabled) sb.append("（不可用）")
            val flags = ArrayList<String>(3)
            if (item.editable) flags.add("可输入")
            if (item.clickable) flags.add("可点击")
            if (item.scrollable) flags.add("可滚动")
            if (flags.isNotEmpty()) sb.append(" ｜ ").append(flags.joinToString("·"))
            sb.append(" ｜ 坐标(").append(item.bounds.centerX()).append(",").append(item.bounds.centerY()).append(")")
            return sb.toString()
        }

        private fun waitForUiSettleIfNeeded() {
            try {
                val elapsed = SystemClock.uptimeMillis() - lastGestureAt
                if (elapsed in 0 until SETTLE_MS) Thread.sleep(SETTLE_MS - elapsed)
            } catch (_: Exception) {}
        }

        private data class ScreenPage(val text: String, val count: Int)

        private fun paginate(lines: List<String>, maxLen: Int): List<ScreenPage> {
            if (lines.isEmpty()) return emptyList()
            if (maxLen <= 0) return listOf(ScreenPage(lines.joinToString("\n"), lines.size))
            val out = ArrayList<ScreenPage>()
            val cur = StringBuilder()
            var curCount = 0
            for (line in lines) {
                if (cur.isNotEmpty() && cur.length + 1 + line.length > maxLen) {
                    out.add(ScreenPage(cur.toString(), curCount))
                    cur.setLength(0)
                    curCount = 0
                }
                if (cur.isNotEmpty()) cur.append('\n')
                cur.append(line)
                curCount++
            }
            if (cur.isNotEmpty()) out.add(ScreenPage(cur.toString(), curCount))
            return out
        }

        /**
         * 读取当前界面（每次重新扫描，绝不复用上次动作前的画面）。
         * maxLen<=0 表示不分页；page 从 1 开始。只去噪，不丢有意义的文字和重复出现次数。
         */
        fun readScreen(maxLen: Int = 20000, page: Int = 1): String {
            waitForUiSettleIfNeeded()
            val scan = scanScreenNow() ?: return ""
            val header = "【当前界面】应用：${scan.packageName.ifBlank { "未知" }} ｜ 共 ${scan.items.size} 个可读元素"
            if (scan.items.isEmpty()) return "$header\n（当前界面没有可读取的文字或可操作元素）"
            val lines = scan.items.mapIndexed { idx, it -> lineOf(idx + 1, it) }
            val pages = paginate(lines, maxLen)
            if (pages.isEmpty()) return "$header\n（当前界面没有可读取的文字或可操作元素）"
            val idx = (page.coerceAtLeast(1) - 1).coerceAtMost(pages.lastIndex)
            val sb = StringBuilder()
            sb.append(header).append('\n')
            sb.append(pages[idx].text)
            if (pages.size > 1) {
                val before = pages.take(idx).sumOf { it.count }
                val remain = scan.items.size - before - pages[idx].count
                sb.append("\n\n（第 ${idx + 1}/${pages.size} 页，本页 ${pages[idx].count} 项")
                if (remain > 0) sb.append("，还有 $remain 项未显示，用 page=${idx + 2} 继续读取")
                else sb.append("，已到最后一页")
                sb.append("；内容未被压缩，只按页分段）")
            }
            return sb.toString()
        }

        fun getScreenText(maxLen: Int = 12000): String = readScreen(maxLen, 1)

        /** 给“等待屏幕文字”用：每次实时扫全界面，不受分页字符上限影响。 */
        fun screenContains(query: String): Boolean {
            if (query.isEmpty()) return false
            val scan = scanScreenNow() ?: return false
            return scan.items.any { item ->
                item.text.contains(query, true) || item.desc.contains(query, true) ||
                    item.hint.contains(query, true) || item.label().contains(query, true)
            }
        }

        fun clickByText(text: String, index: Int = 0): Boolean {
            if (text.isBlank()) return false
            val scan = scanScreenNow() ?: return false
            val matches = scan.items.filter { item ->
                item.text.contains(text, true) || item.desc.contains(text, true) ||
                    item.hint.contains(text, true) || item.label().contains(text, true)
            }
            val target = matches.getOrNull(index) ?: return false
            return clickXY(target.bounds.centerX(), target.bounds.centerY())
        }

        // 兼容旧调用：只用于取节点对象，不再参与读屏主流程。
        fun findNodeByText(text: String, index: Int = 0): AccessibilityNodeInfo? {
            val svc = instance ?: return null
            return try {
                val root = svc.rootInActiveWindow ?: return null
                val found = ArrayList<AccessibilityNodeInfo>()
                val stack = ArrayDeque<AccessibilityNodeInfo>()
                stack.add(root)
                var visited = 0
                while (stack.isNotEmpty() && visited < MAX_SCAN_NODES) {
                    visited++
                    val n = stack.removeFirst()
                    val txt = n.text?.toString().orEmpty()
                    val cd = n.contentDescription?.toString().orEmpty()
                    if (txt.contains(text, true) || cd.contains(text, true)) found.add(n)
                    for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
                }
                found.getOrNull(index)
            } catch (_: Exception) { null }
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
                while (stack.isNotEmpty() && visited < MAX_SCAN_NODES) {
                    visited++
                    val n = stack.removeFirst()
                    val cls = n.className?.toString().orEmpty()
                    if (n.isEditable || cls.contains("EditText", true) || cls.contains("AutoCompleteTextView", true)) return n
                    if (n.isFocused && n.isEditable) return n
                    for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
                }
                null
            } catch (_: Exception) { null }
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

    private var touchIndicator: TouchIndicator? = null

    private fun hitTest(x: Float, y: Float): AccessibilityNodeInfo? {
        return try {
            val root = rootInActiveWindow ?: return null
            var best: AccessibilityNodeInfo? = null
            var bestArea = Long.MAX_VALUE
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            var visited = 0
            while (stack.isNotEmpty() && visited < MAX_LEGACY_NODES) {
                visited++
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
        } catch (_: Exception) { null }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        touchIndicator = TouchIndicator(this)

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
        // 读屏不依赖事件缓存；每次需要时实时扫描，避免旧画面。
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        try { touchIndicator?.hide() } catch (_: Exception) {}
        touchIndicator = null
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        try { touchIndicator?.hide() } catch (_: Exception) {}
        touchIndicator = null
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
        } catch (_: Exception) { null }
    }
}

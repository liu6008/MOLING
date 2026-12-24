package com.autopilot.app.ui

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.autopilot.app.R
import com.autopilot.app.data.Store

object FloatingStatus {

    private const val MAX_OUT_CHARS = 20

    private var wm: WindowManager? = null
    private var root: FrameLayout? = null
    private var bubble: LinearLayout? = null
    private var toolLine: TextView? = null
    private var outLine: TextView? = null
    private var iconView: ImageView? = null
    private var params: WindowManager.LayoutParams? = null
    private var bubbleLp: FrameLayout.LayoutParams? = null
    private var iconLp: FrameLayout.LayoutParams? = null
    private var iconSize = 0
    private var lastRootW = 0
    private var lastRootH = 0
    private var bubbleVisible = false

    private val main = Handler(Looper.getMainLooper())
    private val hideTextRunnable = Runnable {
        outLine?.let { tv -> keepIcon { tv.text = ""; tv.visibility = View.GONE } }
    }

    private val hideBubbleRunnable = Runnable {
        keepIcon {
            outLine?.let { tv -> tv.text = ""; tv.visibility = View.GONE }
            toolLine?.let { tv -> tv.text = "" }
            setBubbleVisibleInner(false)
        }
    }

    fun isShowing(): Boolean = root != null

    fun attach(ctx: Context) {
        val app = ctx.applicationContext
        if (!Store.floatEnable() || !Settings.canDrawOverlays(app)) {
            detach()
            return
        }
        if (root != null) {
            applyStyle(app)
            return
        }
        try {
            build(app)
        } catch (_: Exception) {
            detach()
        }
    }

    fun detach() {
        main.removeCallbacks(hideTextRunnable)
        main.removeCallbacks(hideBubbleRunnable)
        val r = root
        try {
            if (r != null) wm?.removeView(r)
        } catch (_: Exception) {}
        root = null
        bubble = null
        toolLine = null
        outLine = null
        iconView = null
        params = null
        bubbleLp = null
        iconLp = null
        wm = null
        lastRootW = 0
        lastRootH = 0
        bubbleVisible = false
    }

    fun applyStyle(ctx: Context) {
        val r = root ?: return
        val app = ctx.applicationContext
        val p = params ?: return
        keepIcon {
            p.alpha = Store.floatOpacity() / 100f

            val newSize = iconSizeFor(app, Store.floatSize())
            if (newSize != iconSize) {
                iconSize = newSize
                val pad = (iconSize * 0.14f).toInt()
                iconView?.let { iv ->
                    iv.setPadding(pad, pad, pad, pad)
                    iconLp?.let { lp -> lp.width = iconSize; lp.height = iconSize; iv.layoutParams = lp }
                }
                bubbleLp?.let { lp ->
                    lp.rightMargin = iconSize
                    lp.bottomMargin = iconSize / 2
                    bubble?.layoutParams = lp
                }
            }
            val radius = iconSize / 2f * (Store.floatCorner() / 100f)
            iconView?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = radius
            }
            bubble?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xDD1A1C25.toInt())
                cornerRadius = dp(app, 10).toFloat()
            }
        }

        r.post {
            if (root !== r) return@post
            val dm = app.resources.displayMetrics
            val maxX = (dm.widthPixels - (if (r.width > 0) r.width else iconSize)).coerceAtLeast(0)
            val maxY = (dm.heightPixels - (if (r.height > 0) r.height else iconSize)).coerceAtLeast(0)
            val nx = p.x.coerceIn(0, maxX)
            val ny = p.y.coerceIn(0, maxY)
            if (nx != p.x || ny != p.y) {
                p.x = nx; p.y = ny
                try { wm?.updateViewLayout(r, p) } catch (_: Exception) {}
            }
        }
    }

    fun onTurnStart() {
        main.removeCallbacks(hideTextRunnable)
        main.removeCallbacks(hideBubbleRunnable)
        keepIcon {
            toolLine?.text = "⏳ 准备中…"
            outLine?.text = ""
            outLine?.visibility = View.GONE
            setBubbleVisibleInner(true)
        }
    }

    fun onDelta(fullText: String) {
        val one = fullText.replace(Regex("\\s+"), " ").trim()
        val t = outLine ?: return
        keepIcon {
            if (one.isEmpty()) {
                t.text = ""
                t.visibility = View.GONE
            } else {
                t.text = if (one.length > MAX_OUT_CHARS) one.takeLast(MAX_OUT_CHARS) else one
                t.visibility = View.VISIBLE
            }
            setBubbleVisibleInner(true)
        }

        main.removeCallbacks(hideTextRunnable)
        val sec = Store.floatTextHideSec()
        if (sec > 0 && one.isNotEmpty()) main.postDelayed(hideTextRunnable, sec * 1000L)
    }

    fun onToolCall(toolName: String) {
        keepIcon {
            toolLine?.text = "⏳ 正在执行 ${pretty(toolName)} 工具"
            setBubbleVisibleInner(true)
        }
    }

    fun onToolResult(toolName: String, success: Boolean) {
        keepIcon {
            toolLine?.text = if (success) "✓ 执行完成 ${pretty(toolName)} 工具"
            else "✕ ${pretty(toolName)} 工具执行失败"
        }
    }

    fun onDone() {
        main.removeCallbacks(hideTextRunnable)
        keepIcon {
            toolLine?.text = "✅ 该回合已执行完毕"
            setBubbleVisibleInner(true)
        }
        scheduleHideBubble()
    }

    fun onError() {
        main.removeCallbacks(hideTextRunnable)
        keepIcon {
            toolLine?.text = "⚠ 已中断"
            setBubbleVisibleInner(true)
        }
        scheduleHideBubble()
    }

    private fun scheduleHideBubble() {
        main.removeCallbacks(hideBubbleRunnable)
        val sec = Store.floatTextHideSec()
        if (sec > 0) main.postDelayed(hideBubbleRunnable, sec * 1000L)
    }

    private fun pretty(n: String): String = n.replace("__", ".")

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun iconSizeFor(ctx: Context, pct: Int): Int {
        val dm = ctx.resources.displayMetrics
        val base = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_MM, 5f, dm)
        return (base * (pct.coerceIn(100, 300) / 100f)).toInt().coerceAtLeast(dp(ctx, 22))
    }

    private fun build(app: Context) {
        val w = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = app.resources.displayMetrics
        iconSize = iconSizeFor(app, Store.floatSize())

        val r = FrameLayout(app)

        val b = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(app, 10), dp(app, 6), dp(app, 10), dp(app, 6))
            visibility = View.GONE
        }
        val tl = TextView(app).apply {
            textSize = 11.5f
            setTextColor(0xFFFFFFFF.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val ol = TextView(app).apply {
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            visibility = View.GONE
        }
        b.addView(tl)
        b.addView(ol)
        val blp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply {
            rightMargin = iconSize
            bottomMargin = iconSize / 2
            leftMargin = dp(app, 8)
        }
        r.addView(b, blp)

        val iv = ImageView(app).apply {
            setImageResource(R.drawable.logo_home)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (iconSize * 0.14f).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = 0f
            }
        }
        val ilp = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.BOTTOM or Gravity.END)
        r.addView(iv, ilp)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = Store.floatX()
            val savedY = Store.floatY()
            if (savedX >= 0 && savedY >= 0) {
                x = savedX
                y = savedY
            } else {

                x = (dm.widthPixels - iconSize - dp(app, 8)).coerceAtLeast(0)
                y = dp(app, 64)
            }
            alpha = Store.floatOpacity() / 100f
        }

        val slop = dp(app, 6)
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        iv.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = lp.x; startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) dragging = true
                    if (dragging) {
                        val maxX = (dm.widthPixels - r.width).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - r.height).coerceAtLeast(0)
                        lp.x = (startX + dx.toInt()).coerceIn(0, maxX)
                        lp.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        try { w.updateViewLayout(r, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) Store.setFloatPos(lp.x, lp.y)
                    true
                }
                else -> false
            }
        }

        w.addView(r, lp)
        wm = w; root = r; bubble = b; toolLine = tl; outLine = ol; iconView = iv; params = lp
        bubbleLp = blp; iconLp = ilp
        bubbleVisible = false; lastRootW = 0; lastRootH = 0
        applyStyle(app)
        r.post { lastRootW = r.width; lastRootH = r.height }
    }

    private fun keepIcon(action: () -> Unit) {
        val r = root
        if (r == null) { action(); return }
        val oldW = if (r.width > 0) r.width else lastRootW
        val oldH = if (r.height > 0) r.height else lastRootH
        action()
        r.requestLayout()
        r.post {
            val nw = r.width
            val nh = r.height
            val p = params
            if (p != null && oldW > 0 && nw > 0 && (nw != oldW || nh != oldH)) {
                val dm = r.resources.displayMetrics
                p.x = (p.x + oldW - nw).coerceIn(0, (dm.widthPixels - nw).coerceAtLeast(0))
                p.y = (p.y + oldH - nh).coerceIn(0, (dm.heightPixels - nh).coerceAtLeast(0))
                try { wm?.updateViewLayout(r, p) } catch (_: Exception) {}
            }
            lastRootW = nw
            lastRootH = nh
        }
    }

    private fun setBubbleVisibleInner(v: Boolean) {
        val b = bubble ?: return
        if (bubbleVisible == v) return
        bubbleVisible = v
        b.visibility = if (v) View.VISIBLE else View.GONE
    }
}

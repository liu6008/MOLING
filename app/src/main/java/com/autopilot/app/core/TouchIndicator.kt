package com.autopilot.app.core

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.autopilot.app.data.Store

/**
 * 无障碍触摸提示点：使用 TYPE_ACCESSIBILITY_OVERLAY 绘制，
 * 不需要额外申请“显示在其他应用上层”权限；3 秒没有新动作自动隐藏。
 * 所有方法都必须在主线程调用。
 */
class TouchIndicator(context: Context) {

    // 必须是无障碍服务自己的 Context，TYPE_ACCESSIBILITY_OVERLAY 依赖该服务的窗口令牌；用 applicationContext 会 BadToken。
    private val serviceContext = context
    private val appContext = context.applicationContext
    private val wm = serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var animator: ValueAnimator? = null
    private var hideRunnable: Runnable? = null
    private var attached = false

    fun showAt(x: Int, y: Int) {
        if (!Store.touchDotEnable()) {
            hide()
            return
        }
        cancelAnimator()
        cancelHide()
        if (!ensureView()) return
        moveTo(x, y)
        view?.visibility = View.VISIBLE
        scheduleHide()
    }

    fun showSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) {
        if (!Store.touchDotEnable()) {
            hide()
            return
        }
        cancelAnimator()
        cancelHide()
        if (!ensureView()) return
        moveTo(x1, y1)
        view?.visibility = View.VISIBLE
        val dur = durationMs.coerceAtLeast(80L)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = dur
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val nx = (x1 + (x2 - x1) * f).toInt()
                val ny = (y1 + (y2 - y1) * f).toInt()
                if (attached) moveTo(nx, ny)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (attached) moveTo(x2, y2)
                    scheduleHide()
                }
            })
            start()
        }
    }

    fun hide() {
        cancelAnimator()
        cancelHide()
        val v = view ?: return
        try {
            if (attached) wm.removeViewImmediate(v)
        } catch (_: Exception) {}
        attached = false
        view = null
        params = null
    }

    private fun ensureView(): Boolean {
        if (!Store.touchDotEnable()) return false
        val size = dp(Store.touchDotSizeDp())
        val existing = view
        if (existing != null && attached) {
            val p = params
            if (p != null && (p.width != size || p.height != size)) {
                p.width = size
                p.height = size
                try { wm.updateViewLayout(existing, p) } catch (_: Exception) { existing.layoutParams = p }
            }
            return true
        }
        return try {
            val dot = FrameLayout(serviceContext).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.BLACK)
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                elevation = dp(8).toFloat()
            }
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }
            val lp = WindowManager.LayoutParams(
                size,
                size,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
            }
            wm.addView(dot, lp)
            view = dot
            params = lp
            attached = true
            true
        } catch (e: Exception) {
            AppLogger.log("TouchDot", "创建触摸提示点失败: ${e.message}")
            view = null
            params = null
            attached = false
            false
        }
    }

    private fun moveTo(x: Int, y: Int) {
        val v = view ?: return
        val p = params ?: return
        val size = p.width
        val dm = appContext.resources.displayMetrics
        val maxX = (dm.widthPixels - size).coerceAtLeast(0)
        val maxY = (dm.heightPixels - size).coerceAtLeast(0)
        p.x = (x - size / 2).coerceIn(0, maxX)
        p.y = (y - size / 2).coerceIn(0, maxY)
        try {
            if (attached) wm.updateViewLayout(v, p)
        } catch (_: Exception) {}
    }

    private fun scheduleHide() {
        cancelHide()
        val r = Runnable { hide() }
        hideRunnable = r
        handler.postDelayed(r, 3000L)
    }

    private fun cancelHide() {
        hideRunnable?.let { handler.removeCallbacks(it) }
        hideRunnable = null
    }

    private fun cancelAnimator() {
        try { animator?.cancel() } catch (_: Exception) {}
        animator = null
    }

    private fun dp(v: Int): Int =
        (v * appContext.resources.displayMetrics.density + 0.5f).toInt().coerceAtLeast(1)
}

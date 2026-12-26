package com.autopilot.app

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class SignatureMismatchActivity : Activity() {

    companion object {
        private val BG = 0xFF111315.toInt()
        private val CARD = 0xFF1C1F22.toInt()
        private val TEXT_MAIN = 0xFFF3F4F6.toInt()
        private val TEXT_SUB = 0xFF9CA3AF.toInt()
        private val ACCENT = 0xFFE5484D.toInt()

        @Volatile
        var shown: Boolean = false
            private set
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shown = false
        try {
            window?.statusBarColor = BG
            window?.navigationBarColor = BG
        } catch (_: Throwable) {}
        setContentView(buildUi())
        shown = true
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(24), dp(28), dp(24), dp(24))
        }

        card.addView(TextView(this).apply {
            text = "!"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ACCENT)
            }
        }, LinearLayout.LayoutParams(dp(56), dp(56)))

        card.addView(TextView(this).apply {
            text = "签名校验失败"
            setTextColor(TEXT_MAIN)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) })

        card.addView(TextView(this).apply {
            text = "该签名不对，请支持正版，以防假冒，防止危险发生。"
            setTextColor(TEXT_SUB)
            textSize = 15f
            gravity = Gravity.CENTER
            setLineSpacing(dp(5).toFloat(), 1.15f)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        card.addView(TextView(this).apply {
            text = "官方官网：${com.autopilot.app.core.OfficialLinks.WEBSITE}"
            setTextColor(0xFF7CB7FF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setOnClickListener { openUrl(com.autopilot.app.core.OfficialLinks.WEBSITE) }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        card.addView(TextView(this).apply {
            text = "开源地址：${com.autopilot.app.core.OfficialLinks.SOURCE}"
            setTextColor(0xFF7CB7FF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setOnClickListener { openUrl(com.autopilot.app.core.OfficialLinks.SOURCE) }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        card.addView(Button(this).apply {
            text = "确定"
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(ACCENT)
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener { quit() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(48)
        ).apply { topMargin = dp(26) })

        root.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return root
    }

    private fun openUrl(url: String) {
        try {
            startActivity(android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url)
            ))
        } catch (_: Throwable) {
            try {
                android.widget.Toast.makeText(this, "没有可用的浏览器，请手动访问 $url", android.widget.Toast.LENGTH_LONG).show()
            } catch (_: Throwable) {}
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        quit()
    }

    private fun quit() {
        try { finishAffinity() } catch (_: Throwable) {}
        try { finishAndRemoveTask() } catch (_: Throwable) {}

        Handler(Looper.getMainLooper()).postDelayed({
            try { Process.killProcess(Process.myPid()) } catch (_: Throwable) {}
            System.exit(0)
        }, 150)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}

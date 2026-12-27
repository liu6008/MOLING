package com.autopilot.app.ui

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.ChatActivity
import com.autopilot.app.core.Disclaimer
import com.autopilot.app.core.LegalTexts

class DisclaimerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_READ_ONLY = "read_only"
    }

    private val readOnly: Boolean get() = intent.getBooleanExtra(EXTRA_READ_ONLY, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.BG)
        }

        root.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.FG)
            setPadding(Mono.dp(ctx, 20), Mono.dp(ctx, 22), Mono.dp(ctx, 20), Mono.dp(ctx, 16))
            addView(TextView(ctx).apply {
                text = if (readOnly) "用户协议与隐私政策" else "欢迎使用 MOLING"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Mono.WHITE)
            })
            addView(TextView(ctx).apply {
                text = if (readOnly) {
                    "生效日期：${LegalTexts.EFFECTIVE_DATE} · 可随时在「设置 → 帮助与关于」查看"
                } else {
                    "使用前请完整阅读《用户协议》和《隐私政策》；点击同意即表示你已理解并接受全部条款，不同意将退出应用。"
                }
                textSize = 12f
                setTextColor(0xFFCCCCCC.toInt())
                setLineSpacing(0f, 1.35f)
                setPadding(0, Mono.dp(ctx, 6), 0, 0)
            })
        })

        val scroll = ScrollView(ctx).apply {
            setBackgroundColor(Mono.BG)
            isFillViewport = true
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Mono.dp(ctx, 20), Mono.dp(ctx, 16), Mono.dp(ctx, 20), Mono.dp(ctx, 16))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun section(title: String, text: String) {
            body.addView(TextView(ctx).apply {
                this.text = title
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Mono.FG)
                setPadding(0, Mono.dp(ctx, 14), 0, Mono.dp(ctx, 4))
            })
            body.addView(TextView(ctx).apply {
                this.text = text
                textSize = 13f
                setLineSpacing(0f, 1.55f)
                setTextColor(Mono.GREY_MID)
            })
        }

        fun groupTitle(title: String, subtitle: String) {
            body.addView(TextView(ctx).apply {
                text = title
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Mono.FG)
                setPadding(0, Mono.dp(ctx, 18), 0, 0)
            })
            body.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12f
                setTextColor(Mono.GREY_MID)
                setPadding(0, Mono.dp(ctx, 4), 0, Mono.dp(ctx, 2))
            })
        }

        body.addView(TextView(ctx).apply {
            text = "MOLING 是本地优先的 Android AI 自动化助手。为保障你的知情权，以下完整列出用户协议与隐私政策。"
            textSize = 13f
            setLineSpacing(0f, 1.55f)
            setTextColor(Mono.FG)
        })

        groupTitle("用户协议", "适用于官方 Android 应用；源代码同时适用 GPL-3.0。")
        LegalTexts.userAgreementSections.forEach { section(it.title, it.body) }

        body.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(1, Mono.dp(ctx, 8))
        })
        groupTitle("隐私政策", "说明本地数据、权限用途与第三方传输。")
        LegalTexts.privacySections.forEach { section(it.title, it.body) }

        body.addView(TextView(ctx).apply {
            text = "生效日期：${LegalTexts.EFFECTIVE_DATE}\n完整文本也会随开源仓库的 TERMS.md 与 PRIVACY.md 一并提供。"
            textSize = 12f
            setTextColor(Mono.GREY_MID)
            setPadding(0, Mono.dp(ctx, 20), 0, Mono.dp(ctx, 8))
        })

        root.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.BG)
            setPadding(Mono.dp(ctx, 20), Mono.dp(ctx, 10), Mono.dp(ctx, 20), Mono.dp(ctx, 18))
            if (readOnly) {
                addView(TextView(ctx).apply {
                    text = "返回"
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Mono.WHITE)
                    setPadding(0, Mono.dp(ctx, 14), 0, Mono.dp(ctx, 14))
                    background = Mono.solid(ctx, Mono.FG, 6)
                    setOnClickListener { finish() }
                })
            } else {
                addView(TextView(ctx).apply {
                    text = "同意并继续"
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Mono.WHITE)
                    setPadding(0, Mono.dp(ctx, 14), 0, Mono.dp(ctx, 14))
                    background = Mono.solid(ctx, Mono.FG, 6)
                    setOnClickListener {
                        Disclaimer.accept(ctx)
                        startActivity(Intent(ctx, ChatActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                    }
                })
                addView(TextView(ctx).apply {
                    text = "不同意，退出应用"
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(Mono.FG)
                    setPadding(0, Mono.dp(ctx, 13), 0, Mono.dp(ctx, 13))
                    background = Mono.box(ctx, Mono.BG, 6, Mono.FG, 1)
                    setOnClickListener { exitApp() }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = Mono.dp(ctx, 10) }
                })
            }
        })
        setContentView(root)
    }

    private fun exitApp() {
        finishAffinity()
        android.os.Handler(mainLooper).postDelayed({
            System.exit(0)
        }, 260)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (readOnly) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
        // 首次同意页禁止返回绕过；只能同意或退出。
    }
}
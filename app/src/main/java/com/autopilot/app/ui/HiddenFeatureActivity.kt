package com.autopilot.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.ArrayDeque

object HiddenFeatureGate {
    private const val WINDOW_MS = 60_000L
    private const val NEED = 5
    private val cancelTimes = ArrayDeque<Long>()

    @Synchronized
    fun onCancel(): Boolean {
        val now = SystemClock.elapsedRealtime()

        if (cancelTimes.isNotEmpty() && now - cancelTimes.first() > WINDOW_MS) cancelTimes.clear()
        cancelTimes.addLast(now)
        if (cancelTimes.size >= NEED) {
            cancelTimes.clear()
            return true
        }
        return false
    }

    @Synchronized
    fun reset() {
        cancelTimes.clear()
    }
}

class HiddenFeatureActivity : AppCompatActivity() {

    companion object {
        private const val INITIAL_MESSAGE = "都说了别进来，里面真的什么也没有，除非你先把密码破解了。"
    }

    private var wrongCount = 0
    private var messageView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra("secret", false)) showSecretPage() else showPasswordPage()
    }

    /** 每次离开隐藏功能页，本次停留的“生命”立即结束：错误次数与提示文案一起清零。 */
    private fun resetWrongSession() {
        wrongCount = 0
        try {
            messageView?.text = INITIAL_MESSAGE
        } catch (_: Exception) {}
        try {
            getSharedPreferences("hidden_feature", Context.MODE_PRIVATE)
                .edit().remove("wrong_count").apply()
        } catch (_: Exception) {}
    }

    override fun onStop() {
        resetWrongSession()
        super.onStop()
    }

    override fun onDestroy() {
        resetWrongSession()
        super.onDestroy()
    }

    private fun showSecretPage() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Ui.bgColor(this@HiddenFeatureActivity))
        }
        root.addView(Ui.text(this, "都说了真的没有啊，哎，还不听劝。(≖_≖ )", 30, Ui.textColor(this, false), bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@HiddenFeatureActivity, 28), 0,
                Ui.dp(this@HiddenFeatureActivity, 28), 0)
            setLineSpacing(Ui.dp(this@HiddenFeatureActivity, 8).toFloat(), 1f)
        })
        setContentView(root)
    }

    private fun showPasswordPage() {
        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(ctx))
            setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 36), Ui.dp(ctx, 24), Ui.dp(ctx, 24))
        }

        root.addView(Ui.text(ctx, "隐藏功能", 24, Ui.textColor(ctx, false), bold = true))

        val message = Ui.text(
            ctx,
            INITIAL_MESSAGE,
            15,
            Ui.textColor(ctx, false)
        ).apply {
            setPadding(0, Ui.dp(ctx, 14), 0, Ui.dp(ctx, 24))
            setLineSpacing(Ui.dp(ctx, 4).toFloat(), 1f)
        }
        messageView = message
        root.addView(message)

        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(4))
            hint = "输入4位密码"
            gravity = Gravity.CENTER
            textSize = 22f
            setSingleLine(true)
            setTextColor(Ui.textColor(ctx, false))
            setHintTextColor(Ui.textColor(ctx, true))
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 14))
            background = GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 14).toFloat()
                setColor(Ui.cardColor(ctx))
                setStroke(Ui.dp(ctx, 1), 0x33808080)
            }
        }
        root.addView(input, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancelBtn = makeButton(ctx, "取消", Ui.cardColor(ctx), Ui.textColor(ctx, false))
        val okBtn = makeButton(ctx, "确认", 0xFF4F6BFF.toInt(), 0xFFFFFFFF.toInt())
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, Ui.dp(ctx, 50), 1f).apply {
            rightMargin = Ui.dp(ctx, 10)
        })
        btnRow.addView(okBtn, LinearLayout.LayoutParams(0, Ui.dp(ctx, 50), 1f))
        root.addView(btnRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = Ui.dp(ctx, 18)
        })

        okBtn.setOnClickListener {
            val code = input.text.toString().trim()
            if (code.length != 4) {
                Toast.makeText(ctx, "请输入4位密码", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            input.text.clear()
            wrongCount += 1
            val n = wrongCount
            message.text = when {
                n <= 4 -> "真的没有"
                n == 5 -> "真的没有了，你去一边玩去吧。"
                n <= 9 -> "别按了o(´^｀)o"
                else -> "晕了，晕了。"
            }
        }

        cancelBtn.setOnClickListener {
            val secret = HiddenFeatureGate.onCancel()
            if (secret) {
                HiddenFeatureGate.reset()
                startActivity(Intent(ctx, HiddenFeatureActivity::class.java).putExtra("secret", true))
            }
            finish()
        }

        val scroll = ScrollView(ctx).apply {
            addView(root)
        }
        setContentView(scroll)

        input.requestFocus()
    }

    private fun makeButton(ctx: Context, label: String, bg: Int, fg: Int): TextView =
        TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 15f
            isClickable = true
            setTextColor(fg)
            background = GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 14).toFloat()
                setColor(bg)
                setStroke(Ui.dp(ctx, 1), 0x22808080)
            }
        }
}

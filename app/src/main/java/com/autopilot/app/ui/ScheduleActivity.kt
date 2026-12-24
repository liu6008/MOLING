package com.autopilot.app.ui

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.autopilot.app.core.ScheduleManager

class ScheduleActivity : AppCompatActivity() {

    private lateinit var listBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var emptyView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 20_000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6))
        }
        val back = TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(0xFF1A1C25.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "定时指令"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF1A1C25.toInt())
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = dp(4); layoutParams = lp
        }
        val add = TextView(this).apply {
            text = "＋ 新增"; textSize = 14f; setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(8)
            )
            background = round(0xFF4D6BFE.toInt(), dp(18))
            setOnClickListener { ScheduleAiDialog.show(this@ScheduleActivity, onChanged = { render() }) }
        }
        bar.addView(back); bar.addView(title); bar.addView(add)
        root.addView(bar)
        root.addView(divider())

        scroll = ScrollView(this)
        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        emptyView = TextView(this).apply {
            text = "还没有定时指令\n\n点右上角「＋ 新增」\n到点会自动把指令发给 AI 执行"
            textSize = 14f; gravity = Gravity.CENTER
            setTextColor(0xFF8A8F9C.toInt())
            visibility = View.GONE
        }
        scroll.addView(listBox)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(emptyView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); render(); handler.postDelayed(refreshTask, 20_000) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refreshTask) }

    private fun render() {
        listBox.removeAllViews()
        val items = ScheduleManager.list(this)
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        scroll.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        for (item in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(14), dp(14))
                background = round(0xFFF4F4F6.toInt(), dp(16))
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(12); layoutParams = lp
            }
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            left.addView(TextView(this).apply {
                text = "%02d:%02d".format(item.hour, item.minute)
                textSize = 24f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (item.enabled) 0xFF1A1C25.toInt() else 0xFFB4B7C0.toInt())
            })
            left.addView(TextView(this).apply {
                text = ScheduleManager.nextText(item)
                textSize = 12f; setTextColor(0xFF4D6BFE.toInt())
                setPadding(0, dp(3), 0, dp(3))
            })
            left.addView(TextView(this).apply {
                text = item.message; textSize = 14f
                setTextColor(if (item.enabled) 0xFF555A66.toInt() else 0xFFB4B7C0.toInt())
                maxLines = 3
            })
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            }
            val sw = SwitchCompat(this).apply {
                isChecked = item.enabled
                setOnCheckedChangeListener { _, checked ->
                    ScheduleManager.setEnabled(this@ScheduleActivity, item, checked); render()
                }
            }
            val del = TextView(this).apply {
                text = "🗑 删除"; textSize = 12f; setTextColor(0xFF8A8F9C.toInt())
                setPadding(0, dp(8), 0, 0)
                setOnClickListener {
                    ScheduleManager.remove(this@ScheduleActivity, item.id); render()
                }
            }
            right.addView(sw); right.addView(del)
            card.addView(left); card.addView(right)
            listBox.addView(card)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun divider() = View(this).apply {
        setBackgroundColor(0xFFF0F0F2.toInt())
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
    }
    private fun round(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        this.cornerRadius = radius.toFloat(); setColor(color)
    }
}

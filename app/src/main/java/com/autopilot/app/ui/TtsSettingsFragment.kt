package com.autopilot.app.ui

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.autopilot.app.tts.TtsStore

/**
 * 朗读与音色设置（精简版）：
 * 服务商、密钥、模型、接口地址、音色、风格、输出格式、流式输出和自动播放，
 * 统一在「API 技能管理中心 → 语音合成」配置，避免两套入口互相覆盖。
 * 这里只保留旧版独有的两项：缓存文件保留天数、AI 自选发言人/风格开关。
 */
class TtsSettingsFragment : Fragment() {

    private lateinit var keepDaysInput: EditText
    private lateinit var aiDecideSw: Switch

    override fun onCreateView(
        inflater: android.view.LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val root = ScrollView(ctx)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 30))
        }
        root.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        col.addView(Ui.text(ctx, "朗读与音色设置", 18, bold = true))
        col.addView(Ui.text(ctx, "服务商、密钥、模型、音色、风格、流式输出已统一到「设置 → 功能与扩展 → API 技能管理中心 → 语音合成」，这里不再重复设置，避免两套配置互相覆盖。", 12, Ui.textColor(ctx, true)).apply {
            setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 12))
        })

        keepDaysInput = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "默认 7 天"
            setText(TtsStore.keepDays(ctx).toString())
        }
        col.addView(labelRow(ctx, "朗读缓存保留天数", "合成过的音频缓存多少天后自动清理，重播相同内容会直接使用缓存", keepDaysInput))

        aiDecideSw = Switch(ctx).apply { isChecked = TtsStore.aiDecide(ctx) }
        col.addView(switchRow(ctx, "AI 自选发言人/风格", "开 = AI 可按需要自行选择音色和风格；关 = 固定使用你在语音合成配置里的音色和风格", aiDecideSw))

        val saveBtn = Ui.pill(ctx, "保存设置", 0xFF3B82F6.toInt())
        saveBtn.setOnClickListener {
            val days = keepDaysInput.text.toString().trim().toIntOrNull()
            if (days == null || days < 1) {
                Toast.makeText(ctx, "请输入大于 0 的保留天数", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            TtsStore.setKeepDays(ctx, days)
            TtsStore.setAiDecide(ctx, aiDecideSw.isChecked)
            Toast.makeText(ctx, "已保存", Toast.LENGTH_SHORT).show()
        }
        col.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 48)).apply {
            topMargin = Ui.dp(ctx, 16)
        })
        return root
    }

    private fun labelRow(ctx: Context, title: String, desc: String, view: View): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 8))
        col.addView(Ui.text(ctx, title, 14, bold = true))
        col.addView(Ui.text(ctx, desc, 11, Ui.textColor(ctx, true)).apply {
            setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 6))
        })
        col.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return col
    }

    private fun switchRow(ctx: Context, title: String, desc: String, sw: Switch): View {
        val row = Ui.hRow(ctx)
        row.setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 10))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.text(ctx, title, 14, bold = true))
        col.addView(Ui.text(ctx, desc, 11, Ui.textColor(ctx, true)))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        return row
    }
}

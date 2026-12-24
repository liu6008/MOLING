package com.autopilot.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.autopilot.app.MainActivity
import com.autopilot.app.R
import com.autopilot.app.core.AutomationService
import com.autopilot.app.core.ShizukuManager
import com.autopilot.app.data.Store
import com.autopilot.app.engine.TaskEngine

class HomeFragment : Fragment() {

    private var rootView: View? = null

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, savedInstanceState: android.os.Bundle?): View {
        rootView = buildUi()
        return rootView!!
    }

    override fun onResume() {
        super.onResume()
        val old = rootView
        val parent = old?.parent as? ViewGroup ?: return
        rootView = buildUi()
        val idx = parent.indexOfChild(old)
        parent.removeView(old)
        parent.addView(rootView, idx)
    }

    private fun buildUi(): View {
        val ctx = requireContext()
        val scroll = ScrollView(ctx).apply { setBackgroundColor(Ui.bgColor(ctx)); isFillViewport = true }
        val root = Ui.vRow(ctx)
        scroll.addView(root)

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        }
        header.addView(Ui.text(ctx, "AI 自动化助手", 24, bold = true))
        root.addView(header)

        val sub = Ui.text(ctx, "Shizuku + 无障碍 · 智能自动化工作台", 13, Ui.textColor(ctx, true))
        sub.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        root.addView(sub)

        root.addView(chatBanner(ctx))

        root.addView(Ui.sectionTitle(ctx, "权限状态"))
        val shizukuOk = ShizukuManager.isReady()
        root.addView(permissionRow(ctx, "Shizuku 服务", if (shizukuOk) "已授权 · 可执行高级操作" else "未授权 · 点击前往授权", shizukuOk) {
            if (!shizukuOk) ShizukuManager.requestPermission(requireActivity())
        })
        root.addView(permissionRow(ctx, "无障碍服务", if (AutomationService.isRunning()) "已开启 · 界面自动化可用" else "未开启 · 点击前往开启", AutomationService.isRunning()) {
            if (AutomationService.isRunning()) { toast("无障碍服务已开启"); return@permissionRow }
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("开启无障碍服务")
                .setMessage("""无障碍服务用于：
• 读取屏幕内容，识别界面元素
• 模拟点击、滑动、输入文本
• 辅助 AI 完成自动化任务

开启步骤：
1. 在系统设置中找到「无障碍」
2. 找到「已下载的服务」或「AI 自动化助手」
3. 点击开启并确认

MIUI 用户：设置 → 更多设置 → 无障碍 → 已下载的应用""")
                .setPositiveButton("去开启") { _, _ ->
                    try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (e: Exception) { toast("无法打开无障碍设置") }
                }
                .setNegativeButton("取消", null)
                .show()
        })
        root.addView(permissionRow(ctx, "所有文件访问权限",
            if (com.autopilot.app.util.AllFilesAccess.hasAccess(ctx)) "已授予 · 可读写 /sdcard 任意目录"
            else "未授予 · 文件工具只能写 Documents/Download", com.autopilot.app.util.AllFilesAccess.hasAccess(ctx)) {
            if (com.autopilot.app.util.AllFilesAccess.hasAccess(ctx)) { toast("已授予所有文件访问权限"); return@permissionRow }
            com.autopilot.app.util.AllFilesAccess.request(requireActivity())
        })
        root.addView(permissionRow(ctx, "无线调试 (ADB)", "Android 11+ 无线调试引导，详见设置页", true, isInfo = true) {
            switchTab(R.id.nav_settings)
        })

        root.addView(Ui.sectionTitle(ctx, "快捷操作"))
        val quick = Ui.card(ctx)
        quick.addView(actionRow(ctx, "▶ 运行示例任务", "翻译 + 文本生成演示（需配置模型）") { runSample() })
        quick.addView(divider(ctx))
        quick.addView(actionRow(ctx, "■ 停止当前任务", "停止正在执行的任务") { TaskEngine.stop() })
        root.addView(quick)

        root.addView(Ui.sectionTitle(ctx, "今日统计"))
        val stats = Store.getStats()
        val statCard = Ui.card(ctx)
        val statRow = Ui.hRow(ctx)
        statRow.addView(statBlock(ctx, "成功", stats.todaySuccess, 0xFF00B894.toInt()))
        statRow.addView(statBlock(ctx, "失败", stats.todayFail, 0xFF8A8F9C.toInt()))
        statRow.addView(statBlock(ctx, "累计运行", stats.totalRuns, 0xFF1A1C25.toInt()))
        statCard.addView(statRow)
        root.addView(statCard)

        root.addView(Ui.sectionTitle(ctx, "设备信息"))
        val infoCard = Ui.card(ctx)
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        infoCard.addView(infoRow(ctx, "设备", "${Build.BRAND} ${Build.MODEL}"))
        infoCard.addView(divider(ctx))
        infoCard.addView(infoRow(ctx, "系统", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"))
        infoCard.addView(divider(ctx))
        infoCard.addView(infoRow(ctx, "电量", "$battery%"))
        infoCard.addView(divider(ctx))
        infoCard.addView(infoRow(ctx, "架构", if (Build.SUPPORTED_ABIS.isNotEmpty()) Build.SUPPORTED_ABIS[0] else "未知"))
        root.addView(infoCard)

        root.addView(Ui.sectionTitle(ctx, "最近运行"))
        val history = Store.getHistory()
        if (history.isEmpty()) {
            root.addView(emptyHint(ctx, "暂无运行记录，去对话页让 AI 帮你执行一个任务吧"))
        } else {
            val hCard = Ui.card(ctx)
            history.take(5).forEachIndexed { i, r ->
                if (i > 0) hCard.addView(divider(ctx))
                val row = Ui.hRow(ctx)
                row.addView(Ui.text(ctx, if (r.success) "✔" else "✘", 16, if (r.success) 0xFF1A1C25.toInt() else 0xFF8A8F9C.toInt(), true))
                val col = Ui.vRow(ctx)
                col.addView(Ui.text(ctx, r.taskName, 14, bold = true))
                val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(r.time))
                col.addView(Ui.text(ctx, "$time · ${r.durationMs / 1000}s", 12, Ui.textColor(ctx, true)))
                row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 8))
                hCard.addView(row)
            }
            root.addView(hCard)
        }

        root.addView(Ui.sectionTitle(ctx, "提示词库"))
        val prompts = Store.getPrompts()
        if (prompts.isEmpty()) {
            root.addView(emptyHint(ctx, "暂无提示词，可在“提示词”页创建模板"))
        } else {
            val pCard = Ui.card(ctx)
            prompts.take(4).forEachIndexed { i, p ->
                if (i > 0) pCard.addView(divider(ctx))
                val row = Ui.hRow(ctx)
                row.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 8))
                row.addView(Ui.text(ctx, p.name, 14, bold = true),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(Ui.pill(ctx, p.category, 0xFF1A1C25.toInt()))
                pCard.addView(row)
            }
            root.addView(pCard)
        }

        root.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 24)) })
        return scroll
    }

    private fun chatBanner(ctx: Context): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 18), Ui.dp(ctx, 18), Ui.dp(ctx, 18))
            val bg = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F6BFF.toInt(), 0xFF3D56D8.toInt())
            ).apply { cornerRadius = Ui.dp(ctx, 18).toFloat() }
            background = bg
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(Ui.dp(ctx, 16), Ui.dp(ctx, 12), Ui.dp(ctx, 16), Ui.dp(ctx, 4))
            layoutParams = lp
            setOnClickListener {
                try {
                    startActivity(Intent(ctx, com.autopilot.app.ChatActivity::class.java))
                } catch (e: Exception) { toast("无法打开对话页") }
            }
        }
        val icon = TextView(ctx).apply {
            text = "AI"
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12))
            val circle = android.graphics.drawable.GradientDrawable()
            circle.shape = android.graphics.drawable.GradientDrawable.OVAL
            circle.setColor(0x33FFFFFF.toInt())
            background = circle
        }
        val col = Ui.vRow(ctx)
        col.addView(Ui.text(ctx, "AI 对话", 19, 0xFFFFFFFF.toInt(), bold = true))
        col.addView(Ui.text(ctx, "与 AI 直接对话、发送指令，实时执行", 13, 0xE6FFFFFF.toInt()))
        col.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(Ui.dp(ctx, 14), 0, 0, 0)
        }
        card.addView(icon)
        card.addView(col)
        card.addView(Ui.text(ctx, "›", 30, 0xFFFFFFFF.toInt()))
        return card
    }

    private fun emptyHint(ctx: Context, s: String): View {
        val t = Ui.text(ctx, s, 13, Ui.textColor(ctx, true))
        t.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        return t
    }

    private fun permissionRow(ctx: Context, title: String, sub: String, ok: Boolean, isInfo: Boolean = false, onClick: () -> Unit): View {
        val card = Ui.card(ctx, padding = 14)
        val row = Ui.hRow(ctx)
        val dot = View(ctx).apply {
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor(if (ok) 0xFF00B894.toInt() else if (isInfo) 0xFF1A1C25.toInt() else 0xFFFF9F43.toInt())
            background = g
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 12), Ui.dp(ctx, 12))
        }
        row.addView(dot)
        val col = Ui.vRow(ctx)
        col.addView(Ui.text(ctx, title, 15, bold = true))
        col.addView(Ui.text(ctx, sub, 12, Ui.textColor(ctx, true)))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(Ui.dp(ctx, 12), 0, 0, 0)
        })
        row.addView(Ui.text(ctx, if (ok) "已就绪" else "去设置 ›", 12, if (ok) 0xFF00B894.toInt() else 0xFF1A1C25.toInt()))
        card.addView(row)
        card.setOnClickListener { onClick() }
        return card
    }

    private fun actionRow(ctx: Context, title: String, sub: String, onClick: () -> Unit): View {
        val row = Ui.hRow(ctx)
        row.setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 10))
        val col = Ui.vRow(ctx)
        col.addView(Ui.text(ctx, title, 15, bold = true))
        col.addView(Ui.text(ctx, sub, 12, Ui.textColor(ctx, true)))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { onClick() }
        return row
    }

    private fun statBlock(ctx: Context, label: String, value: Int, color: Int): View {
        val col = Ui.vRow(ctx)
        col.gravity = Gravity.CENTER
        col.addView(Ui.text(ctx, value.toString(), 22, color, true))
        col.addView(Ui.text(ctx, label, 12, Ui.textColor(ctx, true)))
        col.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        return col
    }

    private fun infoRow(ctx: Context, label: String, value: String): View {
        val row = Ui.hRow(ctx)
        row.setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6))
        row.addView(Ui.text(ctx, label, 13, Ui.textColor(ctx, true)))
        row.addView(Ui.text(ctx, value, 13, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { gravity = Gravity.END })
        return row
    }

    private fun divider(ctx: Context): View = View(ctx).apply {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        lp.setMargins(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 8))
        layoutParams = lp
        setBackgroundColor(0xFFF4F4F6.toInt())
    }

    private fun switchTab(id: Int) {
        (activity as? MainActivity)?.switchToTab(id)
    }

    private fun runSample() {
        val task = Store.getTasks().firstOrNull { it.name == "示例·翻译与总结" }
        if (task == null) { toast("示例任务未找到，可直接在对话页让 AI 执行任务"); return }
        if (TaskEngine.running) { toast("已有任务在运行"); return }
        TaskEngine.onTaskEnd = { ok, msg ->
            toast(if (ok) "示例任务完成" else "示例任务失败: $msg")
            TaskEngine.onTaskEnd = null
        }
        TaskEngine.run(lifecycleScope, task)
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(requireContext(), s, android.widget.Toast.LENGTH_SHORT).show()
    }
}

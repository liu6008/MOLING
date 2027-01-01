package com.autopilot.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.activity.result.contract.ActivityResultContracts
import com.autopilot.app.MainActivity
import com.autopilot.app.R
import com.autopilot.app.core.DeepSeekApi
import com.autopilot.app.core.AutomationService
import com.autopilot.app.core.ShizukuManager
import com.autopilot.app.core.ShellGuard
import com.autopilot.app.core.UpdateManager
import com.autopilot.app.data.Store
import com.autopilot.app.data.BackupManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

private const val REQ_WORKSPACE_SETTINGS = 4301

class SettingsFragment : Fragment() {

    private val importBackupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) promptImportBackup(uri)
    }

    private val commonPermLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (!isAdded) return@registerForActivityResult
        val granted = result.values.count { it }
        toast(if (result.isNotEmpty() && granted == result.size) "常用权限已全部授予"
              else "已授予 $granted/${result.size} 项；未弹出的权限可到系统应用权限里手动开启")
        refreshUI()
    }

    override fun onResume() {
        super.onResume()

        UpdateManager.resumePendingInstall(requireActivity())
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: android.view.ViewGroup?, savedInstanceState: android.os.Bundle?): View {
        val ctx = requireContext()
        val page = arguments?.getString("page")
        val scroll = ScrollView(ctx).apply { setBackgroundColor(Ui.bgColor(ctx)) }
        val root = Ui.vRow(ctx)
        scroll.addView(root)

        when (page) {
            "look" -> buildLook(ctx, root)
            "chat" -> buildChat(ctx, root)
            "perm" -> buildPerm(ctx, root)
            "func" -> buildFunc(ctx, root)
            "data" -> buildData(ctx, root)
            "help" -> buildHelp(ctx, root)
            "dev" -> buildDev(ctx, root)
            else -> buildOverview(ctx, root)
        }
        return scroll
    }

    private fun head(ctx: Context, root: LinearLayout, title: String, sub: String? = null) {
        root.addView(Ui.text(ctx, title, 24, bold = true).apply {
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        })
        if (sub != null) root.addView(Ui.text(ctx, sub, 12, Ui.textColor(ctx, true)).apply {
            setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        })
    }

    private fun openPage(ctx: Context, page: String, title: String) {
        startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
            .putExtra("fragment", "settings")
            .putExtra("page", page)
            .putExtra("title", title))
    }

    private fun permSummary(ctx: Context): String {
        val a = if (AutomationService.isRunning()) "无障碍✓" else "无障碍!"
        val c = if (ShizukuManager.isReady()) "Shizuku✓" else "Shizuku!"
        return "$a · $c"
    }

    private fun buildOverview(ctx: Context, root: LinearLayout) {
        head(ctx, root, "设置", "按用途分组，也可以直接搜索")

        val til = androidx.appcompat.widget.AppCompatEditText(ctx).apply {
            hint = "搜索设置项，例如：压缩 / 语音 / 权限"
            setSingleLine(true)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 14).toFloat()
                setColor(Ui.cardColor(ctx))
                setStroke(Ui.dp(ctx, 1), 0x22808080)
            }
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 12), Ui.dp(ctx, 16), Ui.dp(ctx, 12))
            setTextColor(Ui.textColor(ctx, false))
            setHintTextColor(Ui.textColor(ctx, true))
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        root.addView(til, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(ctx, 20), Ui.dp(ctx, 10), Ui.dp(ctx, 20), Ui.dp(ctx, 2))
        })

        val results = Ui.card(ctx, padding = 6).apply { visibility = View.GONE }
        root.addView(results)

        val body = Ui.vRow(ctx)
        root.addView(body)

        til.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString()?.trim().orEmpty()
                results.removeAllViews()
                if (q.isBlank()) {
                    results.visibility = View.GONE
                    body.visibility = View.VISIBLE
                    return
                }
                body.visibility = View.GONE
                val hits = settingIndex(ctx).filter {
                    it.title.contains(q, true) || it.path.contains(q, true) || it.keywords.contains(q, true)
                }.take(20)
                if (hits.isEmpty()) {
                    results.addView(Ui.text(ctx, "没找到「$q」相关的设置项", 13, Ui.textColor(ctx, true)).apply {
                        setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 14), Ui.dp(ctx, 14), Ui.dp(ctx, 14))
                    })
                } else {
                    hits.forEachIndexed { i, e ->
                        if (i > 0) results.addView(divider(ctx))
                        results.addView(settingRow(ctx, e.title, e.path) { e.action() })
                    }
                }
                results.visibility = View.VISIBLE
            }
        })

        body.addView(Ui.sectionTitle(ctx, "常用"))
        val quick = Ui.card(ctx, padding = 6)
        quick.addView(settingRow(ctx, "权限与自动化", permSummary(ctx)) { openPage(ctx, "perm", "权限与自动化") })
        quick.addView(divider(ctx))
        quick.addView(settingRow(ctx, "聊天与记忆", "记忆压缩 · 压缩模型 · 系统提示词") { openPage(ctx, "chat", "聊天与记忆") })
        quick.addView(divider(ctx))
        quick.addView(settingRow(ctx, "外观与个性化", "主题色 · 深色模式 · 首页图片与头像") { openPage(ctx, "look", "外观与个性化") })
        quick.addView(divider(ctx))
        quick.addView(settingRow(ctx, "工作区（工作模式）", workspaceLabel()) { pickWorkspace() })
        body.addView(quick)

        body.addView(Ui.sectionTitle(ctx, "扩展与工具"))
        val ext = Ui.card(ctx, padding = 6)
        ext.addView(settingRow(ctx, "📖 使用说明", "全部功能、工具用法与常用组合，带可点击目录") {
            startActivity(Intent(ctx, UserManualActivity::class.java))
        })
        ext.addView(divider(ctx))
        ext.addView(settingRow(ctx, "功能与扩展", "API 技能管理中心 · AI 日记本") { openPage(ctx, "func", "功能与扩展") })
        ext.addView(divider(ctx))
        ext.addView(settingRow(ctx, "实验室", "工具开关、工具启用管理、调试工具") {
            startActivity(Intent(ctx, TestLabActivity::class.java))
        })
        body.addView(ext)

        body.addView(Ui.sectionTitle(ctx, "数据与系统"))
        val sys = Ui.card(ctx, padding = 6)
        sys.addView(settingRow(ctx, "数据与备份", "导出/导入配置 · 清除运行历史 · 8 个记忆库 · 自动备份") { openPage(ctx, "data", "数据与备份") })
        sys.addView(divider(ctx))
        sys.addView(settingRow(ctx, "开发者选项", "运行日志、详细日志（全量抓取）等排障工具") { openPage(ctx, "dev", "开发者选项") })
        sys.addView(divider(ctx))
        sys.addView(settingRow(ctx, "帮助与关于", "无线调试引导 · 使用手册 · 隐私政策 · 退出应用") { openPage(ctx, "help", "帮助与关于") })
        sys.addView(divider(ctx))
        sys.addView(settingRow(ctx, "检查更新", "当前 v${UpdateManager.currentVersionName()}（${UpdateManager.currentVersionCode()}）· 检查是否有新版本") { UpdateDialog.checkAndShow(requireActivity()) })
        body.addView(sys)

        body.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 24)) })
    }

    private data class SettingEntry(
        val title: String,
        val path: String,
        val keywords: String,
        val action: () -> Unit
    )

    private fun settingIndex(ctx: Context): List<SettingEntry> = listOf(

        SettingEntry("无障碍服务", "权限与自动化", "无障碍 自动化 手势 点击 滑动 服务", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("Shizuku 授权", "权限与自动化", "shizuku adb 无线调试 授权 shell", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("Termux 集成", "权限与自动化", "termux 命令 run_command 终端", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("忽略电池优化", "权限与自动化", "电池 省电 后台 被杀 保活", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("通知访问权限", "权限与自动化", "通知 读取 通知栏", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("所有文件访问权限", "权限与自动化", "文件 存储 读写 目录", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("MIUI 自启动引导", "权限与自动化", "miui 小米 自启动 后台 保活", { openPage(ctx, "perm", "权限与自动化") }),
        SettingEntry("最大执行回合", "权限与自动化", "回合 轮数 自动 思考 工具调用", { openPage(ctx, "perm", "权限与自动化") }),

        SettingEntry("记忆压缩", "聊天与记忆", "压缩 摘要 记忆 上下文 节省", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("压缩模型", "聊天与记忆", "压缩 模型 摘要", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("压缩触发字符数", "聊天与记忆", "压缩 字符 阈值 触发", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("压缩提示词", "聊天与记忆", "压缩 提示词 摘要 模板", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("上下文折叠", "聊天与记忆", "上下文 折叠 轮 自定义 自动", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("系统提示词", "聊天与记忆", "提示词 system 角色 设定", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("恢复默认提示词", "聊天与记忆", "恢复 默认 重置 提示词", { openPage(ctx, "chat", "聊天与记忆") }),
        SettingEntry("提示词模板管理", "聊天与记忆", "模板 提示词 管理", { openPage(ctx, "chat", "聊天与记忆") }),

        SettingEntry("主题色", "外观与个性化", "主题 颜色 蓝 紫 绿 橙 配色", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("深色模式", "外观与个性化", "深色 暗色 夜间 浅色 跟随系统", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("图片与头像", "外观与个性化", "头像 图片 首页 背景 照片", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("隐藏工具输入输出详情", "外观与个性化", "隐藏 工具 输入 输出 详情 简化 正在执行", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("流式输出", "外观与个性化", "流式 输出 完整输出 一次性 边生成边显示", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("工作区", "聊天与记忆", "工作区 工作目录 工作模式 workspace 文件夹 修改范围", { pickWorkspace() }),
        SettingEntry("使用说明", "帮助与关于", "使用说明 说明书 使用手册 教程 指南 工具大全 目录 怎么用", {
            startActivity(Intent(ctx, UserManualActivity::class.java))
        }),
        SettingEntry("悬浮窗", "外观与个性化", "悬浮窗 悬浮 图标 大小 尺寸 透明度 圆角 拖动 自动消失 文字", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("触摸提示点", "外观与个性化", "触摸 点击 提示 小黑点 无障碍 手指 大小", { openPage(ctx, "look", "外观与个性化") }),
        SettingEntry("触摸提示点大小", "外观与个性化", "触摸 小黑点 大小 芝麻 黄豆", { openPage(ctx, "look", "外观与个性化") }),

        SettingEntry("API 技能管理中心", "功能与扩展", "api 技能 密钥 模型 配置 管理", {
            startActivity(Intent(ctx, ApiSkillCenterActivity::class.java))
        }),
        SettingEntry("联网搜索", "功能与扩展 › API 技能", "搜索 search 联网 网页 查资料", {
            startActivity(Intent(ctx, ApiSkillListActivity::class.java).putExtra("skill", com.autopilot.app.data.ApiSkills.SEARCH))
        }),
        SettingEntry("网页抓取", "功能与扩展 › API 技能", "抓取 fetch 网页 正文 markdown", {
            startActivity(Intent(ctx, ApiSkillListActivity::class.java).putExtra("skill", com.autopilot.app.data.ApiSkills.FETCH))
        }),
        SettingEntry("文档识别", "功能与扩展 › API 技能", "ocr 识别 文字 pdf 扫描 图片 文档", {
            startActivity(Intent(ctx, ApiSkillListActivity::class.java).putExtra("skill", com.autopilot.app.data.ApiSkills.OCR))
        }),
        SettingEntry("语音合成", "功能与扩展 › API 技能", "语音 tts 朗读 合成 edge 微软 mimo deepseek 讯飞", {
            startActivity(Intent(ctx, ApiSkillListActivity::class.java).putExtra("skill", com.autopilot.app.data.ApiSkills.TTS))
        }),
        SettingEntry("朗读与音色设置", "功能与扩展", "朗读 语音 缓存保留天数 保留 自选发言人 自选音色", {
            startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
                .putExtra("fragment", "tts").putExtra("title", "朗读与音色设置"))
        }),
        SettingEntry("AI 日记本", "功能与扩展", "日记 diary 记录", {
            startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
                .putExtra("fragment", "diary").putExtra("title", "AI自己的日记本"))
        }),
        SettingEntry("实验室", "功能与扩展", "工具 调试 测试 开关", {
            startActivity(Intent(ctx, TestLabActivity::class.java))
        }),

        SettingEntry("一键备份全部内容", "数据与备份", "导出 全量备份 加密 压缩包 mlbak 密码 密钥", { openPage(ctx, "data", "数据与备份") }),
        SettingEntry("导入备份", "数据与备份", "导入 恢复 全量 mlbak 密码 换机", { openPage(ctx, "data", "数据与备份") }),
        SettingEntry("调整记忆", "数据与备份", "记忆 编辑 长期 记忆库", { openPage(ctx, "data", "数据与备份") }),
        SettingEntry("记忆自动备份", "数据与备份", "备份 自动 记忆 恢复", { openPage(ctx, "data", "数据与备份") }),
        SettingEntry("清除运行历史", "数据与备份", "清除 历史 统计 记录", { openPage(ctx, "data", "数据与备份") }),

        SettingEntry("开发者选项", "开发者选项", "日志 排障 debug 调试", { openPage(ctx, "dev", "开发者选项") }),
        SettingEntry("详细日志", "开发者选项", "全量日志 抓取 排障", { openPage(ctx, "dev", "开发者选项") }),
        SettingEntry("使用手册", "帮助与关于", "手册 教程 说明 怎么用", { openPage(ctx, "help", "帮助与关于") }),
        SettingEntry("隐私政策", "帮助与关于", "隐私 数据 合规 安全 用户协议 免责声明 开源许可 gpl", { openPage(ctx, "help", "帮助与关于") }),
        SettingEntry("无线调试 (ADB) 引导", "帮助与关于", "adb 无线调试 shizuku 引导", { openPage(ctx, "help", "帮助与关于") }),
        SettingEntry("检查更新", "帮助与关于", "更新 升级 新版本 版本 检查 update", { UpdateDialog.checkAndShow(requireActivity()) }),
        SettingEntry("官网首页", "帮助与关于", "官网 网站 官网首页 website", { openInBrowser(requireContext(), com.autopilot.app.core.OfficialLinks.WEBSITE) }),
        SettingEntry("开源地址", "帮助与关于", "开源 源码 github 仓库 代码 source", { openInBrowser(requireContext(), com.autopilot.app.core.OfficialLinks.SOURCE) })
    )

    private fun buildLook(ctx: Context, root: LinearLayout) {
        head(ctx, root, "外观与个性化")
        root.addView(Ui.sectionTitle(ctx, "外观"))
        val themeCard = Ui.card(ctx, padding = 6)
        themeCard.addView(settingRow(ctx, "主题色", "蓝 · 紫 · 绿 · 橙") { pickColor() })
        themeCard.addView(divider(ctx))
        themeCard.addView(settingRow(ctx, "深色模式", when (Store.getDarkMode()) { "dark" -> "深色"; "light" -> "浅色"; else -> "跟随系统" }) { pickDarkMode() })
        root.addView(themeCard)

        root.addView(Ui.sectionTitle(ctx, "首页图片与头像"))
        val persCard = Ui.card(ctx, padding = 6)
        persCard.addView(settingRow(ctx, "图片与头像", "自定义对话首页图片、聊天里 AI 的头像（1:1 照片，可随时恢复默认）") {
            startActivity(Intent(ctx, PersonalizeActivity::class.java))
        })
        root.addView(persCard)

        root.addView(Ui.sectionTitle(ctx, "聊天显示"))
        val displayCard = Ui.card(ctx, padding = 6)
        val hideToolSw = Switch(ctx).apply {
            isChecked = Store.hideToolDetail()
            setOnCheckedChangeListener { _, on -> Store.setHideToolDetail(on) }
        }
        displayCard.addView(switchRowDesc(ctx, "隐藏工具输入输出详情",
            "开（默认）：聊天里只显示「⏳ 正在执行 xxx 工具」→「✓ 执行完成 xxx 工具」，不显示工具参数和输出内容（内容仍照常发给 AI）。关：完整显示工具输入、输出气泡。",
            hideToolSw))
        displayCard.addView(divider(ctx))
        val streamSw = Switch(ctx).apply {
            isChecked = Store.streamOutput()
            setOnCheckedChangeListener { _, on -> Store.setStreamOutput(on) }
        }
        displayCard.addView(switchRowDesc(ctx, "流式输出",
            "开（默认）：边生成边显示，文字一点点出现。关：等模型整段生成完，再一次性显示完整回复；等待会久一点，但不会出现流式半截或末尾重复。",
            streamSw))
        root.addView(displayCard)

        root.addView(Ui.sectionTitle(ctx, "悬浮窗"))
        val floatCard = Ui.card(ctx, padding = 6)
        val floatSw = Switch(ctx).apply {
            isChecked = Store.floatEnable()
            setOnCheckedChangeListener { _, on ->
                if (on && !Settings.canDrawOverlays(ctx)) {
                    isChecked = false
                    toast("请先授予「显示在其他应用上层」权限")
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${ctx.packageName}")))
                    } catch (_: Exception) {}
                    return@setOnCheckedChangeListener
                }
                Store.setFloatEnable(on)

                if (on) FloatingService.start(ctx) else { FloatingStatus.detach(); FloatingService.stop(ctx) }
            }
        }
        floatCard.addView(switchRowDesc(ctx, "显示悬浮窗",
            "白色图标（默认 0.5cm，可调大到 1.5cm；默认右上角、可拖动）：只显示「正在执行 xxx 工具」「执行完成 xxx 工具」「该回合已执行完毕」，以及模型输出正文最后 20 个字；不显示工具输入输出详情。开启后退出 App 也会保留（有常驻通知保活）。",
            floatSw))
        floatCard.addView(divider(ctx))
        floatCard.addView(settingRow(ctx, "悬浮窗大小", floatSizeLabel(Store.floatSize())) { pickFloatSize() })
        floatCard.addView(divider(ctx))
        floatCard.addView(settingRow(ctx, "悬浮窗文字自动消失", floatTextHideLabel(Store.floatTextHideSec())) { pickFloatTextHide() })
        floatCard.addView(divider(ctx))
        floatCard.addView(settingRow(ctx, "悬浮窗透明度", "${Store.floatOpacity()}%（100% = 完全不透明）") { pickFloatOpacity() })
        floatCard.addView(divider(ctx))
        settingRow(ctx, "悬浮窗圆角",
            if (Store.floatCorner() == 0) "0%（正方形）"
            else if (Store.floatCorner() >= 100) "100%（圆形）"
            else "${Store.floatCorner()}%") { pickFloatCorner() }
        root.addView(floatCard)

        root.addView(Ui.sectionTitle(ctx, "无障碍触摸提示"))
        val dotCard = Ui.card(ctx, padding = 6)
        val dotSw = Switch(ctx).apply {
            isChecked = Store.touchDotEnable()
            setOnCheckedChangeListener { _, on -> Store.setTouchDotEnable(on) }
        }
        dotCard.addView(switchRowDesc(ctx, "显示触摸提示点",
            "开（默认）：AI 通过无障碍点击、长按或滑动时，先在被点的位置显示一个纯黑小圆点；3 秒没有新动作自动消失。关：不显示。不需要额外开悬浮窗权限。",
            dotSw))
        dotCard.addView(divider(ctx))
        dotCard.addView(settingRow(ctx, "触摸提示点大小", touchDotSizeLabel(Store.touchDotSizeDp())) { pickTouchDotSize() })
        root.addView(dotCard)
    }

    private fun touchDotSizeLabel(dp: Int): String {
        val level = when {
            dp <= 12 -> "小"
            dp <= 24 -> "中"
            else -> "大"
        }
        val mm = "%.1f".format(dp * 0.15875)
        return "$level · $dp（约 $mm 毫米）"
    }

    private fun pickTouchDotSize() {
        val ctx = requireContext()
        val bar = android.widget.SeekBar(ctx).apply {
            max = 32
            progress = (Store.touchDotSizeDp() - 8).coerceIn(0, 32)
        }
        val label = android.widget.TextView(ctx).apply {
            text = touchDotSizeLabel(Store.touchDotSizeDp())
            textSize = 15f
            setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = touchDotSizeLabel(progress + 8)
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), 0)
        }
        box.addView(label); box.addView(bar)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("触摸提示点大小")
            .setMessage("往左小（芝麻大小），往右大（黄豆大小），默认 16（约 2.5 毫米）。")
            .setView(box)
            .setPositiveButton("保存") { _, _ -> Store.setTouchDotSizeDp(bar.progress + 8) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun floatSizeLabel(pct: Int): String {
        val cm = 0.5 * pct / 100.0
        return "${pct}%（${"%.1f".format(cm)} cm）"
    }

    private fun floatTextHideLabel(sec: Int): String = if (sec <= 0) "不自动消失" else "$sec 秒"

    private fun pickFloatSize() {
        val ctx = requireContext()
        val bar = android.widget.SeekBar(ctx).apply {
            max = 200
            progress = (Store.floatSize() - 100).coerceIn(0, 200)
        }
        val label = android.widget.TextView(ctx).apply {
            text = floatSizeLabel(Store.floatSize())
            textSize = 15f
            setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = floatSizeLabel(progress + 100)
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), 0)
        }
        box.addView(label); box.addView(bar)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("悬浮窗大小")
            .setMessage("最左是 0.5cm（当前默认大小），最右是 1.5cm（当前的三倍）。")
            .setView(box)
            .setPositiveButton("确定") { _, _ ->
                Store.setFloatSize(bar.progress + 100)
                FloatingStatus.applyStyle(ctx)
                refreshUI()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickFloatTextHide() {
        val ctx = requireContext()
        val bar = android.widget.SeekBar(ctx).apply {
            max = 60
            progress = Store.floatTextHideSec()
        }
        val label = android.widget.TextView(ctx).apply {
            text = floatTextHideLabel(Store.floatTextHideSec())
            textSize = 15f
            setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = floatTextHideLabel(progress)
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), 0)
        }
        box.addView(label); box.addView(bar)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("悬浮窗文字自动消失")
            .setMessage("悬浮窗里的模型正文文字停止更新多少秒后自动消失；回合结束后，「该回合已执行完毕」那一行也按这个时间一起收起。拉到最左（0）表示一直显示不消失。默认 5 秒。")
            .setView(box)
            .setPositiveButton("确定") { _, _ ->
                Store.setFloatTextHideSec(bar.progress)
                refreshUI()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickFloatOpacity() {
        val ctx = requireContext()
        val bar = android.widget.SeekBar(ctx).apply {
            max = 90
            progress = (Store.floatOpacity() - 10).coerceIn(0, 90)
        }
        val label = android.widget.TextView(ctx).apply {
            text = "${Store.floatOpacity()}%"
            textSize = 15f
            setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = "${progress + 10}%"
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), 0)
        }
        box.addView(label); box.addView(bar)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("悬浮窗透明度")
            .setMessage("100% = 完全不透明，数值越小越透明。")
            .setView(box)
            .setPositiveButton("确定") { _, _ ->
                Store.setFloatOpacity(bar.progress + 10)
                FloatingStatus.applyStyle(ctx)
                refreshUI()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickFloatCorner() {
        val ctx = requireContext()
        val bar = android.widget.SeekBar(ctx).apply {
            max = 100
            progress = Store.floatCorner()
        }
        val label = android.widget.TextView(ctx).apply {
            text = if (Store.floatCorner() >= 100) "100%（圆形）" else "${Store.floatCorner()}%"
            textSize = 15f
            setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = if (progress >= 100) "100%（圆形）" else "$progress%"
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), 0)
        }
        box.addView(label); box.addView(bar)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("悬浮窗圆角")
            .setMessage("拉到最左是正方形，拉到最右是圆形。")
            .setView(box)
            .setPositiveButton("确定") { _, _ ->
                Store.setFloatCorner(bar.progress)
                FloatingStatus.applyStyle(ctx)
                refreshUI()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun buildChat(ctx: Context, root: LinearLayout) {
        head(ctx, root, "聊天与记忆")
        root.addView(Ui.sectionTitle(ctx, "聊天设置"))
        val chatCard = Ui.card(ctx, padding = 6)
        val gentleSw = Switch(ctx).apply {
            isChecked = Store.gentleCompress()
            isEnabled = !Store.compressOff()
            setOnCheckedChangeListener { _, on ->
                if (Store.compressOff()) { isChecked = false; return@setOnCheckedChangeListener }
                Store.setGentleCompress(on)
            }
        }
        val compressOffSw = Switch(ctx).apply {
            isChecked = Store.compressOff()
            setOnCheckedChangeListener { _, on ->
                Store.setCompressOff(on)
                if (on) Store.setGentleCompress(false)
                gentleSw.isEnabled = !on
                if (on) gentleSw.isChecked = false
            }
        }
        chatCard.addView(switchRowDesc(ctx, "关闭记忆压缩",
            "默认关闭（压缩启用）。打开后历史记录完全不做压缩、全量发给模型（更耗 Token，慎开）；打开后温柔压缩也不可用",
            compressOffSw))
        chatCard.addView(divider(ctx))
        chatCard.addView(switchRowDesc(ctx, "温柔压缩",
            "关闭=本地规则快速压缩；打开=把全部历史上下文交给压缩模型（或当前模型）重新压缩，效果更好但压缩时需等待 AI 生成",
            gentleSw))
        chatCard.addView(divider(ctx))
        chatCard.addView(settingRow(ctx, "压缩模型", compressModelLabel()) { pickCompressModel() })
        chatCard.addView(divider(ctx))
        chatCard.addView(settingRow(ctx, "压缩触发字符数", "${Store.compressThreshold()} 字符") { inputCompressThreshold() })
        chatCard.addView(divider(ctx))
        chatCard.addView(settingRow(ctx, "压缩提示词", "点击自定义（默认内置：简洁摘要、不含工具列表）") { editCompressPrompt() })
        chatCard.addView(divider(ctx))
        val aiDecideSw = Switch(ctx).apply {
            isChecked = Store.compressAiDecide()
            setOnCheckedChangeListener { _, on -> Store.setCompressAiDecide(on) }
        }
        chatCard.addView(switchRowDesc(ctx, "AI 自主压缩",
            "开启后告诉 AI 它可以调用 sys.compress_history 自行决定压缩历史（省 Token）",
            aiDecideSw))
        root.addView(chatCard)

        root.addView(Ui.sectionTitle(ctx, "关于上下文"))
        val contextCard = Ui.card(ctx, padding = 6)
        contextCard.addView(settingRow(ctx, "上下文折叠",
            if (Store.foldKeep() == 0) "已关闭（工具结果不折叠）"
            else "保留最近 ${Store.foldKeep()} 条工具结果") { inputFoldKeep() })

        contextCard.addView(divider(ctx))
        val foldAiSw = Switch(ctx).apply {
            isChecked = Store.foldAiDecide()
            setOnCheckedChangeListener { _, on -> Store.setFoldAiDecide(on) }
        }
        contextCard.addView(switchRowDesc(ctx, "允许模型自定义折叠参数",
            "默认关。开启后 AI 可以调用 tool__fold 自己调整滑动窗口参数（保留最近 N 条工具结果，N=0 不折叠；可随时查看/改/恢复默认）；关闭时 AI 看不到这个工具，也改不了",
            foldAiSw))
        root.addView(contextCard)

        root.addView(Ui.sectionTitle(ctx, "AI 提示词"))
        val promptCard = Ui.card(ctx, padding = 6)
        val currentPrompt = com.autopilot.app.ai.PromptManager.getCustomPrompt(ctx)
        promptCard.addView(settingRow(ctx, "系统提示词（给 AI 看）",
            if (currentPrompt.isBlank()) "使用默认（点击自定义）" else currentPrompt.take(30) + "…") {
            showPromptEditor()
        })
        promptCard.addView(divider(ctx))
        promptCard.addView(settingRow(ctx, "恢复默认提示词", "清除自定义设置") {
            com.autopilot.app.ai.PromptManager.setCustomPrompt(ctx, "")
            toast("已恢复默认提示词")
            refreshUI()
        })
        promptCard.addView(divider(ctx))
        promptCard.addView(settingRow(ctx, "提示词模板管理", "创建/编辑对话用的提示词模板") {
            startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
                .putExtra("fragment", "prompts")
                .putExtra("title", "提示词模板"))
        })
        root.addView(promptCard)

        root.addView(Ui.sectionTitle(ctx, "工作模式"))
        val workCard = Ui.card(ctx, padding = 6)
        workCard.addView(settingRow(ctx, "工作区", workspaceLabel()) { pickWorkspace() })
        workCard.addView(divider(ctx))
        workCard.addView(settingRow(ctx, "当前模式", "${Store.interactionMode().label} · ${Store.interactionMode().desc}") {
            toast("模式在聊天页输入框上方点击模式胶囊切换")
        })
        root.addView(workCard)
    }

    private fun workspaceLabel(): String {
        val p = Store.workWorkspace()
        return when {
            p.isBlank() -> "未设置（首次进入工作模式时必须选择）"
            !Store.workWorkspaceValid() -> "$p（不存在，请重新选择）"
            else -> p
        }
    }

    private fun pickWorkspace() {
        startActivityForResult(
            Intent(requireContext(), WorkspacePickerActivity::class.java)
                .putExtra("path", Store.workWorkspace()),
            REQ_WORKSPACE_SETTINGS
        )
    }

    @Deprecated("兼容 Activity 结果回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_WORKSPACE_SETTINGS && resultCode == android.app.Activity.RESULT_OK) {
            val path = data?.getStringExtra("path")?.trim().orEmpty()
            if (path.isNotBlank() && java.io.File(path).isDirectory) {
                Store.setWorkWorkspace(path)
                toast("工作区已更新")
                refreshUI()
            } else {
                toast("工作区无效")
            }
        }
    }

    private fun buildPerm(ctx: Context, root: LinearLayout) {
        head(ctx, root, "权限与自动化")
        root.addView(Ui.sectionTitle(ctx, "权限管理"))
        val permCard = Ui.card(ctx, padding = 6)
        permCard.addView(settingRow(ctx, "无障碍服务", if (AutomationService.isRunning()) "已开启" else "未开启") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        permCard.addView(divider(ctx))
        permCard.addView(settingRow(ctx, "Shizuku 授权", if (ShizukuManager.isReady()) "已授权" else "未授权") {
            if (!ShizukuManager.isReady()) ShizukuManager.requestPermission(requireActivity())
        })
        permCard.addView(divider(ctx))

        permCard.addView(settingRow(ctx, "Termux 集成",
            com.autopilot.app.core.TermuxBridge.statusText(ctx)) { showTermuxDialog(ctx) })
        permCard.addView(divider(ctx))
        permCard.addView(settingRow(ctx, "忽略电池优化", "防止后台被杀") {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        })
        permCard.addView(divider(ctx))
        permCard.addView(settingRow(ctx, "通知访问权限", "读取通知栏内容（AI 读取通知用）") {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        })
        permCard.addView(divider(ctx))
        permCard.addView(settingRow(ctx, "所有文件访问权限",
            if (com.autopilot.app.util.AllFilesAccess.hasAccess(ctx)) "已授予 · 可读写 /sdcard 任意目录"
            else "未授予 · 只能写 Documents/Download，点击前往开启") {
            if (com.autopilot.app.util.AllFilesAccess.hasAccess(ctx)) {
                toast("已授予所有文件访问权限"); return@settingRow
            }
            com.autopilot.app.util.AllFilesAccess.request(requireActivity())
        })
        permCard.addView(divider(ctx))
        permCard.addView(divider(ctx))
        permCard.addView(settingRow(ctx, "常用运行时权限", commonPermissionSummary(ctx)) {
            requestCommonRuntimePermissions()
        })
        permCard.addView(divider(ctx))
        permCard.addView(settingRow(ctx, "MIUI 自启动引导", "MIUI 需允许自启动才能稳定后台") { openMiuiAutostart() })
        root.addView(permCard)

        root.addView(Ui.sectionTitle(ctx, "Shell 安全"))
        val shellCard = Ui.card(ctx, padding = 6)
        val guardSw = Switch(ctx).apply {
            isChecked = ShellGuard.isEnabled(ctx)
            setOnCheckedChangeListener { _, on ->
                ShellGuard.setEnabled(ctx, on)
                toast(if (on) "Shell 危险命令保护已开启" else "Shell 危险命令保护已关闭，仍会记录审计日志")
            }
        }
        shellCard.addView(switchRowDesc(ctx, "Shell 危险命令保护",
            "开（默认）：sys.shell / sys.shell_app 遇到 rm -rf、pm uninstall、settings put、dd、reboot 等危险命令会直接拦截并写入本地审计日志；关：放行命令，但仍记录。", guardSw))
        shellCard.addView(divider(ctx))
        shellCard.addView(settingRow(ctx, "查看 Shell 审计日志", "最近 80 条 sys.shell / sys.shell_app 执行与拦截记录") {
            val lines = ShellGuard.recent(ctx, 80)
            val text = if (lines.isEmpty()) "暂无记录" else lines.joinToString("\n").takeLast(12000)
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Shell 审计日志")
                .setMessage(text)
                .setPositiveButton("关闭", null)
                .setNeutralButton("清空") { _, _ -> ShellGuard.clear(ctx); toast("Shell 审计日志已清空") }
                .show()
        })
        root.addView(shellCard)

        root.addView(Ui.sectionTitle(ctx, "自动化"))
        val autoCard = Ui.card(ctx, padding = 6)
        autoCard.addView(settingRow(ctx, "最大执行回合", "AI 一次任务最多自动思考/调用工具多少轮（默认 20，可调 1~100）") {
            val cur = Store.maxRounds()
            val et = android.widget.EditText(ctx).apply {
                setText(cur.toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                selectAll()
            }
            android.app.AlertDialog.Builder(ctx)
                .setTitle("最大执行回合")
                .setMessage("AI 完成任务最多允许的思考/工具调用轮数。调大更适合复杂任务，调小更省流量。")
                .setView(et)
                .setPositiveButton("确定") { _, _ ->
                    val n = et.text.toString().toIntOrNull() ?: 20
                    Store.setMaxRounds(n)
                    android.widget.Toast.makeText(ctx, "已设置为 $n 回合", android.widget.Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        })
        root.addView(autoCard)
    }

    private fun commonRuntimePermissions(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT <= 29) list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        else list.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        return list.toTypedArray()
    }

    private fun commonPermissionSummary(ctx: Context): String {
        val perms = commonRuntimePermissions()
        val granted = perms.count { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        return "已授予 $granted/${perms.size} 项 · 启动时不再自动申请；相机、麦克风、定位、存储、通知用到时由你点这里授予"
    }

    private fun requestCommonRuntimePermissions() {
        val ctx = context ?: return
        val need = commonRuntimePermissions().filter {
            ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (need.isEmpty()) {
            toast("常用运行时权限已全部授予")
            return
        }
        commonPermLauncher.launch(need.toTypedArray())
    }

    private fun buildFunc(ctx: Context, root: LinearLayout) {
        head(ctx, root, "功能与扩展")
        val funcCard = Ui.card(ctx, padding = 6)

        funcCard.addView(settingRow(ctx, "API 技能管理中心",
            "联网搜索 · 网页抓取 · 文档识别 · 语音合成，各自可配多套模型与密钥") {
            startActivity(Intent(ctx, ApiSkillCenterActivity::class.java))
        })
        funcCard.addView(divider(ctx))
        funcCard.addView(settingRow(ctx, "朗读与音色设置",
            "缓存保留天数 · AI 自选发言人（服务商/密钥/模型/音色/流式去 API 技能管理中心 → 语音合成）") {
            startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
                .putExtra("fragment", "tts")
                .putExtra("title", "朗读与音色设置"))
        })
        funcCard.addView(divider(ctx))
        funcCard.addView(settingRow(ctx, "AI自己的日记本", "AI 写给自己看的话，每条带时间") {
            startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
                .putExtra("fragment", "diary")
                .putExtra("title", "AI自己的日记本"))
        })
        root.addView(funcCard)
    }

    private fun buildData(ctx: Context, root: LinearLayout) {
        head(ctx, root, "数据与备份")
        val dataCard = Ui.card(ctx, padding = 6)
        dataCard.addView(settingRow(ctx, "一键备份全部内容", "设置·聊天·记忆·模型 → 密码加密压缩包 .mlbak（密钥可选）") { showFullBackupDialog() })
        dataCard.addView(divider(ctx))
        dataCard.addView(settingRow(ctx, "导入备份", "选择 .mlbak 备份文件，输入密码一键恢复全部内容") {
            try { importBackupPicker.launch(arrayOf("*/*")) } catch (_: Exception) { toast("无法打开文件选择器") }
        })
        dataCard.addView(divider(ctx))
        dataCard.addView(settingRow(ctx, "调整记忆", "查看/修改 AI 的 8 个长期记忆文件") { showMemoryManager() })
        dataCard.addView(divider(ctx))
        dataCard.addView(settingRow(ctx, "记忆自动备份", "Download/魔记忆备份 · 重装自动恢复") { showMemoryBackupDialog() })
        dataCard.addView(divider(ctx))
        dataCard.addView(settingRow(ctx, "清除运行历史", "删除历史记录与统计") {
            Store.clearHistory(); toast("已清除")
        })
        root.addView(dataCard)
    }

    private fun buildHelp(ctx: Context, root: LinearLayout) {
        head(ctx, root, "帮助与关于")
        root.addView(Ui.sectionTitle(ctx, "关于"))
        val aboutCard = Ui.card(ctx, padding = 6)
        aboutCard.addView(settingRow(ctx, "检查更新", "当前版本 v${UpdateManager.currentVersionName()}（versionCode ${UpdateManager.currentVersionCode()}）") { UpdateDialog.checkAndShow(requireActivity()) })
        aboutCard.addView(divider(ctx))
        aboutCard.addView(settingRow(ctx, "官网首页", com.autopilot.app.core.OfficialLinks.WEBSITE) {
            openInBrowser(ctx, com.autopilot.app.core.OfficialLinks.WEBSITE)
        })
        aboutCard.addView(divider(ctx))
        aboutCard.addView(settingRow(ctx, "开源地址", com.autopilot.app.core.OfficialLinks.SOURCE) {
            openInBrowser(ctx, com.autopilot.app.core.OfficialLinks.SOURCE)
        })
        aboutCard.addView(divider(ctx))
        aboutCard.addView(settingRow(ctx, "用户协议与隐私政策", "生效日期 ${com.autopilot.app.core.LegalTexts.EFFECTIVE_DATE} · 查看完整文本") {
            startActivity(Intent(ctx, DisclaimerActivity::class.java).putExtra(DisclaimerActivity.EXTRA_READ_ONLY, true))
        })
        aboutCard.addView(divider(ctx))
        aboutCard.addView(settingRow(ctx, "开源许可证", "GNU General Public License v3.0") {
            openInBrowser(ctx, com.autopilot.app.core.OfficialLinks.SOURCE + "/blob/main/LICENSE")
        })
        root.addView(aboutCard)

        root.addView(Ui.sectionTitle(ctx, "帮助"))
        val helpCard = Ui.card(ctx, padding = 6)
        helpCard.addView(settingRow(ctx, "无线调试 (ADB) 引导", "Android 11+ 如何启动 Shizuku") { showWirelessGuide() })
        helpCard.addView(divider(ctx))
        helpCard.addView(settingRow(ctx, "📖 使用说明", "全部功能、工具说明与常用组合，目录可点击跳转") {
            startActivity(Intent(ctx, UserManualActivity::class.java))
        })
        helpCard.addView(divider(ctx))
        helpCard.addView(settingRow(ctx, "隐私政策", "本地数据、权限用途与第三方传输") { showPrivacy() })
        root.addView(helpCard)

        root.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 16)) })
        val exitBtn = android.widget.TextView(ctx).apply {
            text = "彻底退出应用"
            textSize = 15f
            setTextColor(0xFF8A8F9C.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, Ui.dp(ctx, 14), 0, Ui.dp(ctx, 14))
            setOnClickListener { showExitConfirm() }
        }
        root.addView(exitBtn)
        root.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(ctx, 16)) })
    }

    private fun buildDev(ctx: Context, root: LinearLayout) {
        head(ctx, root, "开发者选项")
        val devCard = Ui.card(ctx, padding = 6)
        devCard.addView(settingRow(ctx, "开发者选项", "运行日志、详细日志（全量抓取）等排障工具") {
            startActivity(Intent(ctx, DeveloperActivity::class.java))
        })
        root.addView(devCard)
    }

    private fun showExitConfirm() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("彻底退出应用")
            .setMessage("将停止所有后台任务、关闭无障碍服务并退出应用。再次打开应用后服务才会重新启动。确定退出？")
            .setPositiveButton("退出") { _, _ -> doFullExit() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doFullExit() {
        val ctx = requireContext().applicationContext

        try { com.autopilot.app.ai.AgentLoop.stop() } catch (_: Exception) {}

        try {
            val service = com.autopilot.app.core.AutomationService.get()
            if (service != null) {
                val m = android.accessibilityservice.AccessibilityService::class.java.getDeclaredMethod("disableSelf")
                m.invoke(service)
            }
        } catch (_: Exception) {}

        activity?.finishAffinity()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            System.exit(0)
        }, 300)
    }

    private fun prefs() = requireContext().getSharedPreferences("autopilot_store", Context.MODE_PRIVATE)

    private fun openInBrowser(ctx: Context, url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("没有可用的浏览器，请手动访问 $url")
        }
    }

    private fun settingRow(ctx: Context, title: String, sub: String, onClick: () -> Unit): View {
        val row = Ui.hRow(ctx)
        row.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 14), Ui.dp(ctx, 10), Ui.dp(ctx, 14))
        val col = Ui.vRow(ctx)
        col.addView(Ui.text(ctx, title, 15, bold = true))
        col.addView(Ui.text(ctx, sub, 12, Ui.textColor(ctx, true)))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.text(ctx, "›", 16, Ui.textColor(ctx, true)))
        row.setOnClickListener { onClick() }
        return row
    }

    private fun switchRow(ctx: Context, title: String, sw: Switch): View {
        val row = Ui.hRow(ctx)
        row.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8))
        row.addView(Ui.text(ctx, title, 15, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        return row
    }

    private fun switchRowDesc(ctx: Context, title: String, desc: String, sw: Switch): View {
        val row = Ui.hRow(ctx)
        row.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8))
        val col = Ui.vRow(ctx)
        col.addView(Ui.text(ctx, title, 15, bold = true))
        col.addView(Ui.text(ctx, desc, 12, Ui.textColor(ctx, true)))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        return row
    }

    private fun divider(ctx: Context): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        setBackgroundColor(0x22000000)
    }

    private fun openMiuiAutostart() {
        val intent = Intent().apply {
            component = ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        }
        try { startActivity(intent) }
        catch (e: Exception) {
            try { startActivity(Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)) }
            catch (e2: Exception) { toast("请手动打开：设置→应用→自启动") }
        }
    }

    private fun pickColor() {
        val colors = listOf(0xFF4F6BFF.toInt(), 0xFF7C4DFF.toInt(), 0xFF00B894.toInt(), 0xFFFF9F43.toInt())
        val names = arrayOf("蓝", "紫", "绿", "橙")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("选择主题色")
            .setItems(names) { _, which ->
                Store.setThemeColor(colors[which])
                (activity as? MainActivity)?.recreate()
            }
            .show()
    }

    private fun pickDarkMode() {
        val items = arrayOf("跟随系统", "浅色", "深色")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("深色模式")
            .setItems(items) { _, which ->
                Store.setDarkMode(arrayOf("system", "light", "dark")[which])
                (activity as? MainActivity)?.recreate()
            }
            .show()
    }

    private fun compressModelLabel(): String {
        val id = Store.compressModelId()
        if (id.isBlank()) return "当前对话模型（默认）"
        val m = Store.getModels().firstOrNull { it.id == id }
        return m?.let { it.name.ifBlank { it.model.ifBlank { it.id } } } ?: id
    }

    private fun pickCompressModel() {
        val models = Store.getModels()
        if (models.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("压缩模型（温柔压缩时使用）")
                .setMessage("当前没有可用模型。请先在「模型管理」里添加并保存一个模型，再回来设置压缩模型。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val names = ArrayList<String>().apply {
            add("当前对话模型（默认）")
            for (m in models) add(m.name.ifBlank { m.model.ifBlank { m.id } })
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("压缩模型（温柔压缩时使用）")

            .setItems(names.toTypedArray()) { _, which ->
                if (which == 0) Store.setCompressModel("")
                else Store.setCompressModel(models[which - 1].id)
                (activity as? MainActivity)?.recreate()
            }
            .show()
    }

    private fun showTermuxDialog(ctx: Context) {
        val cmd = "pm grant ${ctx.packageName} com.termux.permission.RUN_COMMAND"
        android.app.AlertDialog.Builder(ctx)
            .setTitle("Termux 集成")
            .setMessage(com.autopilot.app.core.TermuxBridge.statusText(ctx) +
                "\n\n使用前需要三步：\n" +
                "1. 安装 Termux（F-Droid 或 GitHub 版）；\n" +
                "2. 在 Termux 里执行：\n" +
                "   echo 'allow-external-apps=true' >> ~/.termux/termux.properties\n" +
                "   termux-reload-settings\n" +
                "3. 授予运行权限（二选一）：\n" +
                "   · 电脑 adb：adb shell $cmd\n" +
                "   · 本机 Shizuku/root：$cmd\n\n" +
                "完成后可直接让 AI 调用 termux.run，例如：pkg list-installed | head")
            .setPositiveButton("打开 Termux") { _, _ ->
                val i = ctx.packageManager.getLaunchIntentForPackage("com.termux")
                if (i != null) ctx.startActivity(i) else toast("未安装 Termux")
            }
            .setNeutralButton("复制授权命令") { _, _ ->
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("termux grant", cmd))
                toast("已复制授权命令")
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun inputFoldKeep() {
        val input = android.widget.EditText(requireContext()).apply {
            setText(Store.foldKeep().toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("上下文折叠")
            .setMessage("保留最近 N 条工具结果全文，更早的截图/文件/命令输出会替换成占位提示；N=0 表示关闭折叠。\n\n范围 0~100，默认 5。只折叠工具输出，你和 AI 的正文不会丢。")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val v = input.text.toString().toIntOrNull() ?: 5
                Store.setFoldKeep(v.coerceIn(0, 100))
                refreshUI()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun inputCompressThreshold() {
        val input = android.widget.EditText(requireContext()).apply {
            setText(Store.compressThreshold().toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        MaterialAlertDialogBuilder(requireContext())

            .setTitle("压缩触发字符数")
            .setMessage("历史对话字符计数（含工具调用与工具返回）超过该值即触发压缩（下限 1，不设上限，默认 40000）")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val v = input.text.toString().toIntOrNull() ?: 40000
                Store.setCompressThreshold(v)
                (activity as? MainActivity)?.recreate()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun editCompressPrompt() {
        val input = android.widget.EditText(requireContext()).apply {
            setText(Store.compressPrompt().ifBlank { Store.DEFAULT_COMPRESS_PROMPT })
            gravity = android.view.Gravity.TOP
            setLines(6)
            textSize = 13f
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("自定义压缩提示词")
            .setMessage("留空恢复内置默认（不含工具列表；压缩完成后工具会自动重新注入）")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                Store.setCompressPrompt(input.text.toString().trim())
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showFullBackupDialog() {
        val ctx = requireContext()
        val dp = { v: Int -> Ui.dp(ctx, v) }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val keyBox = android.widget.CheckBox(ctx).apply {
            text = "同时备份 API 密钥（换机后无需重填；请妥善保管备份文件和密码）"
            textSize = 13f
            setTextColor(Ui.textColor(ctx))
            setPadding(0, dp(4), 0, dp(8))
        }
        fun passwordField(hintText: String) = android.widget.EditText(ctx).apply {
            hint = hintText
            textSize = 14f
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val pass1 = passwordField("设置备份密码（至少 4 位）")
        val pass2 = passwordField("再次输入备份密码")
        col.addView(keyBox)
        col.addView(pass1)
        col.addView(pass2)
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(col) }

        val dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("一键备份全部内容")
            .setMessage("会备份：所有设置、模型、提示词、聊天记录、长期记忆、日记、待办与目标、插件、技能、智能体、数据库以及应用内文件。\n\n备份文件是密码加密的压缩包，后缀为 .mlbak，保存在 Download/MOLING备份/。\n密码不会保存，忘记后无法找回；不勾选密钥时只恢复其他内容，API 密钥需要重新填写。")
            .setView(scroll)
            .setPositiveButton("开始备份", null)
            .setNegativeButton("取消", null)
            .show()
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val p1 = pass1.text.toString()
            val p2 = pass2.text.toString()
            if (p1.length < 4) { toast("备份密码至少 4 位"); return@setOnClickListener }
            if (p1 != p2) { toast("两次输入的密码不一致"); return@setOnClickListener }
            dlg.dismiss()
            val appCtx = ctx.applicationContext
            val includeKeys = keyBox.isChecked
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            val pdlg = showBackupProgressDialog(ctx, "正在备份全部内容")
            Thread {
                val r = try {
                    BackupManager.export(appCtx, p1, includeKeys) { label, percent ->
                        main.post {
                            val act = activity
                            if (act != null && !act.isFinishing && !act.isDestroyed) {
                                pdlg.update(label, percent)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    BackupManager.Result(false, "备份失败：${t.message ?: t.javaClass.simpleName}")
                }
                main.post {
                    pdlg.dismiss()
                    val act = activity
                    if (act != null && !act.isFinishing && !act.isDestroyed) {
                        if (r.ok) {
                            MaterialAlertDialogBuilder(act)
                                .setTitle("备份成功")
                                .setMessage("${r.message}\n\n保存位置：\n${r.path}\n\n大小：${formatBackupSize(r.bytes)}\n\n请妥善保存这个文件。换手机、重装或数据损坏后，进入「设置 → 数据与备份 → 导入备份」，选择它并输入本次设置的密码，即可一键恢复全部内容。")
                                .setPositiveButton("知道了", null)
                                .show()
                        } else {
                            MaterialAlertDialogBuilder(act)
                                .setTitle("备份失败")
                                .setMessage(r.message + "\n\n请确认存储空间充足后重试。")
                                .setPositiveButton("知道了", null)
                                .show()
                        }
                    }
                }
            }.start()
        }
    }

    private class BackupProgressDialog(val dialog: androidx.appcompat.app.AlertDialog, val label: TextView, val bar: android.widget.ProgressBar) {
        private var lastPercent = -1
        fun update(text: String?, percent: Int) {
            if (text != null) label.text = text
            val p = percent.coerceIn(0, 100)
            if (p != lastPercent) {
                lastPercent = p
                bar.progress = p
            }
        }
        fun dismiss() {
            try { if (dialog.isShowing) dialog.dismiss() } catch (_: Exception) {}
        }
    }

    private fun showBackupProgressDialog(ctx: Context, title: String): BackupProgressDialog {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 22), Ui.dp(ctx, 10), Ui.dp(ctx, 22), Ui.dp(ctx, 4))
        }
        val label = TextView(ctx).apply {
            text = "正在准备…"
            textSize = 13f
            setTextColor(Ui.textColor(ctx, true))
            setPadding(0, 0, 0, Ui.dp(ctx, 10))
        }
        val bar = android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
        }
        box.addView(label)
        box.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 8)))
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(box)
            .setCancelable(false)
            .create()
        dialog.show()
        return BackupProgressDialog(dialog, label, bar)
    }

    private fun formatBackupSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.CHINA, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.CHINA, "%.2f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format(java.util.Locale.CHINA, "%.1f KB", bytes / 1024.0)
        else -> "$bytes 字节"
    }

    private fun promptImportBackup(uri: Uri) {
        val ctx = requireContext()
        val input = android.widget.EditText(ctx).apply {
            hint = "输入当时设置的备份密码"
            textSize = 14f
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 16), Ui.dp(ctx, 24), Ui.dp(ctx, 8))
        }
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 4), Ui.dp(ctx, 10), 0)
            addView(input)
        }
        val dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("导入备份并恢复全部内容")
            .setMessage("将用所选备份覆盖当前全部应用数据（设置、模型、聊天记录、长期记忆、日记、数据库、插件、技能等）。\n\n恢复前会先校验密码：密码错误不会改动现有数据。恢复成功后应用会自动重启。")
            .setView(wrap)
            .setPositiveButton("恢复", null)
            .setNegativeButton("取消", null)
            .show()
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val pwd = input.text.toString()
            if (pwd.isEmpty()) { toast("请输入备份密码"); return@setOnClickListener }
            dlg.dismiss()
            val appCtx = ctx.applicationContext
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            val pdlg = showBackupProgressDialog(ctx, "正在导入并恢复备份")
            Thread {
                val r = try {
                    BackupManager.restore(appCtx, uri, pwd) { label, percent ->
                        main.post {
                            val act = activity
                            if (act != null && !act.isFinishing && !act.isDestroyed) {
                                pdlg.update(label, percent)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    // 任何异常（包括内存/线程级错误）都必须回到主线程关掉进度弹窗并给出原因，绝不能让弹窗一直挂在 48%
                    BackupManager.Result(false, "恢复失败：${t.message ?: t.javaClass.simpleName}")
                }
                main.post {
                    pdlg.dismiss()
                    val act = activity
                    if (act != null && !act.isFinishing && !act.isDestroyed) {
                        if (r.ok) {
                            MaterialAlertDialogBuilder(act)
                                .setTitle("恢复成功")
                                .setMessage("${r.message}\n\n全部设置、聊天记录、记忆、模型与文件都已恢复。点击下方按钮重启应用后生效。")
                                .setCancelable(false)
                                .setPositiveButton("立即重启") { _, _ -> BackupManager.restartApp(act) }
                                .show()
                        } else {
                            val isPwd = r.message.contains("密码")
                            val msg = if (isPwd) {
                                "${r.message}\n\n现有数据没有被改动。请确认密码大小写、空格后重新输入。"
                            } else r.message
                            val b = MaterialAlertDialogBuilder(act)
                                .setTitle("恢复失败")
                                .setMessage(msg)
                            if (isPwd) {
                                b.setPositiveButton("重新输入密码") { _, _ -> promptImportBackup(uri) }
                            } else {
                                b.setPositiveButton("知道了", null)
                            }
                            b.setNegativeButton("取消", null)
                            b.show()
                        }
                    }
                }
            }.start()
        }
    }

    private fun exportData() {

        val plainBox = android.widget.CheckBox(requireContext()).apply {
            text = "包含明文 API 密钥（换机可导入；有泄露风险，请妥善保管）"
            textSize = 13f
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("导出配置")
            .setMessage("导出的密钥默认为本机加密格式，换机导入后将无法解密。如需换机迁移请勾选下方选项。")
            .setView(plainBox)
            .setPositiveButton("导出") { _, _ -> doExport(plainBox.isChecked) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doExport(plainKey: Boolean) {
        try {
            val json = Store.exportAll(plainKey)

            val dir = java.io.File(requireContext().getExternalFilesDir(null), "export").apply { mkdirs() }
            val f = java.io.File(dir, "config_${System.currentTimeMillis()}.json")
            f.writeText(json)

            val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("config", json))
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("导出成功")
                .setMessage("配置已保存到：\n${f.absolutePath}\n\n内容也已复制到剪贴板，可直接粘贴保存。")
                .setPositiveButton("知道了", null).show()
        } catch (e: Exception) {
            toast("导出失败: ${e.message}")
        }
    }

    private fun importData() {
        val input = com.google.android.material.textfield.TextInputEditText(requireContext())
        input.hint = "粘贴配置 JSON"
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("导入配置")
            .setView(input)
            .setPositiveButton("导入") { _, _ ->
                val r = Store.importAll(input.text.toString())
                toast(r)
                (activity as? MainActivity)?.recreate()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showWirelessGuide() {
        val msg = """
            无线调试启动 Shizuku 步骤（Android 11+）：

            1. 打开 设置 → 我的设备 → 全部参数，连点「MIUI 版本」7 次开启开发者选项
            2. 设置 → 更多设置 → 开发者选项，打开「USB 调试」和「无线调试」
            3. 在「无线调试」中点击「使用配对码配对设备」，记下 IP:端口 与 6 位配对码
            4. 在电脑上安装并运行 Shizuku，使用 adb pair 完成配对后点击「通过无线调试启动」
            5. 启动成功后返回本应用，点击首页「Shizuku 服务」卡片完成授权

            说明：Shizuku 是执行高级操作（shell 命令、模拟点击、截屏等）的推荐通道；
            无障碍服务负责界面元素识别与点击，两者配合使用效果最佳。
        """.trimIndent()
        MaterialAlertDialogBuilder(requireContext()).setTitle("无线调试与 Shizuku 引导").setMessage(msg)
            .setPositiveButton("打开开发者选项", { _, _ ->
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } catch (e: Exception) {}
            })
            .setNegativeButton("关闭", null).show()
    }

    private fun showManual() {
        val msg = """
            AI 自动化助手 · 快速上手指南

            【第一步：配置模型】
            「模型」页 → 右下角 + → 填写 API 地址、密钥、模型标识 → 连接测试 → 保存
            支持任何 OpenAI 兼容接口（含本地 Ollama / vLLM / 各类中转）。

            【第二步：创建任务】
            「任务」页 → + → 添加步骤（文本处理/系统操作/网络/文件/逻辑控制…）
            支持顺序执行、条件分支（if）、循环（loop），步骤参数可引用变量 ${'$'}var。

            【第三步：开启权限】
            首页权限卡片：
            · 无障碍服务：界面自动化（点击/滑动/输入/读屏）必需
            · Shizuku：shell 命令、截屏、强停应用等高级操作

            【第四步：运行】
            任务页点「▶ 运行」，任务进度在任务页实时显示，可暂停/停止。

            小技巧：AI 步骤可绑定「提示词模板」，自动填充指令并替换变量。
        """.trimIndent()
        MaterialAlertDialogBuilder(requireContext()).setTitle("使用手册").setMessage(msg)
            .setPositiveButton("知道了", null).show()
    }

    private fun showPrivacy() {
        val msg = com.autopilot.app.core.LegalTexts.privacyText()
        val sc = ScrollView(requireContext())
        val tv = android.widget.TextView(requireContext()).apply {
            text = msg; textSize = 13f; setTextColor(Ui.textColor(requireContext()))
            setLineSpacing(Ui.dp(requireContext(), 2).toFloat(), 1.15f)
            setPadding(Ui.dp(requireContext(), 12), Ui.dp(requireContext(), 8),
                Ui.dp(requireContext(), 12), Ui.dp(requireContext(), 12))
        }
        sc.addView(tv)
        MaterialAlertDialogBuilder(requireContext()).setTitle("MOLING 隐私政策").setView(sc)
            .setPositiveButton("知道了", null)
            .setNeutralButton("查看用户协议") { _, _ ->
                startActivity(Intent(requireContext(), DisclaimerActivity::class.java)
                    .putExtra(DisclaimerActivity.EXTRA_READ_ONLY, true))
            }.show()
    }

    private fun showPromptEditor() {
        val ctx = requireContext()
        val current = com.autopilot.app.ai.PromptManager.getCustomPrompt(ctx)

        val et = android.widget.EditText(ctx).apply {
            setText(current)
            hint = "留空使用新版默认提示词；也可写一句话设定 AI 的身份和行为"
            setPadding(48, 36, 48, 36)
            setTextColor(0xFF1A1C25.toInt())
            setHintTextColor(0xFF8A8F9C.toInt())
            textSize = 14f
            minLines = 3
            gravity = android.view.Gravity.TOP
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 12).toFloat()
                setColor(0xFFF5F6FA.toInt())
                setStroke(dp1(ctx), 0xFFE4E6EE.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 240)
            )
        }

        val btnSave = android.widget.TextView(ctx).apply {
            text = "保存"
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 12).toFloat()
                setColor(0xFF1A1C25.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(0, Ui.dp(ctx, 46), 1f)
        }
        val btnCancel = android.widget.TextView(ctx).apply {
            text = "取消"
            textSize = 15f
            setTextColor(0xFF1A1C25.toInt())
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 12).toFloat()
                setColor(0xFFF0F1F5.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(0, Ui.dp(ctx, 46), 1f)
        }
        val btnRow = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            addView(btnSave)
            addView(android.view.View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(Ui.dp(ctx, 12), 1)
            })
            addView(btnCancel)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12), Ui.dp(ctx, 20), Ui.dp(ctx, 16))
            addView(et)
            addView(android.view.View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(1, Ui.dp(ctx, 12))
            })
            addView(btnRow)
        }
        val scroll = android.widget.ScrollView(ctx).apply {
            isFillViewport = true
            addView(content)
        }

        var dlg: androidx.appcompat.app.AlertDialog? = null
        btnSave.setOnClickListener {
            com.autopilot.app.ai.PromptManager.setCustomPrompt(ctx, et.text.toString())
            dlg?.dismiss()
            toast("提示词已保存")
            refreshUI()
        }
        btnCancel.setOnClickListener { dlg?.dismiss() }
        dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("自定义系统提示词")
            .setMessage("给 AI 看的身份说明，留空则使用新版内置默认提示词；你已保存的自定义内容不会被覆盖。权限、工具列表和安全规则会自动附加。")
            .setView(scroll)
            .setCancelable(true)
            .show()
    }

    private fun dp1(ctx: android.content.Context): Int = Ui.dp(ctx, 1)

    private val dsKeyPrefs: String get() = "ds_deepseek_key"

    private fun dsEdit(ctx: Context, hint: String, value: String = "", lines: Int = 1): android.widget.EditText =
        android.widget.EditText(ctx).apply {
            this.hint = hint
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setLines(lines)
            setText(value)
        }

    private fun dsBtn(ctx: Context, label: String, onClick: () -> Unit): android.widget.Button =
        android.widget.Button(ctx).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    private fun refreshDsModelBtn(chat: android.widget.Button, reason: android.widget.Button, model: String) {
        val ctx = requireContext()
        val accent = Ui.textColor(ctx, true)
        val plain = Ui.textColor(ctx, true)
        chat.setBackgroundColor(if (model == "deepseek-chat") accent and 0x33FFFFFF else 0x00000000)
        reason.setBackgroundColor(if (model == "deepseek-reasoner") accent and 0x33FFFFFF else 0x00000000)
        chat.setTextColor(if (model == "deepseek-chat") accent else plain)
        reason.setTextColor(if (model == "deepseek-reasoner") accent else plain)
    }

    private fun showDeepSeekBalance() {
        val ctx = requireContext()
        val keyInput = dsEdit(ctx, if (loadDsKey().isBlank()) "输入 DeepSeek API Key（仅本地加密保存）" else "API Key（已保存，可留空沿用）", loadDsKey(), 1)
        val result = Ui.text(ctx, "输入 Key 后点击「查询余额」", 13, Ui.textColor(ctx, true))
        val btn = dsBtn(ctx, "查询余额") { }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("DeepSeek 余额")
            .setView(buildDsDialog(ctx, keyInput, result, btn))
            .setPositiveButton("关闭", null)
            .create()
        btn.setOnClickListener {
            val key = keyInput.text.toString().trim()
            if (key.isBlank()) { result.text = "请先输入 API Key"; return@setOnClickListener }
            saveDsKey(key)
            result.text = "查询中…"
            btn.isEnabled = false
            Thread {
                val (ok, text) = DeepSeekApi.fetchBalance(key)
                requireActivity().runOnUiThread {
                    result.text = if (ok) "✅ $text" else "❌ $text"
                    btn.isEnabled = true
                }
            }.start()
        }
        dialog.show()
    }

    private fun showDeepSeekChat() {
        val ctx = requireContext()
        val keyInput = dsEdit(ctx, if (loadDsKey().isBlank()) "输入 DeepSeek API Key（仅本地加密保存）" else "API Key（已保存，可留空沿用）", loadDsKey(), 1)
        var model = "deepseek-chat"
        val modelRow = Ui.hRow(ctx)
        val modelChat = android.widget.Button(ctx).apply { text = "deepseek-chat"; isAllCaps = false }
        val modelReason = android.widget.Button(ctx).apply { text = "deepseek-reasoner"; isAllCaps = false }
        modelRow.addView(modelChat, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        modelRow.addView(modelReason, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        fun refresh() = refreshDsModelBtn(modelChat, modelReason, model)
        modelChat.setOnClickListener { model = "deepseek-chat"; refresh() }
        modelReason.setOnClickListener { model = "deepseek-reasoner"; refresh() }
        refresh()
        val thinkBox = android.widget.CheckBox(ctx).apply { text = "深度思考（thinking）"; isChecked = true; textSize = 14f }
        val promptInput = dsEdit(ctx, "输入要问的问题…", "", 3)
        val result = Ui.text(ctx, "输入问题后点「发送」", 13, Ui.textColor(ctx, true))
        val btn = dsBtn(ctx, "发送") { }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("DeepSeek 单次查询")
            .setView(buildDsDialog(ctx, keyInput, result, btn, modelRow, thinkBox, promptInput))
            .setPositiveButton("关闭", null)
            .create()
        btn.setOnClickListener {
            val key = keyInput.text.toString().trim()
            val prompt = promptInput.text.toString().trim()
            if (key.isBlank()) { result.text = "请先输入 API Key"; return@setOnClickListener }
            if (prompt.isBlank()) { result.text = "请先输入问题"; return@setOnClickListener }
            saveDsKey(key)
            result.text = "思考中…"
            btn.isEnabled = false
            Thread {
                val (ok, text) = DeepSeekApi.chatOnce(key, model, prompt, thinkBox.isChecked)
                requireActivity().runOnUiThread {
                    result.text = if (ok) text else "❌ $text"
                    btn.isEnabled = true
                }
            }.start()
        }
        dialog.show()
    }

    private fun loadDsKey(): String = try {
        val s = requireContext().getSharedPreferences("ds_prefs", 0).getString(dsKeyPrefs, "") ?: ""
        if (s.isBlank()) "" else com.autopilot.app.util.Crypto.decrypt(s)
    } catch (_: Exception) { "" }

    private fun saveDsKey(key: String) {
        try {
            requireContext().getSharedPreferences("ds_prefs", 0).edit()
                .putString(dsKeyPrefs, com.autopilot.app.util.Crypto.encrypt(key)).apply()
        } catch (_: Exception) { }
    }

    private fun buildDsDialog(
        ctx: Context, keyInput: View, result: View, btn: View,
        extra: View? = null, thinkBox: View? = null, promptInput: View? = null
    ): View {
        val sc = ScrollView(ctx)
        sc.isFillViewport = true
        val box = Ui.vRow(ctx)
        box.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 8))
        box.addView(keyInput)
        extra?.let { box.addView(it); box.addView(divider(ctx)) }
        thinkBox?.let { box.addView(it) }
        promptInput?.let { box.addView(it); box.addView(divider(ctx)) }
        box.addView(btn)
        box.addView(divider(ctx))
        result.setPadding(0, Ui.dp(ctx, 6), 0, 0)
        box.addView(result)
        sc.addView(box)
        return sc
    }

    private fun showMemoryBackupDialog() {
        val ctx = requireContext()
        val path = com.autopilot.app.data.MemoryStore.backupPath(ctx)
        val time = com.autopilot.app.data.MemoryStore.lastBackupTime(ctx)
        val timeText = if (time > 0) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(java.util.Date(time)) else "尚未备份"
        MaterialAlertDialogBuilder(ctx)
            .setTitle("记忆自动备份")
            .setMessage("位置：${path.absolutePath}\n上次备份：$timeText\n\n只有本机 8 个记忆文件全部为空时才会自动恢复，覆盖安装不会覆盖已有记忆。备份文件在公共 Download 目录，卸载应用不会删除；其中含隐私记忆，请不要分享。")
            .setPositiveButton("立即备份") { _, _ ->
                toast(if (com.autopilot.app.data.MemoryStore.backupNow(ctx)) "已备份到 Download/魔记忆备份" else "备份失败：请检查“所有文件访问权限”")
            }
            .setNeutralButton("从备份恢复") { _, _ ->
                val msg = com.autopilot.app.data.MemoryStore.restoreIfNeeded(ctx)
                toast(msg ?: "当前记忆非空，或没有可用备份，未恢复")
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showMemoryManager() {
        val ctx = requireContext()
        val files = com.autopilot.app.data.MemoryStore.FILE_NAMES
        var curName = files[0]
        val et = android.widget.EditText(ctx).apply {
            setText(com.autopilot.app.data.MemoryStore.read(ctx, curName) ?: "")
            hint = "每行一条记忆，格式：- 内容"
            setPadding(40, 28, 40, 28)
            setTextColor(0xFF1A1C25.toInt())
            setHintTextColor(0xFF8A8F9C.toInt())
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = android.view.Gravity.TOP
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 12).toFloat()
                setColor(0xFFF5F6FA.toInt())
                setStroke(Ui.dp(ctx, 1), 0xFFE4E6EE.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 320)
            )
        }

        val chipRow = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val chips = mutableListOf<android.widget.TextView>()
        fun renderChips() {
            chips.forEachIndexed { i, c ->
                val sel = files[i] == curName
                c.setTextColor(if (sel) 0xFFFFFFFF.toInt() else 0xFF1A1C25.toInt())
                (c.background as? android.graphics.drawable.GradientDrawable)?.setColor(
                    if (sel) 0xFF1A1C25.toInt() else 0xFFF0F1F5.toInt()
                )
            }
        }
        files.forEach { name ->
            val c = android.widget.TextView(ctx).apply {
                text = name.take(2)
                textSize = 12f
                gravity = android.view.Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = Ui.dp(ctx, 10).toFloat()
                    setColor(0xFFF0F1F5.toInt())
                }
                setOnClickListener {
                    curName = name
                    et.setText(com.autopilot.app.data.MemoryStore.read(ctx, curName) ?: "")
                    et.setSelection(et.length())
                    renderChips()
                }
                layoutParams = android.widget.LinearLayout.LayoutParams(0, Ui.dp(ctx, 40), 1f)
            }
            chipRow.addView(c)
            if (name != files.last()) {
                chipRow.addView(android.view.View(ctx).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(Ui.dp(ctx, 8), 1)
                })
            }
            chips.add(c)
        }
        renderChips()

        val btnReset = android.widget.TextView(ctx).apply {
            text = "重置此文件"
            textSize = 14f
            setTextColor(0xFFC0392B.toInt())
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 10).toFloat()
                setColor(0xFFFFF0EE.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1f)
        }
        val btnCancel = android.widget.TextView(ctx).apply {
            text = "取消"
            textSize = 14f
            setTextColor(0xFF1A1C25.toInt())
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 10).toFloat()
                setColor(0xFFF0F1F5.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1f)
        }
        val btnOk = android.widget.TextView(ctx).apply {
            text = "确定"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 10).toFloat()
                setColor(0xFF1A1C25.toInt())
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1f)
        }
        val btnRow = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            addView(btnReset)
            addView(android.view.View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(Ui.dp(ctx, 8), 1)
            })
            addView(btnCancel)
            addView(android.view.View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(Ui.dp(ctx, 8), 1)
            })
            addView(btnOk)
        }
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 10), Ui.dp(ctx, 20), Ui.dp(ctx, 16))
            addView(chipRow)
            addView(android.view.View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(1, Ui.dp(ctx, 10))
            })
            addView(et)
            addView(android.view.View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(1, Ui.dp(ctx, 12))
            })
            addView(btnRow)
        }
        val scroll = android.widget.ScrollView(ctx).apply {
            isFillViewport = true
            addView(content)
        }
        var dlg: androidx.appcompat.app.AlertDialog? = null
        btnReset.setOnClickListener {
            et.setText("")
            toast("「$curName」已清空，点确定保存生效")
        }
        btnCancel.setOnClickListener { dlg?.dismiss() }
        btnOk.setOnClickListener {
            if (com.autopilot.app.data.MemoryStore.write(ctx, curName, et.text.toString())) {
                dlg?.dismiss()
                toast("「$curName」已保存")
            } else {
                toast("保存失败：文件名不合法")
            }
        }
        dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("调整记忆")
            .setMessage("修改内容=直接编辑；删除单条=删掉对应行；重置=清空整个文件")
            .setView(scroll)
            .setCancelable(true)
            .show()
    }

    private fun refreshUI() {
        val parent = view?.parent as? android.view.ViewGroup ?: return
        val idx = parent.indexOfChild(view)
        parent.removeView(view ?: return)
        val newView = onCreateView(layoutInflater, parent, null)
        parent.addView(newView, idx)
    }

    private fun toast(s: String) {
        Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }
}

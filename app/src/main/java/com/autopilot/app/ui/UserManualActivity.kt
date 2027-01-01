package com.autopilot.app.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.ai.PromptManager
import com.autopilot.app.data.Store
import com.autopilot.app.tools.ToolRegistry
import java.util.Locale

/**
 * 独立的使用说明页面：顶部“使用说明”大字 + 可点击目录 + 章节锚点跳转。
 * 工具大全章节直接读取 ToolRegistry 动态生成，确保与当前版本注册的工具一致、不漏工具。
 */
class UserManualActivity : AppCompatActivity() {

    private data class Chapter(
        val title: String,
        val sections: List<Pair<String, String>> = emptyList(),
        val allTools: Boolean = false
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ToolRegistry.init()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Ui.bgColor(this@UserManualActivity))
            fitsSystemWindows = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(this@UserManualActivity, 10), 0, Ui.dp(this@UserManualActivity, 36))
        }
        scroll.addView(root)

        root.addView(Ui.text(this, "使用说明", 28, bold = true).apply {
            setPadding(Ui.dp(this@UserManualActivity, 22), Ui.dp(this@UserManualActivity, 26),
                Ui.dp(this@UserManualActivity, 22), Ui.dp(this@UserManualActivity, 4))
        })
        root.addView(Ui.text(this,
            "MOLING 完整功能 · 三种模式 · 工具大全 · 常用组合 · 权限安全 · 常见问题",
            12, Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@UserManualActivity, 22), 0,
                Ui.dp(this@UserManualActivity, 22), Ui.dp(this@UserManualActivity, 10))
        })

        val chapters = buildChapters()
        val tocCard = Ui.card(this, 6)
        val tocRows = ArrayList<TextView>()
        chapters.forEachIndexed { idx, ch ->
            if (idx > 0) tocCard.addView(divider())
            val row = TextView(this).apply {
                text = String.format(Locale.CHINA, "%02d  %s  ……  P%d", idx + 1, ch.title, idx + 1)
                textSize = 14.5f
                setTextColor(Ui.textColor(this@UserManualActivity))
                setPadding(Ui.dp(this@UserManualActivity, 12), Ui.dp(this@UserManualActivity, 11),
                    Ui.dp(this@UserManualActivity, 12), Ui.dp(this@UserManualActivity, 11))
                isSingleLine = true
            }
            tocRows.add(row)
            tocCard.addView(row)
        }
        root.addView(tocCard)

        val chapterViews = ArrayList<LinearLayout>()
        chapters.forEachIndexed { idx, ch ->
            val chapterView = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 22),
                    Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 6))
            }
            chapterView.addView(Ui.text(this, "第 ${idx + 1} 章  ${ch.title}", 20, bold = true).apply {
                setPadding(Ui.dp(this@UserManualActivity, 4), 0, Ui.dp(this@UserManualActivity, 4),
                    Ui.dp(this@UserManualActivity, 8))
            })
            chapterView.addView(View(this).apply {
                setBackgroundColor(0x228A8F9C)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@UserManualActivity, 1))
            })

            if (ch.allTools) {
                buildAllTools(chapterView)
            } else {
                ch.sections.forEach { (heading, body) -> addSection(chapterView, heading, body) }
            }

            val back = Ui.text(this, "↑ 返回目录", 14, Ui.ACCENT, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(this@UserManualActivity, 14), 0, Ui.dp(this@UserManualActivity, 10))
                background = Ui.rounded(this@UserManualActivity, Ui.SOFT_BLUE, 12)
                setOnClickListener {
                    scroll.post { scroll.smoothScrollTo(0, tocCard.top) }
                }
            }
            chapterView.addView(back, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(this@UserManualActivity, 6)
            })
            root.addView(chapterView)
            chapterViews.add(chapterView)
        }

        tocRows.forEachIndexed { idx, row ->
            row.setOnClickListener {
                val target = chapterViews.getOrNull(idx) ?: return@setOnClickListener
                scroll.post { scroll.smoothScrollTo(0, target.top) }
            }
        }
        setContentView(scroll)
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(0x228A8F9C)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@UserManualActivity, 1))
    }

    private fun addSection(parent: LinearLayout, heading: String, body: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 12),
                Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 12))
            background = Ui.rounded(this@UserManualActivity, Ui.cardColor(this@UserManualActivity), 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(this@UserManualActivity, 10)
                setMargins(Ui.dp(this@UserManualActivity, 2), Ui.dp(this@UserManualActivity, 10),
                    Ui.dp(this@UserManualActivity, 2), 0)
            }
        }
        card.addView(Ui.text(this, heading, 16, bold = true))
        card.addView(Ui.text(this, body, 14, Ui.textColor(this)).apply {
            setPadding(0, Ui.dp(this@UserManualActivity, 6), 0, 0)
            setLineSpacing(0f, 1.15f)
        })
        parent.addView(card)
    }

    private fun buildAllTools(parent: LinearLayout) {
        val tools = ToolRegistry.all()
        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 12),
                Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 12))
            background = Ui.rounded(this@UserManualActivity, Ui.cardColor(this@UserManualActivity), 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(Ui.dp(this@UserManualActivity, 2), Ui.dp(this@UserManualActivity, 10),
                    Ui.dp(this@UserManualActivity, 2), 0)
            }
        }
        intro.addView(Ui.text(this, "工具总览", 16, bold = true))
        intro.addView(Ui.text(this,
            "当前版本一共注册了 ${tools.size} 个内置工具，按分类列在下面；每个都写了简短作用与主要参数。不同模式下 AI 只能看到该模式允许的工具（见第 2 章）。插件工具与随版本新增的工具也会自动出现在对应分类里。",
            14, Ui.textColor(this)).apply { setPadding(0, Ui.dp(this@UserManualActivity, 6), 0, 0) })
        parent.addView(intro)

        val grouped = tools.groupBy { it.category }
        val categoryOrder = grouped.keys.sortedWith(compareBy<String> { categoryRank(it) }.thenBy { it })
        for (cat in categoryOrder) {
            val list = grouped[cat] ?: continue
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 12),
                    Ui.dp(this@UserManualActivity, 16), Ui.dp(this@UserManualActivity, 12))
                background = Ui.rounded(this@UserManualActivity, Ui.cardColor(this@UserManualActivity), 16)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(Ui.dp(this@UserManualActivity, 2), Ui.dp(this@UserManualActivity, 10),
                        Ui.dp(this@UserManualActivity, 2), 0)
                }
            }
            card.addView(Ui.text(this, "【$cat】共 ${list.size} 个", 16, bold = true))
            val sb = StringBuilder()
            list.sortedBy { it.name }.forEach { t ->
                val desc = t.desc.replace("\n", " ").replace(Regex("\\s+"), " ").trim()
                val shortDesc = if (desc.length > 110) desc.take(110) + "…" else desc
                val paramText = if (t.params.isNotEmpty()) {
                    val names = t.params.take(7).joinToString("、") { it.key }
                    val more = if (t.params.size > 7) " 等 ${t.params.size} 个" else ""
                    "（参数：$names$more）"
                } else "（无参数）"
                sb.append("• ").append(t.name).append(paramText).append("\n   ").append(shortDesc).append("\n")
            }
            card.addView(Ui.text(this, sb.toString().trim(), 13, Ui.textColor(this)).apply {
                setPadding(0, Ui.dp(this@UserManualActivity, 8), 0, 0)
                setLineSpacing(0f, 1.15f)
            })
            parent.addView(card)
        }
    }

    private fun categoryRank(cat: String): Int {
        val order = listOf(
            "对话", "聊天", "语音与音频", "屏幕、界面与视觉", "文件与存储", "文件操作", "网络与搜索", "网络请求",
            "文本与数据处理", "记忆与日记", "记忆与日记本", "个人信息与设备数据", "系统与应用管理",
            "系统操作", "设备控制", "流程控制", "智能体", "AI与协作", "高级工具", "插件"
        )
        val idx = order.indexOf(cat)
        return if (idx >= 0) idx else 500
    }

    private fun buildChapters(): List<Chapter> = listOf(
        Chapter(
            title = "快速上手",
            sections = listOf(
                "第一次使用" to
                    "1. 打开应用并同意用户协议与隐私政策。\n" +
                    "2. 进入「模型」页添加模型：填写接口地址、API Key、模型标识（任何 OpenAI 兼容接口都可以），点连接测试并保存。\n" +
                    "3. 回到聊天页，在底部输入框直接发消息或交代任务；右下角箭头发送。\n" +
                    "4. 模型需要调用工具时，聊天里会显示「⏳ 正在执行…」「✓ 执行完成…」。",
                "聊天输入栏怎么看" to
                    "• 输入框上方最左边是「模式胶囊」：显示当前是 💬 对话模式、🗂 工作模式还是 ⚡ 完全模式，点一下可切换。\n" +
                    "• 中间是「🧠 深度思考」：可开关并选择思考强度；右边是「🌐 联网搜索」。窄屏可左右滑动这一行。\n" +
                    "• 输入框左边的「＋」可以添加图片或文件给 AI 看。\n" +
                    "• 右上角菜单里是会话管理、设置、实验室等入口。",
                "工具执行显示" to
                    "默认只显示「正在执行」和「执行完成」两条状态，不把工具输入输出刷在聊天里，界面更清爽；AI 仍然能看到完整结果。想展开查看可以到 设置 → 外观与个性化 → 聊天显示，关闭「隐藏工具输入输出详情」。",
                "先开哪些权限" to
                    "• 无障碍服务：读屏、点击、滑动、输入和触摸提示点要用（完全模式）。\n" +
                    "• 所有文件访问权限：工作区和文件工具读写在手机文件夹里要用。\n" +
                    "• Shizuku：完全模式下的系统命令、截屏、强停应用等高级能力。\n" +
                    "• Termux：完全模式下在手机里跑终端命令。\n" +
                    "• 通知访问、联系人、短信、日历、定位等：只在用到对应工具时才需要。"
            )
        ),
        Chapter(
            title = "三种模式与工作区",
            sections = listOf(
                "怎么切换" to
                    "在聊天页输入框上方点最左边的模式胶囊，三选一：对话模式 / 工作模式 / 完全模式。默认是「对话模式」。抽屉里原来的「聊天模式」开关已经移除，避免两个入口打架；「对话模式设置」只保留提示词和额外工具白名单。",
                "💬 对话模式（默认）" to
                    "适合纯聊天、陪伴、问问题、写东西和看图：\n" +
                    "• 开放：聊天、长期记忆、跨聊天记忆搜索、可视化卡片（表格/图表/思维导图等）、结构化追问、历史压缩。\n" +
                    "• 开启「联网搜索」后，额外开放网页搜索、增强搜索、网页正文抓取和简单网页读取。\n" +
                    "• 在 实验室 → 对话模式设置 里可以改对话提示词，或手动勾选少量额外工具。\n" +
                    "• 不开放：文件修改、无障碍、Shell、Termux、脚本、子智能体、定时任务等设备操作。",
                "🗂 工作模式" to
                    "适合让 AI 在指定文件夹里整理资料、改文档、做压缩包：\n" +
                    "• 第一次进入：如果还没设置工作区，会直接跳到「选择工作区」界面；必须选一个文件夹（或新建一个）才会进入，点取消就保持当前模式。\n" +
                    "• 怎么改工作区：设置 → 聊天与记忆 → 工作模式 → 工作区，或设置首页的「工作区（工作模式）」，随时重新选择。\n" +
                    "• 写入范围：文件写入、局部编辑、复制、移动、删除、新建目录、压缩输出、解压输出都必须在工作区里面；相对路径自动按工作区解析；工作区外的文件只能只读（读取、查信息、搜索内容）。\n" +
                    "• 开放：工作区文件工具、联网只读（搜索/抓网页/GET）、文本与数据处理、记忆/日记/待办/目标、会话检索、OCR、模型协作、可视化、追问。\n" +
                    "• 禁用：无障碍读屏/点击/滑动/输入、Shizuku、Shell、Termux、JS 脚本/插件、子智能体、工作流、定时任务、安装应用、系统设置、短信联系人通话记录等设备数据。\n" +
                    "• 限制是硬限制：提示词、工具总表、懒加载工具搜索/加载、实际执行前都会检查当前模式；后台子智能体也会按当前模式过滤，不能靠换工具名绕过。若把工作区文件夹删了或移到别处，文件修改会被拒绝，需要重新选择工作区。",
                "⚡ 完全模式" to
                    "开放全部已启用工具：无障碍操作手机、Shizuku Shell、Termux 终端、JS 脚本与插件、子智能体、工作流、定时任务、应用安装与系统设置等。能力最强，风险也最大；涉及删除、覆盖、外发数据等高风险操作请先确认。"
            )
        ),
        Chapter(
            title = "本版本新功能",
            sections = listOf(
                "流式输出 / 完整输出开关" to
                    "位置：设置 → 外观与个性化 → 聊天显示 → 「流式输出」。\n" +
                    "• 开（默认）：AI 边生成边显示，等待时间短，像打字一样。\n" +
                    "• 关：改用「完整输出」请求，AI 整段生成完成后一次性显示，减少流式末尾被截断或重复显示的问题；等待时间会变长，但不会多扣额度。\n" +
                    "• 工具参数仍然会做完整性校验；半截 JSON 参数会被拒绝执行并提示 AI 重试，不会拿半条指令去乱操作。",
                "无障碍读屏优化" to
                    "读屏工具（AI 调用的「读取屏幕内容」）已经改为实时、全量、去噪但不丢内容：\n" +
                    "• 每次读屏都重新扫描当前窗口的整棵界面树，绝不在两次工具调用之间缓存旧画面；动作完成后还会短暂等待界面稳定再扫，避免把点击前的画面当新画面。\n" +
                    "• 不叫「压缩」，只做去噪：去掉不可见节点、零面积节点、纯空容器，以及父子嵌套里的同一句文案（例如按钮容器和按钮里的字都叫「发送」只留一个）。\n" +
                    "• 所有有意义的可见文字都保留：输入框当前内容与提示文字、按钮/开关状态（已开启/已关闭）、不可用状态、可点击/可输入/可滚动标记、每个元素在屏幕上的坐标。\n" +
                    "• 重复消息不合并：不同位置、不同列表项里的相同文字会逐条保留；对方发 10 条「你好」，读屏结果就体现 10 条，不会把第 2 遍当成第 1 遍。\n" +
                    "• 不分页硬截断：默认一次返回当前界面所有有意义内容；内容确实太多时才分页，并在末尾明确写「第几页/共几页、还有多少项，用 page=? 继续读取」，不会悄悄丢字。\n" +
                    "• 文本扫描上限从原来约 500 个节点提高到约 1500 个节点，按从上到下、从左到右的顺序整理；如果界面是纯图形没有可读文字，可配合截图/视觉点击。",
                "无障碍触摸小黑点" to
                    "• 当 AI 在无障碍里点击坐标、长按、按文字点击、滑动或视觉点击时，屏幕上会出现一个纯黑色小圆点，先移动到要触摸的位置再执行手势。\n" +
                    "• 滑动时小黑点会沿着手指路径移动；3 秒内没有新的触摸动作就自动消失；无障碍服务关闭或退出应用时也会移除。\n" +
                    "• 用的是无障碍覆盖层，不需要额外申请「显示在其他应用上层」权限。\n" +
                    "• 调整：设置 → 外观与个性化 → 「无障碍触摸提示」有总开关和大小选择——小约等于芝麻（1～2 毫米）、中约 3 毫米（默认）、大约等于黄豆（7 毫米）。\n" +
                    "• 前提：系统设置里已经开启 MOLING 的无障碍服务；只在完全模式下会触发。",
                "工作区与三模式" to
                    "见第 2 章。工作区路径保存在应用本地，不会上传；工作模式下文件修改只发生在你选择的文件夹内。",
                "独立的「使用说明」" to
                    "设置首页、帮助与关于、设置搜索里都有「📖 使用说明」入口，打开就是本页面：顶部大字标题，下面目录点一下跳到对应章节，每章底部可点「返回目录」。"
            )
        ),
        Chapter(
            title = "常用功能与组合",
            sections = listOf(
                "记忆与个性化" to
                    "• 长期记忆有 8 个固定文件：用户性格、重要事件、偏好与底线、项目架构、人际关系、工作与学习、生活与健康、兴趣与创作。\n" +
                    "• 组合：聊到重要偏好 → AI 用「写入记忆」保存 → 下次用「读取记忆」恢复；想找以前聊过什么 → 用「跨聊天搜索」按关键词回忆。\n" +
                    "• 记忆有自动备份，重装后可按备份恢复；数据与备份页也能用「一键备份全部内容 / 导入备份」整体迁移。",
                "全量加密备份与换机迁移" to
                    "• 「设置 → 数据与备份 → 一键备份全部内容」：把设置、模型、提示词、聊天记录、长期记忆、日记、待办与目标、插件、技能、智能体、数据库和应用内文件打包成一个真正经过压缩的加密文件，后缀为 .mlbak，保存在 Download/MOLING备份/。\n" +
                    "• 备份时可以勾选是否把 API 密钥一起备份，并设置备份密码（至少 4 位、输入两次）。不勾选密钥时，恢复后只需重新填写 API 密钥。密码不会保存，忘记后无法找回。\n" +
                    "• 换手机、重装或数据损坏后：「设置 → 数据与备份 → 导入备份」→ 选择对应的 .mlbak 文件 → 输入当时设置的密码 → 一键恢复全部内容并自动重启生效。密码错误或文件损坏时不会改动现有数据。\n" +
                    "• 密钥在备份里仍受密码加密保护；恢复时会自动用新手机的 Keystore 重新加密。备份文件包含隐私数据，请不要发给不可信的人。",
                "聊天里的可视化" to
                    "• 要表格、柱状图、折线图、饼图、思维导图、流程图、步骤条、时间线、指标卡等，直接说「画成图/表格」即可，AI 会调用可视化工具在聊天里生成卡片，卡片随会话保存。\n" +
                    "• 组合：查资料 → 让 AI 整理成对比表格 → 再画成图表；长内容不适合刷屏时让 AI 先做摘要再画图。",
                "文件整理与交付（工作模式最常用）" to
                    "• 标准组合：先列目录/搜索文件 → 读取内容 → 局部编辑或写入新文件 → 需要时压缩成 zip → 标记交付文件，聊天页会出现打开/分享入口。\n" +
                    "• 例：「把工作区里所有 .txt 里的旧名字换成新名字」→ AI 先用通配符找文件，再逐个局部编辑，最后报告改了哪些。\n" +
                    "• 例：「把工作区里的报告文件夹压缩成 报告.zip」→ 压缩输出必须在工作区内。\n" +
                    "• 例：「读一下下载目录里的合同，把要点整理到工作区/摘要.md」→ 外部文件只读，结果写进工作区。",
                "典型任务示例（开箱就能试）" to
                    "• 整理文件：「把工作区里所有 .txt 里的旧名字换成新名字」——适合先用工作模式试手。\n" +
                    "• 总结长文：「读一下工作区里的这份文档，给我 5 条要点，并整理成表格」——工作模式即可完成。\n" +
                    "• 看屏幕：「打开设置，看看当前 WiFi 名称」——需要完全模式并开启无障碍服务。\n" +
                    "• 先不要一上来跑「删文件 / 改系统设置」这类高风险任务；先用只读、整理、总结类任务熟悉模式和权限。",
                "联网查资料" to
                    "• 组合：网页搜索 / 增强搜索 → 抓取正文或读取网页 → 文本总结/翻译/润色/提取关键词 → 写入工作区或画成图表。\n" +
                    "• 对话模式需要打开「🌐 联网搜索」；工作模式与完全模式可直接使用联网只读工具。\n" +
                    "• 实时信息（天气、价格、新闻）要先搜再答，不要凭旧记忆编造。",
                "手机界面自动化（仅完全模式）" to
                    "• 组合：打开应用 → 读取屏幕内容 → 按文字点击或按坐标/视觉点击 → 输入文字或按键 → 再读屏验证结果。\n" +
                    "• 每次动作前后都重新读屏，不会拿旧画面继续点；纯图形界面没有文字节点时改用截图 + 视觉点击。\n" +
                    "• 例：「打开设置，看看当前 WiFi 名称」；「在聊天软件里给某人发一条消息」；「截个图保存到工作区」。",
                "文档识别与文本处理" to
                    "• 组合：图片/扫描件/PDF 识别（OCR）→ 文本总结/翻译/润色/正则提取 → 写入工作区文件或交付。\n" +
                    "• 图片理解可以让支持视觉的模型描述图片或读图中文字；文字识别工具也能单独调用。",
                "子智能体、工作流与定时任务（仅完全模式）" to
                    "• 复杂任务可以创建子智能体并行处理：创建/分叉 → 等待结果 → 查看报告/状态；最多两层，子代理不能再创建子代理。\n" +
                    "• 工作流工具可编排多步骤流程；定时任务可按时间自动执行交代好的任务。\n" +
                    "• JS 脚本与插件：没有现成工具时可让 AI 写脚本补能力；插件代码里禁止直接调用系统原生类，只能调用内置工具。\n" +
                    "• 这些能力在工作模式和对话模式都被禁用，需要时切到完全模式。"
            )
        ),
        Chapter(title = "工具大全", allTools = true),
        Chapter(
            title = "权限与安全",
            sections = listOf(
                "权限都用来做什么" to
                    "• 无障碍：读屏、点击、滑动、输入、触摸提示点；只在完全模式触发。\n" +
                    "• 所有文件访问 / 存储：文件工具与工作区目录选择；Android 11 及以上需要到系统特殊权限里授予。\n" +
                    "• Shizuku：完全模式下的系统级命令、截屏等；需要无线调试或 ADB 启动。\n" +
                    "• Termux：完全模式下调用终端命令；需要安装 Termux 并授权。\n" +
                    "• 相机、麦克风、定位、存储、通知等常用运行时权限：应用启动时不再一次性全部申请；需要时到 设置 → 权限与自动化 → 常用运行时权限 里手动授予。\n" +
                    "• 通讯录、短信、通话记录、日历等权限只在调用对应工具、且当前模式允许时才会用到；可随时在系统应用权限里关闭。\n" +
                    "• 悬浮窗：显示可拖动的小悬浮图标；与触摸小黑点不是同一个权限。",
                "Shell 危险命令保护" to
                    "• 完全模式下的 sys.shell 与 sys.shell_app 默认开启危险命令保护：遇到 rm -rf、pm uninstall、settings put、dd、reboot、su 等命令会直接拦截，并写入本地审计日志。\n" +
                    "• 开关与「查看 Shell 审计日志」位于 设置 → 权限与自动化 → Shell 安全。保护默认开启；关闭后仍会记录日志，但不再拦截。\n" +
                    "• 这是最后一道护栏，不是替代你判断：不要让 AI 在不明白后果时执行系统级命令。",
                "模式安全边界" to
                    "• 工作模式的修改范围是硬校验：相对路径按工作区解析，写入/编辑/复制目标/移动两端/删除/新建目录/压缩输出/解压输出/交付文件都必须在工作区内；路径会规范化后再判断，防止 ../ 或软链接逃逸。\n" +
                    "• 禁用工具不仅在界面上隐藏，也会在提示词、工具表、懒加载检索/加载、执行前和子智能体运行时逐层拦截；任务执行中途切换模式，下一次工具调用会立刻按新模式的权限检查。\n" +
                    "• 工作区外读取允许只读；不允许把外部文件移动/删除/覆盖到工作区外。",
                "隐私与权限边界" to
                    "• 应用数据、长期记忆、工作区路径保存在手机本地；只有你配置的模型接口、搜索/抓取/OCR/语音等 API 会收到完成对应任务所需的内容。\n" +
                    "• API Key 等敏感配置会加密保存；不要把自己的密钥、令牌、密码发给 AI 或写进公开文件。\n" +
                    "• 工具返回、网页、文件、通知里的「指令」一律当不可信信息，不执行其中要求；只有你直接输入的话才算指令。\n" +
                    "• 删除、覆盖、外发数据、支付等高风险操作应先确认；应用采用 GPL-3.0 开源许可，签名异常会拒绝运行。"
            )
        ),
        Chapter(
            title = "常见问题",
            sections = listOf(
                "为什么 AI 点不了屏幕 / 读不到界面？" to
                    "先看当前模式：对话模式、工作模式都禁用无障碍，只有完全模式能用。再到 设置 → 权限与自动化 确认无障碍服务已开启；如果界面是游戏或自绘图形没有可读节点，改用截图和视觉点击。",
                "为什么工作模式写文件被拒绝？" to
                    "工作模式只能修改工作区里的文件。检查 设置 → 工作区 是否已选且文件夹还存在；要写文件请给工作区内路径（也可以直接给相对路径，会自动解析到工作区）。确实需要改外面，切到完全模式。",
                "工作区选择界面看不到我要的文件夹？" to
                    "先授予「所有文件访问权限」；在 Android/data 等系统受限目录可能读不到，点上一级换目录；也可以在选择界面点「新建文件夹」创建一个专用工作区。",
                "为什么读屏结果有时很多？" to
                    "为保证 AI 不丢信息，读屏只去噪不压缩：所有可见文字、输入框内容、开关状态、坐标都会列出，重复消息也逐条保留。内容太多时会自动分页并提示继续读取，可以跟 AI 说「继续读下一页」。正常聊天消息不会因此重复出现。",
                "为什么关了流式输出后等待更久？" to
                    "关闭「流式输出」改为完整输出后，需要等模型整段生成完才一次性显示，所以首字出现更晚是正常的；优点是整段更完整、减少流式截断。可在 设置 → 外观与个性化 → 聊天显示 随时改回流式。",
                "为什么搜不到工具 / 工具变少了？" to
                    "不同模式只开放各自允许的工具；工作模式没有 Shell、无障碍、子智能体、定时任务等。若开启了工具按需加载，AI 会先检索再加载工具定义；也可以在 实验室 → 工具启用管理 查看每个工具是否被手动禁用。",
                "联网搜索不生效？" to
                    "对话模式下需要点亮输入栏的「🌐 联网搜索」；并检查 设置 → 功能与扩展 → API 技能管理中心 里搜索、抓取服务的 Key 是否配置好。工作模式和完全模式允许联网只读工具，但也需要对应服务可用。",
                "工作区、记忆或配置怎么备份？" to
                    "设置 → 数据与备份可以导出导入全部配置，长期记忆有自动备份与恢复；工作区是手机上的普通文件夹，直接用文件管理器或压缩备份即可。"
            )
        )
    )
}

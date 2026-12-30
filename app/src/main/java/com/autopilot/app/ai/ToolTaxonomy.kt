package com.autopilot.app.ai

import com.autopilot.app.tools.Tool

object ToolTaxonomy {

    data class Group(
        val domain: String,
        val function: String,
        val ids: Set<String>,
        val keywords: List<String>
    )

    private val groups: List<Group> = listOf(

        Group("语音与音频", "语音合成与播报",
            setOf("tts.speak", "sys.tts"),
            listOf("语音", "朗读", "播报", "说话", "读出来", "TTS", "发声", "合成", "念")),
        Group("语音与音频", "朗读控制",
            setOf("tts.stop", "tts.switch", "tts.status"),
            listOf("停止朗读", "语音引擎", "切换引擎", "打断朗读")),
        Group("语音与音频", "录音",
            setOf("sys.audio_record"),
            listOf("录音", "麦克风", "录下来", "音频采集")),
        Group("语音与音频", "音量与铃声",
            setOf("sys.volume", "sys.ringer"),
            listOf("音量", "铃声", "静音", "响铃", "震动模式", "调小声")),

        Group("屏幕、界面与视觉", "读屏与截图",
            setOf("sys.read_screen", "sys.screenshot"),
            listOf("屏幕", "读屏", "截图", "截屏", "当前界面", "看到了什么", "屏幕内容")),
        Group("屏幕、界面与视觉", "点击、滑动与视觉点击",
            setOf("sys.click", "sys.longclick", "sys.swipe", "sys.vision_click"),
            listOf("点击", "点一下", "长按", "滑动", "划动", "手势", "视觉点击", "按坐标")),
        Group("屏幕、界面与视觉", "文本输入与按键",
            setOf("sys.input", "sys.key"),
            listOf("输入", "打字", "填字", "按键", "返回键", "Home键", "键盘")),
        Group("屏幕、界面与视觉", "应用界面切换与提示",
            setOf("sys.open_app", "sys.close_app", "sys.get_front", "sys.toast"),
            listOf("打开应用", "关闭应用", "前台应用", "当前应用", "提示", "Toast")),
        Group("屏幕、界面与视觉", "图像理解与 OCR",
            setOf("image.describe", "image.ocr"),
            listOf("图片", "图像", "识别图片", "看图", "OCR", "文字识别", "描述图片")),
        Group("屏幕、界面与视觉", "聊天内可视化",
            setOf("ui.table", "ui.chart", "ui.view"),
            listOf("表格", "图表", "可视化", "画图", "画表格", "作图", "柱状图", "折线图", "饼图", "环形图",
                "面积图", "散点图", "雷达图", "堆叠柱", "横柱图", "指标卡", "进度条", "步骤条", "时间线", "对比卡",
                "流程图", "思维导图", "脑图", "数据可视化", "chart", "table", "mindmap", "flowchart")),
        Group("屏幕、界面与视觉", "拍照与摄像头",
            setOf("sys.camera_photo"),
            listOf("拍照", "相机", "摄像头", "前置", "后置", "拍一张")),

        Group("文件与存储", "读取与写入文件",
            setOf("file.read", "file.write", "file.edit"),
            listOf("文件", "读取文件", "写文件", "保存文件", "文本文件", "局部编辑", "替换文本", "改文件")),
        Group("文件与存储", "复制、移动与删除",
            setOf("file.copy", "file.move", "file.delete"),
            listOf("复制", "移动", "删除", "改名", "剪切")),
        Group("文件与存储", "目录、压缩与解压",
            setOf("file.mkdir", "file.zip", "file.unzip"),
            listOf("新建目录", "文件夹", "压缩", "解压", "zip", "rar", "打包")),
        Group("文件与存储", "交付文件",
            setOf("file.present"),
            listOf("交付文件", "标记文件", "打开文件", "分享文件", "最终产物", "present")),
        Group("文件与存储", "文件搜索与信息",
            setOf("file.search", "file.info", "info.files", "file.glob", "file.grep"),
            listOf("搜索文件", "查找文件", "文件信息", "文件列表", "目录列表", "通配符", "glob", "文件内容搜索", "grep", "正则搜索")),

        Group("文件与存储", "默认工作目录",
            setOf("fs.workdir"),
            listOf("默认目录", "工作目录", "当前目录", "workdir", "默认路径", "切换目录")),

        Group("网络与搜索", "HTTP 请求",
            setOf("net.get", "net.post", "net.put", "net.delete"),
            listOf("HTTP", "请求", "接口", "GET", "POST", "PUT", "DELETE", "API")),
        Group("网络与搜索", "下载文件",
            setOf("net.download"),
            listOf("下载", "下载文件", "保存网络文件", "URL 下载")),
        Group("网络与搜索", "网页搜索与联网搜索",
            setOf("web.search", "paid_search"),
            listOf("搜索", "网页搜索", "联网", "查资料", "网上查", "增强联网搜索")),
        Group("网络与搜索", "网页正文抓取",
            setOf("web.fetch"),
            listOf("抓取网页", "网页正文", "读取网页", "网页内容", "fetch", "文章正文")),

        Group("文本与数据处理", "文本匹配、提取与拼接",
            setOf("text.regex_run", "text.json_get", "text.concat"),
            listOf("文本", "正则", "匹配", "提取", "JSON", "拼接", "格式化")),
        Group("文本与数据处理", "编码与哈希",
            setOf("text.base64", "text.urlcode", "text.hash"),
            listOf("Base64", "URL 编码", "解码", "哈希", "MD5", "SHA", "编码")),

        Group("文本与数据处理", "文档识别与 OCR",
            setOf("ocr.scan"),
            listOf("OCR", "识别文字", "扫描件", "PDF 提取", "图片转文字", "文档识别", "版面解析")),

        Group("记忆与日记", "长期记忆",
            setOf("memory.read", "memory.save", "memory.delete", "memory.temp"),
            listOf("记忆", "记住", "忘掉", "长期记忆", "临时记忆", "偏好")),
        Group("记忆与日记", "跨聊天记忆检索",
            setOf("memory.search_chats"),
            listOf("跨聊天", "历史聊天", "以前聊过", "回忆", "搜索聊天记录", "上下文")),
        Group("记忆与日记", "日记本",
            setOf("diary.write", "diary.list", "diary.read", "diary.update", "diary.delete", "diary.clear"),
            listOf("日记", "写日记", "读日记", "日记列表", "删除日记")),
        Group("记忆与日记", "历史压缩",
            setOf("sys.compress_history"),
            listOf("压缩历史", "压缩上下文", "节省 Token", "总结对话")),

        Group("记忆与日记", "会话事件检索与追溯",
            setOf("chat.event_search", "chat.event_read", "chat.event_trace"),
            listOf("会话事件", "事件检索", "消息定位", "读取消息", "事件关联", "追溯", "trace", "event_id")),

        Group("个人信息与设备数据", "联系人、通话与短信",
            setOf("info.contacts", "contact.save", "sys.dial", "info.call_log", "info.sms"),
            listOf("联系人", "通讯录", "打电话", "拨号", "通话记录", "短信", "发短信")),
        Group("个人信息与设备数据", "日历与通知",
            setOf("info.calendar", "calendar.add", "info.notifications"),
            listOf("日历", "日程", "新建日程", "通知", "消息通知")),
        Group("个人信息与设备数据", "定位、传感器与步数",
            setOf("info.location", "sys.sensors", "sys.steps"),
            listOf("定位", "位置", "GPS", "传感器", "步数", "计步", "陀螺仪")),
        Group("个人信息与设备数据", "设备与系统信息",
            setOf("info.sysinfo", "info.time", "info.random", "sys.wifi_info",
                "sys.accounts", "sys.bluetooth_devices", "info.phone_number"),
            listOf("系统信息", "设备信息", "时间", "日期", "随机数", "WiFi", "账户", "蓝牙", "本机号码")),
        Group("个人信息与设备数据", "剪贴板",
            setOf("info.clip_get", "info.clip_set"),
            listOf("剪贴板", "复制文本", "读取剪贴板", "写入剪贴板")),

        Group("系统与应用管理", "Shell、终端与应用状态",
            setOf("sys.shell", "sys.shell_app", "termux.status", "termux.run", "mt.status",
                "termux.job_list", "termux.job_output", "termux.job_kill"),
            listOf("Shell", "终端", "命令", "Termux", "Linux", "脚本", "pm", "am",
                "MT管理器", "MT 管理器", "MT", "管理器", "存活", "是否运行")),
        Group("系统与应用管理", "Termux 持久会话",
            setOf("termux.session_open", "termux.session_list", "termux.session_send",
                "termux.session_read", "termux.session_signal", "termux.session_close"),
            listOf("持久终端", "终端会话", "交互会话", "发给终端", "终端输出", "发送信号", "关闭会话", "session")),
        Group("系统与应用管理", "应用管理",
            setOf("info.apps", "app.install", "app.shortcut"),
            listOf("应用列表", "安装 APK", "卸载", "桌面快捷方式", "已安装应用")),
        Group("系统与应用管理", "系统设置",
            setOf("sys.wifi_settings", "sys.bluetooth_settings", "sys.alarm",
                "sys.battery_opt", "sys.brightness"),
            listOf("WiFi 设置", "蓝牙设置", "闹钟", "电池优化", "亮度", "系统设置")),
        Group("系统与应用管理", "工具目录与 JS 脚本",
            setOf("sys.list_available_tools", "sys.js_engine", "tools.js_exec"),
            listOf("工具列表", "可用工具", "JS", "脚本", "JavaScript", "执行脚本", "引擎")),
        Group("系统与应用管理", "震动反馈",
            setOf("sys.vibrate"),
            listOf("震动", "振动", "马达", "反馈")),

        Group("流程控制", "变量与运算",
            setOf("logic.setvar", "logic.varop"),
            listOf("变量", "赋值", "运算", "加减", "计算")),
        Group("流程控制", "等待与条件",
            setOf("logic.wait", "logic.wait_text"),
            listOf("等待", "延时", "等到", "屏幕出现文字", "条件")),
        Group("流程控制", "日志、通知与异常",
            setOf("logic.log", "logic.notify", "logic.throw"),
            listOf("日志", "通知", "异常", "报错", "中断")),
        Group("流程控制", "任务清单",
            setOf("todo.write"),
            listOf("任务清单", "待办", "todo", "to-do", "多步任务", "进度列表")),
        Group("流程控制", "跨回合目标",
            setOf("goal.create", "goal.get", "goal.update"),
            listOf("目标", "跨回合目标", "长期任务", "目标进度", "goal")),
        Group("流程控制", "用户追问与交互",
            setOf("user.ask"),
            listOf("问用户", "追问", "让用户选", "选择题", "确认", "补充信息", "ask_user")),
        Group("系统与应用管理", "定时任务",
            setOf("schedule.create", "schedule.list", "schedule.view", "schedule.update"),
            listOf("定时任务", "定时指令", "提醒", "每天", "每周", "定时执行", "schedule")),

        Group("AI 与协作", "工作流编排",
            setOf("workflow.run"),
            listOf("工作流", "workflow", "多子代理", "批量子代理", "步骤编排", "DAG", "流水线", "依赖并行")),
        Group("AI 与协作", "技能包加载",
            setOf("skill.load"),
            listOf("技能包", "技能", "操作手册", "流程模板", "skill", "按需加载", "手册")),
        Group("AI 与协作", "模型调用",
            setOf("ai.ask_model"),
            listOf("模型", "子任务", "识图模型", "高级模型", "另一个模型", "AI 协作")),
        Group("AI 与协作", "智能体管理",
            setOf("agent.create", "agent.list", "agent.status", "agent.message", "agent.send",
                "agent.report", "agent.search", "agent.pause", "agent.resume", "agent.stop",
                "agent.rename", "agent.delete", "agent.set_model", "agent.set_tools", "agent.set_wake_policy",
                "agent.wake", "agent.ask", "agent.create_session",
                "agent.fork", "agent.wait", "agent.models", "agent.trace"),
            listOf("智能体", "子代理", "创建智能体", "删除智能体", "删除子代理", "清理智能体", "唤醒", "暂停", "恢复", "改模型", "授权工具",
                "继承上下文", "等待结果", "可用模型", "fork", "wait", "关系链", "父子关系", "追踪", "delete")),
        Group("AI 与协作", "群聊协作",
            setOf("group.create", "group.dissolve", "group.history", "group.invite", "group.kick",
                "group.list", "group.mute", "group.report", "group.send", "group.send_file",
                "group.set_task"),
            listOf("群聊", "群组", "拉人", "踢人", "发群消息", "群文件", "群任务", "禁言"))
    )

    private val byId: Map<String, Group> = buildMap {
        for (g in groups) for (id in g.ids) put(id, g)
    }

    private val prefixGroups: List<Pair<String, Group>> = listOf(
        "agent." to groups.first { it.function == "智能体管理" },
        "group." to groups.first { it.function == "群聊协作" }
    )

    private val domainHints: Map<String, String> = mapOf(
        "语音与音频" to "所有“说话/朗读/录音/音量”的能力都在这里；语音相关优先看这一组",
        "屏幕、界面与视觉" to "读屏、截图、点击滑动、输入、看图 OCR、拍照、聊天内可视化（表格/图表/流程图/思维导图等）",
        "文件与存储" to "本地文件、目录、压缩包、文件搜索、默认工作目录",
        "网络与搜索" to "HTTP 接口、下载、网页搜索",
        "文本与数据处理" to "正则、JSON、编码、哈希、文本拼接",
        "记忆与日记" to "长期记忆、跨聊天回忆、日记、历史压缩、会话事件追溯",
        "个人信息与设备数据" to "联系人/短信/通话/日历/通知/定位/传感器/设备信息/剪贴板",
        "系统与应用管理" to "Shell、Termux、持久终端会话、应用安装、系统设置、JS 脚本、震动",
        "流程控制" to "变量、等待、日志、通知、异常",
        "AI 与协作" to "模型调用、智能体与关系链、技能包、工作流编排、群聊"
    )

    fun groupOf(tool: Tool): Group {
        byId[tool.id]?.let { return it }
        for ((prefix, g) in prefixGroups) if (tool.id.startsWith(prefix)) return g
        return Group(tool.category, "未细分", setOf(tool.id), listOf(tool.category))
    }

    fun fullName(tool: Tool): String {
        val g = groupOf(tool)
        return "${g.domain} / ${g.function}"
    }

    fun matches(tool: Tool, category: String): Boolean {
        if (category.isBlank()) return true
        val g = groupOf(tool)
        val c = category.trim()
        return g.domain.contains(c, ignoreCase = true) ||
            g.function.contains(c, ignoreCase = true) ||
            tool.category.contains(c, ignoreCase = true) ||
            g.keywords.any { it.contains(c, ignoreCase = true) }
    }

    fun searchText(tool: Tool): String {
        val g = groupOf(tool)
        return "${g.domain} ${g.function} ${g.keywords.joinToString(" ")}"
    }

    fun catalog(tools: List<Tool>, withDesc: Boolean = false,
                noDesc: (Tool) -> Boolean = { false }): String {
        val items = tools.map { it to groupOf(it) }
        val domains = items.map { it.second.domain }.distinct()
            .sortedBy { domainOrder(it) }
        return buildString {
            for (domain in domains) {
                val inDomain = items.filter { it.second.domain == domain }
                if (inDomain.isEmpty()) continue
                append("【").append(domain).append("】")
                domainHints[domain]?.let { append(it) }
                append('\n')
                val functions = inDomain.map { it.second.function }.distinct()
                for (fn in functions) {
                    append("  · ").append(fn).append("：")
                    append(inDomain.filter { it.second.function == fn }
                        .joinToString("、") { (t, _) ->
                            val base = "${t.id} ${com.autopilot.app.core.AppRuntimeStatus.decorateToolName(t.id, t.name)}"
                            if (withDesc && !noDesc(t)) "$base（${
                                com.autopilot.app.core.AppRuntimeStatus.decorateToolDesc(t.id, t.desc)
                            }）" else base
                        })
                    append('\n')
                }
            }

            val fallback = items.filter { it.second.function == "未细分" }
            if (fallback.isNotEmpty()) {
                append("【未细分（原分类）】\n")
                fallback.groupBy { it.first.category }.forEach { (cat, list) ->
                    append("  · ").append(cat).append("：")
                    append(list.joinToString("、") { (t, _) ->
                        val base = "${t.id} ${com.autopilot.app.core.AppRuntimeStatus.decorateToolName(t.id, t.name)}"
                        if (withDesc && !noDesc(t)) "$base（${
                            com.autopilot.app.core.AppRuntimeStatus.decorateToolDesc(t.id, t.desc)
                        }）" else base
                    })
                    append('\n')
                }
            }
        }
    }

    private fun domainOrder(domain: String): Int {
        val idx = domainHints.keys.indexOf(domain)
        return if (idx >= 0) idx else Int.MAX_VALUE
    }
}

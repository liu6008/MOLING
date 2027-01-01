package com.autopilot.app.data

enum class InteractionMode(val key: String, val label: String, val shortLabel: String, val desc: String) {
    CHAT("chat", "对话模式", "对话模式", "纯聊天、记忆与可视化；开启联网搜索后才可搜索和读取网页。"),
    WORK("work", "工作模式", "工作模式", "只能在指定工作区内读写、修改文件；可搜索网页、文本处理与记忆；禁用无障碍、Shell、Termux、脚本、子智能体、工作流与定时任务。"),
    FULL("full", "完全模式", "完全模式", "开放全部已启用工具，可操作手机、执行 Shell/Termux、脚本、子智能体、工作流与定时任务。");

    companion object {
        fun fromKey(key: String?): InteractionMode =
            entries.firstOrNull { it.key == key } ?: CHAT
    }
}

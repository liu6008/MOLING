package com.autopilot.app.agent

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.data.AgentRecord
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.AgentStatus
import com.autopilot.app.data.ChatStore
import com.autopilot.app.ui.Ui
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AgentDetailActivity : AppCompatActivity() {

    private lateinit var agent: AgentRecord
    private lateinit var content: LinearLayout
    private lateinit var statusView: TextView
    private var tab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("agent_id").orEmpty()
        val a = AgentRepo.findById(this, id)
        if (a == null) { Toast.makeText(this, "智能体不存在", Toast.LENGTH_SHORT).show(); finish(); return }
        agent = a

        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(ctx))
        }

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 6))
        }
        bar.addView(TextView(ctx).apply {
            text = "←"
            textSize = 22f
            setPadding(Ui.dp(ctx, 8), 0, Ui.dp(ctx, 12), 0)
            setOnClickListener { finish() }
        })
        bar.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(ctx).apply {
                text = agent.name; textSize = 18f; setTypeface(null, Typeface.BOLD)
            })
            addView(TextView(ctx).apply {
                text = "编号 ${String.format(Locale.US, "%04d", agent.agentNo)} · session ${agent.sessionId}"
                textSize = 11f; setTextColor(0xFF8A8F9C.toInt())
            })
        })
        statusView = TextView(ctx).apply {
            textSize = 12f; setTextColor(0xFF4F6BFF.toInt())
        }
        bar.addView(statusView)
        root.addView(bar)

        val tabs = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0)
        }
        listOf("对话", "工作状态", "文件").forEachIndexed { i, title ->
            tabs.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { tab = i; render() }
            })
        }
        root.addView(tabs)
        root.addView(TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1))
            setBackgroundColor(0x228A8F9C)
        })

        val scroll = ScrollView(ctx)
        content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 12), Ui.dp(ctx, 16), Ui.dp(ctx, 40))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        render()
    }

    private fun render() {
        agent = AgentRepo.findById(this, agent.id) ?: agent

        val reallyRunning = AgentRuntime.isRunning(agent.id)
        statusView.text = when {
            reallyRunning -> "● 运行中 ${agent.usedRounds}/${agent.maxRounds}"
            agent.status == AgentStatus.RUNNING -> "○ 空闲（状态残留）"
            agent.status == "QUEUED" -> "○ 排队中"
            agent.status == AgentStatus.PAUSED -> "Ⅱ 已暂停"
            agent.status == AgentStatus.STOPPED -> "■ 已停止"
            agent.status == AgentStatus.DONE -> "✓ 已完成"
            agent.status == AgentStatus.FAILED -> "! 失败"
            else -> agent.status
        }
        content.removeAllViews()
        when (tab) {
            0 -> renderDialog()
            1 -> renderStatus()
            else -> renderFiles()
        }
    }

    private fun renderDialog() {
        val ctx = this
        val conv = ChatStore.load(ctx, agent.sessionId)
        if (conv == null || conv.messages.isEmpty()) {
            content.addView(TextView(ctx).apply { text = "还没有对话内容"; setTextColor(0xFF8A8F9C.toInt()) })
            return
        }
        for (m in conv.messages.takeLast(80)) {
            val isUser = m.role == "user"
            content.addView(TextView(ctx).apply {
                text = (if (isUser) "用户：" else "智能体：") + AgentRuntime.stripUntrusted(m.content).take(3000)
                textSize = 13f
                setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8))
                background = GradientDrawable().apply {
                    cornerRadius = Ui.dp(ctx, 10).toFloat()
                    setColor(if (isUser) 0x1A4F6BFF else 0x148A8F9C)
                }
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4))
                layoutParams = lp
            })
        }
    }

    private fun renderStatus() {
        val ctx = this
        val body = StringBuilder()
        body.append("任务：${agent.task}\n\n")
        body.append("模型：${agent.modelId}\n")
        body.append("层级：depth=${agent.depth}  root=${agent.rootId ?: "-"}  parent=${agent.parentId ?: "用户"}\n")
        body.append("回合：${agent.usedRounds}/${agent.maxRounds}（创建后不可修改上限）\n")
        body.append("工具白名单：${agent.toolScope?.joinToString() ?: "全部业务工具"}\n")
        body.append("唤醒策略：${com.autopilot.app.data.Store.getAllowWakeBy(agent.sessionId)}\n")
        body.append("工作目录：${AgentWorkspace.agentDir(ctx, agent.agentNo).absolutePath}\n")
        body.append("已用空间：${AgentWorkspace.dirSize(AgentWorkspace.workspaceDir(ctx, agent.agentNo)) / 1024 / 1024}MB / 100MB\n")
        content.addView(TextView(ctx).apply {
            text = body.toString(); textSize = 13f
        })

        content.addView(TextView(ctx).apply {
            text = "唤醒关系"; textSize = 13f; setTypeface(null, Typeface.BOLD)
            setPadding(0, Ui.dp(ctx, 14), 0, Ui.dp(ctx, 2))
        })
        content.addView(TextView(ctx).apply {
            text = buildWakeTree(); textSize = 12f
            setTextColor(0xFF4A5568.toInt())
        })
        content.addView(TextView(ctx).apply {
            text = "最近 5 条工具调用链"; textSize = 13f; setTypeface(null, Typeface.BOLD)
            setPadding(0, Ui.dp(ctx, 16), 0, Ui.dp(ctx, 4))
        })
        val chains = AgentRepo.recentChains(ctx, agent.sessionId, 5)
        if (chains.isEmpty()) content.addView(TextView(ctx).apply {
            text = "暂无"; textSize = 12f; setTextColor(0xFF8A8F9C.toInt())
        })
        for (c in chains) {
            content.addView(TextView(ctx).apply {
                text = "${if (c.ok) "✓" else "✗"} ${c.toolName}  ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(c.at))}\n${c.summary}"
                textSize = 12f
                setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4))
            })
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("暂停") { AgentRuntime.pause(ctx, agent.id); render() })
        row.addView(btn("恢复") { AgentRuntime.resume(ctx, agent.id); render() })
        row.addView(btn("停止") { AgentRuntime.stop(ctx, agent.id); render() })
        content.addView(row)
    }

    private fun buildWakeTree(): String {
        val ctx = this
        val sb = StringBuilder()
        val up = mutableListOf<String>()
        var cur: AgentRecord? = agent
        var guard = 0
        while (guard < 4) {
            val sid = cur?.sessionId ?: break
            val p = AgentRepo.whoWokeMe(ctx, sid).firstOrNull()
                ?.let { AgentRepo.findBySession(ctx, it) }
            if (p == null) break
            up.add(0, "${p.name}【${p.status}】")
            cur = p
            guard++
        }
        sb.append("↑ 上游：")
        if (up.isEmpty()) sb.append("用户 / 主控")
        else sb.append(up.joinToString(" → "))
        sb.append(" → ${agent.name}【${agent.status}】\n")
        val children = AgentRepo.listAgents(ctx).filter { it.parentId == agent.id }
        sb.append("↓ 下级：")
        if (children.isEmpty()) {
            sb.append("无\n")
        } else {
            sb.append("\n")
            children.forEachIndexed { i, c ->
                sb.append(if (i == children.lastIndex) "   └ " else "   ├ ")
                sb.append("${c.name}【${c.status}】 ${c.usedRounds}/${c.maxRounds}回合\n")
            }
        }
        return sb.toString().trimEnd()
    }

    private fun btn(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(android.graphics.Color.BLACK)
            background = Ui.rounded(this@AgentDetailActivity, android.graphics.Color.WHITE, 14, android.graphics.Color.BLACK, 1)
            stateListAnimator = null
            Ui.jelly(this)
            setOnClickListener { onClick() }
        }

    private fun renderFiles() {
        val ctx = this
        val dirs = listOf(
            "input" to AgentWorkspace.inputDir(ctx, agent.agentNo),
            "output" to AgentWorkspace.outputDir(ctx, agent.agentNo),
            "temp" to AgentWorkspace.tempDir(ctx, agent.agentNo)
        )
        for ((label, dir) in dirs) {
            content.addView(TextView(ctx).apply {
                text = "$label（${dir.absolutePath}）"
                textSize = 13f; setTypeface(null, Typeface.BOLD)
                setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 4))
            })
            val files = dir.listFiles()?.sortedBy { it.name } ?: emptyList()
            if (files.isEmpty()) {
                content.addView(TextView(ctx).apply {
                    text = "空"; textSize = 12f; setTextColor(0xFF8A8F9C.toInt())
                })
            }
            for (f in files) {
                content.addView(TextView(ctx).apply {
                    text = "${if (f.isDirectory) "📁" else "📄"} ${f.name}  (${f.length() / 1024}KB)"
                    textSize = 12f
                    setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6))
                    setOnClickListener {
                        try {
                            val dest = AgentWorkspace.export(ctx, agent, f)
                            Toast.makeText(ctx, "已导出到 ${dest.absolutePath}", Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Toast.makeText(ctx, "导出失败：${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
        }
    }
}

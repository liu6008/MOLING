package com.autopilot.app.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.ChatActivity
import com.autopilot.app.R
import com.autopilot.app.agent.AgentDetailActivity
import com.autopilot.app.agent.AgentSearch
import com.autopilot.app.agent.AgentWorkspace
import com.autopilot.app.agent.AgentRuntime
import com.autopilot.app.core.AutomationService
import com.autopilot.app.data.AgentRecord
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.AgentStatus
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.Store
import com.autopilot.app.util.AllFilesAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FriendsFragment : Fragment() {

    private lateinit var recycler: RecyclerView
    private lateinit var adapter: FriendAdapter
    private val handler = Handler(Looper.getMainLooper())
    private var items: List<FriendItem> = emptyList()

    private val ticker = object : Runnable {
        override fun run() {
            load()
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.BG)
        }

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 6))
        }
        bar.addView(TextView(ctx).apply {
            text = "好友"
            textSize = 22f
            setTextColor(Mono.FG)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(iconButton(ctx, "＋") { newConversation() })
        bar.addView(iconButton(ctx, "🔍") { showSearch() })
        root.addView(bar)

        root.addView(statusRow(ctx))
        root.addView(agentSummary(ctx))

        recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            clipToPadding = false
            setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 24))
        }
        adapter = FriendAdapter()
        recycler.adapter = adapter
        root.addView(recycler, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val swipe = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun onMove(r: RecyclerView, vh: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder) = false
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                val item = items.getOrNull(pos) ?: return
                confirmDelete(item)
            }
        })
        swipe.attachToRecyclerView(recycler)
        return root
    }

    override fun onResume() { super.onResume(); handler.post(ticker) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(ticker) }

    private fun iconButton(ctx: android.content.Context, text: String, onClick: () -> Unit) =
        TextView(ctx).apply {
            this.text = text
            textSize = 18f
            setTextColor(Mono.FG)
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6))
            setOnClickListener { onClick() }
        }

    private fun statusRow(ctx: android.content.Context): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 6))
        }
        row.addView(chip(ctx, "无障碍", AutomationService.isRunning()) { openAccessibility() }, weight())
        row.addView(chip(ctx, "悬浮权限", Settings.canDrawOverlays(ctx)) { openOverlay() }, weight())
        row.addView(chip(ctx, "所有文件", AllFilesAccess.hasAccess(ctx)) { AllFilesAccess.request(requireActivity()) }, weight())
        val hasModel = Store.defaultModelId() != null
        row.addView(chip(ctx, "模型", hasModel) {
            if (!hasModel) toast("请先到「模型」页添加一个模型")
        }, weight())
        return row
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        .apply { setMargins(Ui.dp(requireContext(), 3), 0, Ui.dp(requireContext(), 3), 0) }

    private fun chip(ctx: android.content.Context, label: String, ok: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = "$label ${if (ok) "✓" else "!"}"
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 8), Ui.dp(ctx, 6), Ui.dp(ctx, 8))
            setTextColor(if (ok) Mono.FG else Mono.GREY_MID)
            background = Mono.box(ctx, Mono.BG, 10, if (ok) Mono.FG else Mono.LINE, 1)
            setOnClickListener { onClick() }
        }

    private fun agentSummary(ctx: android.content.Context): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12))
            background = Mono.box(ctx, Mono.BG, 8, Mono.FG, 1)
        }
        card.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(Ui.dp(ctx, 16), Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 6)) }
        val title = TextView(ctx).apply {
            text = "智能体工作台"
            textSize = 14f
            setTextColor(Mono.FG)
            setTypeface(null, Typeface.BOLD)
        }
        val desc = TextView(ctx).apply {
            text = "运行 ${AgentRuntime.runningCount} · 排队 ${AgentRuntime.queueDepth} · 点底部「群聊」可建群协作"
            textSize = 12f
            setTextColor(Mono.GREY_MID)
            setPadding(0, Ui.dp(ctx, 4), 0, 0)
        }
        card.addView(title)
        card.addView(desc)
        return card
    }

    private fun load() {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val convs = ChatStore.list(ctx)
            val agents = AgentRepo.listAgents(ctx).associateBy { it.sessionId }
            val list = convs.map { c ->
                val a = agents[c.id]
                FriendItem(
                    c.id, c.title.ifBlank { a?.name ?: "对话" }, c.time, a,
                    AgentRepo.lastMessage(ctx, c.id)?.second ?: "",
                    c.pinned
                )
            }.sortedWith(compareByDescending<FriendItem> { it.pinned }.thenByDescending { it.time })
            withContext(Dispatchers.Main) {
                items = list
                adapter.setData(list)
            }
        }
    }

    private fun newConversation() {
        val ctx = requireContext()
        val conv = ChatStore.newConversation(ctx)
        startActivity(Intent(ctx, ChatActivity::class.java).putExtra("session_id", conv.id))
    }

    private fun showSearch() {
        val ctx = requireContext()
        val input = EditText(ctx).apply { hint = "搜索所有会话与子代理消息" }
        AlertDialog.Builder(ctx).setTitle("全文检索").setView(input)
            .setPositiveButton("搜索") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isEmpty()) return@setPositiveButton
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val arr = AgentSearch.search(ctx, q, 30)
                    val lines = mutableListOf<String>()
                    val ids = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val name = o.optString("agent_name").ifBlank { "对话" }
                        lines.add("${o.optString("title")}（$name）\n${o.optJSONArray("snippets")?.optJSONObject(0)?.optString("snippet") ?: ""}")
                        ids.add(o.optString("session_id"))
                    }
                    withContext(Dispatchers.Main) {
                        if (lines.isEmpty()) { toast("没有命中"); return@withContext }
                        AlertDialog.Builder(ctx).setTitle("找到 ${lines.size} 个会话")
                            .setItems(lines.toTypedArray()) { _, which ->
                                ChatStore.setActive(ctx, ids[which])
                                startActivity(
                                    Intent(ctx, ChatActivity::class.java)
                                        .putExtra("session_id", ids[which])
                                )
                            }.setNegativeButton("关闭", null).show()
                    }
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun confirmDelete(item: FriendItem) {
        AlertDialog.Builder(requireContext())
            .setTitle("删除「${item.title}」？")
            .setMessage("会话将从列表移除；智能体的文件与记录保留在文件目录中。")
            .setPositiveButton("删除") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    ChatStore.delete(requireContext(), item.sessionId)
                    item.agent?.let { AgentRepo.deleteAgent(requireContext(), it.id) }
                    withContext(Dispatchers.Main) { load() }
                }
            }
            .setNegativeButton("取消") { _, _ -> load() }
            .show()
    }

    private fun showMenu(item: FriendItem) {
        val ctx = requireContext()
        val actions = mutableListOf<String>()
        actions.add("重命名")
        actions.add(if (item.pinned) "取消置顶" else "置顶")
        actions.add("导出会话")
        if (item.agent != null) {
            actions.add("查看详情（对话/状态/文件）")
            actions.add("停止运行")
            actions.add("暂停/恢复")
        }
        AlertDialog.Builder(ctx).setTitle(item.title)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "重命名" -> renameDialog(item)
                    "置顶", "取消置顶" -> {
                        ChatStore.saveMeta(ctx, item.sessionId, pinned = !item.pinned); load()
                    }
                    "导出会话" -> exportConversation(item)
                    "查看详情（对话/状态/文件）" -> {
                        startActivity(Intent(ctx, AgentDetailActivity::class.java)
                            .putExtra("agent_id", item.agent!!.id))
                    }
                    "停止运行" -> { AgentRuntime.stop(ctx, item.agent!!.id); load() }
                    "暂停/恢复" -> {
                        val a = AgentRepo.findById(ctx, item.agent!!.id)
                        if (a?.status == AgentStatus.PAUSED) AgentRuntime.resume(ctx, a.id)
                        else if (a != null) AgentRuntime.pause(ctx, a.id)
                        load()
                    }
                }
            }.show()
    }

    private fun renameDialog(item: FriendItem) {
        val ctx = requireContext()
        val input = EditText(ctx).apply { setText(item.title) }
        AlertDialog.Builder(ctx).setTitle("重命名")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                ChatStore.saveMeta(ctx, item.sessionId, title = name)
                item.agent?.let { AgentRepo.rename(ctx, it.id, name) }
                load()
            }.setNegativeButton("取消", null).show()
    }

    private fun exportConversation(item: FriendItem) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val src = ChatStore.fileOf(ctx, item.sessionId)
                if (!src.exists()) { withContext(Dispatchers.Main) { toast("会话还没有内容") }; return@launch }
                var dir = try {
                    File(android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS), "魔导出").apply { mkdirs() }
                } catch (_: Exception) {
                    File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "exports/魔导出").apply { mkdirs() }
                }
                if (!dir.canWrite()) {
                    dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "exports/魔导出").apply { mkdirs() }
                }
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val name = item.title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val agentNo = item.agent?.agentNo
                val dest = File(dir, (if (agentNo != null) String.format(Locale.US, "%04d_", agentNo) else "") + "${name}_$ts.json")
                src.copyTo(dest, overwrite = true)
                withContext(Dispatchers.Main) { toast("已导出：${dest.absolutePath}") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { toast("导出失败：${e.message}") }
            }
        }
    }

    private fun openAccessibility() {
        if (AutomationService.isRunning()) { toast("无障碍已开启"); return }
        try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { toast("无法打开系统设置") }
    }

    private fun openOverlay() {
        if (Settings.canDrawOverlays(requireContext())) { toast("悬浮权限已开启"); return }
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${requireContext().packageName}")))
        } catch (_: Exception) { toast("无法打开系统设置") }
    }

    private fun toast(s: String) = Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()

    data class FriendItem(
        val sessionId: String,
        val title: String,
        val time: Long,
        val agent: AgentRecord?,
        val last: String,
        val pinned: Boolean
    )

    private inner class FriendAdapter : RecyclerView.Adapter<FriendAdapter.VH>() {
        private var data: List<FriendItem> = emptyList()

        fun setData(d: List<FriendItem>) {
            if (d == data) return
            data = d
            notifyDataSetChanged()
        }

        inner class VH(val row: View) : RecyclerView.ViewHolder(row) {
            val avatar: TextView = row.findViewWithTag("avatar")
            val name: TextView = row.findViewWithTag("name")
            val badge: TextView = row.findViewWithTag("badge")
            val spinner: ProgressBar = row.findViewWithTag("spinner")
            val status: TextView = row.findViewWithTag("status")
            val last: TextView = row.findViewWithTag("last")
            val time: TextView = row.findViewWithTag("time")
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 10), Ui.dp(ctx, 16), Ui.dp(ctx, 10))
            }
            val avatar = TextView(ctx).apply {
                tag = "avatar"
                gravity = Gravity.CENTER
                textSize = 16f
                setTextColor(Mono.FG)
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44))
                background = Mono.box(ctx, Mono.BG, 22, Mono.FG, 1)
            }
            row.addView(avatar)
            val mid = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 8), 0)
            }
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(TextView(ctx).apply {
                tag = "name"; textSize = 15f; setTextColor(Mono.FG); setTypeface(null, Typeface.BOLD)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(ctx).apply {
                tag = "badge"; text = "[子代理]"; textSize = 10f
                setTextColor(Mono.GREY_MID)
                setPadding(Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4), 0)
            })
            top.addView(ProgressBar(ctx).apply {
                tag = "spinner"; isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Mono.FG)
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 14), Ui.dp(ctx, 14))
                visibility = View.GONE
            })
            mid.addView(top)
            mid.addView(TextView(ctx).apply {
                tag = "last"; textSize = 12f; setTextColor(Mono.GREY_MID)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, Ui.dp(ctx, 3), 0, 0)
            })
            mid.addView(TextView(ctx).apply {
                tag = "status"; textSize = 10f; setTextColor(Mono.GREY_MID)
                setPadding(0, Ui.dp(ctx, 2), 0, 0)
            })
            row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(ctx).apply {
                tag = "time"; textSize = 11f; setTextColor(Mono.GREY)
            })
            val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            wrap.addView(android.view.View(ctx).apply {
                setBackgroundColor(Mono.LINE)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 1)
                ).apply { marginStart = Ui.dp(ctx, 72) }
            })
            return VH(wrap)
        }

        override fun getItemCount() = data.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = data[position]
            val a = item.agent
            holder.avatar.text = item.title.take(1)
            holder.name.text = item.title
            holder.badge.visibility = if (a != null) View.VISIBLE else View.GONE
            val reallyRunning = a != null &&
                (com.autopilot.app.agent.AgentRuntime.isRunning(a.id) || a.status == "QUEUED")
            val running = reallyRunning
            holder.spinner.visibility = if (running) View.VISIBLE else View.GONE
            holder.status.text = when {
                reallyRunning -> "运行中 ${a?.usedRounds}/${a?.maxRounds}"
                else -> when (a?.status) {
                AgentStatus.RUNNING -> "空闲（状态残留）"
                "QUEUED" -> "排队中"
                AgentStatus.PAUSED -> "已暂停"
                AgentStatus.STOPPED -> "已停止"
                AgentStatus.DONE -> "已完成"
                AgentStatus.FAILED -> "失败"
                else -> ""
                }
            }
            holder.status.visibility = if (holder.status.text.isEmpty()) View.GONE else View.VISIBLE
            holder.last.text = item.last.ifBlank { a?.task ?: "点击进入对话" }
            holder.time.text = fmt(item.time)
            holder.row.setOnClickListener {
                if (a != null) {
                    startActivity(Intent(requireContext(), AgentDetailActivity::class.java)
                        .putExtra("agent_id", a.id))
                } else {

                    Log.d("Nav", "[FRIEND_CLICK] sessionId=${item.sessionId} title=${item.title}")
                    ChatStore.setActive(requireContext(), item.sessionId)
                    startActivity(
                        Intent(requireContext(), ChatActivity::class.java)
                            .putExtra("session_id", item.sessionId)
                    )
                }
            }
            holder.row.setOnLongClickListener { showMenu(item); true }
        }

        private fun fmt(t: Long): String {
            val now = System.currentTimeMillis()
            val d = Date(t)
            return when {
                now - t < 86_400_000L -> SimpleDateFormat("HH:mm", Locale.US).format(d)
                now - t < 172_800_000L -> "昨天"
                else -> SimpleDateFormat("MM/dd", Locale.US).format(d)
            }
        }
    }
}

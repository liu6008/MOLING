package com.autopilot.app.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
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
    private var allItems: List<FriendItem> = emptyList()
    private var roleFilter = 0 // 0=全部 1=主智能体 2=子代理
    private var roleAllChip: TextView? = null
    private var roleMainChip: TextView? = null
    private var roleSubChip: TextView? = null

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
            setBackgroundColor(Ui.bgColor(ctx))
        }

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 18), Ui.dp(ctx, 14), Ui.dp(ctx, 6))
        }
        bar.addView(TextView(ctx).apply {
            text = "好友"
            textSize = 24f
            setTextColor(Ui.textColor(ctx))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(iconButton(ctx, "＋") { newConversation() })
        bar.addView(iconButton(ctx, "🔍") { showSearch() })
        root.addView(bar)

        root.addView(statusRow(ctx))
        root.addView(roleRow(ctx))
        root.addView(agentSummary(ctx))

        recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            clipToPadding = false
            clipChildren = false
            setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 24))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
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
            textSize = 17f
            setTextColor(Ui.textColor(ctx))
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 9), Ui.dp(ctx, 7), Ui.dp(ctx, 9), Ui.dp(ctx, 7))
            background = Ui.rounded(ctx, Ui.cardColor(ctx), 16, 0x18000000, 1)
            elevation = Ui.dpf(ctx, 1f).toFloat()
            Ui.clickable(this) { onClick() }
        }

    private fun statusRow(ctx: android.content.Context): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 4), Ui.dp(ctx, 16), Ui.dp(ctx, 4))
        }
        val hasModel = Store.defaultModelId() != null
        row.addView(chip(ctx, "无障碍", AutomationService.isRunning()) { openAccessibility() }, weight())
        row.addView(chip(ctx, "悬浮权限", Settings.canDrawOverlays(ctx)) { openOverlay() }, weight())
        row.addView(chip(ctx, "所有文件", AllFilesAccess.hasAccess(ctx)) { AllFilesAccess.request(requireActivity()) }, weight())
        row.addView(chip(ctx, "模型", hasModel) {
            if (!hasModel) toast("请先到「模型」页添加一个模型")
        }, weight())
        return row
    }

    private fun roleRow(ctx: android.content.Context): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 2))
        }
        fun addChip(initial: String, filter: Int): TextView {
            val tv = TextView(ctx).apply {
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 8), Ui.dp(ctx, 6), Ui.dp(ctx, 8))
                Ui.clickable(this) {
                    roleFilter = filter
                    applyFilter()
                }
            }
            row.addView(tv, weight())
            return tv
        }
        roleAllChip = addChip("全部", 0)
        roleMainChip = addChip("主智能体", 1)
        roleSubChip = addChip("子代理", 2)
        refreshRoleChips()
        return row
    }

    private fun refreshRoleChips() {
        val ctx = context ?: return
        val mainCount = allItems.count { it.agent == null }
        val subCount = allItems.count { it.agent != null }
        val total = allItems.size
        val list = listOf(
            Triple(roleAllChip, "全部 $total", 0),
            Triple(roleMainChip, "主智能体 $mainCount", 1),
            Triple(roleSubChip, "子代理 $subCount", 2)
        )
        for ((tv, label, filter) in list) {
            val chip = tv ?: continue
            val selected = roleFilter == filter
            chip.text = label
            chip.setTextColor(if (selected) 0xFFFFFFFF.toInt() else Ui.textColor(ctx, true))
            chip.background = Ui.rounded(
                ctx,
                if (selected) Ui.ACCENT else Ui.cardColor(ctx),
                12,
                if (selected) 0 else 0x18000000,
                1
            )
        }
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        .apply { setMargins(Ui.dp(requireContext(), 3), 0, Ui.dp(requireContext(), 3), 0) }

    private fun chip(ctx: android.content.Context, label: String, ok: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = "$label ${if (ok) "✓" else "!"}"
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 9), Ui.dp(ctx, 4), Ui.dp(ctx, 9))
            setTextColor(if (ok) Ui.ACCENT else Ui.textColor(ctx, true))
            background = Ui.rounded(
                ctx,
                Ui.cardColor(ctx),
                12,
                if (ok) 0x334F6BFF else 0x22808080,
                1
            )
            elevation = Ui.dpf(ctx, 1f).toFloat()
            Ui.clickable(this) { onClick() }
        }

    private fun agentSummary(ctx: android.content.Context): View {
        val card = Ui.card(ctx, padding = 14, elevationDp = 1.5f)
        val title = TextView(ctx).apply {
            text = "智能体工作台"
            textSize = 15f
            setTextColor(Ui.textColor(ctx))
            setTypeface(null, Typeface.BOLD)
        }
        val desc = TextView(ctx).apply {
            text = "主智能体 ${allItems.count { it.agent == null }} · 子代理 ${allItems.count { it.agent != null }} · 运行 ${AgentRuntime.runningCount} · 排队 ${AgentRuntime.queueDepth}"
            textSize = 12f
            setTextColor(Ui.textColor(ctx, true))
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
                if (!isAdded || view == null) return@withContext
                allItems = list
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        if (!isAdded || view == null) return
        val list = when (roleFilter) {
            1 -> allItems.filter { it.agent == null }
            2 -> allItems.filter { it.agent != null }
            else -> allItems
        }
        items = list
        if (::adapter.isInitialized) adapter.setData(list)
        refreshRoleChips()
        refreshSummaryCounts()
    }

    private fun refreshSummaryCounts() {
        val ctx = context ?: return
        val root = view as? LinearLayout ?: return
        if (root.childCount > 0) {
            val bar = root.getChildAt(0)
            val card = root.getChildAt(3) as? LinearLayout ?: return
            val desc = card.getChildAt(1) as? TextView ?: return
            desc.text = "主智能体 ${allItems.count { it.agent == null }} · 子代理 ${allItems.count { it.agent != null }} · 运行 ${AgentRuntime.runningCount} · 排队 ${AgentRuntime.queueDepth}"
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

        inner class VH(val outer: View, val row: View) : RecyclerView.ViewHolder(outer) {
            val avatar: TextView = outer.findViewWithTag("avatar")
            val name: TextView = outer.findViewWithTag("name")
            val badge: TextView = outer.findViewWithTag("badge")
            val spinner: ProgressBar = outer.findViewWithTag("spinner")
            val status: TextView = outer.findViewWithTag("status")
            val last: TextView = outer.findViewWithTag("last")
            val time: TextView = outer.findViewWithTag("time")
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val outer = FrameLayout(ctx).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(Ui.dp(ctx, 16), Ui.dp(ctx, 5), Ui.dp(ctx, 16), Ui.dp(ctx, 5)) }
                clipChildren = false
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12))
                background = Ui.rounded(ctx, Ui.cardColor(ctx), 16, 0x14000000, 1)
                elevation = Ui.dpf(ctx, 2f).toFloat()
                isClickable = true
            }
            outer.addView(row, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val avatar = TextView(ctx).apply {
                tag = "avatar"
                gravity = Gravity.CENTER
                textSize = 17f
                setTextColor(Ui.ACCENT)
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44))
                background = Ui.rounded(ctx, 0x1A4F6BFF, 22)
            }
            row.addView(avatar)
            val mid = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 8), 0)
            }
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(TextView(ctx).apply {
                tag = "name"; textSize = 15f; setTextColor(Ui.textColor(ctx)); setTypeface(null, Typeface.BOLD)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(ctx).apply {
                tag = "badge"; text = "子代理"; textSize = 10f
                setTextColor(Ui.ACCENT)
                gravity = Gravity.CENTER
                setPadding(Ui.dp(ctx, 7), Ui.dp(ctx, 2), Ui.dp(ctx, 7), Ui.dp(ctx, 2))
                background = Ui.rounded(ctx, 0x1A4F6BFF, 9)
            })
            top.addView(ProgressBar(ctx).apply {
                tag = "spinner"; isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 14), Ui.dp(ctx, 14)).apply {
                    marginStart = Ui.dp(ctx, 4)
                }
                visibility = View.GONE
            })
            mid.addView(top)
            mid.addView(TextView(ctx).apply {
                tag = "last"; textSize = 12f; setTextColor(Ui.textColor(ctx, true))
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, Ui.dp(ctx, 4), 0, 0)
            })
            mid.addView(TextView(ctx).apply {
                tag = "status"; textSize = 10f; setTextColor(Ui.ACCENT)
                setPadding(0, Ui.dp(ctx, 3), 0, 0)
            })
            row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(ctx).apply {
                tag = "time"; textSize = 11f; setTextColor(Ui.textColor(ctx, true))
            })
            return VH(outer, row)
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
            holder.spinner.visibility = if (reallyRunning) View.VISIBLE else View.GONE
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
            Ui.jelly(holder.row)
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
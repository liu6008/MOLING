package com.autopilot.app.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.agent.GroupChatActivity
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.GroupRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class GroupsFragment : Fragment() {

    private lateinit var adapter: GroupAdapter
    private lateinit var emptyView: TextView
    private var lastSig = ""
    private var loading = false
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { load(); handler.postDelayed(this, 2000) }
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
            setBackgroundColor(Mono.BG)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Mono.dp(ctx, 48))
            setPadding(Mono.dp(ctx, 16), 0, Mono.dp(ctx, 8), 0)
        }
        bar.addView(TextView(ctx).apply {
            text = "群聊"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Mono.FG)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(TextView(ctx).apply {
            text = "＋"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Mono.FG)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Mono.dp(ctx, 40), ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { createGroup() }
        })
        root.addView(bar)
        root.addView(Mono.dividerView(ctx))

        val recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            setBackgroundColor(Mono.BG)
            minimumHeight = 0
        }
        adapter = GroupAdapter()
        recycler.adapter = adapter
        val wrap = android.widget.FrameLayout(ctx)
        wrap.addView(recycler, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        emptyView = TextView(ctx).apply {
            text = "还没有群聊\n点右上角 ＋ 新建一个，进群后再邀请成员"
            textSize = 14f
            setTextColor(Mono.GREY)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.5f)
            visibility = View.GONE
        }
        wrap.addView(emptyView, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(wrap, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    override fun onResume() { super.onResume(); handler.post(ticker) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(ticker) }

    private fun load() {
        if (loading || !isAdded) return
        val ctx = requireContext().applicationContext
        loading = true
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val items = try {
              val rows = GroupRepo.listGroups(ctx)
              rows.map { (id, name, count) ->
                val memberRows = GroupRepo.members(ctx, id)
                val memberNames = memberRows.map { it.second }
                val running = memberRows.count { com.autopilot.app.agent.AgentRuntime.isRunning(it.first) }
                val lastMsg = GroupRepo.history(ctx, id, "USER", "user", 1).lastOrNull()
                GroupItem(
                    id, name, count, running, memberNames,
                    lastMsg?.optString("content")?.replace("\n", " ")?.take(60).orEmpty(),
                    lastMsg?.optLong("created_at") ?: 0L
                )
              }
            } catch (_: Exception) { emptyList() }
            val sig = items.joinToString("|") { "${it.id}:${it.members}:${it.lastAt}:${it.running}" }
            withContext(Dispatchers.Main) {
                loading = false
                if (!isAdded || view == null) return@withContext
                if (sig == lastSig) return@withContext
                lastSig = sig
                adapter.setData(items)
                emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun createGroup() {
        val ctx = requireContext()
        val nameInput = EditText(ctx).apply {
            hint = "给群聊起个名字"
            textSize = 15f
            setPadding(Mono.dp(ctx, 12), Mono.dp(ctx, 8), Mono.dp(ctx, 12), Mono.dp(ctx, 8))
        }
        AlertDialog.Builder(ctx).setTitle("新建群聊").setView(nameInput)
            .setMessage("先建群，进群后点右上角 ⋯ → 邀请成员。")
            .setPositiveButton("创建") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) { toast("群名不能为空"); return@setPositiveButton }
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val gid = GroupRepo.createGroup(ctx, name)
                    withContext(Dispatchers.Main) {
                        load()
                        startActivity(Intent(ctx, GroupChatActivity::class.java).putExtra("group_id", gid))
                    }
                }
            }
            .setNegativeButton("取消", null).show()
    }

    private fun confirmDissolve(groupId: String, name: String) {
        AlertDialog.Builder(requireContext())
            .setTitle("解散「$name」？")
            .setMessage("成员会被暂停（会话与文件保留），群消息将清空。")
            .setPositiveButton("解散") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val members = GroupRepo.dissolve(requireContext(), groupId)
                    withContext(Dispatchers.Main) { toast("已解散（${members.size} 个成员暂停）"); load() }
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun toast(s: String) = Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()

    data class GroupItem(
        val id: String,
        val name: String,
        val members: Int,
        val running: Int,
        val memberNames: List<String>,
        val preview: String,
        val lastAt: Long
    )

    private inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.VH>() {
        private var data: List<GroupItem> = emptyList()
        fun setData(d: List<GroupItem>) { data = d; notifyDataSetChanged() }

        inner class VH(row: View) : RecyclerView.ViewHolder(row) {
            val avatar: GroupAvatarView = row.findViewWithTag("avatar")
            val name: TextView = row.findViewWithTag("name")
            val preview: TextView = row.findViewWithTag("preview")
            val time: TextView = row.findViewWithTag("time")
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                background = pressBackground()
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Mono.dp(ctx, 16), Mono.dp(ctx, 14), Mono.dp(ctx, 16), Mono.dp(ctx, 14))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Mono.dp(ctx, 76))
            }
            row.addView(GroupAvatarView(ctx).apply {
                tag = "avatar"
                layoutParams = LinearLayout.LayoutParams(Mono.dp(ctx, 48), Mono.dp(ctx, 48)).apply {
                    marginEnd = Mono.dp(ctx, 12)
                }
            })
            val body = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            top.addView(TextView(ctx).apply {
                tag = "name"
                textSize = 16f
                setTextColor(Mono.FG)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(ctx).apply {
                tag = "time"
                textSize = 12f
                setTextColor(Mono.GREY)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = Mono.dp(ctx, 8) }
            })
            body.addView(top)
            body.addView(TextView(ctx).apply {
                tag = "preview"
                textSize = 14f
                setTextColor(Mono.GREY)
                maxLines = 1
                setPadding(0, Mono.dp(ctx, 5), 0, 0)
            })
            row.addView(body)
            col.addView(row)
            col.addView(Mono.dividerView(ctx, 76))
            return VH(col)
        }

        override fun getItemCount() = data.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val g = data[position]
            holder.avatar.setMembers(g.memberNames, g.name.take(1))
            holder.name.text = "${g.name} (${g.members})"
            holder.preview.text = g.preview.ifBlank {
                if (g.members == 0) "空群，点开邀请成员" else "还没有消息"
            }
            holder.time.text = when {
                g.running > 0 -> "${g.running} 运行中"
                g.lastAt > 0 -> android.text.format.DateUtils.getRelativeTimeSpanString(
                    g.lastAt, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
                    android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                else -> ""
            }
            holder.itemView.setOnClickListener {
                startActivity(Intent(requireContext(), GroupChatActivity::class.java).putExtra("group_id", g.id))
            }
            holder.itemView.setOnLongClickListener { confirmDissolve(g.id, g.name); true }
        }

        private fun pressBackground(): StateListDrawable =
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(Mono.PRESS))
                addState(intArrayOf(), ColorDrawable(Mono.BG))
            }
    }
}

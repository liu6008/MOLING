package com.autopilot.app.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.autopilot.app.ui.Ui
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.lang.ref.WeakReference

sealed class UserAskResult {
    data class Answered(val text: String) : UserAskResult()
    data class Unavailable(val reason: String) : UserAskResult()
    object Timeout : UserAskResult()
}

/** 聊天页注册后，AI 的 user.ask / file.present 才能在手机界面上弹窗。 */
object UserAskBridge {
    private const val C_ACCENT = 0xFF4F6BFF.toInt()
    private const val C_TEXT = 0xFF1A1C25.toInt()
    private const val C_SUBTEXT = 0xFF666B79.toInt()
    private const val C_LINE = 0xFFE5E7EC.toInt()
    private const val C_SOFT = 0xFFF1F3F7.toInt()
    private const val C_SELECTED_BG = 0xFFF4F7FF.toInt()

    private class PendingAsk(
        val dialog: BottomSheetDialog,
        val deferred: CompletableDeferred<String>
    )

    private class OptionUi(
        val text: String,
        val row: LinearLayout,
        val badge: TextView,
        val check: TextView
    )

    @Volatile private var activityRef: WeakReference<Activity>? = null
    @Volatile private var pending: PendingAsk? = null

    fun attach(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun detach(activity: Activity) {
        if (activityRef?.get() === activity) activityRef = null
        pending?.let { p ->
            if (!p.deferred.isCompleted) p.deferred.complete("（用户离开当前页面，未回答）")
            try { if (p.dialog.isShowing) p.dialog.dismiss() } catch (_: Exception) {}
            pending = null
        }
    }

    /** 彻底终止任务时关闭待回答弹窗，并让等待中的工具立即返回。 */
    fun cancelPending() {
        val p = pending ?: return
        pending = null
        if (!p.deferred.isCompleted) p.deferred.complete("（用户彻底终止了任务）")
        try { p.dialog.cancel() } catch (_: Exception) {
            try { p.dialog.dismiss() } catch (_: Exception) {}
        }
    }

    suspend fun ask(
        question: String,
        options: List<String>,
        allowMultiple: Boolean,
        allowFreeText: Boolean,
        timeoutSec: Int
    ): UserAskResult {
        val act = activityRef?.get() ?: return UserAskResult.Unavailable("当前没有打开聊天页面，无法弹出追问卡片")
        if (act.isFinishing || act.isDestroyed) return UserAskResult.Unavailable("聊天页面已关闭，无法弹出追问卡片")
        val pendingAsk: PendingAsk = withContext(Dispatchers.Main) {
            showDialog(act, question, options, allowMultiple, allowFreeText)
        }
        pending = pendingAsk
        val answer = try {
            withTimeoutOrNull(timeoutSec.coerceIn(5, 280) * 1000L) { pendingAsk.deferred.await() }
        } finally {
            if (pending === pendingAsk) pending = null
            withContext(Dispatchers.Main) {
                try { if (pendingAsk.dialog.isShowing) pendingAsk.dialog.dismiss() } catch (_: Exception) {}
            }
        }
        return if (answer == null) UserAskResult.Timeout else UserAskResult.Answered(answer)
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
        }

    private fun roundedStroke(color: Int, radius: Int, strokeColor: Int, strokeWidth: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            setStroke(strokeWidth, strokeColor)
        }

    private fun topRounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadii = floatArrayOf(
                radius.toFloat(), radius.toFloat(),
                radius.toFloat(), radius.toFloat(),
                0f, 0f, 0f, 0f
            )
        }

    private fun toast(act: Activity, text: String) {
        Toast.makeText(act, text, Toast.LENGTH_SHORT).show()
    }

    private fun showDialog(
        act: Activity,
        question: String,
        options: List<String>,
        allowMultiple: Boolean,
        allowFreeText: Boolean
    ): PendingAsk {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d + 0.5f).toInt()
        val deferred = CompletableDeferred<String>()
        val optionUis = ArrayList<OptionUi>()
        val selectedIndices = linkedSetOf<Int>()
        var freeEdit: EditText? = null
        var submitBtn: TextView? = null
        var dialog: BottomSheetDialog? = null

        fun syncSelectionUi() {
            optionUis.forEachIndexed { idx, o ->
                val sel = idx in selectedIndices
                o.row.background = if (sel) {
                    roundedStroke(C_SELECTED_BG, dp(15), C_ACCENT, dp(1).coerceAtLeast(1))
                } else {
                    roundedStroke(Color.WHITE, dp(15), C_LINE, dp(1).coerceAtLeast(1))
                }
                o.badge.background = rounded(if (sel) C_ACCENT else C_SOFT, dp(9))
                o.badge.setTextColor(if (sel) Color.WHITE else C_SUBTEXT)
                o.check.visibility = if (sel) View.VISIBLE else View.INVISIBLE
            }
            val has = selectedIndices.isNotEmpty() || !freeEdit?.text.toString().trim().isNullOrEmpty()
            submitBtn?.let {
                it.isEnabled = has
                it.alpha = if (has) 1f else 0.42f
            }
        }

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(Color.WHITE, dp(26))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // 顶部小拖条（装饰；弹窗本身禁止误触下滑关闭）
        root.addView(FrameLayout(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(22))
            addView(View(act).apply {
                background = rounded(0xFFDDE0E7.toInt(), dp(2))
                layoutParams = FrameLayout.LayoutParams(dp(38), dp(4), Gravity.CENTER)
            })
        })

        // 标题栏
        root.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(2), dp(16), dp(6))
            addView(TextView(act).apply {
                text = "✦"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(C_ACCENT)
                background = rounded(0xFFEEF2FF.toInt(), dp(10))
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            })
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(act).apply {
                    text = "AI 向你提问"
                    textSize = 17f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(C_TEXT)
                })
                addView(TextView(act).apply {
                    text = when {
                        options.isEmpty() -> "请填写你的回答"
                        allowMultiple -> "可多选，也可以自定义补充"
                        else -> "请选择一个选项，也可以自定义补充"
                    }
                    textSize = 11.5f
                    setTextColor(0xFF8A8F9C.toInt())
                    setPadding(0, dp(2), 0, 0)
                })
            })
            addView(TextView(act).apply {
                text = "×"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.BLACK)
                background = roundedStroke(Color.WHITE, dp(17), Color.BLACK, dp(1).coerceAtLeast(1))
                contentDescription = "拒绝回答"
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                Ui.jelly(this)
                setOnClickListener {
                    if (!deferred.isCompleted) deferred.complete("（用户拒绝了回答）")
                    dialog?.dismiss()
                }
            })
        })

        val scroll = object : ScrollView(act) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = (act.resources.displayMetrics.heightPixels * 0.56f).toInt()
                    .coerceAtLeast(dp(210))
                super.onMeasure(widthMeasureSpec,
                    View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val body = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        body.addView(TextView(act).apply {
            text = question
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(C_TEXT)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(2), 0, dp(14))
        })

        options.forEachIndexed { idx, opt ->
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                isClickable = true
                isFocusable = true
                contentDescription = "选项 ${idx + 1}：$opt"
            }
            val badge = TextView(act).apply {
                text = (idx + 1).toString()
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            }
            val textView = TextView(act).apply {
                text = opt
                textSize = 15f
                setTextColor(C_TEXT)
                setLineSpacing(0f, 1.2f)
                setPadding(dp(12), 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val check = TextView(act).apply {
                text = "✓"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(C_ACCENT)
                gravity = Gravity.CENTER
                visibility = View.INVISIBLE
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }
            row.addView(badge)
            row.addView(textView)
            row.addView(check)
            row.setOnClickListener {
                if (allowMultiple) {
                    if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
                } else {
                    selectedIndices.clear()
                    selectedIndices.add(idx)
                }
                syncSelectionUi()
            }
            val ui = OptionUi(opt, row, badge, check)
            optionUis.add(ui)
            body.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }

        if (options.isNotEmpty()) {
            body.addView(TextView(act).apply {
                text = "自定义补充"
                textSize = 12f
                setTextColor(C_SUBTEXT)
                setPadding(dp(2), dp(4), 0, dp(6))
            })
        }

        val edit = EditText(act).apply {
            hint = when {
                options.isEmpty() -> "请输入回答…"
                allowFreeText -> "其他补充（可选）"
                else -> "自定义补充（可选）"
            }
            textSize = 15f
            setTextColor(C_TEXT)
            setHintTextColor(0xFFA3A8B5.toInt())
            background = roundedStroke(0xFFF7F8FA.toInt(), dp(14), C_LINE, dp(1).coerceAtLeast(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
            if (options.isEmpty()) {
                minLines = 4
                maxLines = 7
            } else {
                minLines = 1
                maxLines = 3
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { syncSelectionUi() }
            })
        }
        freeEdit = edit
        body.addView(edit)
        scroll.addView(body, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll)

        // 底部按钮区
        root.addView(View(act).apply {
            setBackgroundColor(0xFFF0F1F5.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                topMargin = dp(2)
            }
        })
        val actions = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        val refuseBtn = TextView(act).apply {
            text = "拒绝"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            background = roundedStroke(Color.WHITE, dp(14), Color.BLACK, dp(1).coerceAtLeast(1))
            isClickable = true
            isFocusable = true
            minHeight = dp(48)
            setPadding(0, dp(13), 0, dp(13))
            Ui.jelly(this)
            setOnClickListener {
                if (!deferred.isCompleted) deferred.complete("（用户拒绝了回答）")
                dialog?.dismiss()
            }
        }
        val submit = TextView(act).apply {
            text = "提交"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = rounded(C_ACCENT, dp(14))
            isClickable = true
            isFocusable = true
            minHeight = dp(48)
            setPadding(0, dp(13), 0, dp(13))
            Ui.jelly(this)
            setOnClickListener {
                val picked = selectedIndices.sorted().map { optionUis[it].text }
                val free = freeEdit?.text?.toString()?.trim().orEmpty()
                if (picked.isEmpty() && free.isEmpty()) {
                    toast(act, "请先选择或填写回答")
                    return@setOnClickListener
                }
                val answer = buildString {
                    if (picked.isNotEmpty()) append(picked.joinToString("；"))
                    if (free.isNotEmpty()) {
                        if (isNotEmpty()) append("；补充：")
                        append(free)
                    }
                }
                if (!deferred.isCompleted) deferred.complete(answer)
                dialog?.dismiss()
            }
        }
        submitBtn = submit
        actions.addView(refuseBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(View(act).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), 1)
        })
        actions.addView(submit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(actions)

        val dlg = BottomSheetDialog(act)
        dialog = dlg
        dlg.setContentView(root)
        dlg.setCanceledOnTouchOutside(false)
        dlg.setOnCancelListener {
            if (!deferred.isCompleted) deferred.complete("（用户拒绝了回答）")
        }
        dlg.setOnShowListener {
            try {
                val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                if (sheet != null) {
                    sheet.setBackgroundColor(Color.TRANSPARENT)
                    sheet.layoutParams?.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    val behavior = BottomSheetBehavior.from(sheet)
                    behavior.state = BottomSheetBehavior.STATE_EXPANDED
                    behavior.skipCollapsed = true
                    behavior.isDraggable = false
                }
                dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            } catch (_: Exception) {}
        }
        dlg.show()
        syncSelectionUi()
        return PendingAsk(dlg, deferred)
    }
}

/** file.present 的聊天页入口：弹窗展示交付文件，支持打开/分享。 */
object FilePresenter {
    @Volatile private var activityRef: WeakReference<Activity>? = null

    fun attach(activity: Activity) { activityRef = WeakReference(activity) }
    fun detach(activity: Activity) { if (activityRef?.get() === activity) activityRef = null }

    fun present(files: List<File>): Boolean {
        val act = activityRef?.get() ?: return false
        if (files.isEmpty() || act.isFinishing || act.isDestroyed) return false
        act.runOnUiThread {
            try {
                val names = files.joinToString("\n") { "- ${it.name}  (${formatSize(it.length())})\n  ${it.absolutePath}" }
                AlertDialog.Builder(act)
                    .setTitle("交付文件（${files.size} 个）")
                    .setMessage(names)
                    .setPositiveButton("打开第一个") { _, _ -> openFile(act, files.first()) }
                    .setNeutralButton("分享全部") { _, _ -> shareFiles(act, files) }
                    .setNegativeButton("关闭", null)
                    .show()
            } catch (_: Exception) {}
        }
        return true
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun uriFor(act: Activity, file: File): Uri {
        return try {
            FileProvider.getUriForFile(act, act.packageName + ".fileprovider", file)
        } catch (_: Exception) {
            // FileProvider 只暴露应用目录；其他目录先复制到应用外部目录再分享
            val dir = File(act.getExternalFilesDir(null), "presented").apply { mkdirs() }
            val safeName = file.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file_${System.currentTimeMillis()}" }
            var dst = File(dir, safeName)
            if (dst.exists() && dst.length() == file.length()) {
                // 已有同名同大小副本，直接复用
            } else {
                if (dst.exists()) dst = File(dir, "${System.currentTimeMillis()}_$safeName")
                file.inputStream().use { input -> dst.outputStream().use { out -> input.copyTo(out) } }
            }
            FileProvider.getUriForFile(act, act.packageName + ".fileprovider", dst)
        }
    }

    private fun openFile(act: Activity, file: File) {
        try {
            val uri = uriFor(act, file)
            val mime = act.contentResolver.getType(uri) ?: guessMime(file.name)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.startActivity(Intent.createChooser(intent, "打开 ${file.name}"))
        } catch (e: Exception) {
            Toast.makeText(act, "无法打开：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareFiles(act: Activity, files: List<File>) {
        try {
            val uris = ArrayList<Uri>()
            for (f in files) uris.add(uriFor(act, f))
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = guessMime(files.first().name)
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            act.startActivity(Intent.createChooser(intent, "分享文件"))
        } catch (e: Exception) {
            Toast.makeText(act, "无法分享：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "txt", "md", "log" -> "text/plain"
        "zip" -> "application/zip"
        "json" -> "application/json"
        else -> "*/*"
    }
}
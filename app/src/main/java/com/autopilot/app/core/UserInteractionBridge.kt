package com.autopilot.app.core

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.text.InputType
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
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
    private class PendingAsk(
        val dialog: AlertDialog,
        val deferred: CompletableDeferred<String>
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
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        box.addView(TextView(act).apply {
            text = question
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        })
        val radioGroup = if (!allowMultiple && options.isNotEmpty()) RadioGroup(act) else null
        val checks = ArrayList<Pair<CheckBox, String>>()
        if (options.isNotEmpty()) {
            if (allowMultiple) {
                for (opt in options) {
                    val cb = CheckBox(act).apply {
                        text = opt
                        textSize = 15f
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    checks.add(cb to opt)
                    box.addView(cb)
                }
            } else {
                radioGroup?.orientation = LinearLayout.VERTICAL
                options.forEachIndexed { idx, opt ->
                    val rb = RadioButton(act).apply {
                        id = 1000 + idx
                        text = opt
                        textSize = 15f
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    radioGroup?.addView(rb)
                }
                radioGroup?.let { box.addView(it) }
            }
        }
        val freeEdit = if (options.isEmpty() || allowFreeText) EditText(act).apply {
            hint = if (options.isEmpty()) "请输入回答" else "其他补充（可选）"
            inputType = if (options.isEmpty()) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else InputType.TYPE_CLASS_TEXT
            minLines = if (options.isEmpty()) 3 else 1
            setPadding(dp(10), dp(8), dp(10), dp(8))
        } else null
        freeEdit?.let { box.addView(it) }

        val scroll = ScrollView(act).apply {
            addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(act)
            .setTitle("AI 向你提问")
            .setView(scroll)
            .setPositiveButton("提交", null)
            .setNegativeButton("取消", null)
            .setOnCancelListener { deferred.complete("（用户取消了回答）") }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                if (!deferred.isCompleted) deferred.complete("（用户取消了回答）")
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = ArrayList<String>()
                if (radioGroup != null) {
                    val checkedId = radioGroup.checkedRadioButtonId
                    if (checkedId != -1) {
                        val rb = radioGroup.findViewById<RadioButton>(checkedId)
                        if (rb != null) picked.add(rb.text.toString())
                    }
                }
                for ((cb, text) in checks) if (cb.isChecked) picked.add(text)
                val free = freeEdit?.text?.toString()?.trim().orEmpty()
                if (picked.isEmpty() && free.isEmpty()) {
                    freeEdit?.error = "请选择或填写回答"
                    if (freeEdit == null) {
                        // 纯选项题没选时用 Toast 提示
                        android.widget.Toast.makeText(act, "请先选择一个选项", android.widget.Toast.LENGTH_SHORT).show()
                    }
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
                dialog.dismiss()
            }
        }
        dialog.show()
        return PendingAsk(dialog, deferred)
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
            android.widget.Toast.makeText(act, "无法打开：${e.message}", android.widget.Toast.LENGTH_SHORT).show()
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
            android.widget.Toast.makeText(act, "无法分享：${e.message}", android.widget.Toast.LENGTH_SHORT).show()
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
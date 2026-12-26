package com.autopilot.app.ui

import android.app.Activity
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.autopilot.app.core.UpdateManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

object UpdateDialog {

    @Volatile
    private var launchCheckStarted = false

    /** 每次应用进程启动后只自动检查一次，完全静默；有新版才弹窗。 */
    fun checkSilentlyOnce(activity: Activity) {
        if (launchCheckStarted) return
        launchCheckStarted = true
        checkSilently(activity)
    }

    fun checkSilently(activity: Activity) {
        if (!alive(activity)) return
        UpdateManager.checkForUpdate { info, _ ->
            if (info != null && alive(activity)) {
                showUpdatePrompt(activity, info)
            }
        }
    }

    fun checkAndShow(activity: Activity) {
        if (!alive(activity)) return
        val loading = MaterialAlertDialogBuilder(activity)
            .setTitle("检查更新")
            .setMessage("正在检查是否有新版本…")
            .setCancelable(false)
            .show()

        UpdateManager.checkForUpdate { info, err ->
            if (!alive(activity)) {
                try { loading.dismiss() } catch (_: Exception) {}
                return@checkForUpdate
            }
            try { loading.dismiss() } catch (_: Exception) {}
            when {
                err != null -> MaterialAlertDialogBuilder(activity)
                    .setTitle("检查更新失败")
                    .setMessage("暂时连不上更新服务器：\n${err}\n\n请检查网络后再试。")
                    .setPositiveButton("重试") { _, _ -> checkAndShow(activity) }
                    .setNegativeButton("关闭", null)
                    .show()

                info != null -> showUpdatePrompt(activity, info)

                else -> MaterialAlertDialogBuilder(activity)
                    .setTitle("检查更新")
                    .setMessage(
                        "当前已是最新版本\n\nMOLING v${UpdateManager.currentVersionName()}" +
                            "（versionCode ${UpdateManager.currentVersionCode()}）"
                    )
                    .setPositiveButton("好的", null)
                    .show()
            }
        }
    }

    private fun showUpdatePrompt(activity: Activity, info: UpdateManager.UpdateInfo) {
        if (!alive(activity)) return
        val msg = buildString {
            append("发现新版本 v${info.versionName}（当前 v${UpdateManager.currentVersionName()}）")
            if (info.size > 0) append("\n安装包大小：${formatSize(info.size)}")
            if (info.notes.isNotEmpty()) append("\n\n").append(info.notes)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("发现新版本")
            .setMessage(msg)
            .setNegativeButton("稍后下载", null)
            .setPositiveButton("更新") { _, _ -> startDownload(activity, info) }
            .show()
    }

    private fun startDownload(activity: Activity, info: UpdateManager.UpdateInfo) {
        if (!alive(activity)) return

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(activity, 24), Ui.dp(activity, 8), Ui.dp(activity, 24), Ui.dp(activity, 8))
        }
        val titleView = Ui.text(activity, "正在下载 MOLING v${info.versionName}…", 15, Ui.textColor(activity, false), bold = true)
        root.addView(titleView)
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(Color.parseColor("#5B6CFF"))
            minimumHeight = Ui.dp(activity, 10)
        }
        root.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = Ui.dp(activity, 16)
            bottomMargin = Ui.dp(activity, 10)
        })
        val percentView = Ui.text(activity, "0%", 13, Ui.textColor(activity, true))
        root.addView(percentView)

        var task: UpdateManager.DownloadTask? = null
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("下载更新")
            .setView(root)
            .setCancelable(false)
            .setNegativeButton("取消", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setOnClickListener {
                task?.cancel()
            }
            task = UpdateManager.startDownload(activity, info, object : UpdateManager.DownloadListener {
                override fun onProgress(downloaded: Long, total: Long) {
                    if (!alive(activity)) return
                    val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else 0
                    bar.progress = pct
                    percentView.text = if (total > 0) {
                        "${pct}%  ·  ${formatSize(downloaded)} / ${formatSize(total)}"
                    } else {
                        "${pct}%  ·  ${formatSize(downloaded)}"
                    }
                }

                override fun onSuccess(file: File) {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    showInstallCountdown(activity, file)
                }

                override fun onError(message: String) {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    if (!alive(activity)) return
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("下载失败")
                        .setMessage("${message}\n\n请检查网络后重试。")
                        .setPositiveButton("重试") { _, _ -> startDownload(activity, info) }
                        .setNegativeButton("关闭", null)
                        .show()
                }

                override fun onCancel() {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    if (alive(activity)) Toast.makeText(activity, "已取消下载", Toast.LENGTH_SHORT).show()
                }
            })
        }
        dialog.show()
    }

    private fun showInstallCountdown(activity: Activity, apk: File) {
        if (!alive(activity)) return
        val handler = Handler(Looper.getMainLooper())
        val fired = AtomicBoolean(false)
        var remain = 3
        val countView = Ui.text(activity, "", 14, Ui.textColor(activity, false)).apply {
            gravity = Gravity.START
            setPadding(Ui.dp(activity, 24), Ui.dp(activity, 12), Ui.dp(activity, 24), Ui.dp(activity, 4))
            text = "安装包已下载完成\n\n${remain} 秒后自动调起系统安装…"
        }
        lateinit var dlg: AlertDialog
        fun fire() {
            if (!fired.compareAndSet(false, true)) return
            handler.removeCallbacksAndMessages(null)
            try { dlg.dismiss() } catch (_: Exception) {}
            UpdateManager.installOrRequestPermission(activity, apk)
        }
        dlg = MaterialAlertDialogBuilder(activity)
            .setTitle("下载完成")
            .setView(countView)
            .setCancelable(false)
            .setPositiveButton("立即安装") { _, _ -> fire() }
            .create()
        dlg.setOnShowListener {
            val tick = object : Runnable {
                override fun run() {
                    if (!alive(activity) || fired.get()) return
                    remain -= 1
                    if (remain <= 0) {
                        fire()
                    } else {
                        countView.text = "安装包已下载完成\n\n${remain} 秒后自动调起系统安装…"
                        handler.postDelayed(this, 1000)
                    }
                }
            }
            handler.postDelayed(tick, 1000)
        }
        dlg.setOnDismissListener { handler.removeCallbacksAndMessages(null) }
        dlg.show()
    }

    private fun alive(activity: Activity): Boolean = !activity.isFinishing && !activity.isDestroyed

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        return if (bytes >= 1024 * 1024) {
            String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        } else if (bytes >= 1024) {
            String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        } else {
            "$bytes B"
        }
    }
}

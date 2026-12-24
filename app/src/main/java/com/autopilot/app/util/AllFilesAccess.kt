package com.autopilot.app.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

object AllFilesAccess {

    fun hasAccess(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Environment.isExternalStorageManager()
            } catch (_: Throwable) { false }
        } else {
            ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    fun request(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (ContextCompat.checkSelfPermission(
                    activity, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                activity.requestPermissions(
                    arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 20003
                )
            }
            return
        }
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${activity.packageName}")
                )
            )
        } catch (_: ActivityNotFoundException) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: Exception) {

            }
        } catch (_: Exception) {}
    }

    private val PUBLIC_ALLOWED = setOf(
        "Documents", "Download", "Downloads", "Pictures", "Music", "Movies", "DCIM",
        "Alarms", "Notifications", "Podcasts", "Ringtones"
    )

    fun isRestrictedPath(path: String): Boolean {
        val p = path.trim()
        val prefixes = listOf("/sdcard/", "/storage/emulated/0/", "/storage/self/primary/")
        val hit = prefixes.firstOrNull { p.startsWith(it) } ?: return false
        val rel = p.removePrefix(hit).trimStart('/')
        if (rel.isEmpty()) return true
        val first = rel.substringBefore('/')
        if (first in PUBLIC_ALLOWED) return false

        if (first == "Android") return false
        return true
    }

    fun fallbackFile(path: String): File {
        val name = File(path).name.ifBlank { "output.txt" }
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        docs.mkdirs()
        return File(docs, name)
    }

    fun guideText(ctx: Context): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "需要「所有文件访问权限」：设置 → 应用 → 特殊权限 → 所有文件访问权限 → MOLING。" +
                "（Android 11+ 由系统 AppOps 管理，运行时权限弹窗和 pm grant 都无效）"
        } else {
            "需要「存储权限」：设置 → 应用 → MOLING → 权限 → 存储 选择“允许”。"
        }
}

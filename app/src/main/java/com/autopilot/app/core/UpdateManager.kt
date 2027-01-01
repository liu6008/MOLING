package com.autopilot.app.core

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.autopilot.app.BuildConfig
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

object UpdateManager {

    const val UPDATE_URL = "https://moapp390.surge.sh/update.json"
    const val UPDATE_URL_GITHUB = "https://raw.githubusercontent.com/liu6008/MOLING/main/update.json"
    private val UPDATE_URLS = listOf(UPDATE_URL_GITHUB, UPDATE_URL)

    /** 发布 APK 的固定签名证书 SHA-256；即使更新清单和 APK 同时被替换，签名不对也拒绝安装。 */
    private const val RELEASE_CERT_SHA256 = "029dfa9c0ae4eee698618ea86fe64a00bd9ad0cefd7600a590844ec50ec71ca6"

    private const val PREFS = "moling_update"
    private const val KEY_PENDING_APK = "pending_apk"

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val notes: String,
        val size: Long,
        val sha256: String
    )

    interface DownloadListener {
        fun onProgress(downloaded: Long, total: Long)
        fun onSuccess(file: File)
        fun onError(message: String)
        fun onCancel()
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val main = Handler(Looper.getMainLooper())

    fun currentVersionName(): String = BuildConfig.VERSION_NAME
    fun currentVersionCode(): Int = BuildConfig.VERSION_CODE

    private fun updateDir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "update")

    /**
     * 静默清理更新下载目录里的旧安装包：
     * - 删除所有未完成的 .part 临时文件；
     * - 删除版本号 <= 当前版本的 .apk（含升级后残留的“上一版安装包”）；
     * - 仅保留版本号比当前更高的 .apk（可能尚未安装的新版本）；
     * - 清理已不存在的待安装路径记录。
     * 不弹任何提示，失败也完全吞掉，不影响启动。
     */
    fun cleanupOldPackages(ctx: Context) {
        try {
            val dir = updateDir(ctx.applicationContext)
            if (dir.exists() && dir.isDirectory) {
                val current = BuildConfig.VERSION_NAME
                val versionRe = Regex("^MOLING_v(.+)\\.apk$", RegexOption.IGNORE_CASE)
                dir.listFiles()?.forEach { f ->
                    if (!f.isFile) return@forEach
                    try {
                        val name = f.name
                        when {
                            name.endsWith(".part", ignoreCase = true) -> f.delete()
                            name.endsWith(".apk", ignoreCase = true) -> {
                                val v = versionRe.find(name)?.groupValues?.getOrNull(1)?.trim()
                                val keepForFuture = v != null && compareVersion(v, current) > 0
                                if (!keepForFuture) f.delete()
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
        try {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val pending = prefs.getString(KEY_PENDING_APK, null)
            if (!pending.isNullOrBlank() && !File(pending).exists()) {
                prefs.edit().remove(KEY_PENDING_APK).apply()
            }
        } catch (_: Exception) {}
    }

    private fun compareVersion(a: String, b: String): Int {
        fun parts(s: String): List<Int> =
            s.split(Regex("[._-]")).mapNotNull { it.toIntOrNull() }
        val pa = parts(a)
        val pb = parts(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun checkForUpdate(callback: (UpdateInfo?, String?) -> Unit) {
        fetchManifest(0, null, callback)
    }

    private fun fetchManifest(index: Int, lastError: String?, callback: (UpdateInfo?, String?) -> Unit) {
        if (index >= UPDATE_URLS.size) {
            main.post { callback(null, lastError ?: "网络连接失败") }
            return
        }
        val base = UPDATE_URLS[index]
        val sep = if (base.contains('?')) "&" else "?"
        val req = Request.Builder()
            .url(base + sep + "t=" + System.currentTimeMillis())
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "MOLING/${BuildConfig.VERSION_NAME}")
            .get()
            .build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                fetchManifest(index + 1, e.message ?: "网络连接失败", callback)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        fetchManifest(index + 1, "服务器返回 HTTP ${r.code}", callback)
                        return
                    }
                    try {
                        val body = r.body?.string().orEmpty()
                        val o = JSONObject(body)
                        val code = o.optInt("versionCode", 0)
                        val name = o.optString("versionName", "").trim()
                        val apkUrl = o.optString("apkUrl", "").trim()
                        val sha = o.optString("sha256", "").trim().lowercase()
                        if (code <= 0 || name.isEmpty() || apkUrl.isEmpty()) {
                            fetchManifest(index + 1, "更新信息格式不正确", callback)
                            return
                        }
                        if (!isTrustedApkUrl(apkUrl)) {
                            fetchManifest(index + 1, "更新地址不是受信任的 HTTPS 来源", callback)
                            return
                        }
                        if (!sha.matches(Regex("[0-9a-f]{64}"))) {
                            fetchManifest(index + 1, "更新信息缺少有效的 SHA-256 校验值", callback)
                            return
                        }
                        val info = UpdateInfo(
                            versionCode = code,
                            versionName = name,
                            apkUrl = apkUrl,
                            notes = o.optString("notes", "").trim(),
                            size = o.optLong("size", 0L),
                            sha256 = sha
                        )
                        main.post {
                            if (info.versionCode > BuildConfig.VERSION_CODE) callback(info, null)
                            else callback(null, null)
                        }
                    } catch (e: Exception) {
                        fetchManifest(index + 1, "解析更新信息失败：${e.message}", callback)
                    }
                }
            }
        })
    }

    private fun isTrustedApkUrl(url: String): Boolean {
        return try {
            val u = Uri.parse(url)
            if (!"https".equals(u.scheme, ignoreCase = true)) return false
            val host = u.host?.lowercase(Locale.US) ?: return false
            host == "github.com" || host == "objects.githubusercontent.com" ||
                host == "release-assets.githubusercontent.com" ||
                host == "raw.githubusercontent.com" || host == "moapp390.surge.sh"
        } catch (_: Exception) {
            false
        }
    }

    fun startDownload(ctx: Context, info: UpdateInfo, listener: DownloadListener): DownloadTask {
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "update")
        dir.mkdirs()
        val safeName = info.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val target = File(dir, "MOLING_v${safeName}.apk")
        val part = File(dir, target.name + ".part")
        if (part.exists()) part.delete()
        val task = DownloadTask(ctx.applicationContext, info, target, part, listener)
        task.start()
        return task
    }

    class DownloadTask internal constructor(
        private val appContext: Context,
        private val info: UpdateInfo,
        private val target: File,
        private val part: File,
        private val listener: DownloadListener
    ) {
        @Volatile private var canceled = false
        @Volatile private var call: Call? = null

        fun cancel() {
            canceled = true
            try { call?.cancel() } catch (_: Exception) {}
        }

        internal fun start() {
            val req = Request.Builder()
                .url(info.apkUrl)
                .header("User-Agent", "MOLING/${BuildConfig.VERSION_NAME}")
                .build()
            val c = client.newCall(req)
            call = c
            if (canceled) {
                c.cancel()
                return
            }
            c.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (canceled) {
                        part.delete()
                        main.post { listener.onCancel() }
                    } else {
                        part.delete()
                        main.post { listener.onError(e.message ?: "下载失败") }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { r ->
                            if (!r.isSuccessful) {
                                main.post { listener.onError("服务器返回 HTTP ${r.code}") }
                                return
                            }
                            val body = r.body
                            if (body == null) {
                                main.post { listener.onError("下载内容为空") }
                                return
                            }
                            val total = if (body.contentLength() > 0) body.contentLength() else info.size
                            target.parentFile?.mkdirs()
                            var lastNotify = 0L
                            var downloaded = 0L
                            body.byteStream().use { input ->
                                FileOutputStream(part).use { out ->
                                    val buf = ByteArray(16 * 1024)
                                    while (true) {
                                        if (canceled) break
                                        val n = input.read(buf)
                                        if (n == -1) break
                                        out.write(buf, 0, n)
                                        downloaded += n
                                        val now = SystemClock.elapsedRealtime()
                                        if (now - lastNotify >= 80 || (total > 0 && downloaded >= total)) {
                                            lastNotify = now
                                            val d = downloaded
                                            val t = total
                                            main.post { if (!canceled) listener.onProgress(d, t) }
                                        }
                                    }
                                    out.flush()
                                }
                            }
                            if (canceled) {
                                part.delete()
                                main.post { listener.onCancel() }
                                return
                            }
                            if (total > 0 && downloaded != total) {
                                part.delete()
                                main.post { listener.onError("下载不完整（已下载 $downloaded / $total 字节）") }
                                return
                            }
                            if (target.exists()) target.delete()
                            if (!part.renameTo(target)) {
                                part.delete()
                                main.post { listener.onError("保存安装包失败") }
                                return
                            }
                            if (info.sha256.isNotEmpty()) {
                                val actual = sha256(target)
                                if (!actual.equals(info.sha256, ignoreCase = true)) {
                                    target.delete()
                                    main.post { listener.onError("安装包校验失败（SHA-256 不匹配），已删除") }
                                    return
                                }
                            }
                            if (!verifyApkSignature(appContext, target)) {
                                target.delete()
                                main.post { listener.onError("安装包签名校验失败：不是 MOLING 正版签名，已删除") }
                                return
                            }
                            val finalTotal = maxOf(total, downloaded)
                            main.post { listener.onProgress(downloaded, finalTotal) }
                            main.post { listener.onSuccess(target) }
                        }
                    } catch (e: Exception) {
                        part.delete()
                        if (canceled) main.post { listener.onCancel() }
                        else main.post { listener.onError(e.message ?: "下载失败") }
                    }
                }
            })
        }
    }

    fun installOrRequestPermission(activity: Activity, apk: File) {
        if (!apk.exists()) {
            Toast.makeText(activity, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PENDING_APK, apk.absolutePath).apply()
            Toast.makeText(activity, "请允许 MOLING 安装未知应用，返回后自动继续安装", Toast.LENGTH_LONG).show()
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName))
                )
            } catch (_: Exception) {
                try {
                    activity.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName))
                    )
                } catch (_: Exception) {}
            }
            return
        }
        launchInstaller(activity, apk)
    }

    fun resumePendingInstall(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_PENDING_APK, null) ?: return
        val apk = File(path)
        if (!apk.exists()) {
            prefs.edit().remove(KEY_PENDING_APK).apply()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) return
        prefs.edit().remove(KEY_PENDING_APK).apply()
        main.postDelayed({
            if (!activity.isFinishing && !activity.isDestroyed) launchInstaller(activity, apk)
        }, 300)
    }

    private fun launchInstaller(activity: Activity, apk: File) {
        try {
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("apk", uri)
            }
            activity.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(activity, "无法调起系统安装器：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun verifyApkSignature(ctx: Context, apk: File): Boolean {
        return try {
            val pm = ctx.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pi = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
            if (pi.packageName != ctx.packageName) return false
            val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signers = pi.signingInfo?.apkContentsSigners
                if (signers != null && signers.isNotEmpty()) signers.map { it.toByteArray() }
                else (pi.signatures ?: emptyArray()).map { it.toByteArray() }
            } else {
                (pi.signatures ?: emptyArray()).map { it.toByteArray() }
            }
            if (certs.isEmpty()) return false
            val md = MessageDigest.getInstance("SHA-256")
            val actual = md.digest(certs[0]).joinToString("") { "%02x".format(it) }
            actual.equals(RELEASE_CERT_SHA256, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

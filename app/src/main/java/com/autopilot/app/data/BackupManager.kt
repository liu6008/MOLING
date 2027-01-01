package com.autopilot.app.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.autopilot.app.BuildConfig
import com.autopilot.app.ChatActivity
import com.autopilot.app.ai.AgentLoop
import com.autopilot.app.util.Crypto
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * MOLING 全量加密备份。
 * 备份内容是真正经过压缩的 ZIP，再用 PBKDF2 + AES-256-GCM 整体加密，保存为自定义后缀 .mlbak。
 * 备份范围：全部 SharedPreferences、应用私有目录（files / databases 等）、应用外置目录（智能体工作区、导出、技能等）。
 * 选“包含密钥”时，Android Keystore 加密的 API 密钥会先解密并放入受密码保护的备份；恢复时在本机重新加密。
 */
object BackupManager {

    const val EXT = ".mlbak"
    private const val MAGIC = "MOLINGBK"
    private const val FORMAT_VERSION = 2
    private const val LEGACY_VERSION = 1
    private const val VERIFY_BYTES = 32
    private const val VERIFY_MAGIC = "MOLING-PASSWORD-CHECK-V2"
    private const val ITERATIONS = 100000
    private const val KEY_BITS = 256
    private const val PLAIN_KEY_PREFIX = "__MLKEY__:"
    private const val WORK_DIR = "moling_full_backup_work"
    private const val DOWNLOAD_SUBDIR = "MOLING备份"

    private val KNOWN_PREFS = listOf(
        "autopilot_store", "autopilot_prefs", "ds_prefs", "api_skill_store",
        "plugin_prefs", "search_api_config", "tts_config", "moling_update",
        "app_logger", "hidden_feature"
    )

    data class Result(
        val ok: Boolean,
        val message: String,
        val path: String = "",
        val bytes: Long = 0L
    )

    private class BackupException(message: String) : Exception(message)

    // ---------------------------------------------------------------- 导出

    private fun postProgress(cb: ((String, Int) -> Unit)?, label: String, percent: Int) {
        try { cb?.invoke(label, percent.coerceIn(0, 100)) } catch (_: Exception) {}
    }

    fun export(
        ctx: Context,
        password: String,
        includeKeys: Boolean,
        onProgress: ((String, Int) -> Unit)? = null
    ): Result {
        val app = ctx.applicationContext
        if (password.length < 4) return Result(false, "备份密码至少 4 位")
        val work = File(app.cacheDir, WORK_DIR).apply { deleteRecursively(); mkdirs() }
        val zipFile = File(work, "payload.zip")
        val encFile = File(work, "payload$EXT")
        try {
            postProgress(onProgress, "正在关闭数据库并整理设置…", 3)
            try { AgentDb.close() } catch (_: Exception) {}
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { z ->
                val meta = JSONObject()
                    .put("app", "MOLING")
                    .put("format", FORMAT_VERSION)
                    .put("include_keys", includeKeys)
                    .put("exported_at", System.currentTimeMillis())
                    .put("version_code", BuildConfig.VERSION_CODE)
                    .put("version_name", BuildConfig.VERSION_NAME)
                putEntry(z, "meta.json", meta.toString().toByteArray(Charsets.UTF_8))
                postProgress(onProgress, "正在打包设置与聊天记忆…", 8)
                exportPrefs(app, z, includeKeys)
                postProgress(onProgress, "正在打包应用数据…", 18)
                val dataDir = File(app.applicationInfo.dataDir)
                zipTree(z, dataDir, "app", setOf("shared_prefs", "cache", "code_code", "code_cache", "lib"),
                    onProgress, "正在打包应用数据", 18, 60)
                postProgress(onProgress, "正在打包工作区与外部文件…", 60)
                val ext = app.getExternalFilesDir(null)
                if (ext != null) zipTree(z, ext, "ext", setOf("update", "tts", "cache"),
                    onProgress, "正在打包工作区与外部文件", 60, 76)
            }
            postProgress(onProgress, "正在压缩并加密备份…", 77)
            encryptFile(zipFile, encFile, password) { frac ->
                postProgress(onProgress, "正在加密备份（PBKDF2 + AES-256）…", 77 + (frac * 16).toInt())
            }
            val name = "MOLING_backup_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()) + EXT
            postProgress(onProgress, "正在保存到 Download/MOLING备份/…", 94)
            val savedPath = saveToDownload(app, encFile, name) { frac ->
                postProgress(onProgress, "正在写入下载目录…", 94 + (frac * 6).toInt())
            }
            postProgress(onProgress, "备份完成", 100)
            return Result(
                true,
                if (includeKeys) "备份成功（已包含 API 密钥）" else "备份成功（未包含 API 密钥）",
                savedPath,
                encFile.length()
            )
        } catch (e: Exception) {
            return Result(false, "备份失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            try { work.deleteRecursively() } catch (_: Exception) {}
        }
    }

    private fun putEntry(z: ZipOutputStream, name: String, bytes: ByteArray) {
        z.putNextEntry(ZipEntry(name))
        z.write(bytes)
        z.closeEntry()
    }

    private fun exportPrefs(app: Context, z: ZipOutputStream, includeKeys: Boolean) {
        val names = LinkedHashSet<String>()
        val dir = File(app.applicationInfo.dataDir, "shared_prefs")
        dir.listFiles { f -> f.isFile && f.name.endsWith(".xml") }?.forEach {
            names.add(it.name.removeSuffix(".xml"))
        }
        names.addAll(KNOWN_PREFS)
        for (name in names) {
            try {
                val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
                val obj = JSONObject()
                for ((k, v) in sp.all) {
                    if (k == null) continue
                    obj.put(k, encodePrefValue(k, v, includeKeys))
                }
                putEntry(z, "prefs/$name.json", obj.toString().toByteArray(Charsets.UTF_8))
            } catch (_: Exception) {
                // 单个偏好文件读失败不阻断整体备份
            }
        }
    }

    private fun encodePrefValue(key: String, value: Any?, includeKeys: Boolean): JSONObject {
        val o = JSONObject()
        when (value) {
            null -> { o.put("t", "s"); o.put("v", "") }
            is String -> { o.put("t", "s"); o.put("v", processPrefString(key, value, includeKeys)) }
            is Boolean -> { o.put("t", "b"); o.put("v", value) }
            is Int -> { o.put("t", "i"); o.put("v", value) }
            is Long -> { o.put("t", "l"); o.put("v", value) }
            is Float -> { o.put("t", "f"); o.put("v", value.toDouble()) }
            is Set<*> -> {
                o.put("t", "set")
                val a = JSONArray()
                value.forEach { a.put(processPrefString(key, it?.toString() ?: "", includeKeys)) }
                o.put("v", a)
            }
            else -> { o.put("t", "s"); o.put("v", processPrefString(key, value.toString(), includeKeys)) }
        }
        return o
    }

    private fun isSensitiveKey(key: String): Boolean {
        val n = key.lowercase(Locale.US)
        return n == "key" || n in SENSITIVE_KEYS || n.contains("apikey") || n.contains("api_key") ||
            n.contains("secret") || n.contains("password") || n.contains("passwd") ||
            n.contains("deepseek_key") || n.endsWith("_token") || n == "authorization"
    }

    private val SENSITIVE_KEYS = setOf(
        "apikey", "api_key", "token", "secret", "password", "passwd",
        "authorization", "ds_deepseek_key"
    )

    private fun processPrefString(key: String, value: String, includeKeys: Boolean): String {
        if (value.isEmpty()) return value
        if (isSensitiveKey(key)) {
            return if (includeKeys) plainMarker(value) else ""
        }
        return processArbitraryString(value, includeKeys)
    }

    private fun plainMarker(value: String): String {
        if (value.isEmpty()) return ""
        val plain = if (Crypto.isEncrypted(value)) Crypto.decrypt(value) else value
        return if (plain.isEmpty()) "" else PLAIN_KEY_PREFIX + plain
    }

    private fun processArbitraryString(value: String, includeKeys: Boolean): String {
        val trimmed = value.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                val out = if (trimmed.startsWith("{")) {
                    val obj = JSONObject(trimmed)
                    processJsonObject(obj, includeKeys)
                    obj.toString()
                } else {
                    val arr = JSONArray(trimmed)
                    processJsonArray(arr, includeKeys)
                    arr.toString()
                }
                return out
            } catch (_: Exception) {
                // 不是合法 JSON，继续按普通字符串处理
            }
        }
        // 只有明确标记为密钥的字段才会解密迁移；普通文本（如自定义提示词）即使以 v1: 开头也原样保留。
        return value
    }

    private fun processJsonObject(obj: JSONObject, includeKeys: Boolean) {
        val keys = obj.keys()
        val names = ArrayList<String>()
        while (keys.hasNext()) names.add(keys.next())
        for (k in names) {
            if (!obj.has(k) || obj.isNull(k)) continue
            when (val v = obj.opt(k)) {
                is String -> {
                    obj.put(k, if (isSensitiveKey(k)) {
                        if (includeKeys) plainMarker(v) else ""
                    } else processArbitraryString(v, includeKeys))
                }
                is JSONObject -> processJsonObject(v, includeKeys)
                is JSONArray -> processJsonArray(v, includeKeys)
            }
        }
    }

    private fun processJsonArray(arr: JSONArray, includeKeys: Boolean) {
        for (i in 0 until arr.length()) {
            when (val v = arr.opt(i)) {
                is String -> arr.put(i, processArbitraryString(v, includeKeys))
                is JSONObject -> processJsonObject(v, includeKeys)
                is JSONArray -> processJsonArray(v, includeKeys)
            }
        }
    }

    private fun zipTree(
        z: ZipOutputStream,
        dir: File,
        entryPrefix: String,
        skipTop: Set<String>,
        onProgress: ((String, Int) -> Unit)? = null,
        label: String = "",
        start: Int = 0,
        end: Int = 0
    ) {
        if (!dir.exists()) return
        val base = try { dir.canonicalFile } catch (_: Exception) { dir.absoluteFile }
        var totalFiles = 0
        fun countFiles(f: File, top: Boolean) {
            if (top && f.name in skipTop) return
            if (f.isDirectory) {
                f.listFiles()?.forEach { countFiles(it, false) }
            } else if (f.isFile) totalFiles++
        }
        dir.listFiles()?.forEach { countFiles(it, true) }
        var doneFiles = 0
        var lastPercent = -1
        fun reportProgress() {
            if (end <= start) return
            val p = if (totalFiles <= 0) end else start + ((end - start) * doneFiles / totalFiles)
            if (p != lastPercent) {
                lastPercent = p
                postProgress(onProgress, label, p)
            }
        }
        fun walk(f: File, entry: String, top: Boolean) {
            if (top && f.name in skipTop) return
            if (f.isDirectory) {
                val children = f.listFiles()
                if (children == null || children.isEmpty()) {
                    z.putNextEntry(ZipEntry(entry.trimEnd('/') + "/"))
                    z.closeEntry()
                    return
                }
                for (c in children) walk(c, "$entry/${c.name}", false)
            } else if (f.isFile) {
                val cp = try { f.canonicalFile.path } catch (_: Exception) { return }
                if (!cp.startsWith(base.path + File.separator)) return
                z.putNextEntry(ZipEntry(entry.removePrefix("/")))
                FileInputStream(f).use { it.copyTo(z, 16 * 1024) }
                z.closeEntry()
                doneFiles++
                reportProgress()
            }
        }
        val children = dir.listFiles() ?: return
        for (c in children) walk(c, "$entryPrefix/${c.name}", true)
        reportProgress()
    }

    // ---------------------------------------------------------------- 加解密

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /** 第 2 版备份的快速验密值：用派生出的密钥对固定串+盐做 HMAC，不泄露密码，也不依赖整段解密。 */
    private fun computeVerifier(key: SecretKeySpec, salt: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.encoded, "HmacSHA256"))
        mac.update(VERIFY_MAGIC.toByteArray(Charsets.US_ASCII))
        mac.update(salt)
        return mac.doFinal()
    }

    private fun encryptFile(src: File, dst: File, password: String, onFraction: ((Double) -> Unit)? = null) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val verifier = computeVerifier(key, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val total = src.length().coerceAtLeast(1L)
        var done = 0L
        DataOutputStream(BufferedOutputStream(FileOutputStream(dst))).use { out ->
            out.write(MAGIC.toByteArray(Charsets.US_ASCII))
            out.writeInt(FORMAT_VERSION)
            out.writeInt(salt.size); out.write(salt)
            out.writeInt(iv.size); out.write(iv)
            out.write(verifier)
            CipherOutputStream(out, cipher).use { co ->
                FileInputStream(src).use { fis ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        co.write(buf, 0, n)
                        done += n
                        try { onFraction?.invoke(done.toDouble() / total) } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    private fun decryptFile(src: File, dst: File, password: String, onFraction: ((Double) -> Unit)? = null) {
        val total = src.length().coerceAtLeast(1L)
        var consumed = 0L
        DataInputStream(BufferedInputStream(FileInputStream(src))).use { din ->
            val magic = ByteArray(MAGIC.length)
            try { din.readFully(magic) } catch (_: Exception) { throw BackupException("不是有效的 MOLING 备份文件") }
            if (String(magic, Charsets.US_ASCII) != MAGIC) throw BackupException("不是有效的 MOLING 备份文件")
            val ver = try { din.readInt() } catch (_: Exception) { throw BackupException("备份文件不完整") }
            if (ver != FORMAT_VERSION && ver != LEGACY_VERSION) throw BackupException("备份文件版本不受支持")
            val saltLen = try { din.readInt() } catch (_: Exception) { throw BackupException("备份文件不完整") }
            if (saltLen !in 1..64) throw BackupException("备份文件格式异常")
            val salt = ByteArray(saltLen); din.readFully(salt)
            val ivLen = try { din.readInt() } catch (_: Exception) { throw BackupException("备份文件不完整") }
            if (ivLen !in 1..32) throw BackupException("备份文件格式异常")
            val iv = ByteArray(ivLen); din.readFully(iv)
            consumed = 8L + 4 + 4 + saltLen + 4 + ivLen
            val key = deriveKey(password, salt)
            // 第 2 版：先比验密值，密码错了立刻返回，不再等整段文件解密完
            if (ver >= 2) {
                val got = ByteArray(VERIFY_BYTES)
                try { din.readFully(got) } catch (_: Exception) { throw BackupException("密码错误或备份文件已损坏") }
                consumed += VERIFY_BYTES
                val expect = computeVerifier(key, salt)
                if (!MessageDigest.isEqual(got, expect)) {
                    throw BackupException("密码错误，请重新输入")
                }
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            // 不用 CipherInputStream：部分安卓版本会吞掉 GCM 校验失败异常，导致恢复流程表现成“卡住/继续解压垃圾数据”。
            // 这里直接 update + doFinal，校验失败一定抛异常。
            try {
                FileOutputStream(dst).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = din.read(buf)
                        if (n <= 0) break
                        val part = cipher.update(buf, 0, n)
                        if (part != null && part.isNotEmpty()) out.write(part)
                        consumed += n
                        try { onFraction?.invoke((consumed.toDouble() / total).coerceIn(0.0, 1.0)) } catch (_: Exception) {}
                    }
                    val tail = cipher.doFinal()
                    if (tail != null && tail.isNotEmpty()) out.write(tail)
                }
            } catch (_: Exception) {
                try { dst.delete() } catch (_: Exception) {}
                throw BackupException("密码错误或备份文件已损坏")
            }
            // 即使旧版备份的 GCM 校验被系统吞掉，也检查解出来的确实是 ZIP，不能继续解压垃圾数据
            val isZip = try {
                val h = ByteArray(2)
                FileInputStream(dst).use { it.read(h) }
                h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte()
            } catch (_: Exception) { false }
            if (!isZip) {
                try { dst.delete() } catch (_: Exception) {}
                throw BackupException("密码错误或备份文件已损坏")
            }
        }
    }

    // ---------------------------------------------------------------- 保存到下载目录

    private fun copyWithProgress(src: File, out: java.io.OutputStream, onFraction: ((Double) -> Unit)?) {
        val total = src.length().coerceAtLeast(1L)
        var done = 0L
        FileInputStream(src).use { ins ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                done += n
                try { onFraction?.invoke((done.toDouble() / total).coerceIn(0.0, 1.0)) } catch (_: Exception) {}
            }
        }
    }

    private fun saveToDownload(
        app: Context,
        src: File,
        name: String,
        onFraction: ((Double) -> Unit)? = null
    ): String {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR + "/")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    val out = app.contentResolver.openOutputStream(uri)
                        ?: throw IOException("无法写入下载目录")
                    out.use { copyWithProgress(src, it, onFraction) }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    app.contentResolver.update(uri, values, null, null)
                    return "Download/$DOWNLOAD_SUBDIR/$name"
                }
            } catch (_: Exception) {
                // 继续尝试传统路径
            }
        }
        try {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DOWNLOAD_SUBDIR).apply { mkdirs() }
            val f = File(dir, name)
            FileOutputStream(f).use { o -> copyWithProgress(src, o, onFraction) }
            if (f.exists() && f.length() == src.length()) return f.absolutePath
        } catch (_: Exception) {}
        val fallbackDir = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir, DOWNLOAD_SUBDIR).apply { mkdirs() }
        val fallback = File(fallbackDir, name)
        FileOutputStream(fallback).use { o -> copyWithProgress(src, o, onFraction) }
        return fallback.absolutePath
    }

    // ---------------------------------------------------------------- 导入恢复

    fun restore(
        ctx: Context,
        uri: Uri,
        password: String,
        onProgress: ((String, Int) -> Unit)? = null
    ): Result {
        val app = ctx.applicationContext
        if (password.isEmpty()) return Result(false, "请输入备份密码")
        val work = File(app.cacheDir, WORK_DIR).apply { deleteRecursively(); mkdirs() }
        val encFile = File(work, "input$EXT")
        val zipFile = File(work, "payload.zip")
        val staging = File(work, "staging").apply { mkdirs() }
        try {
            postProgress(onProgress, "正在读取备份文件…", 5)
            val input = app.contentResolver.openInputStream(uri)
                ?: return Result(false, "无法读取所选文件")
            val totalSize = try {
                app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            } catch (_: Exception) { -1L }
            input.use { i ->
                FileOutputStream(encFile).use { o ->
                    val buf = ByteArray(32 * 1024)
                    var done = 0L
                    var lastP = -1
                    while (true) {
                        val n = i.read(buf)
                        if (n <= 0) break
                        o.write(buf, 0, n)
                        done += n
                        val p = if (totalSize > 0) 5 + ((done.toDouble() / totalSize) * 7).toInt().coerceIn(0, 7) else 9
                        if (p != lastP) { lastP = p; postProgress(onProgress, "正在读取备份文件…", p) }
                    }
                }
            }
            postProgress(onProgress, "正在校验密码并解密备份…", 13)
            try {
                decryptFile(encFile, zipFile, password) { frac ->
                    postProgress(onProgress, "正在校验密码并解密备份…", 13 + (frac * 35).toInt())
                }
            } catch (e: BackupException) {
                return Result(false, e.message ?: "密码错误或备份文件已损坏")
            }
            postProgress(onProgress, "密码正确，正在解压备份内容…", 50)
            val meta: JSONObject
            try {
                meta = extractZip(zipFile, staging) { label, p ->
                    postProgress(onProgress, label, p)
                }
            } catch (e: Exception) {
                return Result(false, "密码错误或备份文件已损坏")
            }
            if (meta.optString("app") != "MOLING") return Result(false, "不是 MOLING 备份文件")
            val includeKeys = meta.optBoolean("include_keys", false)
            applyRestore(app, staging, includeKeys, onProgress)
            postProgress(onProgress, "恢复完成", 100)
            return Result(true, "已恢复全部数据，请点击“立即重启”让应用生效")
        } catch (e: Exception) {
            return Result(false, "恢复失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            try { work.deleteRecursively() } catch (_: Exception) {}
        }
    }

    private fun extractZip(
        zip: File,
        staging: File,
        onProgress: ((String, Int) -> Unit)? = null
    ): JSONObject {
        val root = staging.canonicalFile
        var meta: JSONObject? = null
        ZipInputStream(BufferedInputStream(FileInputStream(zip))).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val name = e.name.replace('\\', '/')
                val bad = name.startsWith("/") || name.split('/').any { it == ".." }
                if (!bad) {
                    val allowed = name == "meta.json" || name.startsWith("prefs/") || name.startsWith("app/") || name.startsWith("ext/")
                    if (allowed) {
                        val out = File(staging, name)
                        val cp = out.canonicalPath
                        if (cp == root.path || cp.startsWith(root.path + File.separator)) {
                            if (e.isDirectory) {
                                out.mkdirs()
                            } else {
                                out.parentFile?.mkdirs()
                                postProgress(onProgress, "正在解压：${name.take(36)}", 54)
                                FileOutputStream(out).use { o -> zin.copyTo(o) }
                                if (name == "meta.json") {
                                    try { meta = JSONObject(out.readText(Charsets.UTF_8)) } catch (_: Exception) {}
                                }
                            }
                        }
                    }
                }
                zin.closeEntry()
            }
        }
        val m = meta ?: throw BackupException("备份文件不完整或密码错误")
        if (m.optString("app") != "MOLING") throw BackupException("不是 MOLING 备份文件")
        return m
    }

    private fun restoreString(value: String, includeKeys: Boolean): String {
        if (!includeKeys || value.isEmpty()) return value
        if (value.startsWith(PLAIN_KEY_PREFIX)) {
            return encryptPlain(value.substring(PLAIN_KEY_PREFIX.length))
        }
        val trimmed = value.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                if (trimmed.startsWith("{")) {
                    val obj = JSONObject(trimmed)
                    restoreJsonObject(obj)
                    return obj.toString()
                } else {
                    val arr = JSONArray(trimmed)
                    restoreJsonArray(arr)
                    return arr.toString()
                }
            } catch (_: Exception) {
                // 当普通字符串处理
            }
        }
        return value
    }

    private fun encryptPlain(plain: String): String {
        if (plain.isEmpty()) return ""
        val enc = Crypto.encrypt(plain)
        return if (enc.isEmpty() || enc == "ENC_ERR") plain else enc
    }

    private fun restoreJsonObject(obj: JSONObject) {
        val keys = obj.keys()
        val names = ArrayList<String>()
        while (keys.hasNext()) names.add(keys.next())
        for (k in names) {
            if (!obj.has(k) || obj.isNull(k)) continue
            when (val v = obj.opt(k)) {
                is String -> obj.put(k, restoreString(v, true))
                is JSONObject -> restoreJsonObject(v)
                is JSONArray -> restoreJsonArray(v)
            }
        }
    }

    private fun restoreJsonArray(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            when (val v = arr.opt(i)) {
                is String -> arr.put(i, restoreString(v, true))
                is JSONObject -> restoreJsonObject(v)
                is JSONArray -> restoreJsonArray(v)
            }
        }
    }

    private fun applyRestore(
        app: Context,
        staging: File,
        includeKeys: Boolean,
        onProgress: ((String, Int) -> Unit)? = null
    ) {
        try { AgentLoop.stop() } catch (_: Exception) {}
        try { AgentDb.close() } catch (_: Exception) {}

        postProgress(onProgress, "正在恢复设置与偏好…", 62)
        // 1) 偏好设置：先全部清空，再按备份还原（重启后生效）
        val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
        val names = LinkedHashSet<String>()
        prefsDir.listFiles { f -> f.isFile && f.name.endsWith(".xml") }?.forEach { names.add(it.name.removeSuffix(".xml")) }
        names.addAll(KNOWN_PREFS)
        val stagedPrefs = File(staging, "prefs")
        val prefFiles = stagedPrefs.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray()
        prefFiles.forEach { names.add(it.name.removeSuffix(".json")) }
        for (name in names) {
            try { app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit() } catch (_: Exception) {}
        }
        prefFiles.forEachIndexed { idx, f ->
            val name = f.name.removeSuffix(".json")
            postProgress(onProgress, "正在恢复设置…", 62 + ((idx + 1) * 14 / prefFiles.size.coerceAtLeast(1)))
            val obj = try { JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Exception) { return@forEachIndexed }
            val editor = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val e = obj.optJSONObject(k) ?: continue
                when (e.optString("t", "s")) {
                    "b" -> editor.putBoolean(k, e.optBoolean("v", false))
                    "i" -> editor.putInt(k, e.optInt("v", 0))
                    "l" -> editor.putLong(k, e.optLong("v", 0L))
                    "f" -> editor.putFloat(k, e.optDouble("v", 0.0).toFloat())
                    "set" -> {
                        val arr = e.optJSONArray("v") ?: JSONArray()
                        val set = HashSet<String>()
                        for (i in 0 until arr.length()) set.add(restoreString(arr.optString(i, ""), includeKeys))
                        editor.putStringSet(k, set)
                    }
                    else -> editor.putString(k, restoreString(e.optString("v", ""), includeKeys))
                }
            }
            editor.commit()
        }

        fun countFiles(f: File): Int {
            if (f.isDirectory) return (f.listFiles()?.sumOf { countFiles(it) } ?: 0)
            return if (f.isFile) 1 else 0
        }

        fun copyTree(src: File, dst: File, onFile: () -> Unit) {
            if (src.isDirectory) {
                dst.mkdirs()
                src.listFiles()?.forEach { copyTree(it, File(dst, it.name), onFile) }
            } else if (src.isFile) {
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
                onFile()
            }
        }

        // 2) 应用私有目录（files / databases 等，shared_prefs 已单独处理）
        val appStaging = File(staging, "app")
        if (appStaging.exists()) {
            val dataDir = File(app.applicationInfo.dataDir)
            val tops = (appStaging.listFiles() ?: emptyArray()).filter {
                it.name !in setOf("shared_prefs", "cache", "code_cache", "lib", "code_code")
            }
            val total = tops.sumOf { countFiles(it) }.coerceAtLeast(1)
            var done = 0
            var lastP = -1
            for (top in tops) {
                val target = File(dataDir, top.name)
                try { target.deleteRecursively() } catch (_: Exception) {}
                copyTree(top, target) {
                    done++
                    val p = 76 + ((done.toDouble() / total) * 13).toInt().coerceIn(0, 13)
                    if (p != lastP) {
                        lastP = p
                        postProgress(onProgress, "正在恢复应用内部文件…", p)
                    }
                }
            }
        }

        // 3) 应用外置目录（智能体工作区、导出、技能等；保留系统更新包与 TTS 缓存）
        postProgress(onProgress, "正在恢复工作区与外部文件…", 90)
        val extStaging = File(staging, "ext")
        val extTarget = app.getExternalFilesDir(null)
        if (extStaging.exists() && extTarget != null) {
            val tops = (extStaging.listFiles() ?: emptyArray()).filter {
                it.name !in setOf("update", "tts", "cache")
            }
            val total = tops.sumOf { countFiles(it) }.coerceAtLeast(1)
            var done = 0
            var lastP = -1
            for (top in tops) {
                val target = File(extTarget, top.name)
                try { target.deleteRecursively() } catch (_: Exception) {}
                copyTree(top, target) {
                    done++
                    val p = 90 + ((done.toDouble() / total) * 6).toInt().coerceIn(0, 6)
                    if (p != lastP) {
                        lastP = p
                        postProgress(onProgress, "正在恢复工作区与外部文件…", p)
                    }
                }
            }
        }
        postProgress(onProgress, "正在收尾，准备重启…", 99)
    }

    /** 由恢复成功对话框的“立即重启”按钮调用，避免还在展示进度时就被杀进程。 */
    fun restartApp(ctx: Context) {
        val app = ctx.applicationContext
        Handler(Looper.getMainLooper()).post {
            try {
                val i = Intent(app, ChatActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                )
                app.startActivity(i)
            } catch (_: Exception) {}
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    android.os.Process.killProcess(android.os.Process.myPid())
                    Runtime.getRuntime().exit(0)
                } catch (_: Exception) {}
            }, 1200)
        }
    }
}

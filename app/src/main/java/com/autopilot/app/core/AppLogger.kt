package com.autopilot.app.core

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    private const val PREFS = "app_logger"
    private const val KEY_CAPTURE = "capture_enabled"
    private const val MAX_SIZE = 4L * 1024 * 1024
    private const val KEEP = 3

    private var app: Context? = null
    private var writer: BufferedWriter? = null
    private var currentFile: File? = null
    private val lock = Any()
    private val tsFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())

    @Volatile var capturing = false
        private set

    fun init(context: Context) {
        app = context.applicationContext
        capturing = prefs().getBoolean(KEY_CAPTURE, false)
        if (capturing) openWriter(append = true)
    }

    private fun prefs() =
        app!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun startCapture() {
        val c = app ?: return
        prefs().edit().putBoolean(KEY_CAPTURE, true).apply()
        capturing = true
        openWriter(append = false)
        log("AppLogger", "===== 开始全量日志抓取 =====")
    }

    fun stopCapture() {
        try { log("AppLogger", "===== 停止全量日志抓取 =====") } catch (_: Exception) {}
        prefs().edit().putBoolean(KEY_CAPTURE, false).apply()
        capturing = false
        closeWriter()
    }

    fun log(tag: String, msg: String) {
        if (!capturing) return
        synchronized(lock) {
            try {
                val w = writer ?: return
                w.write("[${tsFmt.format(Date())}][${Thread.currentThread().name}][$tag] $msg\n")
                w.flush()
                rotateIfNeeded()
            } catch (_: Exception) {}
        }
    }

    fun log(tag: String, t: Throwable) {
        val sw = StringWriter(); t.printStackTrace(PrintWriter(sw))
        log(tag, "异常 ${t.javaClass.simpleName}: ${t.message}\n$sw")
    }

    private fun logDir(): File =
        File(app!!.filesDir, "full_logs").apply { if (!exists()) mkdirs() }

    private fun openWriter(append: Boolean) {
        try {
            val f = File(logDir(), "log_current.txt")
            currentFile = f
            writer = java.io.FileOutputStream(f, append).bufferedWriter()
        } catch (_: Exception) {}
    }

    private fun closeWriter() {
        try { writer?.flush(); writer?.close() } catch (_: Exception) {}
        writer = null
    }

    private fun rotateIfNeeded() {
        val f = currentFile ?: return
        if (f.length() < MAX_SIZE) return
        closeWriter()
        val dir = logDir()

        File(dir, "log_${KEEP - 1}.txt").takeIf { it.exists() }?.delete()
        for (i in (KEEP - 2) downTo 1) {
            File(dir, "log_$i.txt").takeIf { it.exists() }?.renameTo(File(dir, "log_${i + 1}.txt"))
        }
        f.renameTo(File(dir, "log_1.txt"))
        openWriter(append = false)
    }

    fun files(): List<File> {
        val dir = logDir()
        val list = mutableListOf<File>()
        File(dir, "log_current.txt").takeIf { it.exists() }?.let { list.add(it) }
        for (i in 1 until KEEP) File(dir, "log_$i.txt").takeIf { it.exists() }?.let { list.add(it) }
        return list
    }

    fun readAll(maxLen: Int = 800_000): String {
        val sb = StringBuilder()
        for (f in files()) {
            try { sb.insert(0, f.readText()) } catch (_: Exception) {}
            if (sb.length > maxLen) break
        }
        return sb.toString().takeLast(maxLen)
    }

    fun clear() {
        closeWriter()
        files().forEach { it.delete() }
        if (capturing) openWriter(append = true)
    }

    fun export(): File? {
        return try {
            val dir = File(app!!.getExternalFilesDir(null) ?: app!!.filesDir, "exported_logs").apply { mkdirs() }
            val out = File(dir, "full_log_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.txt")
            out.writeText(readAll())
            out
        } catch (_: Exception) { null }
    }
}

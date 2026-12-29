package com.autopilot.app.tts

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import com.autopilot.app.core.AppLogger
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

object TtsPlayer {
    private var mp: MediaPlayer? = null
    private val queue = ConcurrentLinkedQueue<File>()
    @Volatile private var playing = false
    @Volatile var listener: ((String) -> Unit)? = null

    fun isPlaying(): Boolean = playing || TtsStreamPlayback.isActive()

    private fun safeRelease(p: MediaPlayer?) {
        if (p == null) return
        try { if (p.isPlaying) p.stop() } catch (_: Exception) {}
        try { p.reset() } catch (_: Exception) {}
        try { p.release() } catch (_: Exception) {}
    }

    fun play(ctx: Context, file: File) {
        queue.add(file)
        pump(ctx)
    }

    private fun pump(ctx: Context) {
        if (playing) return
        val next = queue.poll() ?: return
        playing = true
        listener?.invoke("started")
        try {
            safeRelease(mp)
            val p = MediaPlayer()
            mp = p
            p.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
            p.setDataSource(ctx, Uri.fromFile(next))
            p.setOnPreparedListener { it.start() }
            p.setOnCompletionListener {
                playing = false
                listener?.invoke("finished")
                pump(ctx)
            }
            p.setOnErrorListener { _, _, _ ->
                playing = false
                listener?.invoke("error")
                pump(ctx)
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            AppLogger.log("Tts", "播放失败: ${e.message}")
            playing = false
            listener?.invoke("error")
            pump(ctx)
        }
    }

    fun pause() { mp?.let { if (it.isPlaying) it.pause() } }
    fun resume() { mp?.let { if (!it.isPlaying) it.start() } }

    fun stop() {
        try { TtsStreamPlayback.stop() } catch (_: Exception) {}
        queue.clear()
        safeRelease(mp)
        mp = null
        playing = false
        listener?.invoke("stopped")
    }

    fun release() {
        try { TtsStreamPlayback.stop() } catch (_: Exception) {}
        queue.clear()
        safeRelease(mp)
        mp = null
        playing = false
    }
}

object TtsFileManager {
    fun dir(ctx: Context): File =
        File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "tts").apply { mkdirs() }

    fun newFile(ctx: Context, format: String): File {
        val name = "tts_${System.currentTimeMillis()}.${format.ifBlank { "wav" }}"
        return File(dir(ctx), name)
    }

    fun clean(ctx: Context) {
        try {
            val days = TtsStore.keepDays(ctx) * 24L * 3600 * 1000
            val now = System.currentTimeMillis()
            dir(ctx).listFiles()?.forEach { f ->
                if (now - f.lastModified() > days) f.delete()
            }

            try {
                val oldDir = File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS), "tts")
                if (oldDir.exists()) oldDir.listFiles()?.forEach { it.delete() }
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }
}

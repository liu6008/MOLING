package com.autopilot.app.tts

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.autopilot.app.core.AppLogger
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object TtsPlayer {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mp: MediaPlayer? = null
    private val queue = ConcurrentLinkedQueue<File>()
    /** idle / preparing / playing / paused */
    @Volatile private var state = "idle"
    @Volatile private var streamSpeaking = false
    private var playToken = 0L
    @Volatile var listener: ((String) -> Unit)? = null

    fun isPlaying(): Boolean = state != "idle" || TtsStreamPlayback.isActive() || DeepSeekStreamPlayback.isActive()

    /** 是否已经真正开始出声（加载中/准备中不算）。 */
    fun isActivelySpeaking(): Boolean = state == "playing" || state == "paused" || streamSpeaking

    fun isPaused(): Boolean {
        if (state == "paused") return true
        if (TtsStreamPlayback.isPaused()) return true
        if (DeepSeekStreamPlayback.isPaused()) return true
        return false
    }

    fun state(): String = state

    fun currentPosition(): Int {
        if (TtsStreamPlayback.isActive()) return TtsStreamPlayback.currentPosition()
        if (DeepSeekStreamPlayback.isActive()) return DeepSeekStreamPlayback.currentPosition()
        return try { mp?.currentPosition ?: 0 } catch (_: Exception) { 0 }
    }

    fun duration(): Int {
        if (TtsStreamPlayback.isActive()) return TtsStreamPlayback.duration()
        if (DeepSeekStreamPlayback.isActive()) return DeepSeekStreamPlayback.duration()
        return try {
            val d = mp?.duration ?: 0
            if (d > 0) d else 0
        } catch (_: Exception) { 0 }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    /** 停止播放需要同步完成，避免后台线程刚发起的流式播放被前一个 stop 回调误杀。 */
    private fun runOnMainSync(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            val latch = CountDownLatch(1)
            mainHandler.post {
                try { block() } finally { latch.countDown() }
            }
            try { latch.await(1500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }
    }

    private fun notifyState(s: String) {
        try { listener?.invoke(s) } catch (_: Exception) {}
    }

    /** 供流式播放器（Edge / DeepSeek）通知开始、结束、暂停等状态。 */
    fun notifyStreamState(s: String) {
        runOnMain {
            when (s) {
                "started" -> streamSpeaking = true
                "finished", "error", "stopped" -> streamSpeaking = false
            }
            notifyState(s)
        }
    }

    private fun safeRelease(p: MediaPlayer?) {
        if (p == null) return
        try { if (p.isPlaying) p.stop() } catch (_: Exception) {}
        try { p.reset() } catch (_: Exception) {}
        try { p.release() } catch (_: Exception) {}
    }

    /** 可以在任意线程调用；真正的 MediaPlayer 操作全部切到主线程执行，避免无 Looper 线程创建失败。 */
    fun play(ctx: Context, file: File) {
        val app = ctx.applicationContext
        runOnMain {
            val playable = try {
                if (file.name.endsWith(".wav", ignoreCase = true)) WavCompat.ensurePlayable(file) else file
            } catch (_: Exception) { file }
            queue.add(playable)
            pump(app)
        }
    }

    private fun pump(ctx: Context) {
        if (state != "idle") return
        val next = queue.poll() ?: return
        if (!next.exists() || next.length() <= 0) {
            AppLogger.log("Tts", "跳过不存在的音频文件: ${next.absolutePath}")
            pump(ctx)
            return
        }
        val myToken = ++playToken
        state = "preparing"
        notifyState("preparing")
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
            p.setOnPreparedListener {
                if (myToken != playToken) return@setOnPreparedListener
                state = "playing"
                it.start()
                notifyState("started")
            }
            p.setOnCompletionListener {
                if (myToken != playToken) return@setOnCompletionListener
                state = "idle"
                mp = null
                safeRelease(p)
                notifyState("finished")
                pump(ctx)
            }
            p.setOnErrorListener { _, what, extra ->
                if (myToken != playToken) return@setOnErrorListener true
                AppLogger.log("Tts", "播放失败 what=$what extra=$extra file=${next.absolutePath}")
                state = "idle"
                mp = null
                safeRelease(p)
                notifyState("error")
                pump(ctx)
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            AppLogger.log("Tts", "播放异常: ${e.message} file=${next.absolutePath}")
            state = "idle"
            safeRelease(mp)
            mp = null
            notifyState("error")
            pump(ctx)
        }
    }

    fun pause() {
        runOnMain {
            if (TtsStreamPlayback.isActive()) {
                TtsStreamPlayback.pause()
                notifyState("paused")
                return@runOnMain
            }
            if (DeepSeekStreamPlayback.isActive()) {
                DeepSeekStreamPlayback.pause()
                notifyState("paused")
                return@runOnMain
            }
            if (state == "playing") {
                try { mp?.pause() } catch (_: Exception) {}
                state = "paused"
                notifyState("paused")
            }
        }
    }

    fun resume() {
        runOnMain {
            if (TtsStreamPlayback.isActive()) {
                TtsStreamPlayback.resume()
                notifyState("resumed")
                return@runOnMain
            }
            if (DeepSeekStreamPlayback.isActive()) {
                DeepSeekStreamPlayback.resume()
                notifyState("resumed")
                return@runOnMain
            }
            if (state == "paused") {
                try { mp?.start() } catch (_: Exception) {}
                state = "playing"
                notifyState("resumed")
            }
        }
    }

    fun stop() {
        runOnMainSync {
            playToken++
            try { TtsStreamPlayback.stop() } catch (_: Exception) {}
            try { DeepSeekStreamPlayback.stop() } catch (_: Exception) {}
            queue.clear()
            safeRelease(mp)
            mp = null
            state = "idle"
            streamSpeaking = false
            notifyState("stopped")
        }
    }

    fun release() {
        runOnMainSync {
            playToken++
            try { TtsStreamPlayback.stop() } catch (_: Exception) {}
            try { DeepSeekStreamPlayback.stop() } catch (_: Exception) {}
            queue.clear()
            safeRelease(mp)
            mp = null
            state = "idle"
            streamSpeaking = false
        }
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

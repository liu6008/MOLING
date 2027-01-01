package com.autopilot.app.tts

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.autopilot.app.core.AppLogger
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.DefaultLoadControl
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.upstream.BaseDataSource
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.DataSpec
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * 微软 Edge TTS 的“边收边播”实现：
 * WebSocket 每收到一块 MP3 就塞进内存队列，ExoPlayer 通过自定义 DataSource 从队列读取并立即解码播放，
 * 同时把完整音频写入缓存文件，下次同一段文字可直接秒播。
 *
 * 注意：ExoPlayer 只能在带 Looper 的线程（主线程）创建和操作，所以播放器相关调用全部 post 到主线程。
 */
object TtsStreamPlayback {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var active: Session? = null

    private class Session(
        val ctx: Context,
        val opt: TtsOptions,
        val cacheFile: File
    ) {
        val queue = EdgeChunkQueue()
        val tmpFile = File(cacheFile.parentFile, cacheFile.name + ".part")
        var player: ExoPlayer? = null
        @Volatile var stopped = false
        @Volatile var paused = false
        @Volatile var startedNotified = false
    }

    fun isActive(): Boolean = active != null

    /** 启动流式合成+播放；返回 true 表示后台已开始工作，调用方无需再走整文件合成。 */
    fun start(ctx: Context, opt: TtsOptions, cacheFile: File): Boolean {
        if (opt.provider != "edge" || opt.format != "mp3") return false
        try {
            stop()
            val appCtx = ctx.applicationContext
            val s = Session(appCtx, opt, cacheFile)
            active = s

            mainHandler.post { setupPlayer(s) }
            thread(name = "edge-tts-stream") { pump(s) }
            return true
        } catch (t: Throwable) {
            AppLogger.log("Tts", "启动流式播放失败: ${t.message}")
            runCatching { stop() }
            return false
        }
    }

    private fun setupPlayer(s: Session) {
        if (s.stopped || active !== s) return
        try {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(1500, 15000, 300, 800)
                .build()
            val player = ExoPlayer.Builder(s.ctx)
                .setLoadControl(loadControl)
                .build()
            s.player = player
            val attrs = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build()
            player.setAudioAttributes(attrs, true)

            val factory = DataSource.Factory { QueueDataSource(s.queue) }
            val mediaSource = ProgressiveMediaSource.Factory(factory)
                .createMediaSource(MediaItem.fromUri("moling-edge://tts"))
            player.setMediaSource(mediaSource)
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && active === s && !s.startedNotified) {
                        s.startedNotified = true
                        TtsPlayer.notifyStreamState("started")
                    }
                    if (playbackState == Player.STATE_ENDED && active === s) {
                        TtsPlayer.notifyStreamState("finished")
                        mainHandler.post { if (active === s) cleanup(s) }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    AppLogger.log("Tts", "流式播放失败: ${error.message}")
                    TtsPlayer.notifyStreamState("error")
                    mainHandler.post { if (active === s) cleanup(s) }
                }
            })
            player.prepare()
            player.playWhenReady = true
        } catch (t: Throwable) {
            AppLogger.log("Tts", "流式播放器初始化失败: ${t.message}")
            if (active === s) cleanup(s)
        }
    }

    /** 后台线程：跑 Edge WebSocket，把音频块推给播放队列并落盘缓存。 */
    private fun pump(s: Session) {
        val tmp = s.tmpFile
        try {
            tmp.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                EdgeTtsAdapter().streamBlocking(s.opt) { chunk ->
                    if (s.stopped || active !== s) return@streamBlocking false
                    val ok = s.queue.put(chunk)
                    if (ok) runCatching { out.write(chunk) }
                    ok
                }
            }
            if (s.stopped || active !== s) {
                tmp.delete()
                return
            }
            runCatching {
                if (s.cacheFile.exists()) s.cacheFile.delete()
                if (!tmp.renameTo(s.cacheFile)) {
                    tmp.copyTo(s.cacheFile, overwrite = true)
                    tmp.delete()
                }
                TtsFileManager.clean(s.ctx)
            }
            s.queue.finish()
            AppLogger.log("Tts", "Edge 流式合成完成，已缓存: ${s.cacheFile.name}")
        } catch (t: Throwable) {
            AppLogger.log("Tts", "Edge 流式合成失败: ${t.message}")
            tmp.delete()
            if (!s.stopped && active === s) {
                s.queue.fail(t)
            } else if (active === s) {
                mainHandler.post { if (active === s) cleanup(s) }
            }
        }
    }

    private fun cleanup(s: Session) {
        s.stopped = true
        if (active === s) active = null
        s.queue.abort()
        s.tmpFile.delete()
        val p = s.player
        s.player = null
        if (p != null) {
            releasePlayer(p)
        }
    }

    fun pause() {
        active?.paused = true
        mainHandler.post {
            active?.let { runCatching { it.player?.pause() } }
        }
    }

    fun resume() {
        active?.paused = false
        mainHandler.post {
            active?.let { runCatching { it.player?.play() } }
        }
    }

    fun isPaused(): Boolean = active?.paused == true

    fun currentPosition(): Int = try { active?.player?.currentPosition?.toInt() ?: 0 } catch (_: Exception) { 0 }

    fun duration(): Int = try {
        val d = active?.player?.duration ?: 0L
        if (d > 0) d.toInt() else -1
    } catch (_: Exception) { -1 }

    fun stop() {
        val s = active ?: return
        active = null
        s.stopped = true
        s.queue.abort()
        s.tmpFile.delete()
        val p = s.player
        s.player = null
        if (p != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) releasePlayer(p)
            else mainHandler.post { releasePlayer(p) }
        }
    }

    private fun releasePlayer(p: ExoPlayer) {
        runCatching { p.stop() }
        runCatching { p.release() }
    }
}

/** 在 WebSocket 线程和 ExoPlayer 读取线程之间传递音频块的内存队列。 */
private class EdgeChunkQueue {
    private sealed interface Item
    private class Chunk(val bytes: ByteArray) : Item
    private object End : Item
    private class Err(val cause: Throwable) : Item

    private val queue = LinkedBlockingQueue<Item>()
    private val lock = Any()
    @Volatile private var aborted = false
    @Volatile private var failure: Throwable? = null

    // 只由 ExoPlayer 的单读取线程访问
    private var cur: ByteArray? = null
    private var pos = 0

    fun put(bytes: ByteArray): Boolean = synchronized(lock) {
        if (aborted) false else {
            queue.offer(Chunk(bytes))
            true
        }
    }

    fun finish() = synchronized(lock) {
        if (!aborted) queue.offer(End)
    }

    fun fail(t: Throwable) = synchronized(lock) {
        if (!aborted) {
            if (failure == null) failure = t
            queue.offer(Err(t))
        }
    }

    fun abort() = synchronized(lock) {
        aborted = true
        queue.clear()
        queue.offer(End)
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (aborted) return C.RESULT_END_OF_INPUT
            failure?.let { throw IOException("Edge 流式播放中断: ${it.message}", it) }
            val c = cur
            if (c != null) {
                val n = minOf(length, c.size - pos)
                System.arraycopy(c, pos, buffer, offset, n)
                pos += n
                if (pos >= c.size) {
                    cur = null
                    pos = 0
                }
                return n
            }
            when (val item = queue.take()) {
                is Chunk -> {
                    cur = item.bytes
                    pos = 0
                }
                is End -> return C.RESULT_END_OF_INPUT
                is Err -> throw IOException("Edge 流式播放中断: ${item.cause.message}", item.cause)
            }
        }
    }
}

private class QueueDataSource(private val q: EdgeChunkQueue) : BaseDataSource(false) {
    override fun getUri(): Uri = Uri.parse("moling-edge://tts")

    override fun open(dataSpec: DataSpec): Long = C.LENGTH_UNSET.toLong()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = q.read(buffer, offset, length)

    override fun close() {}
}
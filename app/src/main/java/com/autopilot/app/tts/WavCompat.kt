package com.autopilot.app.tts

import com.autopilot.app.core.AppLogger
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.roundToInt

/**
 * WAV 音频兼容修复：
 * 1) DeepSeek 等流式接口返回的 WAV 头里 RIFF/data 长度经常是 0、0xFFFFFFFF 或估算值，
 *    Android MediaPlayer 会直接报错不播放；这里按实际文件长度把头部长度修正。
 * 2) 对 24/32 位 PCM、32 位浮点、WAVE_FORMAT_EXTENSIBLE 等老旧机型 MediaPlayer 不支持的格式，
 *    统一转成标准的 16 位 PCM WAV。
 * 3) 如果文件实际是裸 PCM（例如 WebSocket 流），自动补一个标准 WAV 头。
 */
object WavCompat {

    private const val STREAM_UNKNOWN = 0xFFFFFFFFL
    private const val WAVE_FORMAT_PCM = 1
    private const val WAVE_FORMAT_IEEE_FLOAT = 3
    private const val WAVE_FORMAT_EXTENSIBLE = 0xFFFE

    private data class Info(
        val format: Int,
        val channels: Int,
        val sampleRate: Int,
        val bits: Int,
        val blockAlign: Int,
        val dataOffset: Long,
        val dataSize: Long,
        val dataSizePos: Long
    )

    /** 返回实际可用于播放的文件（通常就是原文件；必要时已就地修复或转换）。 */
    fun ensurePlayable(file: File): File {
        if (!file.exists() || file.length() < 12) return file
        return try {
            val head = ByteArray(12)
            FileInputStream(file).use { it.read(head) }
            val riff = String(head, 0, 4, Charsets.US_ASCII)
            val wave = String(head, 8, 4, Charsets.US_ASCII)
            if (riff == "RIFF" && wave == "WAVE") {
                val info = parse(file) ?: return file
                patchHeader(file, info, info.dataSize)
                val fmt = info.format
                if (fmt == WAVE_FORMAT_PCM && info.bits == 16) {
                    return file
                }
                if (fmt == WAVE_FORMAT_PCM || fmt == WAVE_FORMAT_IEEE_FLOAT) {
                    val ok = convertToPcm16(file, info)
                    if (ok) AppLogger.log("Tts", "WAV 已转换为标准 PCM16: ${file.name}")
                    return file
                }
                AppLogger.log("Tts", "WAV 编码格式 $fmt / ${info.bits}bit 暂不转换")
                file
            } else {
                // 不是 RIFF：按 DeepSeek 流式默认 24kHz / 16bit / 单声道裸 PCM 补 WAV 头
                val ok = wrapRawPcm(file, 24000, 1)
                if (ok) AppLogger.log("Tts", "裸 PCM 已补 WAV 头: ${file.name}")
                file
            }
        } catch (e: Exception) {
            AppLogger.log("Tts", "WAV 修复失败: ${e.message}")
            file
        }
    }

    private fun parse(file: File): Info? {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            raf.seek(12)
            var fmtOffset = -1L
            var fmtSize = 0
            var dataOffset = -1L
            var dataSize = 0L
            var dataSizePos = -1L
            while (raf.filePointer + 8 <= len) {
                val pos = raf.filePointer
                val idBytes = ByteArray(4)
                raf.readFully(idBytes)
                val id = String(idBytes, Charsets.US_ASCII)
                val rawSize = readLeUInt(raf)
                if (id == "fmt " && rawSize in 16..1024) {
                    fmtOffset = pos + 8
                    fmtSize = rawSize.toInt()
                    if (rawSize % 2L == 1L) raf.seek(pos + 8 + rawSize + 1)
                    else raf.seek(pos + 8 + rawSize)
                } else if (id == "data") {
                    dataOffset = pos + 8
                    dataSize = rawSize
                    dataSizePos = pos + 4
                    break
                } else {
                    if (rawSize < 0 || rawSize == STREAM_UNKNOWN) break
                    val next = pos + 8 + rawSize + (rawSize and 1L)
                    if (next <= pos || next > len) break
                    raf.seek(next)
                }
            }
            if (fmtOffset < 0 || dataOffset < 0 || fmtSize < 16) return null
            raf.seek(fmtOffset)
            var format = readLeUShort(raf).toInt()
            val channels = readLeUShort(raf).toInt().coerceAtLeast(1)
            val sampleRate = readLeUInt(raf).toInt().coerceAtLeast(8000)
            readLeUInt(raf) // byteRate
            val blockAlign = readLeUShort(raf).toInt().coerceAtLeast(1)
            val bits = readLeUShort(raf).toInt().coerceAtLeast(8)
            if (format == WAVE_FORMAT_EXTENSIBLE && fmtSize >= 40) {
                raf.seek(fmtOffset + 24) // SubFormat GUID 前两个字节就是真实格式
                format = readLeUShort(raf).toInt()
            }
            val remaining = (len - dataOffset).coerceAtLeast(0L)
            // 若头部声明了合理的数据长度且后面还跟着其他块（如 LIST），保留原长度；
            // 若长度为 0 / 0xFFFFFFFF / 明显超出剩余字节，则按实际剩余字节修正。
            val actualData = if (dataSize in 1..remaining && dataSize < remaining) dataSize else remaining
            return Info(format, channels, sampleRate, bits, blockAlign, dataOffset, actualData, dataSizePos)
        }
    }

    private fun patchHeader(file: File, info: Info, actualDataSize: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(4)
            writeLeUInt(raf, (file.length() - 8).coerceAtLeast(0L))
            raf.seek(info.dataSizePos)
            writeLeUInt(raf, actualDataSize)
        }
    }

    private fun readLeUInt(raf: RandomAccessFile): Long {
        val b0 = raf.read()
        val b1 = raf.read()
        val b2 = raf.read()
        val b3 = raf.read()
        if ((b0 or b1 or b2 or b3) < 0) return 0L
        return (b0.toLong() and 0xFF) or ((b1.toLong() and 0xFF) shl 8) or
                ((b2.toLong() and 0xFF) shl 16) or ((b3.toLong() and 0xFF) shl 24)
    }

    private fun readLeUShort(raf: RandomAccessFile): Int {
        val b0 = raf.read()
        val b1 = raf.read()
        if ((b0 or b1) < 0) return 0
        return (b0 and 0xFF) or ((b1 and 0xFF) shl 8)
    }

    private fun writeLeUInt(raf: RandomAccessFile, v: Long) {
        raf.write((v and 0xFF).toInt())
        raf.write(((v shr 8) and 0xFF).toInt())
        raf.write(((v shr 16) and 0xFF).toInt())
        raf.write(((v shr 24) and 0xFF).toInt())
    }

    private fun writeLeUInt(out: java.io.OutputStream, v: Long) {
        out.write((v and 0xFF).toInt())
        out.write(((v shr 8) and 0xFF).toInt())
        out.write(((v shr 16) and 0xFF).toInt())
        out.write(((v shr 24) and 0xFF).toInt())
    }

    private fun writeLeUShort(out: java.io.OutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    private fun writeStandardHeader(out: java.io.OutputStream, sampleRate: Int, channels: Int, dataBytes: Long) {
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeLeUInt(out, dataBytes + 36)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        writeLeUInt(out, 16)
        writeLeUShort(out, WAVE_FORMAT_PCM)
        writeLeUShort(out, channels)
        writeLeUInt(out, sampleRate.toLong())
        writeLeUInt(out, sampleRate.toLong() * channels * 2)
        writeLeUShort(out, channels * 2)
        writeLeUShort(out, 16)
        out.write("data".toByteArray(Charsets.US_ASCII))
        writeLeUInt(out, dataBytes)
    }

    private fun tempFor(file: File) = File(file.parentFile, file.name + ".wavfix.tmp")

    private fun replaceFile(tmp: File, file: File) {
        try {
            tmp.copyTo(file, overwrite = true)
        } finally {
            tmp.delete()
        }
    }

    /** 把裸 PCM 包装成标准 WAV（默认 24kHz / 16bit / 单声道，用于 DeepSeek 流式缓存）。 */
    fun pcmToWav(pcm: File, out: File, sampleRate: Int = 24000, channels: Int = 1): Boolean {
        return try {
            val dataBytes = pcm.length()
            if (dataBytes <= 0) return false
            out.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(out)).use { os ->
                writeStandardHeader(os, sampleRate, channels, dataBytes)
                FileInputStream(pcm).use { it.copyTo(os, 16 * 1024) }
            }
            true
        } catch (e: Exception) {
            AppLogger.log("Tts", "PCM 转 WAV 失败: ${e.message}")
            false
        }
    }

    private fun wrapRawPcm(file: File, sampleRate: Int, channels: Int): Boolean {
        val tmp = tempFor(file)
        return try {
            val dataBytes = file.length()
            if (dataBytes <= 0) return false
            BufferedOutputStream(FileOutputStream(tmp)).use { os ->
                writeStandardHeader(os, sampleRate, channels, dataBytes)
                FileInputStream(file).use { it.copyTo(os, 16 * 1024) }
            }
            replaceFile(tmp, file)
            true
        } catch (e: Exception) {
            tmp.delete()
            false
        }
    }

    private fun convertToPcm16(file: File, info: Info): Boolean {
        val bytesPerSample = (info.bits + 7) / 8
        if (bytesPerSample <= 0) return false
        val frameBytes = bytesPerSample * info.channels
        val dataLen = info.dataSize
        if (frameBytes <= 0 || dataLen < frameBytes) return false
        val frames = dataLen / frameBytes
        val outDataBytes = frames * info.channels * 2
        if (outDataBytes > Int.MAX_VALUE) return false
        val tmp = tempFor(file)
        return try {
            BufferedOutputStream(FileOutputStream(tmp)).use { os ->
                writeStandardHeader(os, info.sampleRate, info.channels, outDataBytes)
                FileInputStream(file).use { fis ->
                    fis.channel.position(info.dataOffset)
                    val dis = DataInputStream(BufferedInputStream(fis, 32 * 1024))
                    val buf = ByteArray(frameBytes)
                    var frame = 0L
                    while (frame < frames) {
                        try {
                            dis.readFully(buf)
                        } catch (_: EOFException) {
                            break
                        }
                        var off = 0
                        for (c in 0 until info.channels) {
                            val sample: Int = when {
                                info.format == WAVE_FORMAT_IEEE_FLOAT && info.bits == 32 -> {
                                    val bits = (buf[off].toInt() and 0xFF) or
                                            ((buf[off + 1].toInt() and 0xFF) shl 8) or
                                            ((buf[off + 2].toInt() and 0xFF) shl 16) or
                                            ((buf[off + 3].toInt() and 0xFF) shl 24)
                                    val f = Float.fromBits(bits)
                                    (f.coerceIn(-1f, 1f) * 32767f).roundToInt()
                                }
                                info.bits == 8 -> {
                                    ((buf[off].toInt() and 0xFF) - 128) shl 8
                                }
                                info.bits == 16 -> {
                                    ((buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
                                }
                                info.bits == 24 -> {
                                    val v = (buf[off].toInt() and 0xFF) or
                                            ((buf[off + 1].toInt() and 0xFF) shl 8) or
                                            (buf[off + 2].toInt() shl 16)
                                    v shr 8
                                }
                                info.bits == 32 -> {
                                    val v = (buf[off].toInt() and 0xFF) or
                                            ((buf[off + 1].toInt() and 0xFF) shl 8) or
                                            ((buf[off + 2].toInt() and 0xFF) shl 16) or
                                            (buf[off + 3].toInt() shl 24)
                                    v shr 16
                                }
                                else -> 0
                            }
                            os.write(sample and 0xFF)
                            os.write((sample shr 8) and 0xFF)
                            off += bytesPerSample
                        }
                        frame++
                    }
                }
            }
            replaceFile(tmp, file)
            true
        } catch (e: Exception) {
            AppLogger.log("Tts", "WAV 转 PCM16 失败: ${e.message}")
            tmp.delete()
            false
        }
    }
}

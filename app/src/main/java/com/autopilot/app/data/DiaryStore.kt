package com.autopilot.app.data

import android.content.Context
import com.google.gson.Gson
import java.io.File

class DiaryStore(context: Context) {
    private val appCtx = context.applicationContext
    private val file = File(appCtx.filesDir, "diary.json")
    private val lock = Any()
    private val gson = Gson()

    companion object {
        const val MAX_COUNT = 100
        const val MAX_LEN = 2000
    }

    data class DiaryEntry(
        val id: String,
        val content: String,
        val createdAt: Long,
        val updatedAt: Long
    )

    private sealed class LoadResult {
        data class Ok(val list: List<DiaryEntry>) : LoadResult()
        object Corrupt : LoadResult()
    }

    private fun load(): LoadResult {
        if (!file.exists()) return LoadResult.Ok(emptyList())
        return try {
            val text = file.readText(Charsets.UTF_8)
            if (text.isBlank()) return LoadResult.Ok(emptyList())
            val arr = gson.fromJson(text, Array<DiaryEntry>::class.java)
            LoadResult.Ok(arr?.toList() ?: emptyList())
        } catch (e: Exception) {

            runCatching {
                file.renameTo(File(appCtx.filesDir, "diary.json.corrupt.${System.currentTimeMillis()}"))
            }
            LoadResult.Corrupt
        }
    }

    fun write(content: String): Result<String> = synchronized(lock) {
        val text = content.trim()
        if (text.isEmpty()) return Result.failure(Error("正文不能为空"))
        if (text.length > MAX_LEN) return Result.failure(Error("字数超限，最多 $MAX_LEN 字"))

        val list = when (val lr = load()) {
            is LoadResult.Corrupt -> return Result.failure(Error("日记文件损坏，已备份，暂不能写入"))
            is LoadResult.Ok -> lr.list.toMutableList()
        }
        if (list.size >= MAX_COUNT) return Result.failure(Error("日记本满了，先删一篇吧"))

        val now = System.currentTimeMillis()
        val entry = DiaryEntry(
            id = "${now}_${(1000..9999).random()}",
            content = text,
            createdAt = now,
            updatedAt = now
        )
        list.add(entry)
        save(list).onFailure { return Result.failure(it) }
        Result.success(entry.id)
    }

    fun update(id: String, content: String): Result<Unit> = synchronized(lock) {
        val text = content.trim()
        if (text.isEmpty()) return Result.failure(Error("正文不能为空"))
        if (text.length > MAX_LEN) return Result.failure(Error("字数超限，最多 $MAX_LEN 字"))

        val list = when (val lr = load()) {
            is LoadResult.Corrupt -> return Result.failure(Error("日记文件损坏，已备份，暂不能修改"))
            is LoadResult.Ok -> lr.list.toMutableList()
        }
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return Result.failure(Error("日记不存在"))
        list[idx] = list[idx].copy(content = text, updatedAt = System.currentTimeMillis())
        save(list).onFailure { return Result.failure(it) }
        Result.success(Unit)
    }

    fun delete(id: String): Result<Boolean> = synchronized(lock) {
        val list = when (val lr = load()) {
            is LoadResult.Corrupt -> return Result.failure(Error("日记文件损坏，已备份，暂不能删除"))
            is LoadResult.Ok -> lr.list.toMutableList()
        }
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return Result.success(false)
        list.removeAt(idx)
        save(list).onFailure { return Result.failure(it) }
        Result.success(true)
    }

    fun clear(): Result<Unit> = synchronized(lock) { save(emptyList()) }

    fun list(): Result<List<DiaryEntry>> = synchronized(lock) {
        when (val lr = load()) {
            is LoadResult.Corrupt -> Result.failure(Error("日记文件损坏，已备份"))
            is LoadResult.Ok -> Result.success(lr.list.sortedByDescending { it.createdAt })
        }
    }

    fun read(id: String): Result<DiaryEntry> = synchronized(lock) {
        when (val lr = load()) {
            is LoadResult.Corrupt -> Result.failure(Error("日记文件损坏，已备份"))
            is LoadResult.Ok -> {
                val e = lr.list.firstOrNull { it.id == id }
                if (e == null) Result.failure(Error("日记不存在")) else Result.success(e)
            }
        }
    }

    private fun save(list: List<DiaryEntry>): Result<Unit> {
        val tmp = File(appCtx.filesDir, "diary.json.tmp")
        return try {
            tmp.writeText(gson.toJson(list), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.delete()
                Result.failure(Error("保存失败：文件替换未成功"))
            } else Result.success(Unit)
        } catch (e: Exception) {
            tmp.delete()
            Result.failure(Error("保存失败：${e.message}"))
        }
    }

    fun formatTime(ts: Long, now: Long = System.currentTimeMillis()): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
        val nowCal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val hm = "%02d:%02d".format(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
        val sameYear = cal.get(java.util.Calendar.YEAR) == nowCal.get(java.util.Calendar.YEAR)
        val dayDiff = daysBetween(cal, nowCal)
        return when {
            dayDiff == 0L -> "今天 $hm"
            dayDiff == 1L -> "昨天 $hm"
            sameYear -> "%02d月%02d日 %s".format(cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH), hm)
            else -> "%d年%02d月%02d日 %s".format(cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH), hm)
        }
    }

    fun formatFull(ts: Long): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
        return "%d年%02d月%02d日 %02d:%02d".format(
            cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH), cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
    }

    private fun daysBetween(from: java.util.Calendar, to: java.util.Calendar): Long {
        val a = java.util.Calendar.getInstance().apply {
            timeInMillis = from.timeInMillis
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val b = java.util.Calendar.getInstance().apply {
            timeInMillis = to.timeInMillis
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        return Math.round((b.timeInMillis - a.timeInMillis).toDouble() / 86400000.0)
    }
}

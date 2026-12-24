package com.autopilot.app.core

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

object ScheduleManager {

    const val MODE_ONCE = "once"
    const val MODE_DAILY = "daily"
    const val MODE_WEEKLY = "weekly"

    data class Item(
        val id: String,
        var message: String,
        var hour: Int,
        var minute: Int,
        var mode: String = MODE_ONCE,
        var weekdays: MutableList<Int> = mutableListOf(),
        var enabled: Boolean = true,
        var createdAt: Long = System.currentTimeMillis(),

        var reqCode: Int = -1
    )

    private const val PREFS = "autopilot_store"
    private const val KEY = "scheduled_items"

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun list(ctx: Context): MutableList<Item> {
        val raw = sp(ctx).getString(KEY, null) ?: return mutableListOf()
        val out = mutableListOf<Item>()
        var migrated = false
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val days = mutableListOf<Int>()
                val da = o.optJSONArray("weekdays")
                if (da != null) for (j in 0 until da.length()) days.add(da.getInt(j))
                val it = Item(
                    o.getString("id"), o.getString("message"),
                    o.optInt("hour"), o.optInt("minute"),
                    o.optString("mode", MODE_ONCE), days,
                    o.optBoolean("enabled", true), o.optLong("createdAt"),
                    o.optInt("reqCode", -1)
                )

                if (it.reqCode <= 0) {
                    it.reqCode = nextReqCode(ctx)
                    migrated = true
                }
                out.add(it)
            }
            if (migrated) persist(ctx, out)
        } catch (_: Exception) {}
        return out.sortedWith(compareBy({ it.hour }, { it.minute })).toMutableList()
    }

    @Synchronized
    private fun persist(ctx: Context, items: List<Item>) {
        val arr = JSONArray()
        for (it in items) {
            val o = JSONObject()
            o.put("id", it.id).put("message", it.message)
            o.put("hour", it.hour).put("minute", it.minute)
            o.put("mode", it.mode).put("enabled", it.enabled).put("createdAt", it.createdAt)
            o.put("reqCode", it.reqCode)
            val da = JSONArray(); it.weekdays.forEach { d -> da.put(d) }; o.put("weekdays", da)
            arr.put(o)
        }
        sp(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    fun get(ctx: Context, id: String): Item? = list(ctx).firstOrNull { it.id == id }

    @Synchronized
    private fun nextReqCode(ctx: Context): Int {
        val s = sp(ctx)
        val next = s.getInt("alarm_seq", 1)
        s.edit().putInt("alarm_seq", next + 1).apply()
        return next
    }

    @Synchronized
    private fun ensureReqCode(ctx: Context, item: Item) {
        if (item.reqCode > 0) return
        item.reqCode = nextReqCode(ctx)
    }

    @Synchronized
    fun upsert(ctx: Context, item: Item) {
        val all = list(ctx)
        val idx = all.indexOfFirst { it.id == item.id }
        if (idx >= 0) all[idx] = item else all.add(item)
        ensureReqCode(ctx, item)
        persist(ctx, all)
        arrange(ctx, item)
    }

    fun remove(ctx: Context, id: String) {
        val all = list(ctx)
        val item = all.firstOrNull { it.id == id }
        all.removeAll { it.id == id }
        persist(ctx, all)
        if (item != null) {
            ensureReqCode(ctx, item)
            val pi = SchedulerHelper.aiMessageIntent(ctx, item.message).apply { putExtra("schedule_id", item.id) }
            SchedulerHelper.cancel(ctx, item.reqCode, pi)
        }
    }

    fun setEnabled(ctx: Context, item: Item, enabled: Boolean) {
        item.enabled = enabled
        upsert(ctx, item)
        if (!enabled) {
            ensureReqCode(ctx, item)
            val pi = SchedulerHelper.aiMessageIntent(ctx, item.message).apply { putExtra("schedule_id", item.id) }
            SchedulerHelper.cancel(ctx, item.reqCode, pi)
        }
    }

    @Synchronized
    fun arrange(ctx: Context, item: Item) {
        if (!item.enabled) return
        val at = nextTriggerMillis(item, System.currentTimeMillis()) ?: return
        ensureReqCode(ctx, item)
        val intent = SchedulerHelper.aiMessageIntent(ctx, item.message).apply {
            putExtra("schedule_id", item.id)
            putExtra("repeat_mode", item.mode)
            putExtra("request_code", item.reqCode)
        }
        SchedulerHelper.scheduleAtMillis(ctx, item.reqCode, intent, at)
    }

    fun onFired(ctx: Context, id: String): String? {
        val item = get(ctx, id) ?: return null
        val msg = item.message
        when (item.mode) {
            MODE_ONCE -> {
                item.enabled = false
                val all = list(ctx)
                val idx = all.indexOfFirst { it.id == id }
                if (idx >= 0) all[idx] = item
                persist(ctx, all)
            }
            MODE_DAILY, MODE_WEEKLY -> arrange(ctx, item)
        }
        return msg
    }

    fun nextTriggerMillis(item: Item, from: Long): Long? {
        val base = Calendar.getInstance().apply {
            timeInMillis = from
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            set(Calendar.HOUR_OF_DAY, item.hour); set(Calendar.MINUTE, item.minute)
        }
        return when (item.mode) {
            MODE_WEEKLY -> {
                if (item.weekdays.isEmpty()) return null
                for (i in 0..7) {
                    if (base.timeInMillis > from && base.get(Calendar.DAY_OF_WEEK) in item.weekdays) {
                        return base.timeInMillis
                    }
                    base.add(Calendar.DAY_OF_MONTH, 1)
                }
                null
            }
            else -> {

                while (base.timeInMillis <= from) base.add(Calendar.DAY_OF_MONTH, 1)
                base.timeInMillis
            }
        }
    }

    fun repeatText(item: Item): String = when (item.mode) {
        MODE_DAILY -> "每天"
        MODE_WEEKLY -> {
            if (item.weekdays.isEmpty()) "未选星期"
            else "每周" + item.weekdays.sorted().joinToString("、") { dowShort(it) }
        }
        else -> "仅一次"
    }

    fun dowShort(calDow: Int): String = when (calDow) {
        Calendar.MONDAY -> "一"; Calendar.TUESDAY -> "二"; Calendar.WEDNESDAY -> "三"
        Calendar.THURSDAY -> "四"; Calendar.FRIDAY -> "五"; Calendar.SATURDAY -> "六"
        else -> "日"
    }

    fun nextText(item: Item): String {
        if (!item.enabled) return "已关闭"
        val at = nextTriggerMillis(item, System.currentTimeMillis()) ?: return repeatText(item)
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val dayDiff = ((c.get(Calendar.DAY_OF_YEAR) - now.get(Calendar.DAY_OF_YEAR)) +
                (c.get(Calendar.YEAR) - now.get(Calendar.YEAR)) * 365)
        val dayStr = when {
            dayDiff <= 0 -> "今天"; dayDiff == 1 -> "明天"; dayDiff == 2 -> "后天"
            else -> "${c.get(Calendar.MONTH) + 1}月${c.get(Calendar.DAY_OF_MONTH)}日"
        }
        val diffMin = ((at - System.currentTimeMillis()) / 60000).toInt()
        val countdown = when {
            diffMin < 60 -> "${diffMin.coerceAtLeast(0)} 分钟后"
            diffMin < 60 * 24 -> "${diffMin / 60} 小时${diffMin % 60}分后"
            else -> "${diffMin / 60 / 24} 天后"
        }
        return "%s %02d:%02d · %s · %s".format(dayStr, item.hour, item.minute, repeatText(item), countdown)
    }
}

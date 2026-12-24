package com.autopilot.app.tools

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object PermissionFeatures {

    fun registerAll() {
        ToolRegistry.register(contactSave())
        ToolRegistry.register(calendarAdd())
        ToolRegistry.register(phoneNumber())
        ToolRegistry.register(wifiInfo())
        ToolRegistry.register(wifiSettings())
        ToolRegistry.register(bluetoothSettings())
        ToolRegistry.register(appInstall())
        ToolRegistry.register(shortcut())
        ToolRegistry.register(steps())
        ToolRegistry.register(ringer())
        ToolRegistry.register(alarm())
    }

    private fun granted(ctx: Context, p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    private fun needPerm(ctx: Context, p: String, label: String): ToolResult? =
        if (!granted(ctx, p)) ToolResult.fail("E_PERMISSION: 未授予「$label」权限。请到 系统设置 → 应用 → MOLING → 权限 中开启后重试。")
        else null

    private fun contactSave() = object : Tool {
        override val id = "contact.save"
        override val name = "保存联系人"
        override val category = "设备能力"
        override val desc = "把姓名/电话/邮箱写入系统通讯录（应用进程内执行，不依赖 shell）。需要读写通讯录权限。"
        override val params = listOf(
            ToolParam("name", "姓名", required = true),
            ToolParam("phone", "电话", required = false),
            ToolParam("email", "邮箱", required = false)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            val name = p.optStr("name").trim()
            if (name.isBlank()) return@withContext ToolResult.fail("E_BAD_PARAM: 姓名不能为空")
            needPerm(ctx.app, Manifest.permission.WRITE_CONTACTS, "修改通讯录")?.let { return@withContext it }
            val ops = ArrayList<ContentProviderOperation>()
            ops.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build())
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name).build())
            val phone = p.optStr("phone").trim()
            if (phone.isNotBlank()) ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone).build())
            val email = p.optStr("email").trim()
            if (email.isNotBlank()) ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.Email.DATA, email).build())
            try {
                val r = ctx.app.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                ToolResult.ok("已写入通讯录：$name ${phone} ${email}\n记录数=${r.size}")
            } catch (e: Exception) {
                ToolResult.fail("E_CONTACT_WRITE: ${e.message}")
            }
        }
    }

    private fun calendarAdd() = object : Tool {
        override val id = "calendar.add"
        override val name = "新建日程"
        override val category = "设备能力"
        override val desc = "在系统日历里新建事件（进程内 insert）。time 支持毫秒或“2026-11-24 15:00”。默认 1 小时。"
        override val params = listOf(
            ToolParam("title", "标题", required = true),
            ToolParam("start", "开始时间", required = false, placeholder = "毫秒或 yyyy-MM-dd HH:mm"),
            ToolParam("duration_min", "时长（分钟）", ParamType.NUMBER, required = false, placeholder = "60"),
            ToolParam("desc", "备注", ParamType.TEXTAREA, required = false)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            needPerm(ctx.app, Manifest.permission.WRITE_CALENDAR, "修改日历")?.let { return@withContext it }
            val title = p.optStr("title").trim()
            if (title.isBlank()) return@withContext ToolResult.fail("E_BAD_PARAM: 标题不能为空")
            val start = parseTime(p.optStr("start")) ?: System.currentTimeMillis()
            val mins = p.optInt("duration_min", 60).coerceIn(5, 24 * 60)
            val end = start + mins * 60_000L
            val calId = firstCalendarId(ctx.app)
                ?: return@withContext ToolResult.fail("E_NO_CALENDAR: 系统里没有可写日历，请先在日历 App 建一个本地日历")
            val v = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, p.optStr("desc"))
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
            try {
                val uri = ctx.app.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)
                ToolResult.ok("已新建日程「$title」\n时间：${fmt(start)} ~ ${fmt(end)}\n$uri")
            } catch (e: Exception) {
                ToolResult.fail("E_CALENDAR_WRITE: ${e.message}")
            }
        }
    }

    private fun firstCalendarId(ctx: Context): Long? {
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
        return null
    }

    private fun parseTime(s: String): Long? {
        if (s.isBlank()) return null
        s.toLongOrNull()?.let { return it }
        return try {
            val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            f.parse(s)?.time
        } catch (_: Exception) { null }
    }

    private fun fmt(t: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(t))

    private fun phoneNumber() = object : Tool {
        override val id = "info.phone_number"
        override val name = "读取本机号码"
        override val category = "信息获取"
        override val desc = "读取本机手机号（很多运营商 SIM 不写号码，可能返回空，这是正常现象）。"
        override val params = emptyList<ToolParam>()

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            if (!granted(ctx.app, Manifest.permission.READ_PHONE_STATE) &&
                !granted(ctx.app, Manifest.permission.READ_PHONE_NUMBERS)
            ) {
                return@withContext ToolResult.fail("E_PERMISSION: 未授予「读取手机状态 / 本机号码」权限。请到 系统设置 → 应用 → MOLING → 权限 中开启后重试。")
            }
            try {
                val tm = ctx.app.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
                @Suppress("DEPRECATION")
                val num = tm.line1Number
                if (num.isNullOrBlank()) ToolResult.ok("运营商没有把号码写入 SIM，系统读不到（不是权限问题）。")
                else ToolResult.ok("本机号码：$num")
            } catch (e: Exception) {
                ToolResult.fail("E_PHONE_NUMBER: ${e.message}")
            }
        }
    }

    private fun wifiInfo() = object : Tool {
        override val id = "sys.wifi_info"
        override val name = "WiFi 信息"
        override val category = "信息获取"
        override val desc = "读取当前 WiFi 名称、IP、信号强度（Android 10+ 读 SSID 需要定位权限）。"
        override val params = emptyList<ToolParam>()

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            if (!granted(ctx.app, Manifest.permission.ACCESS_WIFI_STATE))
                return@withContext ToolResult.fail("E_PERMISSION: 未授予访问 WiFi 状态权限")
            try {
                val wm = ctx.app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val ci = wm.connectionInfo
                val ssid = ci?.ssid?.replace("\"", "") ?: ""
                val ip = intToIp(ci?.ipAddress ?: 0)
                ToolResult.ok("WiFi: ${if (ssid.isBlank() || ssid == "<unknown ssid>") "未知（需定位权限）" else ssid}\nIP: $ip\n信号: ${ci?.rssi ?: 0} dBm\n开关: ${if (wm.isWifiEnabled) "开" else "关"}")
            } catch (e: Exception) {
                ToolResult.fail("E_WIFI_INFO: ${e.message}")
            }
        }
    }

    private fun intToIp(i: Int): String =
        if (i == 0) "0.0.0.0" else "${i and 0xff}.${i shr 8 and 0xff}.${i shr 16 and 0xff}.${i shr 24 and 0xff}"

    private fun wifiSettings() = object : Tool {
        override val id = "sys.wifi_settings"
        override val name = "打开 WiFi 设置"
        override val category = "系统操作"
        override val desc = "Android 10+ 普通应用不允许直接开关 WiFi，这里合规地打开系统 WiFi 设置页由用户操作（不是假装成功）。"
        override val params = listOf(ToolParam("panel", "面板", ParamType.SELECT, required = false,
            options = listOf("wifi", "internet", "hotspot")))

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.Main) {
            try {
                val action = when (p.optStr("panel", "wifi")) {
                    "internet" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
                    "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
                    else -> Settings.ACTION_WIFI_SETTINGS
                }
                ctx.app.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ToolResult.ok("已打开系统 WiFi 设置页，请用户手动开关。")
            } catch (e: Exception) {
                ToolResult.fail("E_NO_SETTINGS: ${e.message}")
            }
        }
    }

    private fun bluetoothSettings() = object : Tool {
        override val id = "sys.bluetooth_settings"
        override val name = "打开蓝牙设置"
        override val category = "系统操作"
        override val desc = "Android 12+ 普通应用不允许直接开关蓝牙，这里打开系统蓝牙设置页由用户操作。"
        override val params = emptyList<ToolParam>()

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.Main) {
            try {
                ctx.app.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ToolResult.ok("已打开系统蓝牙设置页。读取已配对设备请用 sys.bluetooth_devices。")
            } catch (e: Exception) {
                ToolResult.fail("E_NO_SETTINGS: ${e.message}")
            }
        }
    }

    private fun appInstall() = object : Tool {
        override val id = "app.install"
        override val name = "安装 APK"
        override val category = "系统操作"
        override val desc = "调用系统安装器安装本地 APK（需要用户点确认）。路径必须在应用可读范围内。"
        override val params = listOf(ToolParam("path", "APK 路径", required = true))

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.Main) {
            val f = File(p.optStr("path"))
            if (!f.exists() || !f.isFile) return@withContext ToolResult.fail("E_FILE_NOT_FOUND: ${f.absolutePath}")
            if (!f.name.endsWith(".apk", true)) return@withContext ToolResult.fail("E_BAD_FILE: 不是 .apk 文件")
            try {
                val uri: Uri = FileProvider.getUriForFile(
                    ctx.app, ctx.app.packageName + ".fileprovider", f)
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.app.startActivity(i)
                ToolResult.ok("已调起系统安装器：${f.name}（用户确认后完成安装）")
            } catch (e: Exception) {
                ToolResult.fail("E_INSTALL: ${e.message}（请确认已允许「安装未知应用」）")
            }
        }
    }

    private fun shortcut() = object : Tool {
        override val id = "app.shortcut"
        override val name = "创建桌面快捷方式"
        override val category = "系统操作"
        override val desc = "请求系统固定一个快捷方式到桌面（是否成功取决于桌面是否支持固定）。"
        override val params = listOf(
            ToolParam("label", "名称", required = true),
            ToolParam("activity", "目标页面", required = false, placeholder = "MainActivity / ChatActivity")
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < 26) return@withContext ToolResult.fail("E_UNSUPPORTED: 系统版本过低")
            val label = p.optStr("label").ifBlank { "MOLING" }
            val target = if (p.optStr("activity").equals("ChatActivity", true))
                com.autopilot.app.ChatActivity::class.java else com.autopilot.app.MainActivity::class.java
            try {
                val sm = ctx.app.getSystemService(android.content.pm.ShortcutManager::class.java)
                if (!sm.isRequestPinShortcutSupported)
                    return@withContext ToolResult.fail("E_UNSUPPORTED: 当前桌面不支持应用请求固定快捷方式")
                val info = android.content.pm.ShortcutInfo.Builder(ctx.app, "mod_${System.currentTimeMillis()}")
                    .setShortLabel(label)
                    .setIcon(android.graphics.drawable.Icon.createWithResource(ctx.app, com.autopilot.app.R.mipmap.ic_launcher))
                    .setIntent(Intent(ctx.app, target).setAction(Intent.ACTION_VIEW))
                    .build()
                sm.requestPinShortcut(info, null)
                ToolResult.ok("已请求创建快捷方式「$label」")
            } catch (e: Exception) {
                ToolResult.fail("E_SHORTCUT: ${e.message}")
            }
        }
    }

    private fun steps() = object : Tool {
        override val id = "sys.steps"
        override val name = "读取步数"
        override val category = "设备能力"
        override val desc = "读取计步传感器自开机以来的累计步数（不是历史日报）。需要身体传感器/运动识别权限。"
        override val params = listOf(ToolParam("seconds", "采样秒数", ParamType.NUMBER, required = false, placeholder = "3"))

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            if (!granted(ctx.app, Manifest.permission.ACTIVITY_RECOGNITION) &&
                !granted(ctx.app, Manifest.permission.BODY_SENSORS))
                return@withContext ToolResult.fail("E_PERMISSION: 未授予身体传感器/运动识别权限")
            val sm = ctx.app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
                ?: return@withContext ToolResult.fail("E_NO_SENSOR: 这台设备没有计步传感器")
            var value: Float? = null
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) { if (value == null) value = e.values[0] }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
            val secs = p.optInt("seconds", 3).coerceIn(1, 10)
            try { delay(secs * 1000L) } finally { sm.unregisterListener(l) }
            val v = value
            if (v == null) ToolResult.fail("E_SENSOR_TIMEOUT: ${secs}s 内没有拿到传感器数据")
            else ToolResult.ok("自开机累计步数：${v.toInt()}")
        }
    }

    private fun ringer() = object : Tool {
        override val id = "sys.ringer"
        override val name = "铃声模式"
        override val category = "系统操作"
        override val desc = "切换响铃/震动/静音。normal / vibrate / silent。"
        override val params = listOf(ToolParam("mode", "模式", ParamType.SELECT, required = true,
            options = listOf("normal", "vibrate", "silent")))

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
            try {
                val am = ctx.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val m = when (p.optStr("mode", "normal")) {
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                am.ringerMode = m
                ToolResult.ok("铃声模式已切换：${p.optStr("mode", "normal")}")
            } catch (e: Exception) {
                ToolResult.fail("E_RINGER: ${e.message}")
            }
        }
    }

    private fun alarm() = object : Tool {
        override val id = "sys.alarm"
        override val name = "设置闹钟"
        override val category = "系统操作"
        override val desc = "调用系统闹钟新建闹钟（会打开时钟 App 确认）。"
        override val params = listOf(
            ToolParam("hour", "小时 0-23", ParamType.NUMBER, required = true),
            ToolParam("minute", "分钟 0-59", ParamType.NUMBER, required = true),
            ToolParam("label", "标签", required = false)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.Main) {
            try {
                val h = p.optInt("hour", -1); val m = p.optInt("minute", -1)
                if (h !in 0..23 || m !in 0..59) return@withContext ToolResult.fail("E_BAD_PARAM: 时间不合法")
                val i = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, h)
                    putExtra(AlarmClock.EXTRA_MINUTES, m)
                    putExtra(AlarmClock.EXTRA_MESSAGE, p.optStr("label"))
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.app.startActivity(i)
                ToolResult.ok("已请求设置闹钟 $h:${m.toString().padStart(2, '0')}")
            } catch (e: Exception) {
                ToolResult.fail("E_ALARM: ${e.message}")
            }
        }
    }
}

package com.autopilot.app.tools

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.CountDownTimer
import android.os.PowerManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.autopilot.app.CameraShotActivity
import com.autopilot.app.CameraShotBridge
import com.autopilot.app.CameraShotResult
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DeviceTools {

    fun registerAll() {
        registerCamera()
        registerAudioRecord()
        registerSensors()
        registerAccounts()
        registerBatteryOpt()
        registerDial()
        registerBluetooth()
    }

    private fun registerCamera() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.camera_photo"
            override val name = "摄像头拍照"
            override val category = "设备能力"
            override val desc = "用系统相机在应用进程内拍一张 JPG，返回文件路径。camera=front 为前置自拍，camera=back 为后置。重要：不要用 sys.shell 执行任何相机命令——shell 进程没有相机权限，必须用本工具。"
            override val params: List<ToolParam> = listOf(
                ToolParam("camera", "摄像头", ParamType.SELECT, "back / front", false, listOf("back", "front")),
                ToolParam("long_edge", "照片长边像素", ParamType.NUMBER, "1600", false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val app = ctx.app
                if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    return ToolResult.fail(
                        "「相机」权限未授予。请到 系统设置 → 应用 → MOLING → 权限 → 相机 选择“允许”，然后再让我拍。"
                    )
                }
                val camera = p.optStr("camera", "back").lowercase().let { if (it == "front") "front" else "back" }
                val longEdge = p.optInt("long_edge", 1600).coerceIn(480, 4096)

                val deferred = CompletableDeferred<CameraShotResult>()
                CameraShotBridge.pending = deferred
                try {
                    val intent = Intent(app, CameraShotActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        putExtra(CameraShotActivity.EXTRA_CAMERA, camera)
                        putExtra(CameraShotActivity.EXTRA_LONG_EDGE, longEdge)
                    }
                    app.startActivity(intent)
                } catch (e: Exception) {
                    CameraShotBridge.pending = null
                    return ToolResult.fail("无法启动拍照页：${e.message}（请确认 MOLING 有「显示在其他应用上层」权限，否则后台无法拉起拍照页）")
                }

                val r = withTimeoutOrNull(28_000L) { deferred.await() }
                    ?: CameraShotResult(false, camera = camera, error = "拍照超时（28 秒），请确认相机没有被其它应用占用")
                CameraShotBridge.pending = null
                return if (r.success) {
                    ToolResult.ok(
                        "拍照成功（${if (r.camera == "front") "前置" else "后置"}）。\n文件：${r.path}\n" +
                            "如需展示给用户，可再用 file.info 确认文件大小，或直接把路径告诉用户。",
                        mapOf("photo" to r.path, "camera" to r.camera)
                    )
                } else {
                    ToolResult.fail(r.error.ifBlank { "拍照失败" })
                }
            }
        })
    }

    private fun registerAudioRecord() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.audio_record"
            override val name = "录音"
            override val category = "设备能力"
            override val desc = "用麦克风录制一段 m4a 音频并返回路径。默认 10 秒，可指定 3~120 秒。录音期间请保持 MOLING 在前台，否则 Android 会静音后台麦克风。"
            override val params: List<ToolParam> = listOf(
                ToolParam("seconds", "录制时长（秒）", ParamType.NUMBER, "10", false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val app = ctx.app
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    return ToolResult.fail("「麦克风」权限未授予。请到 系统设置 → 应用 → MOLING → 权限 → 麦克风 选择“允许”。")
                }
                val seconds = p.optInt("seconds", 10).coerceIn(3, 120)
                return withContext(Dispatchers.IO) {
                    val dir = File(app.getExternalFilesDir(null), "audio").apply { mkdirs() }
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val file = File(dir, "REC_$stamp.m4a")
                    var recorder: MediaRecorder? = null
                    try {
                        recorder = MediaRecorder().apply {
                            setAudioSource(MediaRecorder.AudioSource.MIC)
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioSamplingRate(44100)
                            setAudioEncodingBitRate(96000)
                            setOutputFile(file.absolutePath)
                            prepare()
                            start()
                        }
                        delay(seconds * 1000L)
                        recorder.stop()
                        recorder.release()
                        recorder = null
                        if (file.exists() && file.length() > 0) {
                            ToolResult.ok(
                                "录音完成（${seconds} 秒）。\n文件：${file.absolutePath}\n大小：${file.length() / 1024} KB",
                                mapOf("audio" to file.absolutePath)
                            )
                        } else {
                            ToolResult.fail("录音文件为空，可能是麦克风被其它应用占用或被系统静音")
                        }
                    } catch (e: Exception) {
                        runCatching { recorder?.release() }
                        runCatching { file.delete() }
                        ToolResult.fail("录音失败：${e.message}（请保持 MOLING 在前台后重试）")
                    }
                }
            }
        })
    }

    private fun registerSensors() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.sensors"
            override val name = "读取传感器"
            override val category = "设备能力"
            override val desc = "读取光线、加速度、距离、心率、计步等传感器当前值（设备支持哪些就返回哪些）。"
            override val params: List<ToolParam> = emptyList()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val app = ctx.app
                val sm = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                    ?: return ToolResult.fail("本机没有传感器服务")
                val wanted = listOf(
                    Sensor.TYPE_LIGHT to "光线(lux)",
                    Sensor.TYPE_ACCELEROMETER to "加速度(m/s²)",
                    Sensor.TYPE_PROXIMITY to "距离(cm)",
                    Sensor.TYPE_HEART_RATE to "心率(bpm)",
                    Sensor.TYPE_STEP_COUNTER to "计步(自开机)"
                )
                val found = wanted.mapNotNull { (t, label) -> sm.getDefaultSensor(t)?.let { label to it } }
                if (found.isEmpty()) return ToolResult.fail("本机没有可读的常见传感器")

                val values = java.util.concurrent.ConcurrentHashMap<String, String>()
                val latch = java.util.concurrent.CountDownLatch(found.size)
                val listeners = ArrayList<SensorEventListener>()
                for ((label, sensor) in found) {
                    val l = object : SensorEventListener {
                        override fun onSensorChanged(e: SensorEvent) {
                            if (values.putIfAbsent(label, formatSensor(e)) == null) latch.countDown()
                        }
                        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
                    }
                    listeners.add(l)
                    sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
                }
                withContext(Dispatchers.IO) { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
                listeners.forEach { runCatching { sm.unregisterListener(it) } }

                val sb = StringBuilder("传感器读数：")
                for ((label, _) in found) {
                    sb.append('\n').append(label).append("：").append(values[label] ?: "无数据（设备未上报）")
                }
                return ToolResult.ok(sb.toString(), values.toMap())
            }
        })
    }

    private fun formatSensor(e: SensorEvent): String {
        if (e.values.isEmpty()) return "已触发"
        return e.values.joinToString(", ") { String.format(Locale.US, "%.3f", it) }
    }

    private fun registerAccounts() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.accounts"
            override val name = "获取系统账户列表"
            override val category = "设备能力"
            override val desc = "列出手机里已登录的账户（名称与类型）。需要「账户」相关权限，部分系统账户可能因安全策略不可见。"
            override val params: List<ToolParam> = emptyList()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val am = android.accounts.AccountManager.get(ctx.app)
                    val list = am.accounts
                    if (list.isEmpty()) ToolResult.ok("没有可见的系统账户（或系统限制了账户读取）")
                    else ToolResult.ok(
                        "共 ${list.size} 个账户：\n" + list.joinToString("\n") { "• ${it.name}（${it.type}）" }
                    )
                } catch (e: SecurityException) {
                    ToolResult.fail("系统拒绝读取账户：${e.message}（请在系统设置中允许「账户/联系人」相关权限）")
                } catch (e: Exception) {
                    ToolResult.fail("读取账户失败：${e.message}")
                }
            }
        })
    }

    private fun registerBatteryOpt() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.battery_opt"
            override val name = "请求电池优化豁免"
            override val category = "设备能力"
            override val desc = "检查本应用是否已被系统加入「不受电池优化限制」；未加入时会弹出系统授权框，请用户点“允许”，否则后台任务会被杀。"
            override val params: List<ToolParam> = emptyList()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val app = ctx.app
                return try {
                    val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
                    if (pm.isIgnoringBatteryOptimizations(app.packageName)) {
                        ToolResult.ok("已加入电池优化白名单（后台不会被省电策略冻结）")
                    } else {
                        val intent = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:${app.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        app.startActivity(intent)
                        ToolResult.ok("已弹出系统授权框，请用户在弹窗里点「允许」，之后后台任务才不会被杀。")
                    }
                } catch (e: Exception) {
                    ToolResult.fail("无法请求电池优化白名单：${e.message}")
                }
            }
        })
    }

    private fun registerDial() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.dial"
            override val name = "拨打电话"
            override val category = "设备能力"
            override val desc = "拨打指定号码。有「电话」权限时直接呼出，没有权限时退化为打开拨号盘（号码已填好，用户按拨号键）。"
            override val params: List<ToolParam> = listOf(
                ToolParam("number", "电话号码", ParamType.TEXT, "13800138000", true)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val number = p.optStr("number").trim()
                if (number.isBlank()) return ToolResult.fail("缺少 number 参数")
                val uri = Uri.parse("tel:${Uri.encode(number)}")
                return try {
                    if (ctx.app.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                        ctx.app.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        ToolResult.ok("正在拨打 $number")
                    } else {
                        ctx.app.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        ToolResult.ok("已打开拨号盘并填好 $number（未授予直接拨号权限，需要用户按一下拨号键）")
                    }
                } catch (e: Exception) {
                    ToolResult.fail("拨号失败：${e.message}")
                }
            }
        })
    }

    private fun registerBluetooth() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.bluetooth_devices"
            override val name = "获取已配对蓝牙设备"
            override val category = "设备能力"
            override val desc = "列出已配对的蓝牙设备名称与地址。Android 12 起需要「附近的设备」权限，未授予时会明确提示。"
            override val params: List<ToolParam> = emptyList()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val app = ctx.app
                if (Build.VERSION.SDK_INT >= 31 &&
                    app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                ) {
                    return ToolResult.fail("缺少「附近的设备」权限：请到 系统设置 → 应用 → MOLING → 权限 → 附近的设备 选择“允许”。")
                }
                return try {
                    val adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                        ?: BluetoothAdapter.getDefaultAdapter()
                    if (adapter == null) return ToolResult.fail("本机没有蓝牙适配器")
                    if (!adapter.isEnabled) return ToolResult.fail("蓝牙未开启，请先打开蓝牙")
                    val bonded = adapter.bondedDevices
                    if (bonded.isEmpty()) ToolResult.ok("当前没有已配对的蓝牙设备")
                    else ToolResult.ok(
                        "已配对 ${bonded.size} 个设备：\n" +
                            bonded.joinToString("\n") { "• ${it.name}（${it.address}）" }
                    )
                } catch (e: SecurityException) {
                    ToolResult.fail("系统拒绝访问蓝牙：${e.message}")
                } catch (e: Exception) {
                    ToolResult.fail("读取蓝牙设备失败：${e.message}")
                }
            }
        })
    }
}

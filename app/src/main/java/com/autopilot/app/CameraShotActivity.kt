package com.autopilot.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Bundle
import android.util.Size
import android.view.WindowManager
import com.autopilot.app.core.AppLogger
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.io.FileOutputStream

data class CameraShotResult(
    val success: Boolean,
    val path: String = "",
    val camera: String = "",
    val error: String = ""
)

object CameraShotBridge {
    @Volatile var pending: CompletableDeferred<CameraShotResult>? = null
}

class CameraShotActivity : Activity() {

    companion object {
        const val EXTRA_CAMERA = "camera"
        const val EXTRA_LONG_EDGE = "long_edge"
        private const val REQ_CAMERA = 31021
        private const val TIMEOUT_MS = 20_000L
    }

    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var worker: android.os.HandlerThread? = null
    private var handler: android.os.Handler? = null
    private var finished = false
    private var cameraLabel = "back"
    private var cameraId: String? = null
    private var longEdge = 1600

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(0x00000000))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cameraLabel = intent.getStringExtra(EXTRA_CAMERA) ?: "back"
        longEdge = intent.getIntExtra(EXTRA_LONG_EDGE, 1600).coerceIn(480, 4096)

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        openAndShoot()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openAndShoot()
            } else {
                finishWith(CameraShotResult(false, camera = cameraLabel, error = "相机权限被拒绝，请到「设置-应用-MOLING-权限」中手动打开相机权限"))
            }
        }
    }

    private fun openAndShoot() {
        val wl = android.os.HandlerThread("camera-shot").apply { start() }
        worker = wl
        handler = android.os.Handler(wl.looper)
        handler?.postDelayed({
            if (!finished) finishWith(CameraShotResult(false, camera = cameraLabel, error = "拍照超时（20 秒），可能是相机被其它应用占用或系统限制"))
        }, TIMEOUT_MS)

        try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val wantFront = cameraLabel.equals("front", true)
            val targetFacing = if (wantFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            var chosen: String? = null
            for (id in manager.cameraIdList) {
                val ch = manager.getCameraCharacteristics(id)
                if (ch.get(CameraCharacteristics.LENS_FACING) == targetFacing) { chosen = id; break }
            }
            if (chosen == null) {

                chosen = manager.cameraIdList.firstOrNull()
            }
            if (chosen == null) {
                finishWith(CameraShotResult(false, camera = cameraLabel, error = "设备上没有可用摄像头"))
                return
            }
            cameraLabel = if (wantFront) "front" else "back"
            cameraId = chosen
            manager.openCamera(chosen, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createSession(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    runCatching { camera.close() }
                    finishWith(CameraShotResult(false, camera = cameraLabel, error = "相机被其它应用抢占（断开连接）"))
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    runCatching { camera.close() }
                    finishWith(CameraShotResult(false, camera = cameraLabel, error = "打开相机失败，错误码 $error（可能被系统或其它应用占用）"))
                }
            }, handler)
        } catch (e: SecurityException) {
            finishWith(CameraShotResult(false, camera = cameraLabel, error = "系统拒绝了相机访问：${e.message}（请确认系统设置里「相机」权限为允许"))
        } catch (e: Exception) {
            finishWith(CameraShotResult(false, camera = cameraLabel, error = "相机初始化失败：${e.message}"))
        }
    }

    private fun createSession(camera: CameraDevice) {
        try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val ch = cameraId?.let { runCatching { manager.getCameraCharacteristics(it) }.getOrNull() }
            val map = ch?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            val picked = pickSize(sizes, longEdge)
            val ir = ImageReader.newInstance(picked.width, picked.height, ImageFormat.JPEG, 2)
            reader = ir
            ir.setOnImageAvailableListener({ r ->
                val image = r.acquireNextImage()
                try {
                    val buf = image.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    val dir = File(getExternalFilesDir(null), "camera").apply { mkdirs() }
                    val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(file).use { it.write(bytes) }
                    if (file.length() > 0) {
                        finishWith(CameraShotResult(true, path = file.absolutePath, camera = cameraLabel))
                    } else {
                        finishWith(CameraShotResult(false, camera = cameraLabel, error = "照片写入失败（0 字节）"))
                    }
                } catch (e: Exception) {
                    finishWith(CameraShotResult(false, camera = cameraLabel, error = "保存照片失败：${e.message}"))
                } finally {
                    runCatching { image.close() }
                }
            }, handler)

            val surfaces = listOf(ir.surface)
            camera.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        val req = s.device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                            addTarget(ir.surface)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        }
                        s.capture(req.build(), null, handler)
                    } catch (e: Exception) {
                        finishWith(CameraShotResult(false, camera = cameraLabel, error = "发起拍照失败：${e.message}"))
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    finishWith(CameraShotResult(false, camera = cameraLabel, error = "相机会话配置失败（设备不支持该分辨率）"))
                }
            }, handler)
        } catch (e: Exception) {
            finishWith(CameraShotResult(false, camera = cameraLabel, error = "创建拍照会话失败：${e.message}"))
        }
    }

    private fun pickSize(sizes: Array<out Size>, maxEdge: Int): Size {
        val list = sizes.toList()
        if (list.isEmpty()) return Size(1280, 720)
        val ok = list.filter { maxOf(it.width, it.height) <= maxEdge }
        val pool = if (ok.isNotEmpty()) ok else list
        return pool.maxByOrNull { it.width.toLong() * it.height } ?: list[0]
    }

    private fun finishWith(result: CameraShotResult) {
        if (finished) return
        finished = true
        runCatching { session?.close() }
        runCatching { cameraDevice?.close() }
        runCatching { reader?.close() }
        session = null; cameraDevice = null; reader = null
        runCatching { CameraShotBridge.pending?.complete(result) }
        if (!result.success) AppLogger.log("Camera", "拍照失败：${result.error}")
        runCatching { setResult(if (result.success) RESULT_OK else RESULT_CANCELED, Intent().putExtra("path", result.path)) }
        finish()
    }

    override fun onDestroy() {
        if (!finished) {
            finished = true
            runCatching { session?.close() }
            runCatching { cameraDevice?.close() }
            runCatching { reader?.close() }
            runCatching {
                CameraShotBridge.pending?.complete(
                    CameraShotResult(false, camera = cameraLabel, error = "拍照页被关闭，未取得照片")
                )
            }
        }
        runCatching { worker?.quitSafely() }
        worker = null
        super.onDestroy()
    }
}

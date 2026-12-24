package com.autopilot.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.drawable.RoundedBitmapDrawable
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import java.io.File

object Personalize {
    const val HOME_IMAGE = 0
    const val AVATAR = 1

    private const val HOME_PX = 480
    private const val AVATAR_PX = 168

    private fun dir(app: Context): File =
        File(app.filesDir, "personalize").apply { if (!exists()) mkdirs() }

    private fun file(app: Context, which: Int): File {
        val target = File(dir(app), if (which == HOME_IMAGE) "home_image.jpg" else "ai_avatar.jpg")

        if (which == HOME_IMAGE && !target.exists()) {
            val legacy = File(dir(app), "home_eye.jpg")
            if (legacy.exists()) runCatching { legacy.renameTo(target) }
        }
        return target
    }

    private fun isDefault(app: Context, which: Int): Boolean =
        if (which == HOME_IMAGE) Store.isHomeImageDefault() else Store.isAvatarDefault()

    fun isCustomEnabled(app: Context, which: Int): Boolean =
        !isDefault(app, which) && file(app, which).exists()

    fun hasSavedCustom(app: Context, which: Int): Boolean = file(app, which).exists()

    fun importFromUri(app: Context, which: Int, uri: Uri): Boolean {
        return try {
            val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
            if (bytes.isEmpty()) return false
            val target = if (which == HOME_IMAGE) HOME_PX else AVATAR_PX
            val square = decodeSquare(bytes, target) ?: return false
            try {
                file(app, which).outputStream().use { out ->
                    square.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
            } finally {
                square.recycle()
            }
            if (which == HOME_IMAGE) Store.setHomeImageDefault(false) else Store.setAvatarDefault(false)
            true
        } catch (e: Exception) {
            false
        } catch (e: OutOfMemoryError) {
            false
        }
    }

    private fun decodeSquare(bytes: ByteArray, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val side = minOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (side / sample >= target * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val s = minOf(raw.width, raw.height)
        val left = (raw.width - s) / 2
        val top = (raw.height - s) / 2
        val square = try {
            if (left == 0 && top == 0 && raw.width == raw.height) raw
            else Bitmap.createBitmap(raw, left, top, s, s)
        } catch (e: Exception) { raw }
        if (square !== raw) raw.recycle()
        return if (square.width == target && square.height == target) square
        else Bitmap.createScaledBitmap(square, target, target, true).also { if (it !== square) square.recycle() }
    }

    private fun circular(app: Context, bmp: Bitmap?): RoundedBitmapDrawable? {
        bmp ?: return null
        return try {
            RoundedBitmapDrawableFactory.create(app.resources, bmp).apply { isCircular = true }
        } catch (e: Exception) { null }
    }

    fun circleDrawable(app: Context, which: Int): RoundedBitmapDrawable? {
        if (!isCustomEnabled(app, which)) return null
        val bmp = try { BitmapFactory.decodeFile(file(app, which).absolutePath) } catch (e: Exception) { null }
        return circular(app, bmp)
    }

    fun savedCircleDrawable(app: Context, which: Int): RoundedBitmapDrawable? {
        if (!file(app, which).exists()) return null
        val bmp = try { BitmapFactory.decodeFile(file(app, which).absolutePath) } catch (e: Exception) { null }
        return circular(app, bmp)
    }

    fun clearCustom(app: Context, which: Int) {
        try { file(app, which).delete() } catch (_: Exception) {}
        if (which == HOME_IMAGE) Store.setHomeImageDefault(true) else Store.setAvatarDefault(true)
    }
}

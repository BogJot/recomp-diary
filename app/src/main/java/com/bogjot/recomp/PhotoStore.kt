package com.bogjot.recomp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Keeps the current food photo, shrunk to a sensible size and turned upright. */
object PhotoStore {
    private const val MAX_SIDE = 1280
    private const val PREVIEW_SIDE = 480

    private fun dir(context: Context): File = File(context.cacheDir, "photos").apply { mkdirs() }

    /** Where the camera app writes a new photo. */
    fun captureFile(context: Context): File = File(dir(context), "capture.jpg")

    /** The prepared photo that is analysed or shared. */
    fun currentFile(context: Context): File = File(dir(context), "current.jpg")

    fun hasCurrent(context: Context): Boolean = currentFile(context).let { it.exists() && it.length() > 0 }

    /** Prepares the photo at [uri] and returns a small preview as a data URL, or null if it can't be read. */
    fun prepare(context: Context, uri: Uri): String? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rotation = try {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        } catch (_: Exception) {
            0
        }

        var photo = scaleDown(decoded, MAX_SIDE)
        if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            photo = Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, matrix, true)
        }
        FileOutputStream(currentFile(context)).use { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }

        val preview = scaleDown(photo, PREVIEW_SIDE)
        val bytes = ByteArrayOutputStream().use {
            preview.compress(Bitmap.CompressFormat.JPEG, 70, it)
            it.toByteArray()
        }
        return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / largest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
            (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
            true
        )
    }
}

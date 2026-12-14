package com.masrofi.app.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File

object Files {
    fun receiptsDir(ctx: Context) = File(ctx.filesDir, "receipts").apply { mkdirs() }
    fun receipt(ctx: Context, name: String) = File(receiptsDir(ctx), name)
    fun exportsDir(ctx: Context) = File(ctx.cacheDir, "exports").apply { mkdirs() }

    fun uriFor(ctx: Context, file: File): Uri =
        FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)

    fun newReceiptFile(ctx: Context): File = File(receiptsDir(ctx), "r_${System.currentTimeMillis()}.jpg")

    /** Copy a picked image into private storage, downscaled to save space. Returns the file name. */
    fun importImage(ctx: Context, src: Uri): String? = runCatching {
        val target = newReceiptFile(ctx)
        ctx.contentResolver.openInputStream(src)?.use { input -> target.outputStream().use { input.copyTo(it) } }
        compress(target)
        target.name
    }.getOrNull()

    /** Downscale a photo to at most 1600px and re-encode as JPEG, respecting EXIF rotation. */
    fun compress(file: File) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0) return
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 1600 || bounds.outHeight / (sample * 2) >= 1600) sample *= 2
            var bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
            val rotation = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (rotation != 0f) {
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation) }, true)
            }
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        }
    }

    fun loadBitmap(file: File, maxSize: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSize || bounds.outHeight / (sample * 2) >= maxSize) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    fun share(ctx: Context, file: File, mime: String, title: String) {
        val uri = uriFor(ctx, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

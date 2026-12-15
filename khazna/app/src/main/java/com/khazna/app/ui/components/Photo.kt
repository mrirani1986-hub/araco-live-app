package com.khazna.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.khazna.app.ui.tr
import java.io.File
import java.io.FileOutputStream

/** Photos are kept under filesDir/photos and referenced by a path relative to filesDir (portable across restores). */
object Photos {
    fun dir(c: Context) = File(c.filesDir, "photos").apply { mkdirs() }
    fun file(c: Context, rel: String) = File(c.filesDir, rel)
    fun authority(c: Context) = "${c.packageName}.files"
    fun uri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, authority(c), f)

    /** Decodes [src] (any size), scales to max 1600 px and saves as JPEG. Returns the relative path. */
    fun import(c: Context, open: () -> java.io.InputStream?): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
        val bmp = open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val name = "IMG_${System.currentTimeMillis()}.jpg"
        FileOutputStream(File(dir(c), name)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        return "photos/$name"
    }

    fun thumbnail(c: Context, rel: String, max: Int = 400): Bitmap? {
        val f = file(c, rel)
        if (!f.exists()) return null
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        var s = 1
        while (b.outWidth / s > max * 2) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }
}

@Composable
fun PhotoField(path: String?, onPath: (String?) -> Unit, label: String) {
    val ctx = LocalContext.current
    var pendingCamera by remember { mutableStateOf<File?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingCamera
        if (ok && f != null && f.length() > 0) onPath(Photos.import(ctx) { f.inputStream() })
        f?.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPath(Photos.import(ctx) { ctx.contentResolver.openInputStream(uri) })
    }
    Column {
        if (path != null) {
            val bmp = remember(path) { Photos.thumbnail(ctx, path) }
            Box {
                if (bmp != null) Image(bmp.asImageBitmap(), label, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)))
                FilledTonalIconButton(onClick = { onPath(null) }, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    Icon(Icons.Filled.Close, tr("إزالة الصورة", "Remove photo"))
                }
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val tmp = File(ctx.cacheDir, "camera").apply { mkdirs() }.let { File(it, "cap_${System.currentTimeMillis()}.jpg") }
                pendingCamera = tmp
                camera.launch(Photos.uri(ctx, tmp))
            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(Icons.Filled.PhotoCamera, null); Spacer(Modifier.width(6.dp)); Text(label)
            }
            OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(Icons.Filled.PhotoLibrary, null); Spacer(Modifier.width(6.dp)); Text(tr("من المعرض", "Gallery"))
            }
        }
    }
}

package com.pisces312.piscesplayer.presentation.gameshare

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val GAME_SHARE_DOWNLOAD_URL = "https://github.com/pisces312/PiscesPlayer/releases/latest"
private const val PNG_TYPE = "image/png"
private const val SHARE_CACHE_MAX_AGE_MS = 24 * 60 * 60 * 1000L

internal suspend fun saveGameResultImage(context: Context, bitmap: Bitmap) = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "PiscesPlayer-score-${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, PNG_TYPE)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PiscesPlayer")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: throw IOException("Unable to create gallery image")
    try {
        val stream = resolver.openOutputStream(uri) ?: throw IOException("Unable to open gallery image")
        stream.use { bitmap.writePng(it) }
        val published = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        if (resolver.update(uri, published, null, null) != 1) {
            throw IOException("Unable to publish gallery image")
        }
    } catch (error: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
}

internal suspend fun cacheGameResultImage(context: Context, bitmap: Bitmap): Uri = withContext(Dispatchers.IO) {
    val directory = File(context.cacheDir, "game-score-share").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
    directory.listFiles()?.forEach { file ->
        if (file.isFile && file.lastModified() < cutoff) file.delete()
    }
    val file = File.createTempFile("PiscesPlayer-score-", ".png", directory)
    try {
        file.outputStream().use { bitmap.writePng(it) }
        FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}

internal fun gameResultShareIntent(uri: Uri): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).apply {
        type = PNG_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    },
    null,
)

private fun Bitmap.writePng(stream: OutputStream) {
    if (!compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException("Unable to encode PNG")
}

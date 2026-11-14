package com.pisces312.piscesplayer.data.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A photo ready to be shown, covered and analysed. */
data class PreparedPhoto(
        /** The compressed copy in the cache; also the playlist cover source. */
        val file: File,
        val width: Int,
        val height: Int,
        val byteCount: Long,
        val palette: PhotoPalette,
        val exif: PhotoExif
)

/** Exactly what goes on the wire for the vision request. */
data class UploadPayload(
        val mimeType: String,
        val base64: String,
        val byteCount: Long,
        /** False when the original was too large and had to be re-encoded at 2048 px. */
        val isOriginal: Boolean,
        val width: Int,
        val height: Int
) {
    val dataUrl: String
        get() = "data:$mimeType;base64,$base64"

    /** Short, log-safe description; never contains image bytes. */
    val logLabel: String
        get() = "$mimeType, ${width}x$height, ${byteCount / 1024}KB"
}

/**
 * Turns a picked photo into (a) a display / cover copy and (b) the bytes sent to the model.
 *
 * Two deliberate properties:
 *
 * - rotation from EXIF is baked into the pixels, so neither the screen nor the model sees a
 *   sideways photo;
 * - the re-encoded file keeps the capture time and GPS instead of being stripped, which is what
 *   the product decided: the place is already part of the recommendation context.
 */
@Singleton
class PhotoImagePreparer
@Inject
constructor(
        @ApplicationContext private val context: Context,
        private val metadataReader: PhotoMetadataReader
) {

    private val cacheDir: File
        get() = File(context.cacheDir, CACHE_DIR_NAME)

    /** Decodes, rotates, downscales to [PREVIEW_MAX_EDGE] and extracts the palette. */
    suspend fun prepare(uri: Uri): PreparedPhoto? =
            withContext(Dispatchers.IO) {
                pruneOldFiles()
                val exif = metadataReader.read(uri)
                val bitmap = decodeOriented(uri, exif.orientation, PREVIEW_MAX_EDGE) ?: return@withContext null
                val palette = extractPalette(bitmap)
                val target = File(cacheDir.apply { mkdirs() }, "prepared_${System.currentTimeMillis()}.jpg")
                val written =
                        runCatching {
                            FileOutputStream(target).use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, PREVIEW_QUALITY, out)
                            }
                            writeExif(target, exif)
                            target.length()
                        }
                                .getOrNull()
                val width = bitmap.width
                val height = bitmap.height
                bitmap.recycle()
                if (written == null || written == 0L) return@withContext null
                PreparedPhoto(target, width, height, written, palette, exif)
            }

    /**
     * Builds the request payload.
     *
     * [sendOriginal] is the user's explicit choice: it ships the untouched file (keeping every
     * byte, including metadata), except when that file is too large to base64 in one request — the
     * fallback stays a re-encode, and [UploadPayload.isOriginal] tells the UI to say so.
     */
    suspend fun uploadPayload(
            uri: Uri,
            prepared: PreparedPhoto,
            sendOriginal: Boolean
    ): UploadPayload? =
            withContext(Dispatchers.IO) {
                if (!sendOriginal) {
                    val bytes = runCatching { prepared.file.readBytes() }.getOrNull()
                            ?: return@withContext null
                    return@withContext UploadPayload(
                            mimeType = "image/jpeg",
                            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                            byteCount = bytes.size.toLong(),
                            isOriginal = false,
                            width = prepared.width,
                            height = prepared.height
                    )
                }

                val original = runCatching {
                            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        }
                        .getOrNull()
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                if (original != null && original.size <= MAX_ORIGINAL_BYTES) {
                    return@withContext UploadPayload(
                            mimeType = mime,
                            base64 = Base64.encodeToString(original, Base64.NO_WRAP),
                            byteCount = original.size.toLong(),
                            isOriginal = true,
                            width = prepared.width,
                            height = prepared.height
                    )
                }

                // Too large for a single base64 body: keep more detail than the preview copy, but
                // stay inside a sane request size.
                val large = decodeOriented(uri, prepared.exif.orientation, ORIGINAL_MAX_EDGE)
                        ?: return@withContext null
                val target = File(cacheDir.apply { mkdirs() }, "upload_${System.currentTimeMillis()}.jpg")
                val bytes =
                        runCatching {
                                    FileOutputStream(target).use { out ->
                                        large.compress(Bitmap.CompressFormat.JPEG, ORIGINAL_QUALITY, out)
                                    }
                                    writeExif(target, prepared.exif)
                                    target.readBytes()
                                }
                                .getOrNull()
                val width = large.width
                val height = large.height
                large.recycle()
                bytes?.let {
                    UploadPayload(
                            mimeType = "image/jpeg",
                            base64 = Base64.encodeToString(it, Base64.NO_WRAP),
                            byteCount = it.size.toLong(),
                            isOriginal = false,
                            width = width,
                            height = height
                    )
                }
            }

    /** Keeps the cache bounded; runs before writing a new file, so the app never grows forever. */
    private fun pruneOldFiles() {
        val cutoff = System.currentTimeMillis() - CACHE_TTL_MILLIS
        runCatching {
            cacheDir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) file.delete()
            }
        }
    }

    private fun decodeOriented(uri: Uri, orientation: Int, maxEdge: Int): Bitmap? {
        val decoded = decodeSampled(uri, maxEdge) ?: return null
        val matrix = orientationMatrix(orientation)
        val rotated = if (matrix == null) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()

        val longest = max(rotated.width, rotated.height)
        if (longest <= maxEdge) return rotated
        val scale = maxEdge.toFloat() / longest
        val scaled =
                Bitmap.createScaledBitmap(
                        rotated,
                        (rotated.width * scale).toInt().coerceAtLeast(1),
                        (rotated.height * scale).toInt().coerceAtLeast(1),
                        true
                )
        if (scaled !== rotated) rotated.recycle()
        return scaled
    }

    /** Decodes at roughly [maxEdge] instead of full resolution: a 48 MP photo must not be decoded. */
    private fun decodeSampled(uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching {
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                }
                .getOrNull()
    }

    private fun orientationMatrix(orientation: Int): Matrix? =
            when (orientation) {
                2 -> Matrix().apply { setScale(-1f, 1f) }
                3 -> Matrix().apply { setRotate(180f) }
                4 -> Matrix().apply { setScale(1f, -1f) }
                5 -> Matrix().apply { setRotate(90f); postScale(-1f, 1f) }
                6 -> Matrix().apply { setRotate(90f) }
                7 -> Matrix().apply { setRotate(-90f); postScale(-1f, 1f) }
                8 -> Matrix().apply { setRotate(-90f) }
                else -> null
            }

    private fun extractPalette(bitmap: Bitmap): PhotoPalette {
        val palette = runCatching { Palette.from(bitmap).maximumColorCount(24).generate() }.getOrNull()
        val swatch =
                palette?.vibrantSwatch
                        ?: palette?.dominantSwatch
                        ?: palette?.mutedSwatch
        val argb = swatch?.rgb ?: Color.DKGRAY
        val hsl = FloatArray(3)
        // androidx's helper, not android.graphics.Color: the framework only exposes HSV.
        ColorUtils.colorToHSL(argb, hsl)
        return PhotoPalette.fromHsl(argb, hsl[0], hsl[1], hsl[2])
    }

    private fun writeExif(target: File, source: PhotoExif) {
        runCatching {
            val exif = ExifInterface(target.absolutePath)
            // Pixels are already upright; leaving the original tag would rotate them twice.
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            source.attributes.forEach { (tag, value) -> exif.setAttribute(tag, value) }
            exif.saveAttributes()
        }
    }

    private companion object {
        const val CACHE_DIR_NAME = "photo_radio"
        const val PREVIEW_MAX_EDGE = 768
        const val PREVIEW_QUALITY = 80
        const val ORIGINAL_MAX_EDGE = 2048
        const val ORIGINAL_QUALITY = 90

        /** Room for one base64 body on a phone connection; above this the file is re-encoded. */
        const val MAX_ORIGINAL_BYTES = 6L * 1024 * 1024

        const val CACHE_TTL_MILLIS = 24L * 60 * 60 * 1000
    }
}

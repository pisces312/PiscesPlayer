package com.pisces312.piscesplayer.data.photo

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads capture time, orientation and GPS from a picked photo.
 *
 * Only the system Photo Picker / camera output is ever read here, so an `InputStream` is enough:
 * no file path, no storage permission, no copy of the original.
 */
@Singleton
class PhotoMetadataReader
@Inject
constructor(@ApplicationContext private val context: Context) {

    /** Never throws: a photo without EXIF yields the defaults, which the screen already handles. */
    suspend fun read(uri: Uri): PhotoExif =
            withContext(Dispatchers.IO) {
                runCatching {
                            context.contentResolver.openInputStream(uri)?.use { stream ->
                                val exif = ExifInterface(stream)
                                PhotoExif(
                                        capturedAtMillis = captureTime(exif),
                                        latitude = exif.latLong?.getOrNull(0)?.toDouble(),
                                        longitude = exif.latLong?.getOrNull(1)?.toDouble(),
                                        orientation =
                                                exif.getAttributeInt(
                                                        ExifInterface.TAG_ORIENTATION,
                                                        PhotoExif.ORIENTATION_NORMAL
                                                ),
                                        attributes = copyableAttributes(exif)
                                )
                            }
                        }
                        .getOrNull() ?: PhotoExif()
            }

    private fun captureTime(exif: ExifInterface): Long? {
        val raw =
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                        ?: return null
        return runCatching {
                    LocalDateTime.parse(raw.trim(), EXIF_DATE_FORMAT)
                            .atZone(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli()
                }
                .getOrNull()
    }

    /** The attributes worth carrying over to the re-encoded upload. */
    private fun copyableAttributes(exif: ExifInterface): Map<String, String> =
            COPIED_TAGS.mapNotNull { tag ->
                exif.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { tag to it }
            }
                    .toMap()

    private companion object {
        /** EXIF stores local time with no zone: `2025:11:14 18:32:07`. */
        val EXIF_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

        /**
         * Capture facts, not identifiers.
         *
         * Deliberately absent: `TAG_BODY_SERIAL_NUMBER`, `TAG_LENS_SERIAL_NUMBER` and the maker
         * notes — a build that copies hardware serials into a file it then uploads would be worse
         * than one that drops them.
         */
        val COPIED_TAGS =
                listOf(
                        ExifInterface.TAG_DATETIME_ORIGINAL,
                        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                        ExifInterface.TAG_MAKE,
                        ExifInterface.TAG_MODEL,
                        ExifInterface.TAG_LENS_MODEL,
                        ExifInterface.TAG_F_NUMBER,
                        ExifInterface.TAG_EXPOSURE_TIME,
                        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                        ExifInterface.TAG_FOCAL_LENGTH,
                        ExifInterface.TAG_GPS_LATITUDE,
                        ExifInterface.TAG_GPS_LATITUDE_REF,
                        ExifInterface.TAG_GPS_LONGITUDE,
                        ExifInterface.TAG_GPS_LONGITUDE_REF,
                        ExifInterface.TAG_GPS_ALTITUDE,
                        ExifInterface.TAG_GPS_ALTITUDE_REF,
                        ExifInterface.TAG_GPS_TIMESTAMP,
                        ExifInterface.TAG_GPS_DATESTAMP
                )
    }
}

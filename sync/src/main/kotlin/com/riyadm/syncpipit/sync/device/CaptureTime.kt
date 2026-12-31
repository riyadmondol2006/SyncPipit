package com.riyadm.syncpipit.sync.device

import androidx.exifinterface.media.ExifInterface
import java.io.InputStream
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object CaptureTime {
    private val format = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)

    /**
     * When a photo was taken, or null. The camera's wall clock is read in [zone] and its UTC offset ignored on purpose:
     * a photo taken on 1 May in Tokyo belongs into the folder for 1 May wherever it is synced from.
     */
    fun read(input: InputStream, zone: ZoneId): Long? {
        val exif = ExifInterface(input)
        return parse(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED), zone)
    }

    fun parse(text: String?, zone: ZoneId): Long? = try {
        text?.trim()?.take(19)?.let { LocalDateTime.parse(it, format).atZone(zone).toInstant().toEpochMilli() }?.takeIf { it > 0 }
    } catch (_: DateTimeException) {
        null // cameras without a set clock write zeros or blanks
    }
}

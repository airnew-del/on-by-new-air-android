package com.example.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Size
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale

object MediaGalleryHelper {

    private const val THUMB_SIZE_PX = 160
    private const val THUMB_JPEG_QUALITY = 65
    private const val MAX_MEDIA_BASE64_BYTES = 20L * 1024L * 1024L
    private const val MAX_SHARE_BASE64_BYTES = 15L * 1024L * 1024L

    fun requiredMediaPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun hasMediaPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasImages = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES,
            ) == PackageManager.PERMISSION_GRANTED
            val hasVideo = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO,
            ) == PackageManager.PERMISSION_GRANTED
            hasImages || hasVideo
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private data class RawMediaItem(
        val id: Long,
        val uri: Uri,
        val type: String,
        val name: String,
        val dateAdded: Long,
        val durationMs: Long,
    )

    fun queryDeviceMediaJson(context: Context, limit: Int, offset: Int): String {
        val safeLimit = limit.coerceIn(1, 60)
        val safeOffset = offset.coerceAtLeast(0)
        val fetchWindow = safeOffset + safeLimit

        val items = mutableListOf<RawMediaItem>()
        items += queryImages(context, fetchWindow)
        items += queryVideos(context, fetchWindow)

        val paged = items
            .sortedByDescending { it.dateAdded }
            .drop(safeOffset)
            .take(safeLimit)

        val array = JSONArray()
        paged.forEach { item ->
            val thumbnailDataUrl = loadThumbnailDataUrl(context, item)
            val obj = JSONObject().apply {
                put("id", item.id.toString())
                put("uri", item.uri.toString())
                put("type", item.type)
                put("thumbnail", thumbnailDataUrl)
                put("duration", if (item.type == "video") formatDuration(item.durationMs) else "")
                put("durationMs", item.durationMs)
                put("name", item.name)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun queryImages(context: Context, maxRows: Int): List<RawMediaItem> {
        val result = mutableListOf<RawMediaItem>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
        )
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                while (cursor.moveToNext() && result.size < maxRows) {
                    val id = cursor.getLong(idCol)
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else "image_$id.jpg"
                    val dateAdded = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    result += RawMediaItem(
                        id = id,
                        uri = uri,
                        type = "image",
                        name = name.ifBlank { "image_$id.jpg" },
                        dateAdded = dateAdded,
                        durationMs = 0L,
                    )
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        return result
    }

    private fun queryVideos(context: Context, maxRows: Int): List<RawMediaItem> {
        val result = mutableListOf<RawMediaItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION,
        )
        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                while (cursor.moveToNext() && result.size < maxRows) {
                    val id = cursor.getLong(idCol)
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else "video_$id.mp4"
                    val dateAdded = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
                    val durationMs = if (durCol >= 0) cursor.getLong(durCol).coerceAtLeast(0L) else 0L
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    result += RawMediaItem(
                        id = id,
                        uri = uri,
                        type = "video",
                        name = name.ifBlank { "video_$id.mp4" },
                        dateAdded = dateAdded,
                        durationMs = durationMs,
                    )
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        return result
    }

    private fun loadThumbnailDataUrl(context: Context, item: RawMediaItem): String {
        var rawBitmap: Bitmap? = null
        try {
            rawBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(
                    item.uri,
                    Size(THUMB_SIZE_PX, THUMB_SIZE_PX),
                    null,
                )
            } else {
                @Suppress("DEPRECATION")
                if (item.type == "video") {
                    MediaStore.Video.Thumbnails.getThumbnail(
                        context.contentResolver,
                        item.id,
                        MediaStore.Video.Thumbnails.MINI_KIND,
                        null,
                    )
                } else {
                    MediaStore.Images.Thumbnails.getThumbnail(
                        context.contentResolver,
                        item.id,
                        MediaStore.Images.Thumbnails.MINI_KIND,
                        null,
                    )
                }
            }
        } catch (_: Throwable) {
            rawBitmap = null
        }

        if (rawBitmap == null && item.type == "image") {
            rawBitmap = decodeSampledBitmap(context, item.uri, THUMB_SIZE_PX)
        }

        val bitmap = rawBitmap ?: return ""
        return try {
            val scaled = cropAndScaleSquare(bitmap, THUMB_SIZE_PX)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, baos)
            val encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            "data:image/jpeg;base64,$encoded"
        } catch (_: Throwable) {
            try {
                bitmap.recycle()
            } catch (_: Throwable) {
            }
            ""
        }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, targetPx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val minDim = minOf(opts.outWidth, opts.outHeight)
            var sample = 1
            while (minDim / (sample * 2) >= targetPx) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun cropAndScaleSquare(source: Bitmap, targetPx: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val side = minOf(w, h)
        val x = (w - side) / 2
        val y = (h - side) / 2
        val cropped = if (w != h) Bitmap.createBitmap(source, x, y, side, side) else source
        val scaled = if (side != targetPx) {
            Bitmap.createScaledBitmap(cropped, targetPx, targetPx, true)
        } else {
            cropped
        }
        if (cropped !== source && cropped !== scaled) {
            cropped.recycle()
        }
        return scaled
    }

    fun readUriAsDataUrl(context: Context, uriString: String): String {
        val clean = uriString.trim()
        if (clean.isEmpty()) return ""
        return try {
            val uri = Uri.parse(clean)
            val mime = context.contentResolver.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
            val bytes = readStreamWithLimit(context, uri, MAX_MEDIA_BASE64_BYTES) ?: return ""
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:$mime;base64,$encoded"
        } catch (e: Throwable) {
            e.printStackTrace()
            ""
        }
    }

    fun buildSharedFileJson(
        context: Context,
        uri: Uri,
        fallbackMime: String,
    ): JSONObject {
        val resolver = context.contentResolver
        val resolvedMime = resolver.getType(uri).orEmpty().ifBlank { fallbackMime }.ifBlank { "application/octet-stream" }
        var displayName = ""
        var reportedSize = -1L

        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = c.getString(nameIdx).orEmpty()
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) reportedSize = c.getLong(sizeIdx)
                }
            }
        } catch (_: Throwable) {
        }

        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
                ?: "shared_${System.currentTimeMillis()}"
        }

        val bytes = if (reportedSize > MAX_SHARE_BASE64_BYTES) {
            null
        } else {
            readStreamWithLimit(context, uri, MAX_SHARE_BASE64_BYTES)
        }

        return JSONObject().apply {
            put("uri", uri.toString())
            put("name", displayName)
            put("mimeType", resolvedMime)
            put("size", bytes?.size?.toLong() ?: reportedSize.coerceAtLeast(0L))
            if (bytes != null) {
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                put("base64", b64)
                put("dataUrl", "data:$resolvedMime;base64,$b64")
                put("tooLarge", false)
            } else {
                put("base64", "")
                put("dataUrl", "")
                put("tooLarge", true)
            }
        }
    }

    private fun readStreamWithLimit(context: Context, uri: Uri, maxBytes: Long): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", min, sec)
    }
}

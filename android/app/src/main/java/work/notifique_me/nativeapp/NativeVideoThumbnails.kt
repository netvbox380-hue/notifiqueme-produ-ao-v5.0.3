package work.notifique_me.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.NativeMediaClient
import work.notifique_me.nativeapp.api.NativeMediaPlayback
import work.notifique_me.nativeapp.auth.KeystoreSessionStore
import work.notifique_me.nativeapp.auth.NativeAuthApi
import work.notifique_me.nativeapp.auth.NativeSessionManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

internal data class VideoThumbnailResult(
    val bitmap: Bitmap,
    val jpegBytes: ByteArray,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
)

internal data class CachedVideoPreview(
    val bitmap: Bitmap,
    val durationMs: Long?,
)

internal object NativeVideoThumbnails {
    fun formatDuration(durationMs: Long?): String? {
        val ms = durationMs?.takeIf { it > 0L } ?: return null
        val totalSeconds = (ms + 500L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun extractFromLocalUri(context: Context, uri: Uri, maxEdge: Int = 512): VideoThumbnailResult? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            extractFromRetriever(retriever, maxEdge)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun extractFromBytes(
        context: Context,
        bytes: ByteArray,
        mimeType: String,
        maxEdge: Int = 512,
    ): VideoThumbnailResult? {
        if (bytes.isEmpty()) return null
        val ext = when (mimeType.lowercase(Locale.US)) {
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            else -> "mp4"
        }
        val tempFile = runCatching {
            File.createTempFile("nm-vid-thumb-", ".$ext", context.cacheDir)
        }.getOrNull() ?: return null
        return try {
            tempFile.writeBytes(bytes)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(tempFile.absolutePath)
                extractFromRetriever(retriever, maxEdge)
            } finally {
                runCatching { retriever.release() }
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    fun extractFromProtectedPlayback(
        playback: NativeMediaPlayback,
        maxEdge: Int = 512,
    ): VideoThumbnailResult? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(playback.url, playback.headers)
            extractFromRetriever(retriever, maxEdge)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractFromRetriever(
        retriever: MediaMetadataRetriever,
        maxEdge: Int,
    ): VideoThumbnailResult? {
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
        val targetUs = when {
            durationMs == null -> 500_000L
            durationMs <= 1_000L -> (durationMs * 250L).coerceAtLeast(0L)
            else -> minOf(1_000_000L, durationMs * 250L)
        }
        val rawFrame = retrieveFrame(retriever, targetUs, maxEdge)
            ?: retrieveFrame(retriever, 0L, maxEdge)
            ?: runCatching { retriever.frameAtTime }.getOrNull()
            ?: return null

        val scaled = scaleDownIfNeeded(rawFrame, maxEdge)
        if (scaled !== rawFrame) rawFrame.recycle()

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val jpegBytes = out.toByteArray()
        if (jpegBytes.isEmpty()) {
            scaled.recycle()
            return null
        }
        return VideoThumbnailResult(
            bitmap = scaled,
            jpegBytes = jpegBytes,
            durationMs = durationMs,
            width = scaled.width,
            height = scaled.height,
        )
    }

    private fun retrieveFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        maxEdge: Int,
    ): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                maxEdge,
                maxEdge,
            )
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    }.getOrNull()

    private fun scaleDownIfNeeded(source: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxEdge || longest <= 0) return source
        val scale = maxEdge.toFloat() / longest.toFloat()
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    fun decodeSampledImage(bytes: ByteArray, maxEdge: Int = 640): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge * 2) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        val oriented = applyJpegOrientationIfPresent(decoded, bytes)
        val scaled = scaleDownIfNeeded(oriented, maxEdge)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    /** Lightweight JPEG EXIF orientation parser without extra dependencies. */
    private fun applyJpegOrientationIfPresent(bitmap: Bitmap, bytes: ByteArray): Bitmap {
        val orientation = readJpegExifOrientation(bytes)
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f)
            3 -> matrix.setRotate(180f)
            4 -> { matrix.setRotate(180f); matrix.postScale(-1f, 1f) }
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }.getOrDefault(bitmap)
    }

    internal fun readJpegExifOrientation(bytes: ByteArray): Int {
        if (bytes.size < 12 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return 1
        var offset = 2
        while (offset + 4 <= bytes.size) {
            if (bytes[offset] != 0xFF.toByte()) break
            val marker = bytes[offset + 1].toInt() and 0xFF
            offset += 2
            if (marker == 0xD9 || marker == 0xDA) break
            if (offset + 2 > bytes.size) break
            val length = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            if (length < 2 || offset + length > bytes.size) break
            if (marker == 0xE1 && length >= 14) {
                val exifStart = offset + 2
                if (bytes[exifStart] == 'E'.code.toByte() &&
                    bytes[exifStart + 1] == 'x'.code.toByte() &&
                    bytes[exifStart + 2] == 'i'.code.toByte() &&
                    bytes[exifStart + 3] == 'f'.code.toByte() &&
                    bytes[exifStart + 4] == 0.toByte() &&
                    bytes[exifStart + 5] == 0.toByte()
                ) {
                    val tiff = exifStart + 6
                    if (tiff + 8 <= offset + length) {
                        val littleEndian = bytes[tiff] == 'I'.code.toByte() && bytes[tiff + 1] == 'I'.code.toByte()
                        val bigEndian = bytes[tiff] == 'M'.code.toByte() && bytes[tiff + 1] == 'M'.code.toByte()
                        if (littleEndian || bigEndian) {
                            fun u16(pos: Int): Int = if (littleEndian) {
                                (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
                            } else {
                                ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                            }
                            fun u32(pos: Int): Int = if (littleEndian) {
                                (bytes[pos].toInt() and 0xFF) or
                                    ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                                    ((bytes[pos + 2].toInt() and 0xFF) shl 16) or
                                    ((bytes[pos + 3].toInt() and 0xFF) shl 24)
                            } else {
                                ((bytes[pos].toInt() and 0xFF) shl 24) or
                                    ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                                    ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                                    (bytes[pos + 3].toInt() and 0xFF)
                            }
                            val ifdOffset = u32(tiff + 4)
                            val ifd = tiff + ifdOffset
                            if (ifdOffset >= 8 && ifd + 2 <= offset + length) {
                                val entries = u16(ifd)
                                for (i in 0 until entries) {
                                    val entry = ifd + 2 + i * 12
                                    if (entry + 12 > offset + length) break
                                    if (u16(entry) == 0x0112) {
                                        return u16(entry + 8)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            offset += length
        }
        return 1
    }
}

/**
 * In-memory, session-scoped authenticated preview cache for received/sent images and video frames.
 * Strictly wiped on logout and account switches to guarantee zero cross-user media leakage.
 */
internal object NativeAuthenticatedMediaCache {
    private const val MAX_ENTRIES = 28
    private val imageCache = LruCache<String, Bitmap>(MAX_ENTRIES)
    private val videoCache = LruCache<String, CachedVideoPreview>(MAX_ENTRIES)
    private val epoch = java.util.concurrent.atomic.AtomicLong(0L)

    fun clear() {
        synchronized(this) {
            epoch.incrementAndGet()
            imageCache.evictAll()
            videoCache.evictAll()
        }
    }

    internal fun currentEpoch(): Long = epoch.get()

    fun cachedImageThumbnail(fileKey: String): Bitmap? = synchronized(this) {
        imageCache.get(fileKey)?.takeUnless { it.isRecycled }
    }

    fun cachedVideoThumbnail(fileKey: String): CachedVideoPreview? = synchronized(this) {
        videoCache.get(fileKey)?.takeUnless { it.bitmap.isRecycled }
    }

    suspend fun hasActiveSession(context: Context): Boolean {
        if (BuildConfig.API_ORIGIN.isBlank()) return false
        return withContext(Dispatchers.IO) {
            runCatching { KeystoreSessionStore(context.applicationContext).read() != null }.getOrDefault(false)
        }
    }

    suspend fun loadImageThumbnail(context: Context, fileKey: String): Bitmap? {
        if (BuildConfig.API_ORIGIN.isBlank() || !NativeMediaClient.isValidUploadKey(fileKey)) return null
        synchronized(this) {
            imageCache.get(fileKey)?.takeUnless { it.isRecycled }?.let { return it }
        }
        val startEpoch = epoch.get()
        return withContext(Dispatchers.IO) {
            runCatching {
                val api = NativeAuthApi(BuildConfig.API_ORIGIN)
                val mgr = NativeSessionManager(api, KeystoreSessionStore(context.applicationContext))
                if (mgr.current() == null) return@runCatching null
                val bytes = NativeMediaClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(mgr))
                    .downloadImage(fileKey)
                val bmp = NativeVideoThumbnails.decodeSampledImage(bytes, maxEdge = 640) ?: return@runCatching null
                var accepted = false
                synchronized(this@NativeAuthenticatedMediaCache) {
                    if (epoch.get() == startEpoch && mgr.current() != null) {
                        imageCache.put(fileKey, bmp)
                        accepted = true
                    }
                }
                if (!accepted) {
                    bmp.recycle()
                    return@runCatching null
                }
                bmp
            }.getOrNull()
        }
    }

    suspend fun loadVideoThumbnail(context: Context, fileKey: String): CachedVideoPreview? {
        if (BuildConfig.API_ORIGIN.isBlank() || !NativeMediaClient.isValidUploadKey(fileKey)) return null
        synchronized(this) {
            videoCache.get(fileKey)?.takeUnless { it.bitmap.isRecycled }?.let { return it }
        }
        val startEpoch = epoch.get()
        return withContext(Dispatchers.IO) {
            runCatching {
                val app = context.applicationContext
                val api = NativeAuthApi(BuildConfig.API_ORIGIN)
                val mgr = NativeSessionManager(api, KeystoreSessionStore(app))
                if (mgr.current() == null) return@runCatching null
                val mediaClient = NativeMediaClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(mgr))
                val playback = mediaClient.authenticatedPlayback(fileKey)
                val extracted = NativeVideoThumbnails.extractFromProtectedPlayback(playback, maxEdge = 512)
                    ?: run {
                        // Fallback for OEM Android devices where Stagefright HTTP rejects
                        // custom Authorization headers or needs local seek for moov-at-EOF MP4s.
                        val tempFile = runCatching {
                            mediaClient.downloadProtectedMediaToTempFile(
                                cacheDir = app.cacheDir,
                                fileKey = fileKey,
                                maxBytes = 16L * 1024 * 1024,
                            )
                        }.getOrNull() ?: return@run null
                        try {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(tempFile.absolutePath)
                                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                    ?.toLongOrNull()?.takeIf { it > 0L }
                                val targetUs = when {
                                    durationMs == null -> 500_000L
                                    durationMs <= 1_000L -> (durationMs * 250L).coerceAtLeast(0L)
                                    else -> minOf(1_000_000L, durationMs * 250L)
                                }
                                val frame = runCatching {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                        retriever.getScaledFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
                                    } else {
                                        retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    }
                                }.getOrNull() ?: runCatching { retriever.frameAtTime }.getOrNull()
                                frame?.let { bmp ->
                                    VideoThumbnailResult(bmp, ByteArray(0), durationMs, bmp.width, bmp.height)
                                }
                            } finally {
                                runCatching { retriever.release() }
                            }
                        } finally {
                            runCatching { tempFile.delete() }
                        }
                    }
                    ?: return@runCatching null
                val preview = CachedVideoPreview(extracted.bitmap, extracted.durationMs)
                var accepted = false
                synchronized(this@NativeAuthenticatedMediaCache) {
                    if (epoch.get() == startEpoch && mgr.current() != null) {
                        videoCache.put(fileKey, preview)
                        accepted = true
                    }
                }
                if (!accepted) {
                    preview.bitmap.recycle()
                    return@runCatching null
                }
                preview
            }.getOrNull()
        }
    }
}

package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class LocalImageFilter(val label: String) {
    ORIGINAL("Original"),
    GRAYSCALE("Grayscale"),
    HIGH_CONTRAST("Contrast+"),
    WARM_SEPIA("Warm Sepia"),
    INVERT("Invert")
}

data class LocalImageMetadata(
    val width: Int,
    val height: Int,
    val megapixels: String,
    val sizeKb: Long,
    val mimeType: String
)

data class LocalVideoPreview(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val keyframes: List<Bitmap>
)

object LocalMediaProcessor {
    /**
     * Safely decodes an image byte array with power-of-2 subsampling to prevent OOM on large camera photos.
     */
    fun decodeSampledBitmap(bytes: ByteArray, maxDimensionPx: Int = 1280): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var inSampleSize = 1
        while ((rawW / inSampleSize) > maxDimensionPx || (rawH / inSampleSize) > maxDimensionPx) {
            inSampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            this.inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    fun inspectImageMetadata(bytes: ByteArray, mimeType: String): LocalImageMetadata? {
        if (bytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val mp = (opts.outWidth.toDouble() * opts.outHeight.toDouble()) / 1_000_000.0
        return LocalImageMetadata(
            width = opts.outWidth,
            height = opts.outHeight,
            megapixels = String.format(java.util.Locale.US, "%.2f MP", mp),
            sizeKb = (bytes.size / 1024L).coerceAtLeast(1L),
            mimeType = opts.outMimeType ?: mimeType
        )
    }

    fun applyFilter(source: Bitmap, filter: LocalImageFilter): Bitmap {
        if (filter == LocalImageFilter.ORIGINAL) return source
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val matrix = when (filter) {
            LocalImageFilter.ORIGINAL -> ColorMatrix()
            LocalImageFilter.GRAYSCALE -> ColorMatrix().apply { setSaturation(0f) }
            LocalImageFilter.HIGH_CONTRAST -> ColorMatrix(
                floatArrayOf(
                    1.35f, 0f, 0f, 0f, -35f,
                    0f, 1.35f, 0f, 0f, -35f,
                    0f, 0f, 1.35f, 0f, -35f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            LocalImageFilter.WARM_SEPIA -> ColorMatrix().apply {
                setSaturation(0f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1f, 0f, 0f, 0f, 24f,
                            0f, 0.94f, 0f, 0f, 10f,
                            0f, 0f, 0.78f, 0f, -12f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            LocalImageFilter.INVERT -> ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    fun cropCenterSquare(source: Bitmap): Bitmap {
        val side = min(source.width, source.height).coerceAtLeast(1)
        val x = (source.width - side) / 2
        val y = (source.height - side) / 2
        return Bitmap.createBitmap(source, x, y, side, side)
    }

    fun resizeMaxDim(source: Bitmap, maxDim: Int = 1024): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim || largest <= 0) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    suspend fun extractVideoPreview(
        context: Context,
        uri: Uri,
        frameCount: Int = 4
    ): LocalVideoPreview? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context.applicationContext, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: "video/*"

            val frames = mutableListOf<Bitmap>()
            val count = frameCount.coerceIn(1, 6)
            for (i in 0 until count) {
                val timeUs = if (durationMs > 0L) {
                    val ratio = (i + 0.5) / count.toDouble()
                    (durationMs * 1000.0 * ratio).toLong()
                } else {
                    (i * 500_000L)
                }
                val rawFrame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (rawFrame != null) {
                    val thumb = resizeMaxDim(rawFrame, 420)
                    if (thumb !== rawFrame) rawFrame.recycle()
                    frames.add(thumb)
                }
            }
            LocalVideoPreview(
                durationMs = durationMs,
                width = width,
                height = height,
                mimeType = mime,
                keyframes = frames
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}

package com.example.lutielog.pose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt

/** Some OEM WebM retrievers return only sync frames even for OPTION_CLOSEST. */
internal suspend fun decodeVideoInOrder(context: Context, uri: Uri, consume: suspend (Bitmap, Long) -> Unit) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).first { index ->
            extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        // Prefer Android's software decoder for WebM: supplier codecs on some phones stall at VP9 key frames.
        val portable = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, true) } &&
                (if (Build.VERSION.SDK_INT >= 29) it.isSoftwareOnly
                else it.name.startsWith("OMX.google.") || it.name.startsWith("c2.android."))
        }
        val decoder = if (portable == null) MediaCodec.createDecoderByType(mime) else MediaCodec.createByCodecName(portable.name)
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var firstTime: Long? = null
            var nextSampleUs = 0L
            var drewFrame = false
            var lastProgress = SystemClock.elapsedRealtime()
            val planeData = Array(3) { ByteArray(0) }
            while (true) {
                currentCoroutineContext().ensureActive()
                check(SystemClock.elapsedRealtime() - lastProgress < 5_000) { "视频解码器未继续输出画面" }
                if (!inputEnded) {
                    val input = decoder.dequeueInputBuffer(5_000)
                    if (input >= 0) {
                        lastProgress = SystemClock.elapsedRealtime()
                        val bytes = extractor.readSampleData(requireNotNull(decoder.getInputBuffer(input)), 0)
                        inputEnded = bytes < 0
                        if (inputEnded) decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            decoder.queueInputBuffer(input, 0, bytes, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = decoder.dequeueOutputBuffer(info, 10_000)
                if (out < 0) continue
                val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                var frame: Bitmap? = null
                var timeUs = 0L
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val first = firstTime ?: info.presentationTimeUs.also { firstTime = it }
                        timeUs = info.presentationTimeUs - first
                        if (timeUs >= nextSampleUs) {
                            frame = requireNotNull(decoder.getOutputImage(out)) { "无法读取解码画面" }.use { it.scaledBitmap(planeData) }
                            nextSampleUs = (timeUs / 100_000 + 1) * 100_000
                        }
                    }
                } finally { decoder.releaseOutputBuffer(out, false) }
                if (frame != null) { consume(frame, timeUs / 1000); drewFrame = true }
                lastProgress = SystemClock.elapsedRealtime()
                if (end) break
            }
            require(drewFrame) { "视频中没有可读取的画面" }
        } finally { decoder.release() }
    } finally { extractor.release() }
}

private fun Image.scaledBitmap(planeData: Array<ByteArray>): Bitmap {
    require(format == ImageFormat.YUV_420_888) { "无法读取视频的像素格式" }
    val crop = cropRect
    val scale = minOf(1f, 640f / maxOf(crop.width(), crop.height()))
    val w = (crop.width() * scale).roundToInt().coerceAtLeast(1)
    val h = (crop.height() * scale).roundToInt().coerceAtLeast(1)
    val source = planes
    // Bulk copies avoid a direct ByteBuffer access for each color component of every output pixel.
    for (index in source.indices) {
        val buffer = source[index].buffer
        val size = buffer.remaining()
        if (planeData[index].size < size) planeData[index] = ByteArray(size)
        buffer.get(planeData[index], 0, size)
    }
    val (y, u, v) = source
    val (yb, ub, vb) = planeData
    val yStride = y.pixelStride
    val uStride = u.pixelStride
    val vStride = v.pixelStride
    val yRowStride = y.rowStride
    val uRowStride = u.rowStride
    val vRowStride = v.rowStride
    val xMap = IntArray(w) { crop.left + it * crop.width() / w }
    val pixels = IntArray(w * h)
    for (row in 0 until h) {
        val sy = crop.top + row * crop.height() / h
        val iy = sy * yRowStride
        val iu = sy / 2 * uRowStride
        val iv = sy / 2 * vRowStride
        for (col in 0 until w) {
            val sx = xMap[col]
            val luma = ((yb[iy + sx * yStride].toInt() and 255) - 16).coerceAtLeast(0) * 298
            val cb = (ub[iu + sx / 2 * uStride].toInt() and 255) - 128
            val cr = (vb[iv + sx / 2 * vStride].toInt() and 255) - 128
            val red = ((luma + 409 * cr + 128) shr 8).coerceIn(0, 255)
            val green = ((luma - 100 * cb - 208 * cr + 128) shr 8).coerceIn(0, 255)
            val blue = ((luma + 516 * cb + 128) shr 8).coerceIn(0, 255)
            pixels[row * w + col] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

package com.example.lutielog.pose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal data class PoseFrame(
    val bitmap: Bitmap,
    val people: List<PosePerson>,
    val reading: CountReading,
    val mirrored: Boolean,
    val timeMs: Long,
    val durationMs: Long?,
    val inferenceMs: Long,
)

internal sealed interface PoseSource {
    data class Camera(val preferFront: Boolean = false) : PoseSource
    data class Video(val uri: Uri, val horizontalDegrees: Float? = null) : PoseSource
}

internal suspend fun analyzeSource(
    context: Context, owner: LifecycleOwner, source: PoseSource, counter: RepCounter,
    onCameraReady: (PoseCamera) -> Unit = {},
    scoringSetup: (() -> FormSetup)? = null,
    onFrame: suspend (PoseFrame) -> Unit,
) = withContext(Dispatchers.Default) {
    YoloPoseDetector(context).use { detector ->
        var lastZoom: Float? = null
        var previousSetup: FormSetup? = null
        suspend fun process(image: Bitmap, timeMs: Long, duration: Long?, mirrored: Boolean, zoom: Float? = null) {
            currentCoroutineContext().ensureActive()
            val start = System.nanoTime()
            val people = detector.detect(image)
            val cost = (System.nanoTime() - start) / 1_000_000
            val setup = scoringSetup?.invoke()
            val zoomChanged = zoom != null && lastZoom?.let { abs(zoom - it) > it * 0.005f } == true
            if (zoomChanged) counter.resetTracking()
            if (lastZoom == null || zoomChanged) lastZoom = zoom
            if (setup != null && previousSetup != setup) counter.configureScoring(setup.level, setup.sideView, setup.squatTarget, setup.keepFrames)
            previousSetup = setup
            val angle = (source as? PoseSource.Video)?.horizontalDegrees ?: 0f
            val measured = if (angle == 0f) people else people.map { it.levelCoordinates(angle) }
            onFrame(PoseFrame(image, people, counter.observe(measured, timeMs), mirrored, timeMs, duration, cost))
        }
        when (source) {
            is PoseSource.Camera -> cameraFrames(context, owner, source.preferFront, onCameraReady) { image, time, mirror, zoom ->
                process(image, time, null, mirror, zoom)
            }
            is PoseSource.Video -> videoFrames(context, source.uri) { image, time, duration -> process(image, time, duration, false) }
        }
    }
}

// Rotate the measurement axes only. The subject box remains in the source frame for tracking.
private fun PosePerson.levelCoordinates(clockwiseDegrees: Float): PosePerson {
    val radians = Math.toRadians(clockwiseDegrees.toDouble())
    val c = cos(radians).toFloat()
    val s = sin(radians).toFloat()
    return copy(joints = joints.map { it.copy(x = c * it.x + s * it.y, y = -s * it.x + c * it.y) })
}

private fun Bitmap.upright(degrees: Int): Bitmap {
    if (degrees % 360 == 0) return this
    val result = Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
    if (result !== this) recycle()
    return result
}

@Suppress("DEPRECATION")
private suspend fun cameraFrames(
    context: Context, owner: LifecycleOwner, preferFront: Boolean, onReady: (PoseCamera) -> Unit,
    consume: suspend (Bitmap, Long, Boolean, Float) -> Unit,
) {
    val executor = ContextCompat.getMainExecutor(context)
    val future = ProcessCameraProvider.getInstance(context)
    val provider = suspendCancellableCoroutine { continuation ->
        future.addListener({
            try { continuation.resume(future.get()) }
            catch (error: Exception) { continuation.resumeWithException(error) }
        }, executor)
    }
    val queue = Channel<ImageProxy>(1, onUndeliveredElement = { it.close() })
    val analysis = ImageAnalysis.Builder().setTargetResolution(Size(640, 480))
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
    var bound: PoseCamera? = null
    try {
        val lens = withContext(Dispatchers.Main.immediate) {
            val back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            val front = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
            val useFront = front && (preferFront || !back)
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            analysis.setAnalyzer(executor) { if (queue.trySend(it).isFailure) it.close() }
            val camera = provider.bindToLifecycle(owner, selector, analysis)
            PoseCamera(camera, owner, useFront, front && back).also { bound = it; onReady(it) }
        }
        for (proxy in queue) {
            val time = proxy.imageInfo.timestamp / 1_000_000
            val bitmap = try { proxy.toBitmap().upright(proxy.imageInfo.rotationDegrees) }
                finally { proxy.close() }
            val zoom = lens.zoom.value
            consume(if (zoom.digital) bitmap.centerZoom(zoom.ratio) else bitmap, time, lens.front, zoom.ratio)
        }
    } finally {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            bound?.detach()
            analysis.clearAnalyzer()
            queue.cancel()
            provider.unbind(analysis)
        }
    }
}

private suspend fun videoFrames(context: Context, uri: Uri, consume: suspend (Bitmap, Long, Long) -> Unit) {
    val media = MediaMetadataRetriever()
    try {
        media.setDataSource(context, uri)
        fun metadata(key: Int) = media.extractMetadata(key)?.toIntOrNull() ?: 0
        val duration = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(duration > 0L) { "无法读取视频时长" }
        val rotation = metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        val mime = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
        if (mime.contains("webm", true) || mime.contains("matroska", true) ||
            uri.lastPathSegment?.endsWith(".webm", true) == true || context.contentResolver.getType(uri) == "video/webm") {
            decodeVideoInOrder(context, uri) { image, timeMs -> consume(image.upright(rotation), timeMs, duration) }
            return
        }
        val wideSource = metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) >
            metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        var time = 0L
        var decoded = false
        while (time < duration) {
            currentCoroutineContext().ensureActive()
            val raw = if (Build.VERSION.SDK_INT >= 27)
                media.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 640, 640)
            else media.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
            if (raw != null) {
                // Some decoders already apply the quarter-turn recorded in container metadata.
                val needsRotation = rotation % 180 != 0 && raw.width != raw.height && (raw.width > raw.height) == wideSource
                val frame = if (needsRotation) raw.upright(rotation) else raw
                consume(frame, time, duration)
                decoded = true
            }
            time += 100 // Frame timestamps come from the clip, independent of decoding speed.
        }
        require(decoded) { "视频中没有可读取的画面" }
    } finally {
        media.release()
    }
}

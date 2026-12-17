package com.example.lutielog.pose

import android.graphics.Bitmap
import androidx.camera.core.Camera
import androidx.camera.core.ZoomState
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

internal data class LensZoom(val ratio: Float, val min: Float, val max: Float, val digital: Boolean)

internal class PoseCamera(private val camera: Camera, owner: LifecycleOwner, val front: Boolean, val canFlip: Boolean) {
    private fun range(state: ZoomState?): LensZoom {
        return if (state != null && state.maxZoomRatio > state.minZoomRatio)
            LensZoom(state.zoomRatio, state.minZoomRatio, state.maxZoomRatio, false)
        else LensZoom(1f, 1f, 3f, true)
    }
    private val mutableZoom = MutableStateFlow(range(camera.cameraInfo.zoomState.value))
    val zoom = mutableZoom.asStateFlow()
    private var requested = zoom.value.ratio
    private val observer = Observer<ZoomState> { state ->
        val next = range(state)
        if (!next.digital || !zoom.value.digital) mutableZoom.value = next
    }
    init { camera.cameraInfo.zoomState.observe(owner, observer) }

    fun zoomTo(ratio: Float) {
        val current = zoom.value
        if (!ratio.isFinite()) return
        requested = ratio.coerceIn(current.min, current.max)
        if (current.digital) mutableZoom.value = current.copy(ratio = requested)
        else camera.cameraControl.setZoomRatio(requested)
    }

    fun zoomBy(factor: Float) = zoomTo(requested * factor)
    fun detach() = camera.cameraInfo.zoomState.removeObserver(observer)
}

internal fun Bitmap.centerZoom(ratio: Float): Bitmap {
    if (ratio <= 1f) return this
    val w = (width / ratio).roundToInt().coerceIn(1, width)
    val h = (height / ratio).roundToInt().coerceIn(1, height)
    val result = Bitmap.createBitmap(this, (width - w) / 2, (height - h) / 2, w, h)
    if (result !== this) recycle()
    return result
}

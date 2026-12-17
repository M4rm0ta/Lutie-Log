package com.example.lutielog.pose

import android.content.Context
import android.graphics.Bitmap
import android.hardware.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

@Suppress("DEPRECATION")
@Composable
internal fun rememberCameraTilt(owner: ComponentActivity, active: Boolean): CameraTilt {
    var tilt by remember(active) { mutableStateOf(CameraTilt(null, false)) }
    DisposableEffect(active, owner) {
        val manager = owner.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val gx = event.values[0]
                val gy = event.values[1]
                val (x, y) = when (owner.windowManager.defaultDisplay.rotation) {
                    Surface.ROTATION_90 -> -gy to gx
                    Surface.ROTATION_180 -> -gx to -gy
                    Surface.ROTATION_270 -> gy to -gx
                    else -> gx to gy
                }
                val degrees = if (hypot(x, y) < 5f) null else Math.toDegrees(atan2(abs(x), y).toDouble()).roundToInt()
                // A small exit margin prevents sensor noise repeatedly discarding a repetition.
                tilt = CameraTilt(degrees, degrees != null && degrees <= if (tilt.aligned) 7 else 5)
            }
        }
        if (active) {
            val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { manager.unregisterListener(listener) }
    }
    return tilt
}

internal data class CameraTilt(val degrees: Int?, val aligned: Boolean)

@Composable
internal fun CheckOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
        .heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun VideoReference(uri: Uri, onStart: (Float?) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val preview by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { firstVideoFrame(context, uri) }
    }
    var align by rememberSaveable(uri.toString()) { mutableStateOf(false) }
    var degrees by rememberSaveable(uri.toString()) { mutableFloatStateOf(0f) }
    Text("视频水平参照", style = MaterialTheme.typography.titleLarge)
    Text("参照地面、门框横边等水平边缘调整标线，用于估计深蹲深度和引体高度。")
    preview?.let { bitmap ->
        Box(Modifier.fillMaxWidth().height(210.dp).background(Color.Black), contentAlignment = Alignment.Center) {
            Image(bitmap.asImageBitmap(), "视频预览", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (align) Canvas(Modifier.fillMaxSize()) {
                val angle = Math.toRadians(degrees.toDouble())
                val v = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (size.minDimension * .48f)
                drawLine(Color.Black, center - v, center + v, 4.dp.toPx())
                drawLine(Color.Yellow, center - v, center + v, 2.dp.toPx())
            }
        }
        CheckOption("画面中有可确认的水平边缘", align) { align = it }
        if (align) {
            Text("标线角度  ${degrees.roundToInt()}°")
            Slider(degrees, onValueChange = { degrees = it }, valueRange = -45f..45f)
        }
    }
    Button(onClick = { onStart(if (align && preview != null) degrees else null) }) { Text("开始分析") }
    TextButton(onClick = onCancel) { Text("重新选择") }
}

private fun firstVideoFrame(context: Context, uri: Uri): Bitmap? {
    val media = MediaMetadataRetriever()
    return try {
        media.setDataSource(context, uri)
        if (Build.VERSION.SDK_INT >= 27) media.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640)
        else media.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } catch (_: RuntimeException) { null } finally { media.release() }
}

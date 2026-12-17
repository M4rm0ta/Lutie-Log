package com.example.lutielog.pose

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** One serial worker owns the session and its reusable pixel buffers. */
internal class YoloPoseDetector(context: Context) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(3)
        options.setInterOpNumThreads(1)
        val model = context.assets.open("pose/yolo26n-pose.onnx").use { it.readBytes() }
        environment.createSession(model, options)
    }
    private val side = 384
    private val plane = side * side
    private val pixels = IntArray(plane)
    private val rgb = ByteBuffer.allocateDirect(3 * plane * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val image = createBitmap(side, side)
    private val canvas = Canvas(image)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val input = session.inputNames.single()
    private val inputShape = longArrayOf(1, 3, side.toLong(), side.toLong())
    private val anchors = 3024

    init {
        val outputInfo = session.outputInfo.values.single().info as TensorInfo
        if (!outputInfo.shape.contentEquals(longArrayOf(1, 56, anchors.toLong()))) {
            close()
            error("姿态模型输出格式不兼容")
        }
    }

    fun detect(bitmap: Bitmap): List<PosePerson> {
        val scale = minOf(side.toFloat() / bitmap.width, side.toFloat() / bitmap.height)
        val dx = (side - bitmap.width * scale) / 2f
        val dy = (side - bitmap.height * scale) / 2f
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(bitmap, null, RectF(dx, dy, side - dx, side - dy), paint)
        image.getPixels(pixels, 0, side, 0, 0, side, side)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            rgb.put(i, ((pixel ushr 16) and 255) / 255f)
            rgb.put(i + plane, ((pixel ushr 8) and 255) / 255f)
            rgb.put(i + 2 * plane, (pixel and 255) / 255f)
        }
        return OnnxTensor.createTensor(environment, rgb, inputShape).use { tensor ->
            session.run(mapOf(input to tensor)).use { output ->
                decode((output[0] as OnnxTensor).floatBuffer, dx, dy, scale, bitmap.width, bitmap.height)
            }
        }
    }

    private fun decode(data: FloatBuffer, dx: Float, dy: Float, scale: Float, width: Int, height: Int): List<PosePerson> {
        fun at(channel: Int, index: Int) = data.get(channel * anchors + index)
        fun x(value: Float) = (value - dx) / scale
        fun y(value: Float) = (value - dy) / scale
        val ranked = (0 until anchors).filter { at(4, it) >= 0.45f }.sortedByDescending { at(4, it) }
        val people = mutableListOf<PosePerson>()
        for (i in ranked) {
            val cx = at(0, i)
            val cy = at(1, i)
            val halfW = at(2, i) / 2
            val halfH = at(3, i) / 2
            val box = BodyBox(x(cx - halfW).coerceIn(0f, width.toFloat()), y(cy - halfH).coerceIn(0f, height.toFloat()),
                x(cx + halfW).coerceIn(0f, width.toFloat()), y(cy + halfH).coerceIn(0f, height.toFloat()))
            if (box.right <= box.left || box.bottom <= box.top || people.any { it.box.overlap(box) > 0.45f }) continue
            val joints = List(17) { j ->
                val channel = 5 + 3 * j
                val px = x(at(channel, i))
                val py = y(at(channel + 1, i))
                val visible = px in 0f..width.toFloat() && py in 0f..height.toFloat()
                Joint(px, py, if (visible) at(channel + 2, i) else 0f)
            }
            people.add(PosePerson(box, joints))
            if (people.size == 2) break // Two subjects already require a pause.
        }
        return people
    }

    override fun close() {
        image.recycle()
        session.close()
    }
}

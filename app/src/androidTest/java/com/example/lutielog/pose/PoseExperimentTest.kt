package com.example.lutielog.pose

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PoseExperimentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val exercise = requireNotNull(ExerciseVision.forExercise("徒手深蹲"))

    private fun report(message: String) {
        Log.i("PoseExperiment", message)
        // Instrumentation output survives devices with a very short logcat ring buffer.
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "\n$message\n") })
    }

    @Test fun replayAnnotatedClipsWithTheProductionPipeline() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("poseClips") == "true")
        val intent = Intent(context, PoseCaptureActivity::class.java).putExtra(VISION_RULE, exercise.id)
        ActivityScenario.launch<PoseCaptureActivity>(intent).use { scenario ->
            lateinit var owner: PoseCaptureActivity
            scenario.onActivity { owner = it }
            replayClips(owner)
        }
    }

    private fun replayClips(owner: LifecycleOwner) {
        val observed = mutableListOf<Int>()
        val filter = InstrumentationRegistry.getArguments().getString("poseClip")
        val clips = listOf(Triple("side.mp4", "徒手深蹲", 5), Triple("oblique.mp4", "徒手深蹲", 2),
            Triple("pushup.mp4", "俯卧撑", 3), Triple("pullup.webm", "引体向上", 1)).filter { filter == null || filter == it.first }
        assertTrue(clips.isNotEmpty())
        for ((name, movement) in clips) {
            val file = File(context.filesDir, "pose-lab/$name")
            val rule = requireNotNull(ExerciseVision.forExercise(movement))
            assertTrue(file.isFile)
            var reps = 0
            var tracked = 0
            val counter = rule.newCounter(0)
            counter.configureScoring(level = true, sideView = name != "oblique.mp4")
            var form = FormReport(emptyList(), 0)
            val times = mutableListOf<Long>()
            val completions = mutableListOf<Long>()
            runBlocking {
                analyzeSource(context, owner, PoseSource.Video(Uri.fromFile(file)), counter) { frame ->
                    if (frame.reading.reps > reps) completions.add(frame.timeMs)
                    reps = frame.reading.reps
                    form = frame.reading.form
                    if (frame.reading.angle != null) tracked++
                    times.add(frame.inferenceMs)
                    if (InstrumentationRegistry.getArguments().getString("poseTrace") == "true" && frame.timeMs % 300L == 0L) {
                        report("t=${frame.timeMs} size=${frame.bitmap.width}x${frame.bitmap.height} n=${frame.people.size} " +
                            "${frame.reading}")
                    }
                }
            }
            observed.add(reps)
            assertEquals("Every detected rep must have a review row", (1..reps).toList(), form.rows.map { it.number })
            assertTrue(form.rows.all { it.metrics.size == 3 && it.total?.let { score -> score in 0..100 } != false })
            val encoded = PoseScoreRecord(rule.id, reps, form).encode()
            assertEquals(form, PoseScoreRecord.decode(encoded)?.form)
            report("$name scored=" + form.rows.joinToString { row ->
                "${row.number}=${row.total}[" + row.metrics.joinToString { metric ->
                    "${metric.label}=${metric.score?.toInt() ?: metric.note}"
                } + "]"
            })
            assertTrue("Too few frames in $name", times.size >= 50)
            val sorted = times.sorted()
            report("$name reps=$reps eventsMs=$completions frames=${times.size} tracked=$tracked " +
                "p50Ms=${sorted[sorted.size / 2]} p95Ms=${sorted[(sorted.size * 95 + 99) / 100 - 1]}")
        }
        assertEquals(clips.map { it.third }, observed)
    }

    @Test fun liveCameraDeliversRealAnalyzedFrames() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("poseCamera") == "true")
        require(context.packageName.endsWith(".squatlab"))
        val intent = Intent(context, PoseCaptureActivity::class.java).putExtra(VISION_RULE, exercise.id)
        ActivityScenario.launch<PoseCaptureActivity>(intent).use { scenario ->
            lateinit var owner: PoseCaptureActivity
            scenario.onActivity {
                owner = it
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    it.requestPermissions(arrayOf(Manifest.permission.CAMERA), 402)
            }
            runBlocking {
                withTimeout(120_000) {
                    while (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                        delay(250)
                }
            }
            val times = mutableListOf<Long>()
            val costs = mutableListOf<Long>()
            class EndSample : Exception()
            try {
                runBlocking {
                    withTimeout(45_000) {
                        analyzeSource(context, owner, PoseSource.Camera(), exercise.newCounter(0)) { frame ->
                            assertTrue(frame.bitmap.width > 0 && frame.bitmap.height > 0)
                            times.add(frame.timeMs)
                            costs.add(frame.inferenceMs)
                            if (times.size == 60) throw EndSample()
                        }
                    }
                }
            } catch (_: EndSample) { /* the same finally path releases the camera when a set ends */ }
            assertEquals(60, times.size)
            assertTrue(times.zipWithNext().all { (a, b) -> b > a })
            report("live frames=${times.size} elapsedMs=${times.last() - times.first()} " +
                "p50Ms=${costs.sorted()[30]} p95Ms=${costs.sorted()[56]}")
        }
    }
}

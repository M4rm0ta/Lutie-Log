package com.example.lutielog.pose

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.example.lutielog.ui.theme.ClassicTheme
import com.example.lutielog.ui.theme.LutieLogTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class PoseCaptureUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private val poseOptions get() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("pose_options", 0)
    private var previousFrames: Boolean? = null

    @org.junit.Before fun saveFramePreference() {
        previousFrames = if (poseOptions.contains("frames")) poseOptions.getBoolean("frames", false) else null
    }

    @org.junit.After fun restoreFramePreference() {
        val edit = poseOptions.edit()
        previousFrames?.let { edit.putBoolean("frames", it) } ?: edit.remove("frames")
        edit.commit()
    }

    @Test fun chineseScoreReachesPlaybackEnd() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val finished = java.util.concurrent.CountDownLatch(1)
        val voice = ui.runOnIdle { ScoreVoice(context) { finished.countDown() } }
        try {
            ui.waitUntil(20_000) { voice.ready != null }
            ui.runOnIdle {
                assertEquals(true, voice.ready)
                voice.say("第三次，八十三分，肩髋一起动")
            }
            assertTrue("Chinese utterance must complete", finished.await(15, java.util.concurrent.TimeUnit.SECONDS))
        } finally { ui.runOnIdle { voice.close() } }
    }

    @Test fun bothLensesCanZoomAndReturnToTheSameSet() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("poseCamera") == "true")
        val exercise = requireNotNull(ExerciseVision.forExercise("引体向上"))
        ui.setContent {
            LutieLogTheme(ClassicTheme, false) { PoseScreen(exercise, ui.activity, onCancel = {}) { _, _ -> } }
        }
        fun visible(label: String) = ui.waitUntil(30_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        fun zoom() {
            ui.onNodeWithContentDescription("镜头缩放").performSemanticsAction(SemanticsActions.SetProgress) {
                it(kotlin.math.ln(2f))
            }
            visible("2.0×")
            ui.waitUntil(30_000) { ui.onAllNodesWithText("正在准备画面…").fetchSemanticsNodes().isEmpty() }
        }
        ui.onNodeWithText("打开相机").performClick()
        visible("切到前置"); zoom()
        ui.onNodeWithText("切到前置").performClick()
        visible("切到后置"); zoom()
        ui.onNodeWithText("切到后置").performClick()
        visible("切到前置")
        ui.onNodeWithText("结束并核对").performScrollTo().performClick()
        visible("本组次数")
    }

    @Test fun videoShowsSkeletonThenAllowsEditingBeforeAccepting() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("poseClips") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, "pose-lab")
        val clip = File(directory, "side.mp4")
        assertTrue(clip.isFile)
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(clip)))
                }
            }
        }
        val exercise = requireNotNull(ExerciseVision.forExercise("徒手深蹲"))
        var accepted: Int? = null
        var assessment: PoseScoreRecord? = null
        ui.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                LutieLogTheme(ClassicTheme, false) {
                    PoseScreen(exercise, ui.activity, onCancel = {}) { reps, record -> accepted = reps; assessment = record }
                }
            }
        }
        val keep = ui.onNodeWithText("保留骨架关键帧")
        if (!ui.onAllNodes(hasText("保留骨架关键帧") and isOn()).fetchSemanticsNodes().any()) keep.performScrollTo().performClick()
        ui.onNodeWithText("选择本地视频").performScrollTo().performClick()
        ui.onNodeWithText("机位在身体侧面，可看清同侧关节").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("画面中有可确认的水平边缘").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("画面中有可确认的水平边缘").performClick()
        ui.onNodeWithText("开始分析").performScrollTo().performClick()
        ui.waitUntil(90_000) { ui.onAllNodesWithText("1 次").fetchSemanticsNodes().isNotEmpty() }
        if (InstrumentationRegistry.getArguments().getString("poseScreenshot") == "true") {
            ui.waitUntil(35_000) { ui.onAllNodesWithText("站起").fetchSemanticsNodes().isNotEmpty() }
            val image = ui.onRoot().captureToImage().asAndroidBitmap()
            File(directory, "squat-preview.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        ui.waitUntil(120_000) { ui.onAllNodesWithText("识别到 5 次").fetchSemanticsNodes().isNotEmpty() }
        assertNull(accepted)
        ui.onNode(hasSetTextAction()).performTextReplacement("4")
        ui.onNodeWithText("次数已调低 · 保留原评分").assertExists()
        ui.onNodeWithText("下蹲深度").performScrollTo().performClick()
        ui.onNodeWithText("最低点").assertExists()
        ui.onNodeWithText("回填次数").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(4, accepted)
            assertEquals(5, assessment?.detected)
            assertEquals(5, assessment?.form?.rows?.size)
            val result = requireNotNull(assessment)
            assertEquals(result, PoseScoreRecord.decode(result.encode()))
            assertTrue(result.form.rows.last().frames.any { it.phase == "最低点" && it.points.size == 24 })
        }
    }
}

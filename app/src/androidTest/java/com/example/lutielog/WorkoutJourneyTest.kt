package com.example.lutielog

import android.graphics.Bitmap
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.lutielog.data.AppDatabase
import com.example.lutielog.data.entity.*
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.ui.navigation.AppNavigation
import com.example.lutielog.ui.screen.train.TrainUiState
import com.example.lutielog.ui.screen.train.TrainingDraft
import com.example.lutielog.ui.theme.LutieLogTheme
import com.example.lutielog.ui.theme.ClassicTheme
import com.example.lutielog.ui.theme.createThemeController
import com.example.lutielog.ui.theme.StoredThemeController
import com.example.lutielog.pose.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WorkoutJourneyTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase
    private lateinit var repo: WorkoutRepository
    private lateinit var ex: Exercise
    private val draft = TrainingDraft(context.getSharedPreferences("journey_test", 0))

    @Before fun prepare() {
        draft.clear()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repo = WorkoutRepository(db.exerciseDao(), db.workoutDao(), db.bodyWeightDao())
        ex = Exercise(id = 1, name = "杠铃卧推", muscleGroup = "胸")
        runBlocking { repo.insertExercise(ex) }
    }

    @After fun close() { db.close(); draft.clear() }

    private val themes = StoredThemeController(createThemeController(context).availableThemes, ClassicTheme.id) {}

    private fun show() = ui.setContent {
        val theme by themes.activeTheme.collectAsState()
        val follow by themes.followSystem.collectAsState()
        LutieLogTheme(theme, theme.useDarkColors(isSystemInDarkTheme(), follow)) { AppNavigation(repo, draft, themes) }
    }
    private fun visible(text: String) {
        ui.waitUntil(8000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun homeStartsOnceAndResumesTheRecordedDraft() {
        show()
        ui.waitUntil(8000) { ui.onAllNodes(hasText("开始训练") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("开始训练").performClick()
        visible("选择动作")
        ui.onNode(hasSetTextAction()).performTextInput("卧推")
        ui.onNodeWithText(ex.name).performClick()
        ui.onNodeWithText("确认").performClick()
        ui.onNodeWithText("重量 (kg)").performTextInput("21.25")
        ui.onNodeWithText("次数 (次)").performTextInput("8")
        ui.onNodeWithText("完成本组").performClick()
        visible("沿用上组")
        ui.onNodeWithText("沿用上组").performScrollTo().performClick()
        ui.onNodeWithText("21.25").assertExists()
        ui.onNodeWithContentDescription("首页", useUnmergedTree = true).performClick()
        visible("继续训练")
        ui.onNodeWithText("继续训练").performClick()
        visible("沿用上组")
        runBlocking {
            val id = repo.resumeSession()!!.id
            assertEquals(1, repo.getSetCount(id))
            val (restored, _) = draft.restore(id, repo.getSetsBySessionOnce(id), listOf(ex))
            assertEquals(ex.id, restored.selectedExercise?.id)
            assertEquals("21.25", restored.metricInputs["weight"])
            repo.deleteSession(id)
            assertNotNull(repo.getSessionById(id))
        }
    }

    @Test fun rotationSwapsAndAdvancesAfterSaving() {
        val prefs = context.getSharedPreferences("training_plan", 0)
        val original = prefs.getBoolean("rotation", false)
        try {
            prefs.edit().putBoolean("rotation", true).commit()
            runBlocking {
                listOf("哑铃卧推", "哑铃侧平举","器械侧平举").forEach {
                    repo.insertExercise(Exercise(name = it, muscleGroup = "胸"))
                }
            }
            show()
            visible("开始 A · 推")
            ui.onNodeWithText("开始 A · 推").performClick()
            visible("换为 哑铃卧推")
            ui.onNodeWithText("换为 哑铃卧推").performScrollTo().performClick()
            visible("换为 杠铃卧推")
            ui.onNodeWithText("完成本组").performClick()
            visible("沿用上组")
            ui.onNodeWithText("结束并保存本次训练").performClick()
            ui.onNodeWithContentDescription("首页", useUnmergedTree = true).performClick()
            visible("开始 B · 拉")
            runBlocking {
                val session = repo.latestCompletedSession.first()!!
                val set = repo.getSetsBySessionOnce(session.id).single()
                assertEquals("哑铃卧推", set.exerciseName)
                assertEquals(8, set.reps)
            }
        } finally { prefs.edit().putBoolean("rotation", original).commit() }
    }
    @Test fun squatResultRequiresConfirmationAndOnlyFillsTheCurrentSet() {
        val squat = Exercise(id = 2, name = "徒手深蹲", muscleGroup = "腿", metrics = "reps", restSec = 0)
        val observed = squatScoreFixture()
        val session = runBlocking {
            repo.insertExercise(squat)
            val id = repo.startSession()
            draft.save(TrainUiState(sessionId = id, selectedExercise = squat, activeExerciseId = squat.id,
                targetSetCount = 3, restSeconds = 0, isTraining = true, metricInputs = mapOf("reps" to "7")), 0L)
            id
        }
        var launchNumber = 0
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                    options: ActivityOptionsCompat?) {
                    val intent = input as Intent
                    assertEquals(PoseCaptureActivity::class.java.name, intent.component?.className)
                    assertEquals("bodyweight-squat", intent.getStringExtra(VISION_RULE))
                    val reply = Intent().putExtras(intent).putExtra(VISION_REPS, 5)
                        .putExtra(VISION_SCORE, observed.encode())
                    launchNumber++
                    if (launchNumber == 2) reply.putExtra(VISION_SET, "old group")
                    if (launchNumber == 3) reply.putExtra(VISION_EXERCISE, ex.id)
                    dispatchResult(requestCode, if (launchNumber == 1) Activity.RESULT_CANCELED else Activity.RESULT_OK, reply)
                }
            }
        }
        ui.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                LutieLogTheme(ClassicTheme, false) { AppNavigation(repo, draft, themes) }
            }
        }
        visible("继续训练")
        ui.onNodeWithText("继续训练").performClick()
        visible("深蹲视觉计次")
        repeat(3) {
            ui.onNodeWithText("深蹲视觉计次").performScrollTo().performClick()
            ui.onNodeWithText("7").assertExists()
        }
        ui.onNodeWithText("深蹲视觉计次").performScrollTo().performClick()
        visible("5")
        runBlocking { assertEquals(0, repo.getSetCount(session)) }
        ui.onNodeWithText("完成本组").performClick()
        visible("沿用上组")
        runBlocking {
            val saved = repo.getSetsBySessionOnce(session).single()
            assertEquals(5, saved.reps)
            assertEquals(4, observed.detected)
            assertEquals(observed, PoseScoreRecord.decode(saved.poseScore))
        }
        ui.onNodeWithText("结束并保存本次训练").performClick()
        ui.onNodeWithContentDescription("历史", useUnmergedTree = true).performClick()
        val day = hasText("1 次训练 ·", substring = true) and hasClickAction()
        ui.waitUntil(8_000) { ui.onAllNodes(day).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(day).performClick()
        visible("第 1 组 · 查看视觉评分")
        ui.onNodeWithText("第 1 组 · 查看视觉评分").performScrollTo().performClick()
        visible("本组 97 分")
        ui.onNodeWithText("完整评分 4 / 5 次  ·  半程 1 次").assertExists()
        ui.onNodeWithText("手动补录 1 次 · 无评分").assertExists()
        ui.onNodeWithText("第 4 次").assertExists()
        ui.onNodeWithText("下蹲深度").assertExists()
        ui.onNodeWithText("起身回位").assertExists()
        ui.onNodeWithText("肩髋起身协调").assertExists()
        ui.onNodeWithText("27.0 / 30 分").assertExists()
        ui.onNodeWithText("上一次").performScrollTo().performClick()
        ui.onNodeWithText("第 3 次").assertExists()
        ui.onNodeWithText("第 1 组 · 收起评分").performScrollTo().performClick()
        ui.onNodeWithText("本组 97 分").assertDoesNotExist()
    }

    @Test fun storedSessionReturnsToHomeAndChartsShowDailyValues() {
        val past = 1704067200000L
        runBlocking {
            val done = db.workoutDao().insertSession(WorkoutSession(startTime = past, endTime = past + 60000))
            repo.insertSet(WorkoutSet(sessionId = done, exerciseId = ex.id, exerciseName = ex.name, weightKg = 40.0, reps = 8))
            val current = repo.startSession()
            repo.insertSet(WorkoutSet(sessionId = current, exerciseId = ex.id, exerciseName = ex.name, reps = 5))
            draft.save(TrainUiState(sessionId = current, selectedExercise = ex, activeExerciseId = ex.id,
                targetSetCount = 3, isTraining = true), 0L)
            repo.insertBodyWeight(BodyWeight(weightKg = 60.0, measuredAt = past))
            repo.insertBodyWeight(BodyWeight(weightKg = 62.0, measuredAt = past + 1000))
        }
        show()
        visible("继续训练")
        ui.onNodeWithText("继续训练").performClick()
        visible("1/3组")
        ui.onNodeWithContentDescription("身体", useUnmergedTree = true).performClick()
        visible("均值 61.0 kg")
        ui.onNodeWithText("均值 61.0 kg").performClick()
        ui.onNodeWithText("60.0 kg").assertExists()
        ui.onNodeWithContentDescription("统计", useUnmergedTree = true).performClick()
        visible("常练动作变化")
    }
    @Test fun recentShortcutAndEmptyWeekUseFinishedHistory() {
        val past = 1704067200000L
        runBlocking {
            for ((day, reps) in listOf(0 to 8, 2 to 10)) {
                val start = past + day * 86400000L
                val id = db.workoutDao().insertSession(WorkoutSession(startTime = start, endTime = start + 60000))
                repo.insertSet(WorkoutSet(sessionId = id, exerciseId = ex.id, exerciseName = ex.name,
                    weightKg = 40.0, reps = reps, createdAt = start + 30000))
            }
        }
        show()
        visible("最近动作")
        ui.onNodeWithContentDescription("统计", useUnmergedTree = true).performClick()
        visible("40kg×8  →  40kg×10")
        ui.onNode(hasScrollAction() and hasAnyDescendant(hasText("常练动作变化")))
            .performScrollToNode(hasText("近 7 天暂无训练"))
        ui.onNodeWithText("近 7 天暂无训练").assertIsDisplayed()
        ui.onNodeWithContentDescription("首页", useUnmergedTree = true).performClick()
        ui.onNode(hasText(ex.name) and hasClickAction()).performClick()
        visible("这个动作做几组？")
        ui.onNodeWithText("确认").performClick()
        visible("沿用上组")
        ui.onNodeWithText("更多").performScrollTo().performClick()
        ui.onNodeWithText("组成超级组").assertIsDisplayed()
    }

    @Test fun finishesApplyAcrossFiveTabsAndOrangeKeepsACompactTouchTarget() {
        val lastDay = System.currentTimeMillis() - 86400000
        runBlocking {
            val row = Exercise(id = 2, name = "坐姿划船", muscleGroup = "背")
            val press = Exercise(id = 3, name = "哑铃推举", muscleGroup = "肩")
            repo.insertExercise(row)
            repo.insertExercise(press)
            val lifts = listOf(Triple(ex, 60.0, 8), Triple(row, 45.0, 10), Triple(press, 16.0, 10))
            for (day in listOf(lastDay - 3 * 86400000L, lastDay)) {
                val session = db.workoutDao().insertSession(WorkoutSession(title = "上肢力量", startTime = day,
                    endTime = day + 48 * 60000, durationSec = 48 * 60,
                    totalVolume = lifts.sumOf { (_, kg, reps) -> kg * reps * 4 }))
                lifts.forEachIndexed { index, (lift, weight, reps) ->
                    repeat(4) { n ->
                        repo.insertSet(WorkoutSet(sessionId = session, exerciseId = lift.id, exerciseName = lift.name,
                            setIndex = n + 1, weightKg = weight, reps = reps, createdAt = day + (2 - index) * 600000 + n))
                    }
                }
            }
            repo.insertBodyWeight(BodyWeight(weightKg = 69.8, measuredAt = lastDay - 5 * 86400000L))
            repo.insertBodyWeight(BodyWeight(weightKg = 70.2, measuredAt = lastDay - 2 * 86400000L))
            repo.insertBodyWeight(BodyWeight(weightKg = 70.0, measuredAt = lastDay))
            assertEquals(listOf(60.0, 45.0, 16.0), repo.recentExerciseRecords.first().map { it.set.weightKg })
        }
        show()
        visible("最近动作")
        var wide = 0.dp
        for (id in listOf("black", "silver", "burgundy", "glacier", "orange")) {
            val theme = themes.availableThemes.first { it.id == "handset.$id" }
            ui.onNodeWithText("主题").performClick()
            ui.onNodeWithText(theme.displayName).performScrollTo().performClick().assertIsSelected()
            assertEquals(theme.id, themes.activeTheme.value.id)
            ui.waitForIdle()
            if (id == "black" && reviewRequested) {
                ui.onNodeWithText("外观主题").assertIsDisplayed()
                saveForReview("picker", InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            }
            ui.onNodeWithText("完成").performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText("外观主题").fetchSemanticsNodes().isEmpty() }
            val start = ui.onNode(hasText("开始训练") and hasClickAction()).assertIsEnabled()
            val bounds = start.getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            if (id == "black") wide = width
            if (id == "orange") {
                assertTrue("orange=$bounds, wide=$wide", width < wide * .8f)
                if (bounds.bottom - bounds.top < 48.dp) start.assertTouchHeightIsEqualTo(48.dp) else start.assertHeightIsAtLeast(48.dp)
            }
            val scheme = if (theme.preferredDark == true) theme.darkColors else theme.lightColors
            val bg = scheme.background.toArgb()
            fun checkPage(page: String) {
                ui.waitForIdle()
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
                val step = (bitmap.width / 30).coerceAtLeast(1)
                var matches = 0
                var total = 0
                for (x in 0 until bitmap.width step step) for (y in 0 until bitmap.height step step) {
                    if (bitmap.getPixel(x, y) == bg) matches++
                    total++
                }
                assertTrue("$id/$page background: $matches of $total", matches > total / 30)
                saveForReview("$id-$page", bitmap)
                bitmap.recycle()
            }
            checkPage("home")
            for ((tab, heading) in listOf("训练" to "准备好开始训练了吗？", "历史" to "训练历史",
                    "统计" to "数据统计", "身体" to "身体数据")) {
                ui.onNodeWithContentDescription(tab, useUnmergedTree = true).performClick()
                visible(heading)
                checkPage(tab)
            }
            ui.onNodeWithContentDescription("首页", useUnmergedTree = true).performClick()
            visible("最近动作")
        }
        ui.onNode(hasText("开始训练") and hasClickAction()).performClick()
        visible("选择动作")
    }

    private fun saveForReview(name: String, image: Bitmap) {
        if (!reviewRequested) return
        val directory = File(context.cacheDir, "theme-captures").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val reviewRequested get() = InstrumentationRegistry.getArguments().getString("themeScreenshots") == "true"

    @Test fun switchingFinishPreservesAnUnfinishedWorkout() {
        val session = runBlocking {
            val id = repo.startSession()
            repo.insertSet(WorkoutSet(sessionId = id, exerciseId = ex.id, exerciseName = ex.name, weightKg = 60.0, reps = 8))
            draft.save(TrainUiState(sessionId = id, selectedExercise = ex, activeExerciseId = ex.id,
                metricInputs = mapOf("weight" to "62.5", "reps" to "8"), targetSetCount = 3, isTraining = true), 0L)
            id
        }
        show()
        visible("继续训练")
        for (id in listOf("black", "silver", "burgundy", "glacier", "orange")) {
            val finish = themes.availableThemes.first { it.id == "handset.$id" }
            ui.onNodeWithText("主题").performClick()
            ui.onNodeWithText(finish.displayName).performScrollTo().performClick()
            ui.onNodeWithText("完成").performClick()
            ui.onNode(hasText("继续训练") and hasClickAction()).performClick()
            visible("1/3组")
            ui.onNodeWithText("62.5").assertExists()
            saveForReview("$id-training", ui.onRoot().captureToImage().asAndroidBitmap())
            ui.onNodeWithContentDescription("首页", useUnmergedTree = true).performClick()
        }
        runBlocking { assertEquals(session, repo.resumeSession()?.id); assertEquals(1, repo.getSetCount(session)) }
    }
}

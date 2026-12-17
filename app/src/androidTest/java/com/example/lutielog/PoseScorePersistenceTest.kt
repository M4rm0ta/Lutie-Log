package com.example.lutielog

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.lutielog.data.AppDatabase
import com.example.lutielog.data.entity.Exercise
import com.example.lutielog.data.entity.WorkoutSet
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.pose.FormMetric
import com.example.lutielog.pose.FormRep
import com.example.lutielog.pose.FormReport
import com.example.lutielog.pose.PoseScoreRecord
import com.example.lutielog.ui.screen.train.TrainingDraft
import com.example.lutielog.ui.screen.train.TrainUiState
import com.example.lutielog.ui.screen.train.TrainViewModel
import com.example.lutielog.ui.screen.train.poseSetKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

internal fun squatScoreFixture(): PoseScoreRecord {
    val metrics = listOf(
        FormMetric("下蹲深度", 40, .05, 100.0, "达到本项参考目标"),
        FormMetric("起身回位", 30, 7.0, 90.0, "起身时膝或髋仍有弯曲"),
        FormMetric("肩髋起身协调", 30, 8.0, 100.0, "达到本项参考目标")
    )
    return PoseScoreRecord("bodyweight-squat", 4, FormReport((1..4).map { FormRep(it, metrics) }, 1))
}

class PoseScorePersistenceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val exercise = Exercise(id = 19, name = "徒手深蹲", muscleGroup = "腿", metrics = "reps", restSec = 0)
    private val score = squatScoreFixture().encode()

    @Test fun changedRepsReuseAndCopyCannotCarryAnEarlierScore() {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repo = WorkoutRepository(db.exerciseDao(), db.workoutDao(), db.bodyWeightDao())
        val draft = TrainingDraft(context.getSharedPreferences("score_set_test", Context.MODE_PRIVATE))
        val store = ViewModelStore()
        try {
            draft.clear()
            runBlocking {
                withTimeout(10_000) {
                    repo.insertExercise(exercise)
                    val session = repo.startSession()
                    val original = WorkoutSet(sessionId = session, exerciseId = exercise.id, exerciseName = exercise.name,
                        reps = 5, poseScore = score)
                    val originalId = repo.insertSet(original)
                    draft.save(TrainUiState(sessionId = session, selectedExercise = exercise, activeExerciseId = exercise.id,
                        isTraining = true, targetSetCount = 1, restSeconds = 0), 0)
                    val vm = withContext(Dispatchers.Main) {
                        val alarms = (context.applicationContext as LutieLogApp).restAlarms
                        ViewModelProvider(store, TrainViewModel.provideFactory(repo, draft, alarms))[TrainViewModel::class.java]
                    }
                    vm.uiState.first { it.ready && it.currentSets.singleOrNull()?.id == originalId }
                    suspend fun acceptCamera() {
                        withContext(Dispatchers.Main) {
                            vm.applyPoseCount(session, exercise.id, vm.uiState.value.poseSetKey(exercise.id), 5, score)
                        }
                        vm.uiState.first { it.pendingPoseScore == score }
                    }
                    acceptCamera()
                    withContext(Dispatchers.Main) {
                        vm.updateMetric("reps", "5")
                        assertEquals(score, vm.uiState.value.pendingPoseScore)
                        vm.updateMetric("reps", "6")
                        assertNull(vm.uiState.value.pendingPoseScore)
                        vm.addSet()
                    }
                    vm.uiState.first { it.currentSets.size == 2 && !it.savingSet }

                    acceptCamera()
                    withContext(Dispatchers.Main) {
                        vm.copySet(vm.uiState.value.currentSets.first())
                    }
                    val afterCopy = vm.uiState.first { it.currentSets.size == 3 && !it.savingSet }
                    assertNull(afterCopy.pendingPoseScore)

                    acceptCamera()
                    withContext(Dispatchers.Main) {
                        vm.reusePrevious()
                        assertNull(vm.uiState.value.pendingPoseScore)
                        vm.addSet()
                    }
                    vm.uiState.first { it.currentSets.size == 4 && !it.savingSet }
                    val sets = repo.getSetsBySessionOnce(session)
                    assertEquals(listOf(5, 6, 5, 5), sets.map { it.reps })
                    assertEquals(listOf(score, null, null, null), sets.map { it.poseScore })
                }
            }
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            draft.clear()
            db.close()
        }
    }

    @Test fun draftScoreRequiresTheSameSessionAndUnchangedSetList() {
        val draft = TrainingDraft(context.getSharedPreferences("score_restore_test", Context.MODE_PRIVATE))
        try {
            val existing = WorkoutSet(id = 31, sessionId = 7, exerciseId = exercise.id, reps = 5)
            draft.save(TrainUiState(sessionId = 7, selectedExercise = exercise, activeExerciseId = exercise.id,
                currentSets = listOf(existing), metricInputs = mapOf("reps" to "5"), pendingPoseScore = score), 0)
            val catalog = listOf(exercise)
            assertEquals(score, draft.restore(7, listOf(existing), catalog).first.pendingPoseScore)
            assertNull(draft.restore(8, emptyList(), catalog).first.pendingPoseScore)
            assertNull(draft.restore(7, listOf(existing, existing.copy(id = 32)), catalog).first.pendingPoseScore)
        } finally {
            draft.clear()
        }
    }

    @Test fun roomMigratesVersionEightAndPreservesHistoricSet() {
        val name = "score-migration-" + UUID.randomUUID().toString() + ".db"
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                old.execSQL("""CREATE TABLE exercise (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, muscleGroup TEXT NOT NULL,
                    type TEXT NOT NULL, unit TEXT NOT NULL, recordType TEXT NOT NULL, trackMode TEXT NOT NULL,
                    metrics TEXT NOT NULL, restSec INTEGER NOT NULL, isCustom INTEGER NOT NULL, isFavorite INTEGER NOT NULL,
                    sortOrder INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)""")
                old.execSQL("""CREATE TABLE workout_session (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, startTime INTEGER NOT NULL,
                    endTime INTEGER, durationSec INTEGER NOT NULL, totalVolume REAL NOT NULL,
                    createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)""")
                old.execSQL("""CREATE TABLE workout_set (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sessionId INTEGER NOT NULL, exerciseId INTEGER NOT NULL,
                    exerciseName TEXT NOT NULL, setIndex INTEGER NOT NULL, weightKg REAL NOT NULL, reps INTEGER NOT NULL,
                    durationSec INTEGER NOT NULL, recordType TEXT NOT NULL, setType TEXT NOT NULL, distanceM REAL NOT NULL,
                    speed REAL NOT NULL, incline REAL NOT NULL, resistanceLevel INTEGER NOT NULL, calories INTEGER NOT NULL,
                    note TEXT NOT NULL, createdAt INTEGER NOT NULL,
                    FOREIGN KEY(sessionId) REFERENCES workout_session(id) ON DELETE CASCADE,
                    FOREIGN KEY(exerciseId) REFERENCES exercise(id) ON DELETE RESTRICT)""")
                old.execSQL("CREATE INDEX index_workout_set_sessionId ON workout_set(sessionId)")
                old.execSQL("CREATE INDEX index_workout_set_exerciseId ON workout_set(exerciseId)")
                old.execSQL("""CREATE TABLE body_weight (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, weightKg REAL NOT NULL, bodyFatPct REAL NOT NULL,
                    note TEXT NOT NULL, measuredAt INTEGER NOT NULL, createdAt INTEGER NOT NULL)""")
                old.execSQL("""INSERT INTO exercise VALUES (19,'杠铃深蹲','腿','strength','kg','weight',
                    'sets','weight,reps',90,0,0,1,100,100)""")
                old.execSQL("INSERT INTO workout_session VALUES (7,'原训练',100,200,100,250.0,100,200)")
                old.execSQL("""INSERT INTO workout_set VALUES (31,7,19,'杠铃深蹲',2,62.5,4,0,
                    'weight','warmup',0.0,0.0,0.0,0,0,'第一次记录',120)""")
                old.version = 8
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_8_9).build()
            try {
                runBlocking {
                    val expected = WorkoutSet(id = 31, sessionId = 7, exerciseId = 19, exerciseName = "杠铃深蹲",
                        setIndex = 2, weightKg = 62.5, reps = 4, setType = "warmup", note = "第一次记录", createdAt = 120)
                    val dao = db.workoutDao()
                    assertEquals(expected, dao.getSetsBySessionOnce(7).single())
                    dao.insertSet(expected.copy(id = 0, setIndex = 3, poseScore = score))
                    val rows = dao.getSetsBySessionOnce(7)
                    assertEquals(expected, rows.first())
                    assertEquals(squatScoreFixture(), PoseScoreRecord.decode(rows.last().poseScore))
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}

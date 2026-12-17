package com.example.lutielog.timer

import android.os.Bundle
import android.os.SystemClock
import android.os.PowerManager
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.lutielog.LutieLogApp
import com.example.lutielog.MainActivity
import com.example.lutielog.data.AppDatabase
import com.example.lutielog.data.entity.Exercise
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.ui.screen.train.TrainingDraft
import com.example.lutielog.ui.screen.train.TrainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RestAlarmDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val alarms = (context.applicationContext as LutieLogApp).restAlarms

    @Test fun replacedAndSkippedDeadlinesCannotVibrate() {
        assumeTrue(context.packageName.endsWith(".squatlab"))
        ActivityScenario.launch(MainActivity::class.java).use {
            instrumentation.runOnMainSync {
                val first = alarms.start(-110, 60)
                val second = alarms.start(-110, 120)
                alarms.finish(first.token)
                assertEquals(second.token, alarms.active()?.token)
                alarms.cancel()
                alarms.finish(second.token)
                assertNull(alarms.active())
            }
            runBlocking {
                withContext(Dispatchers.Main) { alarms.start(-110, 60) }
                withTimeout(5000) { while (withContext(Dispatchers.Main) { alarms.foregroundTimer == null }) delay(50) }
                withContext(Dispatchers.Main) { alarms.start(-110, 90); alarms.cancel() }
                withTimeout(5000) { while (withContext(Dispatchers.Main) { alarms.foregroundTimer != null }) delay(50) }
            }
        }
    }

    /** Keep the test runner alive. Android cancels a package's alarms when instrumentation ends. */
    @Test fun armStandaloneSystemReminder() {
        assumeTrue(context.packageName.endsWith(".squatlab"))
        val probe = InstrumentationRegistry.getArguments().getString("restProbe")
        assumeTrue(probe == "background" || probe == "screenOff")
        assertTrue("Allow alarms and reminders for the experimental APK", alarms.exactAllowed)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repo = WorkoutRepository(db.exerciseDao(), db.workoutDao(), db.bodyWeightDao())
        val draft = TrainingDraft(context.getSharedPreferences("rest_alarm_probe", 0))
        val store = ViewModelStore()
        val screen = ActivityScenario.launch(MainActivity::class.java)
        try {
            var due = 0L
            runBlocking {
                withTimeout(10_000) {
                    val exercise = Exercise(id = 50, name = "引体向上", muscleGroup = "背", restSec = 9, metrics = "reps")
                    repo.insertExercise(exercise)
                    val vm = withContext(Dispatchers.Main) {
                        ViewModelProvider(store, TrainViewModel.provideFactory(repo, draft, alarms))[TrainViewModel::class.java]
                    }
                    vm.uiState.first { it.ready }
                    withContext(Dispatchers.Main) { vm.startTraining(exercise) }
                    vm.uiState.first { it.showSetCountDialog }
                    withContext(Dispatchers.Main) { vm.confirmSetCount(); vm.updateMetric("reps", "3"); vm.addSet() }
                    val state = vm.uiState.first { it.timerRunning }
                    assertEquals(1, repo.getSetCount(requireNotNull(state.sessionId)))
                    val ticket = requireNotNull(alarms.active())
                    due = ticket.elapsed
                    instrumentation.sendStatus(2, Bundle().apply {
                        putString("stream", "\n$probe armed from recorded set, remainingMs=${ticket.elapsed - SystemClock.elapsedRealtime()}\n")
                    })
                }
            }
            instrumentation.runOnMainSync { store.clear() } // Drop the ViewModel's coroutine before delivery.
            val deviceKey = if (probe == "screenOff") "KEYCODE_SLEEP" else "KEYCODE_HOME"
            instrumentation.uiAutomation.executeShellCommand("input keyevent $deviceKey").use {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
            }
            val power = context.getSystemService(PowerManager::class.java)
            if (probe == "screenOff") runBlocking {
                withTimeout(3000) { while (power.isInteractive) delay(50) }
            }
            runBlocking { withTimeout(20_000) { while (alarms.active() != null) delay(75) } }
            val late = SystemClock.elapsedRealtime() - due
            assertTrue("lateMs=$late", late in 0..2000)
            if (probe == "screenOff") assertFalse(power.isInteractive)
            instrumentation.sendStatus(2, Bundle().apply {
                putString("stream", "\n$probe reminder delivered, observedLateMs=$late interactive=${power.isInteractive}\n")
            })
            Thread.sleep(1450) // Allow both vibrator pulses to enter the system history.
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            draft.clear()
            db.close()
            screen.close()
        }
    }
}

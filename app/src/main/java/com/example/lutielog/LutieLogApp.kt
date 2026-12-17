package com.example.lutielog

import android.app.Application
import com.example.lutielog.data.AppDatabase
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.ui.theme.createThemeController
import com.example.lutielog.timer.RestAlarms

class LutieLogApp : Application() {
    internal val restAlarms by lazy { RestAlarms(this) }

    val themeController by lazy { createThemeController(this) }
    val database by lazy { AppDatabase.getDatabase(this) }
    val repository by lazy {
        WorkoutRepository(
            exerciseDao = database.exerciseDao(),
            workoutDao = database.workoutDao(),
            bodyWeightDao = database.bodyWeightDao()
        )
    }

    override fun onCreate() {
        super.onCreate()
        CrashCollector.install(this)
    }
}

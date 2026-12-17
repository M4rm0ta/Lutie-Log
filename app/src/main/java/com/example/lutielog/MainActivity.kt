package com.example.lutielog

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.example.lutielog.ui.navigation.AppNavigation
import com.example.lutielog.ui.screen.train.TrainingDraft
import com.example.lutielog.ui.theme.LutieLogTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as LutieLogApp
        val repository = app.repository
        val themes = app.themeController
        val draft = TrainingDraft(getSharedPreferences("training_draft", MODE_PRIVATE))
        setContent {
            val activeTheme by themes.activeTheme.collectAsState()
            val followSystem by themes.followSystem.collectAsState()
            LutieLogTheme(activeTheme, activeTheme.useDarkColors(isSystemInDarkTheme(), followSystem)) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AppNavigation(repository, draft, themes)
                }
            }
        }
    }
}

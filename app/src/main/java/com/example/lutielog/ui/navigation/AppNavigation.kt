package com.example.lutielog.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.lutielog.ui.screen.train.TrainViewModel
import com.example.lutielog.ui.screen.train.TrainingDraft
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.lutielog.LutieLogApp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.ui.screen.body.BodyScreen
import com.example.lutielog.ui.screen.history.HistoryScreen
import com.example.lutielog.ui.screen.home.HomeScreen
import com.example.lutielog.ui.screen.stats.StatsScreen
import com.example.lutielog.ui.screen.train.TrainScreen
import com.example.lutielog.ui.theme.LocalWorkoutTheme
import com.example.lutielog.ui.theme.ThemeController
import com.example.lutielog.ui.theme.ThemePicker

sealed class Screen(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    data object Home : Screen("home", "首页", Icons.Default.Home)
    data object Train : Screen("train", "训练", Icons.Default.FitnessCenter)
    data object History : Screen("history", "历史", Icons.Default.DateRange)
    data object Stats : Screen("stats", "统计", Icons.Default.ShowChart)
    data object Body : Screen("body", "身体", Icons.Default.MonitorWeight)
}

val bottomNavItems = listOf(Screen.Home, Screen.Train, Screen.History, Screen.Stats, Screen.Body)

@Composable
fun AppNavigation(repository: WorkoutRepository, draft: TrainingDraft, themes: ThemeController) {
    val navController = rememberNavController()
    val app = LocalContext.current.applicationContext as LutieLogApp
    val training: TrainViewModel = viewModel(factory = TrainViewModel.provideFactory(repository, draft, app.restAlarms))
    var themePickerOpen by rememberSaveable { mutableStateOf(false) }
    val handset = LocalWorkoutTheme.current.homeButtonStyle != null

    Scaffold(
        bottomBar = {
            Column {
                if (handset) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(
                    containerColor = if (handset) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    val navBackStackEntry by navController.currentBackStackEntryAsState()
                    val currentDestination = navBackStackEntry?.destination
                    bottomNavItems.forEach { screen ->
                        val selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true
                        NavigationBarItem(
                            icon = {
                                Icon(
                                    imageVector = screen.icon,
                                    contentDescription = screen.label,
                                    tint = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            label = {
                                Text(
                                    text = screen.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            selected = selected,
                            onClick = {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Screen.Home.route) {
                val state by training.uiState.collectAsState()
                fun openTrain() {
                        navController.navigate(Screen.Train.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                HomeScreen(repository, state, onOpenTheme = { themePickerOpen = true },
                    onStart = { exercise -> if (!state.isTraining) training.startTraining(exercise); openTrain() },
                    onRotation = { day -> if (!state.isTraining) training.startTraining(rotation = day); openTrain() })
            }
            composable(Screen.Train.route) {
                TrainScreen(training)
            }
            composable(Screen.History.route) {
                HistoryScreen(repository = repository)
            }
            composable(Screen.Stats.route) {
                StatsScreen(repository = repository)
            }
            composable(Screen.Body.route) {
                BodyScreen(repository = repository)
            }
        }
    }
    if (themePickerOpen) ThemePicker(themes, onDismiss = { themePickerOpen = false })
}

package com.example.lutielog.ui.screen.home

import com.example.lutielog.ui.screen.train.RotationDay
import com.example.lutielog.ui.screen.train.nextRotation
import com.example.lutielog.ui.screen.train.rotationDays
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lutielog.data.entity.Exercise
import com.example.lutielog.data.MetricSpec
import com.example.lutielog.data.SetSummary
import com.example.lutielog.data.dao.RecentExerciseRecord
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.ui.screen.train.TrainUiState
import com.example.lutielog.ui.theme.HomePosterContent
import com.example.lutielog.ui.theme.HomePosterRecap
import com.example.lutielog.ui.theme.HomeButtonStyle
import com.example.lutielog.ui.theme.HandsetTrainingButton
import com.example.lutielog.ui.theme.LocalWorkoutTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(repository: WorkoutRepository, state: TrainUiState, onOpenTheme: () -> Unit, onStart: (Exercise?) -> Unit, onRotation: (RotationDay) -> Unit = {}) {
    val theme = LocalWorkoutTheme.current
    val latest by repository.latestCompletedSession.collectAsState(initial = null)
    val recent by repository.recentExerciseRecords.collectAsState(initial = emptyList())
    val preferences = LocalContext.current.getSharedPreferences("training_plan", 0)
    var planned by remember { mutableStateOf(preferences.getBoolean("rotation", false)) }
    val sessions by repository.allSessions.collectAsState(initial = null)
    val day = nextRotation(sessions?.firstOrNull { row -> row.endTime != null && rotationDays.any { it.title == row.title } }?.title)
    val start = { if (planned && !state.isTraining) onRotation(day) else onStart(null) }
    val session = latest
    val lastSets = session?.let {
        key(it.id) {
            remember(repository, it.id) { repository.getSetsBySession(it.id) }.collectAsState(initial = null).value
        }
    }
    val sessionDate = session?.let { Instant.ofEpochMilli(it.startTime).atZone(ZoneId.systemDefault()) }
    val count = state.currentSets.size + state.completedGroups.sumOf { it.sets.size }
    val poster = HomePosterContent(
        actionLabel = if (state.isTraining) "继续训练" else if (planned) "开始 ${day.title}" else "开始训练",
        detail = if (state.isTraining) "${state.selectedExercise?.name ?: "本场训练"} · 已记 $count 组" else if (planned) day.slots.joinToString(" · ") { it.main } else "选择第一个动作",
        artwork = theme.homeArtwork, inProgress = state.isTraining,
        planTitle = if (state.isTraining) state.rotation?.title else day.title.takeIf { planned },
        lastWorkout = if (!state.isTraining && session != null && sessionDate != null && lastSets != null) {
            val title = session.title.ifBlank {
                lastSets.minByOrNull { it.id }?.exerciseName?.takeIf { it.isNotBlank() } ?: "训练记录"
            }
            val seconds = session.durationSec.coerceAtLeast(0)
            val duration = if (seconds < 60) "$seconds 秒" else "${seconds / 60} 分钟"
            HomePosterRecap(title, sessionDate.format(DateTimeFormatter.ofPattern("MM.dd")), "$duration  /  ${lastSets.size} 组")
        } else null,
    )
    val startEnabled = state.ready && !state.isFinishing && (!planned || (sessions != null && state.exercises.isNotEmpty()))
    val buttonStyle = theme.homeButtonStyle
    val compact = buttonStyle == HomeButtonStyle.Compact
    val inset = Modifier.padding(horizontal = 20.dp)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().then(inset).padding(top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("撸铁日志", Modifier.weight(1f), style = MaterialTheme.typography.displayLarge)
                if (!state.isTraining) TextButton(onClick = {
                    planned = !planned
                    preferences.edit().putBoolean("rotation", planned).apply()
                }) { Text(if (planned) "轮换计划" else "自由训练") }
                TextButton(onClick = onOpenTheme, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Icon(Icons.Outlined.Palette, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("主题", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
            val render = theme.homePoster
            if (buttonStyle == null) {
                Card(onClick = start, enabled = startEnabled,
                    shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().then(inset)) {
                    if (render != null) render(poster) else DefaultHomePoster(poster)
                }
            } else {
                if (render != null) render(poster) else DefaultHomePoster(poster)
                Box(Modifier.fillMaxWidth().then(inset).padding(top = if (compact) 18.dp else 14.dp),
                    contentAlignment = Alignment.Center) {
                    HandsetTrainingButton(poster.actionLabel, buttonStyle, startEnabled, onClick = start)
                }
                if (!state.isTraining) HandsetRecent(recent, startEnabled, compact, onStart)
            }
            if (sessionDate != null && lastSets != null) {
                Spacer(Modifier.height(if (buttonStyle == null) 16.dp else 22.dp))
                Card(modifier = Modifier.fillMaxWidth().then(inset),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (buttonStyle == null) "上次训练" else "上次训练明细",
                            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(sessionDate.format(DateTimeFormatter.ofPattern("M月d日")) + " · ${lastSets.size} 组",
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(lastSets.sortedBy { it.id }.map { it.exerciseName }.distinct().joinToString("、"),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (buttonStyle == null && !state.isTraining && recent.isNotEmpty()) {
                Column(inset.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("最近动作", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        recent.forEach { record ->
                            AssistChip(onClick = { onStart(record.exercise) }, enabled = startEnabled, label = { Text(record.exercise.name) })
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HandsetRecent(records: List<RecentExerciseRecord>, enabled: Boolean, compact: Boolean, onStart: (Exercise?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (compact) 28.dp else 22.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("最近动作", Modifier.weight(1f), color = colors.onBackground, fontSize = 20.sp,
                fontWeight = if (compact) FontWeight.ExtraBold else FontWeight.Bold)
            if (records.isNotEmpty()) Text("上次记录", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        if (records.isEmpty()) {
            Text("完成第一次训练后，这里会显示动作和上次记录。", style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        } else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 270.dp || LocalDensity.current.fontScale > 1.3f) 2 else 3
            val itemWidth = (maxWidth / columns).coerceAtLeast(112.dp)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                records.forEachIndexed { index, record ->
                    Row(Modifier.width(itemWidth).height(IntrinsicSize.Min)) {
                        if (index > 0) VerticalDivider(color = colors.outlineVariant)
                        RecentExerciseTile(record, compact, Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = enabled, role = Role.Button) { onStart(record.exercise) }
                            .padding(start = if (index == 0) 0.dp else 10.dp, end = 5.dp, top = 3.dp, bottom = 5.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentExerciseTile(record: RecentExerciseRecord, compact: Boolean, modifier: Modifier) {
    val values = remember(record) { MetricSpec.inputsFor(record.set, record.exercise.metrics).entries.toList() }
    val first = values.firstOrNull()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.heightIn(min = 52.dp)) {
        Text(record.exercise.name, style = MaterialTheme.typography.labelLarge,
            fontWeight = if (compact) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        if (first == null) {
            Text(SetSummary.of(record.set), style = MaterialTheme.typography.bodySmall, color = muted)
        } else {
            Text(buildAnnotatedString {
                append(first.value)
                withStyle(SpanStyle(color = muted, fontSize = 12.sp, fontWeight = FontWeight.Normal)) {
                    append(" " + MetricSpec.field(first.key)?.unit.orEmpty())
                }
            }, style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"))
            if (values.size > 1) {
                val details = values.drop(1).joinToString(" · ") { (key, value) ->
                    val prefix = if (first.key == "weight" && key == "reps") "× " else ""
                    prefix + value + " " + MetricSpec.field(key)?.unit.orEmpty()
                }
                Text(details, style = MaterialTheme.typography.labelMedium, color = muted)
            }
        }
    }
}

@Composable
private fun DefaultHomePoster(poster: HomePosterContent) {
    val colors = MaterialTheme.colorScheme
    poster.artwork?.let { artwork ->
        Image(painterResource(artwork), contentDescription = null,
            modifier = Modifier.fillMaxWidth().aspectRatio(1.8f), contentScale = ContentScale.Fit)
    }
    val background = LocalWorkoutTheme.current.homeGradientEnd?.let { end ->
        Modifier.background(Brush.linearGradient(listOf(colors.primary, end)))
    } ?: Modifier.background(colors.primary)
    Column(
        Modifier.fillMaxWidth().then(background).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(poster.actionLabel, color = colors.onPrimary, fontSize = 25.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Icon(Icons.Default.FitnessCenter, null, tint = colors.onPrimary)
        }
        Text(poster.detail, color = colors.onPrimary, fontSize = 15.sp)
    }
}

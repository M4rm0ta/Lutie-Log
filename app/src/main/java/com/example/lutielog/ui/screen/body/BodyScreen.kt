package com.example.lutielog.ui.screen.body

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.lutielog.data.entity.BodyWeight
import com.example.lutielog.data.repository.WorkoutRepository
import com.example.lutielog.ui.theme.trainingStatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BodyScreen(repository: WorkoutRepository) {
    val viewModel: BodyViewModel = viewModel(factory = BodyViewModel.provideFactory(repository))
    val state by viewModel.uiState.collectAsState()

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部标题 + 添加
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "身体数据",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { viewModel.showAdd() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = "记录体重", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp))
                }
            }

            if (state.weights.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有体重记录", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "点右上角 + 记录第一次体重",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val days = remember(state.weights, java.time.ZoneId.systemDefault()) { dailyWeights(state.weights, java.time.ZoneId.systemDefault()) }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { CurrentWeightCard(state) }
                    item { WeightTrendCard(days) }
                    item { Text("每日记录", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                    items(days.size, key = { days[days.lastIndex - it].date.toEpochDay() }) { index ->
                        WeightDayCard(days[days.lastIndex - index], viewModel::delete)
                    }
                    item { Spacer(modifier = Modifier.height(16.dp)) }
                }
            }
        }

        if (state.showAddDialog) {
            AddWeightDialog(
                weightInput = state.weightInput,
                fatInput = state.fatInput,
                onWeightChange = viewModel::updateWeightInput,
                onFatChange = viewModel::updateFatInput,
                onSave = viewModel::save,
                onDismiss = viewModel::dismissAdd
            )
        }
    }
}

@Composable
private fun CurrentWeightCard(state: BodyUiState) {
    val latest = state.weights.first()
    val previous = state.weights.getOrNull(1)
    val diff = if (previous != null) latest.weightKg - previous.weightKg else null

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("当前体重", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        String.format("%.1f", latest.weightKg),
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(" kg", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                }
                if (latest.bodyFatPct > 0) {
                    Text("体脂率 ${String.format("%.1f", latest.bodyFatPct)}%", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (diff != null) {
                val (changeColor, changeText) = when {
                    kotlin.math.abs(diff) < 0.05 -> MaterialTheme.colorScheme.onSurfaceVariant to "持平"
                    diff > 0 -> MaterialTheme.colorScheme.error to "↑ ${String.format("%.1f", diff)}kg"
                    else -> trainingStatusColors.completed to "↓ ${String.format("%.1f", -diff)}kg"
                }
                Text(changeText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = changeColor)
            }
        }
    }
}

@Composable
private fun WeightTrendCard(days: List<WeightDay>) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("体重趋势", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("每日平均体重（kg）", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (days.size == 1) {
                Text("${days.first().date}   ${weightLabel(days.first().averageKg)} kg")
                Text("再记录一个日期即可看到趋势", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (days.isNotEmpty()) {
                val min = kotlin.math.floor(days.minOf { it.averageKg } * 10) / 10 - 0.1
                val max = kotlin.math.ceil(days.maxOf { it.averageKg } * 10) / 10 + 0.1
                Row(Modifier.fillMaxWidth().height(142.dp)) {
                    Column(Modifier.fillMaxHeight().padding(end = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        listOf(max, (max + min) / 2, min).forEach { Text(weightLabel(it), fontSize = 12.sp) }
                    }
                    val grid = MaterialTheme.colorScheme.outlineVariant
                    val lineColor = MaterialTheme.colorScheme.primary
                    Canvas(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp, vertical = 6.dp)) {
                        val first = days.first().date.toEpochDay()
                        val span = (days.last().date.toEpochDay() - first).toFloat()
                        for (step in 0..2) {
                            val y = size.height * step / 2
                            drawLine(grid, Offset(0f, y), Offset(size.width, y))
                        }
                        val points = days.map { day ->
                            Offset(size.width * (day.date.toEpochDay() - first) / span,
                                ((max - day.averageKg) / (max - min) * size.height).toFloat())
                        }
                        points.zipWithNext().forEach { (from, to) -> drawLine(lineColor, from, to, 3.dp.toPx()) }
                        points.forEach { drawCircle(lineColor, 3.dp.toPx(), it) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(days.first().date.toString(), fontSize = 12.sp)
                    Text(days.last().date.toString(), fontSize = 12.sp)
                }
            }
        }
    }
}

private fun weightLabel(value: Double): String = String.format(Locale.CHINA, "%.1f", value)

@Composable
private fun WeightDayCard(day: WeightDay, onDelete: (Long) -> Unit) {
    var expanded by rememberSaveable(day.date.toEpochDay()) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(day.date.toString(), fontWeight = FontWeight.SemiBold)
                    Text("${day.records.size} 次测量 · ${if (expanded) "收起原始记录" else "展开原始记录"}",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("均值 ${weightLabel(day.averageKg)} kg", color = MaterialTheme.colorScheme.primary)
            }
            if (expanded) day.records.forEach { record ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(formatDate(record.measuredAt), fontSize = 14.sp)
                        if (record.bodyFatPct > 0) Text("体脂 ${weightLabel(record.bodyFatPct)}%", fontSize = 12.sp)
                    }
                    Text("${weightLabel(record.weightKg)} kg")
                    IconButton(onClick = { onDelete(record.id) }) { Icon(Icons.Default.Delete, contentDescription = "删除该次测量") }
                }
            }
        }
    }
}

@Composable
private fun AddWeightDialog(
    weightInput: String,
    fatInput: String,
    onWeightChange: (String) -> Unit,
    onFatChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("记录体重", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = weightInput,
                    onValueChange = onWeightChange,
                    label = { Text("体重 (kg)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = fatInput,
                    onValueChange = onFatChange,
                    label = { Text("体脂率 (%) · 选填") },
                    isError = fatInput.isNotBlank() && fatInput.toDoubleOrNull()?.let { it in 0.0..100.0 } != true,
                    supportingText = { if ((fatInput.toDoubleOrNull() ?: 0.0) > 100) Text("体脂率上限为 100%") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onSave, enabled = weightInput.toDoubleOrNull()?.let { it in 20.0..300.0 } == true &&
                (fatInput.isBlank() || fatInput.toDoubleOrNull()?.let { it in 0.0..100.0 } == true)) { Text("保存", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatDate(ts: Long): String {
    return SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(ts))
}

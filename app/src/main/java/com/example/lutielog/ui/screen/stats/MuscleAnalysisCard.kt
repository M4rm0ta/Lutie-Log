package com.example.lutielog.ui.screen.stats

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lutielog.R
import com.example.lutielog.ui.theme.IOSSystemOrange

private val FRONT_PARTS = listOf(
    "胸" to R.drawable.muscle_front_chest,
    "核心" to R.drawable.muscle_front_core,
    "肩" to R.drawable.muscle_front_shoulders,
    "手臂" to R.drawable.muscle_front_arms,
    "腿" to R.drawable.muscle_front_legs
)

private val BACK_PARTS = listOf(
    "肩" to R.drawable.muscle_back_shoulders,
    "背" to R.drawable.muscle_back_back,
    "手臂" to R.drawable.muscle_back_arms,
    "腿" to R.drawable.muscle_back_legs
)

@Composable
fun MuscleAnalysisCard(analysis: List<MuscleAnalysis>) {
    var front by remember { mutableIntStateOf(1) } // 1=正面 0=背面
    var mode by remember { mutableIntStateOf(0) }  // 0=训练量 1=距上次训练

    val today = java.time.LocalDate.now()
    val heatColor = if (mode == 0) MaterialTheme.colorScheme.primary else IOSSystemOrange
    fun daysAgo(timestamp: Long): Long {
        val date = java.time.Instant.ofEpochMilli(timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        return (today.toEpochDay() - date.toEpochDay()).coerceAtLeast(0)
    }
    fun intensityOf(group: String): Float {
        val muscle = analysis.firstOrNull { it.muscleGroup == group } ?: return 0f
        if (mode == 0) return (muscle.volume / analysis.maxOf { it.volume }.coerceAtLeast(1.0)).toFloat()
        val last = muscle.lastTrainedAt ?: return 0f
        return (1f - daysAgo(last).coerceAtMost(7) / 7f).coerceAtLeast(0.08f)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("肌肉分析", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)

            Spacer(modifier = Modifier.height(12.dp))
            // 模式分段
            val modeLabels = listOf("训练量分布", "距上次训练")
            SegmentedRow(
                options = modeLabels,
                selected = mode,
                onSelect = { mode = it },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))
            // 人体图
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(286.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                val bodyDrawable = if (front == 1)
                    R.drawable.muscle_front_body else R.drawable.muscle_back_body
                Image(
                    painter = painterResource(bodyDrawable),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(lerp(MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.onSurfaceVariant, .32f), BlendMode.Modulate),
                    modifier = Modifier.fillMaxWidth().height(286.dp),
                    contentScale = ContentScale.Fit
                )
                val parts = if (front == 1) FRONT_PARTS else BACK_PARTS
                parts.forEach { (group, drawId) ->
                    val inten = intensityOf(group)
                    // 原始灰色肌肉（保留解剖细节）
                    Image(
                        painter = painterResource(drawId),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().height(286.dp),
                        contentScale = ContentScale.Fit,
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                        alpha = 0.5f
                    )
                    // 热力着色
                    if (inten > 0.02f) {
                        Image(
                            painter = painterResource(drawId),
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth().height(286.dp),
                            contentScale = ContentScale.Fit,
                            colorFilter = ColorFilter.tint(heatColor, BlendMode.SrcIn),
                            alpha = 0.2f + 0.8f * inten
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            // 正背面切换
            SegmentedRow(
                options = listOf("正面", "背面"),
                selected = if (front == 1) 0 else 1,
                onSelect = { front = if (it == 0) 1 else 0 },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))
            // 图例
            val (lowLabel, highLabel) = if (mode == 0) "少" to "多" else "7 天及更早" to "今天"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(lowLabel, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(heatColor.copy(alpha = 0.15f), heatColor)
                            )
                        )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(highLabel, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(modifier = Modifier.height(8.dp))
            if (mode == 1) {
                analysis.sortedByDescending { it.lastTrainedAt }.forEach { muscle ->
                    muscle.lastTrainedAt?.let { last ->
                        val days = daysAgo(last)
                        Text("${muscle.muscleGroup} · ${if (days == 0L) "今天练过" else "${days} 天前练过"}",
                            modifier = Modifier.padding(vertical = 2.dp), fontSize = 14.sp)
                    }
                }
            }
            Text(
                "肌肉图：Ryan Graves / CC BY 4.0",
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
private fun SegmentedRow(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val isSel = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(index) }
                    .background(if (isSel) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .padding(vertical = 7.dp),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

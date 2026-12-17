package com.example.lutielog.pose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

@Composable
internal fun SkeletonReview(frames: List<SkeletonFrame>, metric: String) {
    if (frames.isEmpty()) return
    val preferred = when (metric) {
        "顶部伸展", "起身回位", "悬垂伸展" -> "回位"
        "上拉幅度（估计）", "摆动控制" -> "顶点"
        else -> "最低点"
    }
    var sample by remember(frames, metric) { mutableStateOf(frames.find { it.phase == preferred } ?: frames.first()) }
    Row { frames.forEach { frame ->
        FilterChip(frame == sample, { sample = frame }, { Text(frame.phase) })
    } }
    val points = sample.points.chunked(2).map { pair ->
        if (pair.size == 2 && pair[0] != Int.MIN_VALUE) Offset(pair[0].toFloat(), pair[1].toFloat()) else null
    }
    val visible = points.filterNotNull()
    if (visible.isEmpty()) return
    val left = visible.minOf { it.x }; val right = visible.maxOf { it.x }
    val top = visible.minOf { it.y }; val bottom = visible.maxOf { it.y }
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(152.dp)) {
        val scale = .88f * minOf(size.width / (right-left).coerceAtLeast(1f), size.height / (bottom-top).coerceAtLeast(1f))
        fun project(p: Offset) = center + (p - Offset((right+left)/2, (top+bottom)/2)) * scale
        val chains = listOf(listOf(4,2,0,1,3,5), listOf(0,6,7,1), listOf(10,8,6), listOf(11,9,7))
        for (chain in chains) for ((a,b) in chain.zipWithNext()) {
            val start = points.getOrNull(a) ?: continue
            val end = points.getOrNull(b) ?: continue
            drawLine(ink, project(start), project(end), 2.dp.toPx())
        }
        visible.forEach { drawCircle(accent, 3.dp.toPx(), project(it)) }
    }
}

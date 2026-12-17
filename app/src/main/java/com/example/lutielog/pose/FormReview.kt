package com.example.lutielog.pose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale

private fun FormMetric.measurement(): String? {
    val raw = value ?: return null
    return when (label) {
        "下蹲深度" -> String.format(Locale.CHINA, "与目标深度的高度差  %+.0f%% 大腿长", raw * 100)
        "上拉幅度（估计）" -> String.format(Locale.CHINA, "肩与握点高度差  %.0f%% 手臂长", raw * 100)
        "躯干成线" -> String.format(Locale.CHINA, "髋偏离连线  %.1f%% 肩踝距离", raw * 100)
        "摆动控制" -> String.format(Locale.CHINA, "髋摆动范围  %.0f%% 躯干长", raw * 100)
        "下降幅度" -> String.format(Locale.CHINA, "最低点肘角  %.0f°", raw)
        "肩髋起身协调" -> String.format(Locale.CHINA, "起身时额外前倾  %.0f°", raw)
        "起身回位", "顶部伸展", "悬垂伸展" -> String.format(Locale.CHINA, "与起始伸展相差  %.0f°", raw)
        else -> null
    }
}

@Composable
internal fun FormReview(report: FormReport, detected: Int, confirmed: Int) {
    var replay by remember { mutableStateOf<String?>(null) }
    val speaker = rememberScoreVoice(replay != null)
    LaunchedEffect(replay, speaker?.ready) {
        if (speaker?.ready == true) replay?.let { speaker.say(it) }
    }
    val play: (FormRep) -> Unit = { rep ->
        if (speaker?.ready == true) speaker.say(rep.spoken()) else replay = rep.spoken()
    }
    val comparable = maxOf(detected, confirmed)
    val complete = report.rows.count { it.total != null }
    val average = if (confirmed < detected) null else report.average(comparable)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("动作评分 · 实验", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (average != null) Text("本组 $average 分", style = MaterialTheme.typography.headlineMedium)
        Text("完整评分 $complete / $comparable 次  ·  半程 ${report.partialCount} 次")
        when {
            confirmed < detected -> Text("次数已调低 · 保留原评分")
            confirmed > detected -> Text("手动补录 ${confirmed - detected} 次 · 无评分")
            average == null && detected > 0 -> Text("组均分需 ≥3 次且覆盖 ≥70%")
        }

        if (report.rows.isNotEmpty()) RepDetails(report.rows, "第", "次", play)
        if (report.partialRows.isNotEmpty()) RepDetails(report.partialRows, "半程", "次", play)
        if (speaker?.ready == false) Text("请启用中文语音")
    }
}

@Composable
private fun RepDetails(rows: List<FormRep>, prefix: String, suffix: String, play: (FormRep) -> Unit) {
    var index by rememberSaveable(rows.size) { mutableIntStateOf(rows.lastIndex) }
    val rep = rows[index.coerceIn(rows.indices)]
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("$prefix ${rep.number} $suffix", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { play(rep) }) { Text("播报") }
                Text(rep.total?.let { "$it 分" } ?: when {
                    rep.pendingReturn -> "回落未拍全"
                    rep.partial -> "半程"
                    rep.metrics.any { it.score != null } -> "部分可评"
                    else -> "画面不足以评分"
                })
            }
            var selected by remember(rep) { mutableStateOf<FormMetric?>(null) }
            for (metric in rep.metrics) {
                HorizontalDivider()
                val expanded = selected == metric
                val earned = metric.score?.let { String.format(Locale.CHINA, "%.1f", metric.weight * it / 100) }
                Row(Modifier.fillMaxWidth().clickable { selected = if (selected == metric) null else metric }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(metric.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(earned?.let { "$it / ${metric.weight} 分" } ?: "未评分",
                        style = MaterialTheme.typography.labelLarge)
                    Text(if (expanded) " ▴" else " ▾")
                }
                if (selected == metric) {
                    SkeletonReview(rep.frames, metric.label)
                    Text(listOfNotNull(metric.measurement(), metric.note).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (rows.size > 1) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = index > 0, onClick = { index-- }) { Text("上一次") }
                    TextButton(enabled = index < rows.lastIndex, onClick = { index++ }) { Text("下一次") }
                }
            }
        }
    }
}

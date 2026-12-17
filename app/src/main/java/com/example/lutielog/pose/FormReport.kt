package com.example.lutielog.pose

import kotlin.math.roundToInt

internal data class FormMetric(
    val label: String, val weight: Int, val value: Double?, val score: Double?, val note: String,
)

internal data class FormRep(val number: Int, val metrics: List<FormMetric>, val pendingReturn: Boolean = false,
    val partial: Boolean = false, val frames: List<SkeletonFrame> = emptyList()) {
    val total: Int? get() = if (pendingReturn || partial || metrics.size != 3 || metrics.any { it.score == null }) null
        else metrics.sumOf { it.weight * requireNotNull(it.score) / 100.0 }.roundToInt()
}

internal data class FormReport(val rows: List<FormRep> = emptyList(), val partialCount: Int = 0,
    val partialRows: List<FormRep> = emptyList()) {
    fun merge(newer: FormReport): FormReport {
        if (rows.isEmpty() && partialCount == 0) return newer
        if (newer.rows.isEmpty() && newer.partialCount == 0) return this
        return FormReport((rows + newer.rows).associateBy { it.number }.values.sortedBy { it.number },
            partialCount + newer.partialCount, partialRows + newer.partialRows.map { it.copy(number = partialCount + it.number) })
    }

    fun average(count: Int): Int? {
        if (count <= 0 || rows.any { it.number > count }) return null
        val complete = rows.mapNotNull { it.total }
        return if (complete.size >= 3 && complete.size >= count * 0.70) complete.average().roundToInt() else null
    }

    fun feedback(): String? {
        val losses = rows.flatMap { it.metrics }.filter { (it.score ?: 100.0) < 85.0 }.groupBy { it.label }
        val recurring = losses.values.maxWithOrNull(compareBy<List<FormMetric>> { it.size }
            .thenBy { group -> group.sumOf { it.weight * (100.0 - requireNotNull(it.score)) } })
        return recurring?.minByOrNull { requireNotNull(it.score) }?.note
    }
}

internal data class SkeletonFrame(val phase: String, val points: List<Int>)

internal data class FormSetup(val level: Boolean = false, val sideView: Boolean = false, val squatTarget: Double = 0.0, val keepFrames: Boolean = false)

private data class Rule(val label: String, val weight: Int, val full: Double, val zero: Double, val cue: String)

private fun Movement.rules(): List<Rule> = when (this) {
    Movement.SQUAT -> listOf(Rule("下蹲深度", 40, .05, .35, "本次髋点高于目标深度，可对照侧面画面复核。"),
        Rule("起身回位", 30, 5.0, 25.0, "起身时膝或髋仍有弯曲，可对照起始站姿。"),
        Rule("肩髋起身协调", 30, 8.0, 25.0, "起身前半程髋先抬，下次试着让肩和髋一起起来。"))
    Movement.PUSHUP -> listOf(Rule("下降幅度", 35, 90.0, 120.0, "最低点肘角偏大，可对照本次下降幅度。"),
        Rule("顶部伸展", 25, 5.0, 25.0, "撑起时肘部还没回到起始伸展位置。"),
        Rule("躯干成线", 40, .04, .12, "起身时尽量让胸和髋一起移动。"))
    Movement.PULLUP -> listOf(Rule("悬垂伸展", 30, 5.0, 25.0, "悬垂时肘部尚未回到起始伸展位置。"),
        Rule("上拉幅度（估计）", 40, .30, .65, "顶点时肩部与握点仍有距离，可复核上拉高度。"),
        Rule("摆动控制", 30, .12, .40, "髋相对握点有明显摆动，可在下次上拉前稳住身体。"))
}

internal fun Movement.scoreMetric(index: Int, value: Double?, unavailable: String, cue: String? = null): FormMetric {
    val rule = rules()[index]
    if (value == null || !value.isFinite()) return FormMetric(rule.label, rule.weight, null, null, unavailable)
    val score = (100 * (rule.zero - value) / (rule.zero - rule.full)).coerceIn(0.0, 100.0)
    return FormMetric(rule.label, rule.weight, value, score, if (score >= 99.5) "达到本项参考目标" else cue ?: rule.cue)
}

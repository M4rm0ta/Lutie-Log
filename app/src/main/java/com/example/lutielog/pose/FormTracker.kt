package com.example.lutielog.pose

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/** Upright, unmirrored image-space observations from the counter's locked side. */
private data class FormFrame(
    val t: Long, val skeleton: List<Int>? = null, val angle: Double? = null, val hipAngle: Double? = null, val hipY: Double? = null,
    val depth: Double? = null, val lean: Double? = null, val line: Double? = null,
    val gripHeight: Double? = null, val gripDx: Double? = null, val torso: Double? = null,
)

private fun formFrame(person: PosePerson, side: Int, time: Long, angle: Double, keep: Boolean): FormFrame {
    fun joint(left: Int) = person.joints.getOrNull(left + side)?.takeIf {
        it.confidence >= 0.45f && it.x.isFinite() && it.y.isFinite()
    }
    fun length(a: Joint?, b: Joint?): Double? {
        if (a == null || b == null) return null
        return hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).takeIf { it > 1e-4 }
    }
    val shoulder = joint(5)
    val elbow = joint(7)
    val wrist = joint(9)
    val hip = joint(11)
    val knee = joint(13)
    val ankle = joint(15)
    val torso = length(shoulder, hip)
    val leg = length(hip, knee)
    val span = length(shoulder, ankle)
    val upper = length(shoulder, elbow)
    val lower = length(elbow, wrist)
    val line = if (shoulder != null && hip != null && ankle != null && span != null) {
        val dx = (ankle.x - shoulder.x).toDouble()
        val dy = (ankle.y - shoulder.y).toDouble()
        // Signed perpendicular offset where positive is towards the floor on either side view.
        if (abs(dx) < span * 0.45) null else
            (dx * (hip.y - shoulder.y) - dy * (hip.x - shoulder.x)) * kotlin.math.sign(dx) / (span * span)
    } else null
    val skeleton = if (keep) person.joints.drop(5).take(12).flatMap { joint ->
        if (joint.confidence >= .45f && joint.x.isFinite() && joint.y.isFinite())
            listOf(joint.x.toInt(), joint.y.toInt()) else listOf(Int.MIN_VALUE, Int.MIN_VALUE)
    } else null
    return FormFrame(time, skeleton, angle,
        hipAngle = if (shoulder != null && hip != null && knee != null) jointAngle(shoulder, hip, knee) else null,
        hipY = hip?.y?.toDouble(), depth = if (hip != null && knee != null && leg != null) (knee.y - hip.y) / leg else null,
        lean = if (shoulder != null && hip != null && torso != null)
            Math.toDegrees(atan2(abs((hip.x - shoulder.x).toDouble()), (hip.y - shoulder.y).toDouble())) else null,
        line = line, torso = torso,
        gripHeight = if (upper != null && lower != null && shoulder != null && wrist != null)
            (shoulder.y - wrist.y) / (upper + lower) else null,
        gripDx = if (hip != null && wrist != null) (hip.x - wrist.x).toDouble() else null)
}

private fun List<Double>.quantile(fraction: Double): Double? {
    if (isEmpty()) return null
    val ordered = sorted()
    val x = fraction * lastIndex
    val i = x.toInt()
    return ordered[i] + (ordered[minOf(i + 1, lastIndex)] - ordered[i]) * (x - i)
}

private fun List<FormFrame>.medianOf(field: (FormFrame) -> Double?): Double? {
    val valid = mapNotNull(field)
    return if (valid.size < 3) null else valid.quantile(0.5)
}

// Give slow video and fast camera frames comparable coverage. Unobserved gaps contribute missing time.
private fun List<FormFrame>.covered(field: (FormFrame) -> Double?): Boolean {
    if (size < 3) return false
    var observedMs = 0.0
    for (i in 1..lastIndex) {
        val dt = minOf(this[i].t - this[i - 1].t, 200L)
        if (field(this[i - 1]) != null) observedMs += dt / 2.0
        if (field(this[i]) != null) observedMs += dt / 2.0
    }
    return observedMs >= (last().t - first().t) * 0.8
}

private data class Baseline(val angle: Double, val hip: Double?, val torso: Double?)
private data class Returning(val rep: Int, val deadline: Long, val startingAngle: Double?)

internal class FormTracker(private val movement: Movement) {
    var setup = FormSetup()
    var report = FormReport()
        private set
    private val starting = ArrayDeque<FormFrame>()
    private val cycle = mutableListOf<FormFrame>()
    private var baseline: Baseline? = null
    val awaitingCalibration: Boolean get() = setup.sideView && baseline == null && cycle.isEmpty()
    private var start: List<FormFrame> = emptyList()
    private var reachedTurn = false
    private var pendingHeight: Double? = null
    private var stableReturn = 0
    private var tooLong = false
    private var returning: Returning? = null

    fun interrupt() {
        clearCycle()
        baseline = null
        returning = null
        starting.clear()
    }

    private fun clearCycle() {
        cycle.clear()
        start = emptyList()
        reachedTurn = false
        pendingHeight = null
        stableReturn = 0
        tooLong = false
    }

    private fun add(frame: FormFrame) {
        if (cycle.size < 6000) cycle.add(frame) else tooLong = true
    }

    fun missing(time: Long) {
        starting.clear()
        returning = null
        stableReturn = 0
        if (cycle.isNotEmpty()) add(FormFrame(time))
    }

    fun observe(person: PosePerson, side: Int, time: Long, angle: Double, open: Boolean, armed: Boolean) {
        val frame = formFrame(person, side, time, angle, setup.keepFrames)
        if (cycle.isEmpty() && armed && !open && starting.isNotEmpty()) {
            start = starting.takeLast(5)
            cycle.addAll(start)
        }
        if (open) collectStart(frame) else starting.clear()
        refineExtension(frame, open)
        if (cycle.isNotEmpty()) {
            add(frame)
            val pending = report.rows.lastOrNull()
            if (reachedTurn && movement == Movement.PULLUP && pending?.pendingReturn == true && !tooLong) {
                val height = cycle.takeLast(3).medianOf { it.gripHeight }
                if (height != null && (pendingHeight == null || height < requireNotNull(pendingHeight) - 0.02)) {
                    pendingHeight = height
                    save(evaluate(pending.number, pending = true))
                }
            }
            stableReturn = if (open) stableReturn + 1 else 0
            if (open && stableReturn >= 3 && !reachedTurn) {
                val flexionFrames = cycle.filter { (it.angle ?: 180.0) <= movement.openAngle - 18 }
                if (!tooLong && cycle.covered { it.angle } && flexionFrames.size >= 3 &&
                    flexionFrames.last().t - flexionFrames.first().t >= 150) {
                    val ordinal = report.partialCount + 1
                    val half = evaluate(ordinal, pending = false).copy(partial = true)
                    report = report.copy(partialCount = ordinal, partialRows = report.partialRows + half)
                }
                clearCycle()
            }
        }
    }

    private fun collectStart(frame: FormFrame) {
        if (starting.isNotEmpty() && frame.t - starting.last().t > 200) starting.clear()
        starting.addLast(frame)
        while (frame.t - starting.first().t > 1100) starting.removeFirst()
        if (baseline != null || frame.t - starting.first().t < 900 || starting.size < 3 || cycle.isNotEmpty()) return
        val angles = starting.mapNotNull { it.angle }
        if (angles.max() - angles.min() > 8.0) return
        val window = starting.toList()
        baseline = Baseline(requireNotNull(angles.quantile(0.5)), window.medianOf { it.hipAngle }, window.medianOf { it.torso })
    }

    fun atTurn(reps: Int) {
        reachedTurn = true
        if (movement == Movement.PULLUP) {
            pendingHeight = cycle.takeLast(3).medianOf { it.gripHeight }
            save(evaluate(reps, pending = true))
        }
    }

    fun atReturn(reps: Int) {
        save(evaluate(reps, pending = false))
        val extensionVisible = cycle.covered { if (movement == Movement.SQUAT) it.hipAngle else it.angle }
        if (setup.sideView && baseline != null && extensionVisible && !tooLong && cycle.isNotEmpty()) {
            returning = Returning(reps, cycle.last().t + 650, start.medianOf { it.angle })
        }
        clearCycle()
    }

    /** The counting threshold can precede full extension. Finish observing the same top posture. */
    private fun refineExtension(frame: FormFrame, open: Boolean) {
        val returningRep = returning ?: return
        if (!open || frame.t > returningRep.deadline) {
            returning = null
            return
        }
        val rep = report.rows.lastOrNull()?.takeIf { it.number == returningRep.rep } ?: return
        val ref = baseline ?: return
        val window = starting.takeLast(3)
        val finalAngle = window.medianOf { it.angle } ?: return
        val deficit = when (movement) {
            Movement.SQUAT -> max(ref.angle - finalAngle, (ref.hip ?: return) - (window.medianOf { it.hipAngle } ?: return))
            Movement.PUSHUP -> ref.angle - finalAngle
            Movement.PULLUP -> ref.angle - minOf(returningRep.startingAngle ?: return, finalAngle)
        }.coerceAtLeast(0.0)
        val index = if (movement == Movement.PULLUP) 0 else 1
        if (deficit >= (rep.metrics[index].value ?: Double.POSITIVE_INFINITY)) return
        val metrics = rep.metrics.toMutableList()
        metrics[index] = movement.scoreMetric(index, deficit, "")
        val frames = if (frame.skeleton == null) rep.frames else
            rep.frames.filterNot { it.phase == "回位" } + SkeletonFrame("回位", frame.skeleton)
        save(rep.copy(metrics = metrics, frames = frames))
    }

    private fun save(rep: FormRep) {
        val previous = report.rows
        report = report.copy(rows = (if (previous.lastOrNull()?.number == rep.number) previous.dropLast(1) else previous) + rep)
    }

    private fun evaluate(number: Int, pending: Boolean): FormRep {
        val end = starting.takeLast(5)
        // Find the extreme by a three-frame median so a single erroneous joint cannot choose the phase.
        val anchor: (FormFrame) -> Double? = when (movement) {
            Movement.SQUAT -> { f -> f.depth }
            Movement.PUSHUP -> { f -> f.angle }
            Movement.PULLUP -> { f -> f.gripHeight }
        }
        val extreme = (1 until cycle.lastIndex).mapNotNull { index ->
            val neighbours = cycle.subList(index - 1, index + 2)
            if (neighbours.last().t - neighbours.first().t > 400) null
            else neighbours.medianOf(anchor)?.let { index to it }
        }.minByOrNull { it.second }?.first
        val bottom = if (extreme == null) emptyList() else
            cycle.subList(maxOf(0, extreme - 2), minOf(cycle.size, extreme + 3))
        fun assess(index: Int, value: Double?, field: (FormFrame) -> Double?, reason: String,
                   level: Boolean = false, returnNeeded: Boolean = false, cue: String? = null): FormMetric {
            val issue = when {
                !setup.sideView -> "请确认侧面或斜侧面的固定机位"
                level && !setup.level -> "需要确认画面的水平方向"
                returnNeeded && pending -> "回落未拍全"
                tooLong -> "本次采集过长，请重新采集"
                !cycle.covered(field) -> "可见时长不足 80%。$reason"
                value == null -> reason
                else -> null
            }
            return movement.scoreMetric(index, if (issue == null) value else null, issue ?: "", cue)
        }
        val ref = baseline
        val refHint = if (ref == null) "请在起始姿势稳定保持约 1 秒" else "关键阶段需要至少 3 帧清晰画面"
        val endAngle = end.medianOf { it.angle }
        val metrics = when (movement) {
            Movement.SQUAT -> {
                val depth = bottom.medianOf { it.depth }?.minus(setup.squatTarget)
                val endHip = end.medianOf { it.hipAngle }
                val deficit = if (ref?.hip != null && endHip != null && endAngle != null)
                    max(ref.angle - endAngle, ref.hip - endHip).coerceAtLeast(0.0) else null
                val bottomHip = bottom.medianOf { it.hipY }
                val topHip = end.medianOf { it.hipY }
                val bottomLean = bottom.medianOf { it.lean }
                val additionalLean = if (extreme != null && bottomHip != null && topHip != null &&
                    bottomLean != null && bottomHip > topHip) {
                    val midway = (bottomHip + topHip) / 2
                    val departure = bottomHip - (bottomHip - topHip) * 0.05
                    val firstHalf = cycle.drop(extreme).dropWhile { it.hipY == null || it.hipY > departure }
                        .takeWhile { it.hipY == null || it.hipY >= midway }
                    firstHalf.windowed(3).filter { it.last().t - it.first().t <= 400 }
                        .mapNotNull { it.medianOf { f -> f.lean } }.maxOrNull()
                        ?.let { (it - bottomLean).coerceAtLeast(0.0) }
                } else null
                listOf(assess(0, depth, { it.depth }, "最低点髋膝需要清晰入镜", level = true),
                    assess(1, deficit, { it.hipAngle }, refHint),
                    assess(2, additionalLean, { it.lean }, "起身前半程肩髋需要至少 3 帧", level = true))
            }
            Movement.PUSHUP -> {
                val bent = bottom.medianOf { it.angle }
                val deficit = if (ref != null && endAngle != null) (ref.angle - endAngle).coerceAtLeast(0.0) else null
                val offsets = cycle.mapNotNull { it.line }
                val ankleVisibleAtKeyPhases = listOf(start, bottom, end).all { phase -> phase.medianOf { it.line } != null }
                val offset = if (ankleVisibleAtKeyPhases) offsets.map(::abs).quantile(0.9) else null
                val direction = if (offset == null) null else offsets.filter { abs(it) >= offset }.quantile(0.5)
                val cue = when {
                    direction == null -> null
                    direction >= 0 -> "动作中髋低于肩踝连线，试着让胸和髋一起移动。"
                    else -> "动作中髋高于肩踝连线，试着让胸和髋一起移动。"
                }
                listOf(assess(0, bent, { it.angle }, "最低点肘部需要至少 3 帧"),
                    assess(1, deficit, { it.angle }, refHint),
                    assess(2, offset, { it.line }, "请让肩、髋、踝同时入镜", cue = cue))
            }
            Movement.PULLUP -> {
                val initial = start.medianOf { it.angle }
                val deficit = if (ref != null && initial != null && endAngle != null)
                    (ref.angle - minOf(initial, endAngle)).coerceAtLeast(0.0) else null
                val height = bottom.medianOf { it.gripHeight }
                val positions = cycle.mapNotNull { it.gripDx }
                val gripVisibleAtKeyPhases = listOf(start, bottom, end).all { phase -> phase.medianOf { it.gripDx } != null }
                val swing = if (ref?.torso != null && positions.size >= 3 && gripVisibleAtKeyPhases)
                    (requireNotNull(positions.quantile(0.95)) - requireNotNull(positions.quantile(0.05))) / ref.torso else null
                listOf(assess(0, deficit, { it.angle }, refHint, returnNeeded = true),
                    assess(1, height, { it.gripHeight }, "顶点时肩、肘和握点需要清晰入镜", level = true),
                    assess(2, swing, { it.gripDx }, refHint, level = true, returnNeeded = true))
            }
        }
        val frames = buildList {
            fun addFrame(label: String, sample: FormFrame?) {
                sample?.skeleton?.let { add(SkeletonFrame(label, it)) }
            }
            addFrame("起始", start.getOrNull(start.size / 2))
            addFrame(if (movement == Movement.PULLUP) "顶点" else "最低点", extreme?.let { cycle[it] })
            if (!pending) addFrame("回位", end.getOrNull(end.size / 2))
        }
        return FormRep(number, metrics, pending, frames = frames)
    }
}

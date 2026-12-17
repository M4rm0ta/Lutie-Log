package com.example.lutielog.pose

import kotlin.math.acos
import kotlin.math.abs
import kotlin.math.hypot

internal data class Joint(val x: Float, val y: Float, val confidence: Float)

internal data class BodyBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlap(other: BodyBox): Float {
        val width = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f)
        val height = (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)
        val intersection = width * height
        val union = (right - left) * (bottom - top) +
            (other.right - other.left) * (other.bottom - other.top) - intersection
        return if (union > 0f) intersection / union else 0f
    }
}

internal data class PosePerson(val box: BodyBox, val joints: List<Joint>)
internal data class CountReading(val reps: Int, val hint: String, val angle: Int? = null, val form: FormReport = FormReport())

internal interface RepCounter {
    fun observe(people: List<PosePerson>, timeMs: Long): CountReading
    fun configureScoring(level: Boolean, sideView: Boolean, squatTarget: Double = 0.0, keepFrames: Boolean = false)
    fun resetTracking()
}

internal data class VisionExercise(
    val id: String,
    val exerciseName: String,
    val captureTitle: String,
    val cameraGuide: String,
    val angleLabel: String,
    val newCounter: (Int) -> RepCounter,
)

internal object ExerciseVision {
    private val exercises = listOf(VisionExercise(
        id = "bodyweight-squat",
        exerciseName = "徒手深蹲",
        captureTitle = "深蹲视觉计次",
        cameraGuide = "手机固定在身体侧面，让肩、髋、膝、脚踝都入镜。站稳约 1 秒后再下蹲，回到站姿算一次。",
        angleLabel = "膝角",
        newCounter = { CycleCounter(it, Movement.SQUAT) },
    ), VisionExercise(
        id = "push-up", exerciseName = "俯卧撑", captureTitle = "俯卧撑视觉计次",
        cameraGuide = "手机固定在身体侧面，让肩、肘、手腕、髋和脚踝都入镜。先直臂支撑约 1 秒，下降再撑起算一次。",
        angleLabel = "肘角", newCounter = { CycleCounter(it, Movement.PUSHUP) },
    ), VisionExercise(
        id = "pull-up", exerciseName = "引体向上", captureTitle = "引体向上视觉计次",
        cameraGuide = "手机固定在身体侧面或略偏侧面，让肩、肘、握杠的手和髋都入镜。先直臂悬垂约 1 秒，拉到高位计数，回到悬垂后结算评分。",
        angleLabel = "肘角", newCounter = { CycleCounter(it, Movement.PULLUP) },
    ))
    fun forExercise(name: String) = exercises.firstOrNull { it.exerciseName == name }
    fun byId(id: String?) = exercises.firstOrNull { it.id == id }
}

/** Coordinates are upright source pixels. Separate x/y normalisation would distort knee angles. */
internal fun jointAngle(first: Joint, vertex: Joint, last: Joint): Double? {
    val ax = (first.x - vertex.x).toDouble()
    val ay = (first.y - vertex.y).toDouble()
    val bx = (last.x - vertex.x).toDouble()
    val by = (last.y - vertex.y).toDouble()
    val denominator = hypot(ax, ay) * hypot(bx, by)
    if (!denominator.isFinite() || denominator < 1e-5) return null
    return Math.toDegrees(acos(((ax * bx + ay * by) / denominator).coerceIn(-1.0, 1.0)))
}

internal enum class Movement(
    val openAngle: Int, val bentAngle: Int, val seek: String, val ready: String, val bent: String, val missing: String,
) {
    SQUAT(155, 100, "请先站稳", "已站稳，可以下蹲", "已到低位，站起完成一次", "请让髋、膝、脚踝完整入镜"),
    PUSHUP(150, 100, "先直臂支撑", "可以下降", "已到低位，撑起完成一次", "请侧对镜头，让肩、肘、腕和髋入镜"),
    PULLUP(150, 90, "先直臂悬垂", "可以向上拉", "已计一次，回到直臂悬垂", "请让举过头的双手、肩和髋清晰入镜"),
}

private data class Measurement(val quality: Float, val angle: Double, val open: Boolean = true, val bent: Boolean = true)

private fun Movement.measure(person: PosePerson, side: Int): Measurement? {
    val first = if (this == Movement.SQUAT) 11 else 5
    fun point(i: Int) = person.joints.getOrNull(i + side)?.takeIf {
        it.confidence >= 0.45f && it.x.isFinite() && it.y.isFinite()
    }
    val a = point(first) ?: return null
    val b = point(first + 2) ?: return null
    val c = point(first + 4) ?: return null
    val angle = jointAngle(a, b, c) ?: return null
    val quality = minOf(a.confidence, b.confidence, c.confidence)
    if (this == Movement.SQUAT) return Measurement(quality, angle)
    val hip = point(11) ?: return null
    val dx = abs(hip.x - a.x)
    val dy = hip.y - a.y
    val arm = hypot(a.x - b.x, a.y - b.y) + hypot(c.x - b.x, c.y - b.y)
    val q = minOf(quality, hip.confidence)
    if (this == Movement.PUSHUP) {
        if (dx < 0.9f * abs(dy) || c.y < a.y) return null
        return Measurement(q, angle)
    }
    val shoulderBelowGrip = (a.y - c.y) / arm
    if (dy <= dx * 0.65f || shoulderBelowGrip < -0.25f) return null
    // The hands mark grip height. Require shoulder travel as well as elbow flexion.
    return Measurement(q, angle, open = shoulderBelowGrip >= 0.65f, bent = shoulderBelowGrip <= 0.55f)
}

internal class CycleCounter(initialReps: Int = 0, private val movement: Movement = Movement.SQUAT) : RepCounter {
    private enum class Phase { SEEK_START, EXTENDED, FLEXED }
    private var phase = Phase.SEEK_START
    private var reps = initialReps
    private var side: Int? = null
    private var candidateSince: Long? = null
    private var lastFrame: Long? = null
    private var lastSeen: Long? = null
    private var previousBox: BodyBox? = null
    private val angles = ArrayDeque<Double>(3)
    private var reading = CountReading(reps, movement.seek)
    private val form = FormTracker(movement)

    override fun configureScoring(level: Boolean, sideView: Boolean, squatTarget: Double, keepFrames: Boolean) {
        val setup = FormSetup(level, sideView, squatTarget, keepFrames)
        if (setup != form.setup) {
            resetTracking()
            form.setup = setup
        }
    }

    override fun resetTracking() {
        resetAttempt()
        lastFrame = null
        reading = CountReading(reps, movement.seek, form = form.report)
    }

    private fun resetAttempt() {
        form.interrupt()
        phase = Phase.SEEK_START
        candidateSince = null
        side = null
        lastSeen = null
        previousBox = null
        angles.clear()
    }

    override fun observe(people: List<PosePerson>, timeMs: Long): CountReading {
        if (lastFrame?.let { timeMs <= it } == true) return reading
        lastFrame = timeMs
        if (lastSeen?.let { timeMs - it > 650 } == true) resetAttempt()
        if (people.size > 1) {
            resetAttempt()
            return show("画面里有多人，请单人入镜")
        }
        val person = people.singleOrNull()
        if (person != null && previousBox?.let { it.overlap(person.box) < 0.14f } == true) resetAttempt()
        val selected = person?.let { subject ->
            val locked = side
            if (locked != null) movement.measure(subject, locked)
            else (0..1).mapNotNull { i -> movement.measure(subject, i)?.let { i to it } }
                .maxByOrNull { it.second.quality }?.let { (i, result) -> side = i; result }
        }
        if (selected == null) {
            form.missing(timeMs)
            candidateSince = null
            angles.clear()
            return show(movement.missing)
        }
        previousBox = person.box
        lastSeen = timeMs
        if (angles.size == 3) angles.removeFirst()
        angles.addLast(selected.angle)
        val angle = angles.sorted()[angles.size / 2]
        form.observe(person, requireNotNull(side), timeMs, selected.angle,
            selected.open && selected.angle >= movement.openAngle, phase != Phase.SEEK_START)
        val approaching = when (phase) {
            Phase.SEEK_START, Phase.FLEXED -> selected.open && angle >= movement.openAngle
            Phase.EXTENDED -> selected.bent && angle <= movement.bentAngle
        }
        if (approaching) {
            val since = candidateSince ?: timeMs.also { candidateSince = it }
            if (timeMs - since >= 150) {
                phase = when (phase) {
                    Phase.SEEK_START -> Phase.EXTENDED
                    Phase.EXTENDED -> {
                        if (movement == Movement.PULLUP) reps++
                        form.atTurn(reps)
                        Phase.FLEXED
                    }
                    Phase.FLEXED -> {
                        if (movement != Movement.PULLUP) reps++
                        form.atReturn(reps)
                        Phase.EXTENDED
                    }
                }
                candidateSince = null
            }
        } else candidateSince = null
        return show(when (phase) {
            Phase.SEEK_START -> movement.seek
            Phase.EXTENDED -> if (form.awaitingCalibration) "请保持起始姿势约 1 秒，正在建立评分基准" else movement.ready
            Phase.FLEXED -> movement.bent
        }, angle.toInt())
    }

    private fun show(hint: String, angle: Int? = null): CountReading {
        reading = CountReading(reps, hint, angle, form.report)
        return reading
    }
}

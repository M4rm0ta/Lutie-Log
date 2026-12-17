package com.example.lutielog.pose

import org.junit.Assert.*
import org.junit.Test

class UpperBodyCounterTest {
    private fun pose(shoulder: Pair<Int, Int>, elbow: Pair<Int, Int>, wrist: Pair<Int, Int>, hip: Pair<Int, Int>): PosePerson {
        val joints = MutableList(17) { Joint(0f, 0f, 0f) }
        listOf(5 to shoulder, 7 to elbow, 9 to wrist, 11 to hip).forEach { (index, xy) ->
            joints[index] = Joint(xy.first.toFloat(), xy.second.toFloat(), 0.98f)
        }
        return PosePerson(BodyBox(0f, 0f, 220f, 240f), joints)
    }
    private val plank = pose(60 to 50, 60 to 80, 60 to 110, 165 to 65)
    private val pushLow = pose(87 to 79, 60 to 80, 60 to 110, 180 to 80)
    private val hang = pose(60 to 110, 60 to 70, 60 to 30, 65 to 185)
    private val pullHigh = pose(71 to 51, 97 to 75, 60 to 30, 78 to 125)

    private class Set(id: String, initial: Int = 0) {
        val counter = requireNotNull(ExerciseVision.byId(id)).newCounter(initial)
        var time = 0L
        fun hold(vararg poses: PosePerson): Int {
            var count = 0
            repeat(7) { count = counter.observe(poses.toList(), time).reps; time += 100 }
            return count
        }
    }
    @Test fun pushUpCreditsTheReturnAndIgnoresStartingHalfway() {
        val set = Set("push-up")
        assertEquals(0, set.hold(pushLow)); assertEquals(0, set.hold(plank))
        assertEquals(0, set.hold(pushLow)); assertEquals(1, set.hold(plank))
        assertEquals(1, set.hold(plank))
    }
    @Test fun pullUpCreditsTheTopAndNeedsAnotherHangToRearm() {
        val set = Set("pull-up")
        assertEquals(0, set.hold(pullHigh)); assertEquals(0, set.hold(hang))
        assertEquals(1, set.hold(pullHigh)); assertEquals(1, set.hold(pullHigh))
        assertEquals(1, set.hold(hang)); assertEquals(2, set.hold(pullHigh))
    }
    @Test fun wrongOrientationHalfRepsAndChangingCamerasCannotCreditARep() {
        val push = Set("push-up")
        push.hold(hang); push.hold(pullHigh); assertEquals(0, push.hold(hang))
        val pull = Set("pull-up")
        pull.hold(hang); pull.hold(pose(63 to 107, 76 to 68, 60 to 30, 67 to 180))
        assertEquals(0, pull.hold(hang))
        val otherLens = Set("pull-up", 3)
        assertEquals(3, otherLens.hold(pullHigh))
        otherLens.hold(hang); otherLens.hold(pullHigh, pullHigh)
        assertEquals(3, otherLens.hold(pullHigh))
        assertNull(ExerciseVision.forExercise("肩胛引体向上"))
        assertNull(ExerciseVision.forExercise("跪姿俯卧撑"))
    }
}

package com.example.lutielog.pose

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class SquatCounterTest {
    // A rotation of the thigh around a fixed knee produces a known angle in image pixels.
    private fun person(angle: Int, offset: Float = 0f, quality: Float = 0.95f): PosePerson {
        val radians = Math.toRadians(angle.toDouble())
        val knee = Joint(100f + offset, 110f, quality)
        val joints = MutableList(17) { Joint(0f, 0f, 0f) }
        joints[11] = Joint(knee.x + 65 * sin(radians).toFloat(), knee.y + 65 * cos(radians).toFloat(), quality)
        joints[13] = knee
        joints[15] = Joint(knee.x, knee.y + 65, quality)
        return PosePerson(BodyBox(offset, 0f, offset + 200, 200f), joints)
    }

    private class Trial(val counter: CycleCounter = CycleCounter()) {
        var time = 0L
        var result = CountReading(0, "")
        fun frames(people: List<PosePerson>, count: Int = 6) {
            repeat(count) { result = counter.observe(people, time); time += 100 }
        }
    }

    @Test fun twoCyclesAndAHeldBottomDoNotDoubleCount() {
        val trial = Trial()
        val top = listOf(person(171))
        val low = listOf(person(84))
        trial.frames(top); trial.frames(low, 16); trial.frames(top, 12)
        assertEquals(1, trial.result.reps)
        trial.frames(low); trial.frames(top)
        assertEquals(2, trial.result.reps)
    }

    @Test fun partialRepsBriefJitterAndStartingAtBottomDoNotCount() {
        val trial = Trial()
        trial.frames(listOf(person(75))); trial.frames(listOf(person(170)))
        trial.frames(listOf(person(115))); trial.frames(listOf(person(170)))
        trial.frames(listOf(person(85)), 1); trial.frames(listOf(person(170)))
        assertEquals(0, trial.result.reps)
    }

    @Test fun longLossAndAnUnseenTimeGapRequireANewStandingStart() {
        val trial = Trial()
        val top = listOf(person(168))
        val low = listOf(person(80))
        trial.frames(top); trial.frames(low); trial.frames(emptyList(), 9); trial.frames(top)
        assertEquals(0, trial.result.reps)
        trial.frames(low); trial.time += 900; trial.frames(top)
        assertEquals(0, trial.result.reps)
        trial.frames(low); trial.frames(top)
        assertEquals(1, trial.result.reps)
    }

    @Test fun briefLowConfidenceCanRecoverButNeverCountsItself() {
        val trial = Trial()
        trial.frames(listOf(person(170))); trial.frames(listOf(person(82)))
        trial.frames(listOf(person(170, quality = 0.1f)), 2)
        assertNull(trial.result.angle)
        trial.frames(listOf(person(170)))
        assertEquals(1, trial.result.reps)
    }

    @Test fun changingSubjectOrSeeingTwoPeopleCancelsTheIncompleteRep() {
        val trial = Trial()
        trial.frames(listOf(person(170))); trial.frames(listOf(person(80)))
        trial.frames(listOf(person(170, 400f)))
        assertEquals(0, trial.result.reps)
        trial.frames(listOf(person(80, 400f)))
        trial.frames(listOf(person(80, 400f), person(170)), 1)
        trial.frames(listOf(person(170, 400f)))
        assertEquals(0, trial.result.reps)
    }

    @Test fun sameTimestampCannotMeetTheDwellTime() {
        val trial = Trial()
        trial.frames(listOf(person(168)))
        repeat(40) { trial.counter.observe(listOf(person(75)), trial.time) }
        trial.frames(listOf(person(168)))
        assertEquals(0, trial.result.reps)
    }

    @Test fun zeroLengthLegAndOtherSquatVariationsAreExcluded() {
        val joint = Joint(5f, 8f, 1f)
        assertNull(jointAngle(joint, joint, joint))
        assertNotNull(ExerciseVision.forExercise("徒手深蹲"))
        assertNull(ExerciseVision.forExercise("深蹲跳"))
        assertNull(ExerciseVision.forExercise("杠铃深蹲"))
    }
}

package com.example.lutielog.pose

import org.junit.Assert.*
import org.junit.Test

class FormScoringTest {
    private fun joint(x: Number, y: Number) = Joint(x.toFloat(), y.toFloat(), 0.99f)
    private fun pose(vararg joints: Pair<Int, Joint>): PosePerson {
        val body = MutableList(17) { Joint(0f, 0f, 0f) }
        joints.forEach { (index, point) -> body[index] = point }
        return PosePerson(BodyBox(0f, 0f, 320f, 350f), body)
    }
    private class Trial(movement: Movement) {
        val counter = CycleCounter(0, movement).apply { configureScoring(level = true, sideView = true) }
        var reading = CountReading(0, "")
        var t = 0L
        fun hold(body: PosePerson, frames: Int = 8) {
            repeat(frames) {
                reading = counter.observe(listOf(body), t)
                t += 100
            }
        }
    }
    private fun push(bent: Boolean, ankle: Boolean = true): PosePerson {
        val x = if (bent) 90 else 60
        val y = if (bent) 80 else 50
        return pose(5 to joint(x,y), 7 to joint(60,80), 9 to joint(60,110), 11 to joint(x+100, y+14.4),
            15 to if (ankle) joint(x+200,y) else Joint(0f,0f,0f))
    }

    @Test fun pushupReproducesWeightedExampleAndRejectsMissingAnkle() {
        val trial = Trial(Movement.PUSHUP)
        trial.hold(push(false), 4)
        assertTrue(trial.reading.hint.contains("评分基准"))
        trial.hold(push(false), 10)
        assertEquals(Movement.PUSHUP.ready, trial.reading.hint)
        trial.hold(push(true)); trial.hold(push(false))
        val rep = trial.reading.form.rows.single()
        assertEquals(84, rep.total)
        assertEquals(60.0, requireNotNull(rep.metrics[2].score), 0.1)
        trial.hold(push(true, ankle = false)); trial.hold(push(false))
        assertEquals(2, trial.reading.reps)
        val obscured = trial.reading.form.rows.last()
        assertNotNull(obscured.metrics[0].score)
        assertNull(obscured.metrics[2].score)
        assertNull(obscured.total)
    }

    @Test fun squatScoresDepthExtensionAndRiseWithoutPenalisingAStableTorsoAngle() {
        val top = pose(5 to joint(220,80), 11 to joint(200,155), 13 to joint(200,220), 15 to joint(200,285))
        val bottom = pose(5 to joint(155,145), 11 to joint(135,220), 13 to joint(200,220), 15 to joint(200,285))
        val trial = Trial(Movement.SQUAT)
        trial.hold(top, 14); trial.hold(bottom)
        for (rise in 5..60 step 5) trial.hold(pose(5 to joint(155+rise,145-rise), 11 to joint(135+rise,220-rise),
            13 to joint(200,220), 15 to joint(200,285)), 1)
        trial.hold(top)
        assertEquals(100, trial.reading.form.rows.single().total)
        trial.counter.configureScoring(level = false, sideView = true)
        trial.hold(top,14); trial.hold(bottom); trial.hold(top)
        val tilted = trial.reading.form.rows.last()
        assertNull(tilted.metrics[0].score)
        assertNotNull(tilted.metrics[1].score)
        assertEquals(2, trial.reading.form.rows.size)
    }

    private val hang = pose(5 to joint(60,110), 7 to joint(60,70), 9 to joint(60,30), 11 to joint(65,185))
    private val high = pose(5 to joint(71,51), 7 to joint(97,75), 9 to joint(60,30), 11 to joint(65,125))

    @Test fun pullupRetainsProvisionalTopAndSettlesOnlyOnAnObservedReturn() {
        val trial = Trial(Movement.PULLUP)
        trial.hold(hang,14); trial.hold(high)
        val pending = trial.reading.form.rows.single()
        assertEquals(1, trial.reading.reps)
        assertTrue(pending.pendingReturn)
        assertNull(pending.total)
        assertNotNull(pending.metrics[1].score)
        trial.hold(hang)
        assertEquals(100, trial.reading.form.rows.single().total)
        trial.hold(high)
        trial.counter.resetTracking()
        trial.hold(hang,14)
        assertEquals(2, trial.reading.reps)
        assertTrue(trial.reading.form.rows.last().pendingReturn)
        assertEquals(100, trial.reading.form.rows.first().total)
    }

    @Test fun halfRepTracksSeparatelyAndShortStartCannotInventCalibration() {
        val partial = pose(5 to joint(90,64), 7 to joint(60,80), 9 to joint(60,110), 11 to joint(190,64), 15 to joint(290,64))
        val trial = Trial(Movement.PUSHUP)
        trial.hold(push(false),14); trial.hold(partial); trial.hold(push(false))
        assertEquals(0, trial.reading.reps)
        assertEquals(1, trial.reading.form.partialCount)
        assertTrue(trial.reading.form.partialRows.single().partial)
        assertNull(trial.reading.form.partialRows.single().total)
        assertNotNull(trial.reading.form.partialRows.single().metrics.first().score)
        trial.counter.resetTracking()
        trial.hold(push(false),4); trial.hold(push(true)); trial.hold(push(false))
        assertEquals(1, trial.reading.reps)
        val rep = trial.reading.form.rows.single()
        assertNull(rep.metrics[1].score)
        assertNull(rep.total)
    }

    @Test fun groupRequiresThreeCompleteScoresAndSeventyPercentCoverage() {
        val trial = Trial(Movement.PUSHUP)
        trial.hold(push(false),14)
        repeat(3) { trial.hold(push(true)); trial.hold(push(false)) }
        val report = trial.reading.form
        assertEquals(84, report.average(3))
        assertEquals(84, report.average(4))
        assertNull(report.average(5))
        assertNull(report.average(2))
        assertTrue(requireNotNull(report.feedback()).contains("髋低于"))
    }

    @Test fun reacquiredPersonCannotInheritTheOtherSidesCalibration() {
        val trial = Trial(Movement.PUSHUP)
        trial.hold(push(false), 14)
        trial.t += 800
        fun rightPose(bent: Boolean): PosePerson {
            val body = push(bent)
            val right = MutableList(17) { Joint(0f, 0f, 0f) }
            for (left in listOf(5, 7, 9, 11, 15)) right[left + 1] = body.joints[left]
            return body.copy(joints = right)
        }
        trial.hold(rightPose(false), 4); trial.hold(rightPose(true)); trial.hold(rightPose(false))
        val rep = trial.reading.form.rows.single()
        assertNull(rep.metrics[1].score)
        assertNotNull(rep.metrics[2].score)
    }
}

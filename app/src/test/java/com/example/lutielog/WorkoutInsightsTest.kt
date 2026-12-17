package com.example.lutielog

import com.example.lutielog.data.MetricSpec
import com.example.lutielog.data.entity.*
import com.example.lutielog.ui.screen.body.dailyWeights
import com.example.lutielog.ui.screen.stats.exerciseChanges
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WorkoutInsightsTest {
    @Test fun weightDaysUseLocalDatesAndRetainBothMeasurements() {
        val t = Instant.parse("2026-12-01T16:00:00Z").toEpochMilli()
        fun entry(id: Long, offset: Long, kg: Double) = BodyWeight(id = id, weightKg = kg, measuredAt = t + offset)
        val days = dailyWeights(listOf(entry(1, -1000, 60.0), entry(2, 0, 62.0),
            entry(3, 1000, 64.0), entry(4, 5 * 86400000L, 61.0)), ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf("2026-12-01", "2026-12-02", "2026-12-07"), days.map { it.date.toString() })
        assertEquals(63.0, days[1].averageKg, 0.001)
        assertEquals(listOf(3L, 2L), days[1].records.map { it.id })
    }

    @Test fun comparesTwoFinishedVisitsAtSharedLoad() {
        val ex = Exercise(id = 1, name = "卧推", muscleGroup = "胸")
        fun row(session: Long, kg: Double, reps: Int, type: String = "normal") =
            WorkoutSet(sessionId = session, exerciseId = 1, weightKg = kg, reps = reps, setType = type)
        val sessions = listOf(WorkoutSession(id = 1, startTime = 10, endTime = 15),
            WorkoutSession(id = 2, startTime = 20, endTime = 25), WorkoutSession(id = 3, startTime = 30))
        val rows = listOf(row(1, 40.0, 8), row(2, 40.0, 10), row(2, 45.0, 5),
            row(2, 40.0, 18, "warmup"), row(3, 40.0, 20))
        val result = exerciseChanges(sessions, rows, listOf(ex)).single()
        assertEquals("40kg×8", result.before)
        assertEquals("40kg×10", result.after)
    }

    @Test fun reusePreservesFractionalLoadsAndSubKilometreDistances() {
        val set = WorkoutSet(sessionId = 1, exerciseId = 1, weightKg = 21.25, reps = 8, distanceM = 400.0)
        assertEquals(mapOf("weight" to "21.25", "reps" to "8"), MetricSpec.inputsFor(set, "weight,reps"))
        assertEquals("0.4", MetricSpec.inputsFor(set, "dist_km")["dist_km"])
        assertEquals("400", MetricSpec.inputsFor(set, "dist_m")["dist_m"])
    }
}

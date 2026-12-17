package com.example.lutielog.ui.screen.train

import android.content.SharedPreferences
import com.example.lutielog.data.entity.Exercise
import com.example.lutielog.data.entity.WorkoutSet
import org.json.JSONArray
import org.json.JSONObject

/** Room owns the recorded sets. This draft keeps only their screen grouping and pending inputs. */
class TrainingDraft(private val preferences: SharedPreferences) {
    private val key = "open_workout"

    fun save(state: TrainUiState, timerEndsAt: Long) {
        val id = state.sessionId ?: return
        val groups = JSONArray()
        state.completedGroups.forEach { group -> groups.put(JSONArray(group.sets.map { it.id })) }
        val json = JSONObject().apply {
            put("session", id)
            put("slot", state.slotIndex)
            put("exercise", state.selectedExercise?.id ?: 0)
            put("partner", state.supersetPartner?.id ?: 0)
            put("active", state.activeExerciseId ?: 0)
            put("groups", groups)
            put("target", state.targetSetCount)
            put("countDialog", state.showSetCountDialog)
            put("countInput", state.setCountInput)
            put("inputs", JSONObject(state.metricInputs))
            state.pendingPoseScore?.let { score ->
                state.activeExerciseId?.let { active ->
                    put("scoreExercise", active)
                    put("scoreSet", state.poseSetKey(active))
                    put("score", score)
                }
            }
            put("setType", state.setType)
            put("rest", state.restSeconds)
            put("timerEndsAt", if (state.timerRunning) timerEndsAt else 0L)
            put("pausedSeconds", if (state.timerRunning) 0 else state.timerSeconds)
        }.toString()
        if (preferences.getString(key, null) != json) preferences.edit().putString(key, json).apply()
    }

    fun clear() = preferences.edit().remove(key).apply()

    fun restore(sessionId: Long, records: List<WorkoutSet>, exercises: List<Exercise>): Pair<TrainUiState, Int> {
        val saved = preferences.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.takeIf { it.optLong("session") == sessionId }
        val catalog = exercises.associateBy { it.id }
        val main = catalog[if (saved == null) records.lastOrNull()?.exerciseId else saved.optLong("exercise")]
        val partner = catalog[saved?.optLong("partner")]
        val remaining = records.associateBy { it.id }.toMutableMap()
        val groups = mutableListOf<ExerciseGroup>()
        fun archive(sets: List<WorkoutSet>) {
            val exercise = catalog[sets.firstOrNull()?.exerciseId] ?: return
            groups.add(ExerciseGroup(groups.size + 1L, exercise, sets))
        }
        val archived = saved?.optJSONArray("groups")
        for (index in 0 until (archived?.length() ?: 0)) {
            val ids = archived?.optJSONArray(index) ?: continue
            archive((0 until ids.length()).mapNotNull { remaining.remove(ids.optLong(it)) })
        }
        val (activeSets, otherSets) = remaining.values.partition {
            it.exerciseId == main?.id || it.exerciseId == partner?.id
        }
        otherSets.groupBy { it.exerciseId }.values.forEach(::archive)
        val rawInputs = saved?.optJSONObject("inputs") ?: JSONObject()
        val target = saved?.optInt("target", 4)?.coerceIn(1, 20) ?: 4
        val rest = saved?.optInt("rest", 90) ?: 90
        val ms = (saved?.optLong("timerEndsAt") ?: 0L) - System.currentTimeMillis()
        val secondsToRun = ((ms.coerceAtLeast(0) + 999) / 1000).coerceAtMost(rest.toLong()).toInt()
        val state = TrainUiState(
            ready = true, slotIndex = saved?.optInt("slot") ?: 0, sessionId = sessionId, isTraining = true, selectedExercise = main,
            supersetPartner = partner, activeExerciseId = if (partner != null && partner.id == saved?.optLong("active")) partner.id else main?.id,
            currentSets = activeSets, completedGroups = groups, exercises = exercises,
            targetSetCount = target, setCountInput = saved?.optString("countInput", target.toString()) ?: target.toString(),
            showSetCountDialog = main != null && saved?.optBoolean("countDialog") == true,
            showExercisePicker = main == null && records.isEmpty(),
            metricInputs = rawInputs.keys().asSequence().associateWith { rawInputs.getString(it) },
            restSeconds = rest, timerSeconds = saved?.optInt("pausedSeconds") ?: 0,
            setType = saved?.optString("setType", "normal") ?: "normal"
        )
        val active = state.activeExerciseId
        val score = saved?.optString("score")?.takeIf {
            it.isNotEmpty() && active != null && active == saved.optLong("scoreExercise") &&
                state.poseSetKey(active) == saved.optString("scoreSet")
        }
        return state.copy(pendingPoseScore = score) to secondsToRun
    }
}

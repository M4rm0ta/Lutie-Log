package com.example.lutielog.ui.screen.train

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.os.SystemClock
import com.example.lutielog.data.MetricInputType
import com.example.lutielog.data.MetricSpec
import com.example.lutielog.data.entity.Exercise
import com.example.lutielog.data.entity.WorkoutSet
import com.example.lutielog.pose.ExerciseVision
import com.example.lutielog.pose.PoseScoreRecord
import com.example.lutielog.timer.RestAlarms
import com.example.lutielog.timer.RestDeadline
import com.example.lutielog.data.repository.WorkoutRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// 一个已完成动作及其全部组记录
data class ExerciseGroup(
    val groupId: Long,             // 组内唯一标识，避免同一动作重复完成时 LazyColumn key 冲突
    val exercise: Exercise,
    val sets: List<WorkoutSet>
)

// 待撤销的删除
data class PendingUndo(val set: WorkoutSet)

data class TrainUiState(
    val ready: Boolean = false,
    val rotation: RotationDay? = null,
    val slotIndex: Int = 0,
    val referenceSet: WorkoutSet? = null,
    val savingSet: Boolean = false,
    val sessionId: Long? = null,
    val isTraining: Boolean = false,
    val selectedExercise: Exercise? = null,
    val supersetPartner: Exercise? = null, // 超级组伙伴动作
    val activeExerciseId: Long? = null,    // 当前正在录入的动作（普通模式=selectedExercise）
    val exercises: List<Exercise> = emptyList(),
    val searchQuery: String = "",
    val currentSets: List<WorkoutSet> = emptyList(), // 未归档的组（超级组时含两个动作）
    val completedGroups: List<ExerciseGroup> = emptyList(),
    // 动态录入输入：metric key -> 文本
    val metricInputs: Map<String, String> = emptyMap(),
    val pendingPoseScore: String? = null,
    val setType: String = "normal",        // 当前待录入组类型：normal/warmup/drop
    val restSeconds: Int = 90,             // 当前动作休息时长
    val timerRunning: Boolean = false,
    val timerSeconds: Int = 0,
    val defaultRestSeconds: Int = 90,
    val showExercisePicker: Boolean = false,
    val pickingPartner: Boolean = false,   // 弹窗是否用于选超级组伙伴
    val showSetCountDialog: Boolean = false,
    val targetSetCount: Int = 4,
    val setCountInput: String = "4",
    val isFinishing: Boolean = false,
    val pendingUndo: PendingUndo? = null
)

internal fun TrainUiState.poseSetKey(exerciseId: Long): String {
    val activeIds = currentSets.filter { it.exerciseId == exerciseId }.map { it.id }.sorted()
    return "${completedGroups.size}/${activeIds.joinToString(",")}"
}

class TrainViewModel internal constructor(private val repository: WorkoutRepository, private val draft: TrainingDraft,
    private val alarms: RestAlarms) : ViewModel() {

    private val _uiState = MutableStateFlow(TrainUiState())
    val uiState: StateFlow<TrainUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    // 已完成动作组的自增序号，保证每个 ExerciseGroup 的 groupId 唯一
    private var groupSeq = 0L
    // 倒计时结束时刻（基于 SystemClock.elapsedRealtime，灭屏/后台仍真实流逝，不受改系统时间影响）
    private var deadline: RestDeadline? = null
    init {
        viewModelScope.launch {
            val session = repository.resumeSession()
            if (session != null) {
                val exercises = repository.allExercises.first()
                val records = repository.getSetsBySessionOnce(session.id)
                val (restored, seconds) = draft.restore(session.id, records, exercises)
                groupSeq = restored.completedGroups.maxOfOrNull { it.groupId } ?: 0
                _uiState.value = restored.copy(rotation = rotationDays.find { it.title == session.title })
                if (alarms.knowsSession(session.id)) {
                    alarms.active()?.let { ticket ->
                        if (remaining(ticket) > 0) {
                            alarms.resume(ticket)
                            displayTimer(ticket)
                        } else if (SystemClock.elapsedRealtime() - ticket.elapsed > 2000) {
                            // A force-stopped or upgraded app can retain a ticket after Android removed the alarm.
                            alarms.cancel()
                        }
                    }
                } else {
                    alarms.cancel()
                    if (seconds > 0) startTimer(seconds)
                }
                activeExerciseOf(restored)?.let { prefillFromLast(it, fill = false) }
            } else {
                alarms.cancel()
                draft.clear()
                _uiState.value = _uiState.value.copy(ready = true)
            }
            uiState.collect { if (it.isTraining && !it.isFinishing) draft.save(it, deadline?.wall ?: 0) }
        }
        viewModelScope.launch {
            repository.allExercises.collect { exercises ->
                _uiState.value = _uiState.value.copy(exercises = exercises)
            }
        }
    }

    // 当前激活的动作（超级组时可能是伙伴）
    private fun activeExerciseOf(state: TrainUiState): Exercise? {
        val main = state.selectedExercise ?: return null
        val partner = state.supersetPartner
        return if (state.activeExerciseId != null && state.activeExerciseId == partner?.id) partner else main
    }

    fun startTraining(exercise: Exercise? = null, rotation: RotationDay? = null) {
        val state = _uiState.value
        if (!state.ready || state.isTraining || state.isFinishing) return
        _uiState.value = state.copy(ready = false)
        viewModelScope.launch {
            val sessionId = repository.startSession(rotation?.title.orEmpty())
            _uiState.value = _uiState.value.copy(
                sessionId = sessionId, ready = true, rotation = rotation,
                isTraining = true,
                showExercisePicker = exercise == null
            )
            if (rotation != null) applySlot(0) else if (exercise != null) selectExercise(exercise)
        }
    }

    private fun applySlot(index: Int) {
        val state = _uiState.value
        val slot = state.rotation?.slots?.getOrNull(index) ?: return
        val main = state.exercises.find { it.name == slot.main }
        _uiState.value = state.copy(slotIndex = index, selectedExercise = main, activeExerciseId = main?.id,
            targetSetCount = slot.sets, metricInputs = mapOf("reps" to slot.reps.toString()),
            restSeconds = slot.rest, showSetCountDialog = false, showExercisePicker = main == null,
            referenceSet = null, pendingPoseScore = null)
        if (main != null) prefillFromLast(main, fill = false)
    }

    fun swapPlannedExercise() {
        val state = _uiState.value
        val slot = state.rotation?.slots?.getOrNull(state.slotIndex) ?: return
        val old = state.selectedExercise ?: return
        if (state.savingSet || state.isFinishing || state.supersetPartner != null) return
        val remaining = state.targetSetCount - state.currentSets.size
        if (remaining < 1) return
        val name = if (old.name == slot.main) slot.backup else slot.main
        val next = state.exercises.find { it.name == name } ?: return
        val groups = if (state.currentSets.isEmpty()) state.completedGroups else
            state.completedGroups + ExerciseGroup(++groupSeq, old, state.currentSets)
        _uiState.value = state.copy(selectedExercise = next, activeExerciseId = next.id, completedGroups = groups,
            currentSets = emptyList(), targetSetCount = remaining, pendingPoseScore = null, referenceSet = null,
            pendingUndo = null, metricInputs = mapOf("reps" to (state.metricInputs["reps"] ?: slot.reps.toString())))
        prefillFromLast(next, fill = false)
    }

    // 用户主动点"添加下一个动作"才打开弹窗
    fun addNextExercise() {
        _uiState.value = _uiState.value.copy(showExercisePicker = true, pickingPartner = false)
    }

    fun selectExercise(exercise: Exercise) {
        val state = _uiState.value
        // 正在为超级组选伙伴
        if (state.pickingPartner) {
            setPartner(exercise)
            return
        }
        skipTimer()
        val single = exercise.trackMode == "single"
        _uiState.value = _uiState.value.copy(
            selectedExercise = exercise,
            pendingPoseScore = null,
            referenceSet = null,
            supersetPartner = null,
            activeExerciseId = exercise.id,
            restSeconds = exercise.restSec,
            setType = "normal",
            showExercisePicker = false,
            // 有氧单条：不询问组数，直接进入录入，目标条数固定 1
            showSetCountDialog = !single,
            targetSetCount = if (single) 1 else state.targetSetCount,
            setCountInput = state.targetSetCount.toString(),
            metricInputs = emptyMap(),
            currentSets = emptyList()
        )
        if (single) prefillFromLast(exercise)
    }

    // 进入超级组：标记下次弹窗用于选伙伴
    fun startPickingPartner() {
        if (_uiState.value.savingSet) return
        _uiState.value = _uiState.value.copy(showExercisePicker = true, pickingPartner = true)
    }

    private fun setPartner(exercise: Exercise) {
        _uiState.value = _uiState.value.copy(
            supersetPartner = exercise,
            pendingPoseScore = null,
            activeExerciseId = _uiState.value.selectedExercise?.id,
            showExercisePicker = false,
            pickingPartner = false,
            metricInputs = emptyMap(),
            setType = "normal"
        )
    }

    // 取消超级组（伙伴已记录的组保留、随后归档）
    fun removePartner() {
        val state = _uiState.value
        val partner = state.supersetPartner ?: return
        if (state.savingSet) return
        val (partnerSets, mainSets) = state.currentSets.partition { it.exerciseId == partner.id }
        val groups = if (partnerSets.isEmpty()) state.completedGroups
            else state.completedGroups + ExerciseGroup(++groupSeq, partner, partnerSets)
        _uiState.value = state.copy(supersetPartner = null, activeExerciseId = state.selectedExercise?.id,
            currentSets = mainSets, completedGroups = groups, metricInputs = emptyMap(), referenceSet = null,
            pendingUndo = null, pendingPoseScore = null)
        state.selectedExercise?.let { prefillFromLast(it, fill = false) }
    }

    // 超级组：在主动作/伙伴间切换录入
    fun toggleActiveExercise() {
        val state = _uiState.value
        if (state.savingSet) return
        val main = state.selectedExercise ?: return
        val partner = state.supersetPartner ?: return
        val newExercise = if (state.activeExerciseId == partner.id) main else partner
        _uiState.value = state.copy(
            activeExerciseId = newExercise.id,
            pendingPoseScore = null,
            metricInputs = emptyMap(),
            setType = "normal",
            restSeconds = newExercise.restSec,
            referenceSet = null
        )
        prefillFromLast(newExercise, fill = false)
    }

    fun confirmSetCount() {
        val count = _uiState.value.setCountInput.toIntOrNull() ?: 4
        val finalCount = count.coerceIn(1, 20)
        val exercise = _uiState.value.selectedExercise
        _uiState.value = _uiState.value.copy(
            targetSetCount = finalCount,
            pendingPoseScore = null,
            showSetCountDialog = false,
            currentSets = emptyList(),
            metricInputs = emptyMap()
        )
        exercise?.let { prefillFromLast(it) }
    }

    // 组数弹窗点"返回"：关掉组数弹窗、清空已选动作、回到动作选择
    fun cancelSetCount() {
        _uiState.value = _uiState.value.copy(
            showSetCountDialog = false,
            selectedExercise = null,
            pendingPoseScore = null,
            activeExerciseId = null,
            currentSets = emptyList(),
            metricInputs = emptyMap(),
            showExercisePicker = true
        )
    }

    fun updateSetCountInput(value: String) {
        _uiState.value = _uiState.value.copy(setCountInput = value.filter { it.isDigit() }.take(2))
    }

    fun closeExercisePicker() {
        _uiState.value = _uiState.value.copy(showExercisePicker = false, pickingPartner = false)
    }

    fun updateSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    // 切换当前待录入组类型
    fun setSetType(type: String) {
        _uiState.value = _uiState.value.copy(setType = type)
    }

    // 调整休息时长并记忆到当前动作（超级组时可能是伙伴）
    fun adjustRestSeconds(seconds: Int) {
        val state = _uiState.value
        val target = activeExerciseOf(state)
        _uiState.value = state.copy(restSeconds = seconds)
        if (target != null && target.restSec != seconds) {
            viewModelScope.launch { runCatching { repository.updateExercise(target.copy(restSec = seconds)) } }
        }
    }

    internal fun applyPoseCount(session: Long, exerciseId: Long, setKey: String?, reps: Int, score: String? = null) {
        if (reps !in 1..9999) return
        viewModelScope.launch {
            val state = uiState.first { it.ready || it.isFinishing }
            val exercise = activeExerciseOf(state) ?: return@launch
            if (state.sessionId != session || !state.isTraining || state.isFinishing || state.savingSet ||
                exercise.id != exerciseId || state.poseSetKey(exerciseId) != setKey ||
                ExerciseVision.forExercise(exercise.name) == null || "reps" !in MetricSpec.keys(exercise.metrics)) return@launch
            val matches = score?.takeIf { PoseScoreRecord.decode(it)?.ruleId == ExerciseVision.forExercise(exercise.name)?.id }
            _uiState.value = state.copy(metricInputs = state.metricInputs + ("reps" to reps.toString()), pendingPoseScore = matches)
        }
    }

    // 动态字段输入：按字段类型过滤（整数/小数）
    fun updateMetric(key: String, raw: String) {
        val type = MetricSpec.field(key)?.type
        val filtered = when (type) {
            MetricInputType.INT -> raw.filter { it.isDigit() }.take(4)
            MetricInputType.DECIMAL -> {
                var dot = false
                buildString {
                    for (c in raw.filter { it.isDigit() || it == '.' }) {
                        if (c == '.') {
                            if (dot) continue
                            dot = true
                            append(c)
                        } else {
                            if (dot && toString().substringAfter('.').length >= 2) continue
                            append(c)
                        }
                    }
                }
            }
            else -> raw
        }
        val state = _uiState.value
        _uiState.value = state.copy(
            metricInputs = state.metricInputs + (key to filtered),
            pendingPoseScore = if (key == "reps" && filtered != state.metricInputs[key]) null else state.pendingPoseScore
        )
    }

    fun getFilteredExercises(): List<Exercise> {
        val state = _uiState.value
        val query = state.searchQuery.trim()
        return state.exercises.filter { exercise ->
            (!state.pickingPartner || (exercise.id != state.selectedExercise?.id && exercise.trackMode != "single")) &&
                (exercise.name.contains(query, true) || exercise.muscleGroup.contains(query, true))
        }
    }

    // 开练时预填上次该动作的记录
    private fun prefillFromLast(exercise: Exercise, fill: Boolean = true) {
        val session = _uiState.value.sessionId
        viewModelScope.launch {
            val previous = repository.getPrefillSet(exercise.id) ?: return@launch
            val state = _uiState.value
            if (state.sessionId != session || state.activeExerciseId != exercise.id) return@launch
            _uiState.value = state.copy(
                referenceSet = previous,
                metricInputs = if (fill && state.metricInputs.isEmpty()) MetricSpec.inputsFor(previous, exercise.metrics)
                    else state.metricInputs
            )
        }
    }

    fun reusePrevious() {
        val state = _uiState.value
        val exercise = activeExerciseOf(state) ?: return
        val last = state.currentSets.lastOrNull { it.exerciseId == exercise.id }
            ?: state.referenceSet?.takeIf { it.exerciseId == exercise.id } ?: return
        _uiState.value = state.copy(metricInputs = MetricSpec.inputsFor(last, exercise.metrics), pendingPoseScore = null)
    }

    fun addSet() {
        val state = _uiState.value
        if (state.savingSet || state.isFinishing) return
        val sessionId = state.sessionId ?: return
        val exercise = activeExerciseOf(state) ?: return
        val input = state.metricInputs

        fun text(key: String): String = input[key]?.trim().orEmpty()
        fun intVal(key: String): Int = text(key).toIntOrNull() ?: 0
        fun dblVal(key: String): Double = text(key).toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0

        val weightKg = dblVal("weight")
        val reps = intVal("reps")
        val durationSec = intVal("dur_sec") + (dblVal("dur_min") * 60).roundToInt()
        val distanceM = dblVal("dist_km") * 1000.0 + intVal("dist_m").toDouble()
        val speed = dblVal("speed")
        val incline = dblVal("incline")
        val resistance = intVal("resistance")
        val calories = intVal("calories")

        // 至少填写一个有效指标才允许保存
        val hasAny = weightKg > 0 || reps > 0 || durationSec > 0 || distanceM > 0 ||
                speed > 0 || incline > 0 || resistance > 0 || calories > 0
        if (!hasAny || ("reps" in MetricSpec.keys(exercise.metrics) && exercise.trackMode != "single" && reps <= 0)) return
        _uiState.value = state.copy(savingSet = true)

        viewModelScope.launch {
            // 挂起期间状态可能已变化，统一基于最新状态计算，避免覆盖其他操作
            val latest = _uiState.value
            val set = WorkoutSet(
                sessionId = sessionId,
                exerciseId = exercise.id,
                exerciseName = exercise.name,
                poseScore = state.pendingPoseScore,
                setIndex = nextIndex(latest, exercise.id),
                weightKg = weightKg,
                reps = reps,
                durationSec = durationSec,
                recordType = exercise.recordType,
                setType = latest.setType,
                distanceM = distanceM,
                speed = speed,
                incline = incline,
                resistanceLevel = resistance,
                calories = calories
            )
            val newId = repository.insertSet(set)
            val savedSet = set.copy(id = newId)
            val beforeUpdate = _uiState.value
            val newSets = beforeUpdate.currentSets + savedSet

            _uiState.value = beforeUpdate.copy(
                currentSets = newSets,
                pendingPoseScore = null,
                savingSet = false,
                metricInputs = emptyMap(),
                setType = "normal"
            )

            // 是否启动组间歇
            val current = _uiState.value
            val partner = current.supersetPartner
            val shouldRest = when {
                exercise.trackMode == "single" -> false
                partner != null -> {
                    // 超级组：两个动作各完成一组（一轮）才休息
                    val mc = newSets.count { it.exerciseId == current.selectedExercise?.id }
                    val pc = newSets.count { it.exerciseId == partner.id }
                    mc == pc && mc < current.targetSetCount
                }
                else -> newSets.size < current.targetSetCount
            }
            if (shouldRest) {
                // 超级组一轮结束：把当前录入动作重置回主动作，休息后从主动作开始下一轮，
                // 避免 activeExerciseId 停留在伙伴动作、导致下一轮数据记到错误动作上
                if (partner != null && current.selectedExercise != null) {
                    _uiState.value = _uiState.value.copy(
                        activeExerciseId = current.selectedExercise.id,
                        metricInputs = emptyMap()
                    )
                }
                startTimer(current.restSeconds)
            }
        }
    }

    private fun nextIndex(state: TrainUiState, exerciseId: Long): Int {
        val sets = state.completedGroups.flatMap { it.sets } + state.currentSets
        val last = sets.filter { it.exerciseId == exerciseId }.maxOfOrNull { it.setIndex } ?: 0
        val undo = state.pendingUndo?.set?.takeIf { it.exerciseId == exerciseId }?.setIndex ?: 0
        return maxOf(last, undo) + 1
    }

    fun copySet(set: WorkoutSet) {
        val state = _uiState.value
        if (state.savingSet || state.isFinishing || set !in state.currentSets) return
        _uiState.value = state.copy(savingSet = true)
        viewModelScope.launch {
            val copy = set.copy(id = 0, setIndex = nextIndex(state, set.exerciseId), createdAt = System.currentTimeMillis(), poseScore = null)
            val id = repository.insertSet(copy)
            val latest = _uiState.value
            _uiState.value = latest.copy(savingSet = false, currentSets = latest.currentSets + copy.copy(id = id), pendingPoseScore = null)
        }
    }

    fun deleteSet(setId: Long) {
        val state = _uiState.value
        val set = state.currentSets.find { it.id == setId } ?: return
        if (state.savingSet || state.isFinishing) return
        _uiState.value = state.copy(savingSet = true)
        viewModelScope.launch {
            repository.deleteSet(setId)
            val latest = _uiState.value
            _uiState.value = latest.copy(savingSet = false, currentSets = latest.currentSets.filterNot { it.id == setId },
                pendingUndo = PendingUndo(set), pendingPoseScore = null)
        }
    }

    fun undoDelete() {
        val state = _uiState.value
        val set = state.pendingUndo?.set ?: return
        if (state.savingSet || state.isFinishing) return
        _uiState.value = state.copy(savingSet = true, pendingUndo = null)
        viewModelScope.launch {
            repository.insertSet(set)
            val latest = _uiState.value
            _uiState.value = latest.copy(savingSet = false, currentSets = (latest.currentSets + set).sortedBy { it.id }, pendingPoseScore = null)
        }
    }

    fun clearPendingUndo() {
        if (_uiState.value.pendingUndo != null) {
            _uiState.value = _uiState.value.copy(pendingUndo = null)
        }
    }

    fun startTimer(seconds: Int) {
        val session = _uiState.value.sessionId ?: return
        if (seconds <= 0) { skipTimer(); return }
        displayTimer(alarms.start(session, seconds))
    }

    private fun displayTimer(ticket: RestDeadline) {
        timerJob?.cancel()
        deadline = ticket
        _uiState.value = _uiState.value.copy(timerRunning = true, timerSeconds = remaining(ticket))
        timerJob = viewModelScope.launch {
            while (isActive) {
                if (!updateCountdown(ticket)) break
                delay(250L)
            }
        }
    }

    private fun remaining(ticket: RestDeadline) =
        ((ticket.elapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 999L).div(1000L).toInt()

    private fun updateCountdown(ticket: RestDeadline): Boolean {
        val seconds = remaining(ticket)
        if (seconds == 0 && !alarms.exactAllowed && alarms.active()?.token == ticket.token) {
            if (SystemClock.elapsedRealtime() - ticket.elapsed <= 2000) alarms.finish(ticket.token)
            else alarms.cancel()
        }
        _uiState.value = _uiState.value.copy(timerRunning = seconds > 0, timerSeconds = seconds)
        if (seconds == 0) deadline = null
        return seconds > 0
    }

    fun refreshTimerOnResume() { deadline?.let(::updateCountdown) }

    fun pauseTimer() {
        val seconds = deadline?.let(::remaining) ?: _uiState.value.timerSeconds
        timerJob?.cancel()
        alarms.cancel()
        deadline = null
        _uiState.value = _uiState.value.copy(timerRunning = false, timerSeconds = seconds)
    }

    fun skipTimer() {
        timerJob?.cancel()
        alarms.cancel()
        deadline = null
        _uiState.value = _uiState.value.copy(timerRunning = false, timerSeconds = 0)
    }

    // 完成当前动作：归档到已完成列表，不自动弹窗，由用户决定是否继续
    fun finishExercise() {
        val state = _uiState.value
        val main = state.selectedExercise ?: return
        if (state.currentSets.isEmpty() || state.savingSet || state.isFinishing) return

        val groups = state.completedGroups.toMutableList()
        state.currentSets.filter { it.exerciseId == main.id }.takeIf { it.isNotEmpty() }?.let {
            groups.add(ExerciseGroup(++groupSeq, main, it))
        }
        val partner = state.supersetPartner
        if (partner != null) {
            state.currentSets.filter { it.exerciseId == partner.id }.takeIf { it.isNotEmpty() }?.let {
                groups.add(ExerciseGroup(++groupSeq, partner, it))
            }
        }

        _uiState.value = state.copy(
            completedGroups = groups,
            pendingPoseScore = null,
            pendingUndo = null,
            selectedExercise = null,
            supersetPartner = null,
            activeExerciseId = null,
            currentSets = emptyList(),
            metricInputs = emptyMap(),
            setType = "normal",
            timerRunning = false, timerSeconds = 0
        )
        skipTimer()
        if (state.rotation != null) {
            val next = state.slotIndex + 1
            _uiState.value = _uiState.value.copy(slotIndex = next)
            applySlot(next)
        }
    }

    fun finishTraining() {
        val state = _uiState.value
        val sessionId = state.sessionId ?: return
        if (state.savingSet || state.isFinishing) return
        skipTimer()
        _uiState.value = _uiState.value.copy(isFinishing = true)
        viewModelScope.launch {
            repository.finishSession(sessionId)
            timerJob?.cancel()
            // 重置训练相关状态，但保留已加载的动作库（Room Flow 仅在数据变化时才重新发射，
            // 若一并清空会导致下次开始训练时动作列表为空）
            val cachedExercises = _uiState.value.exercises
            draft.clear()
            _uiState.value = TrainUiState(ready = true, exercises = cachedExercises)
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
    }

    companion object {
        internal fun provideFactory(repository: WorkoutRepository, draft: TrainingDraft, alarms: RestAlarms): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TrainViewModel(repository, draft, alarms) as T
                }
            }
    }
}

package com.example.lutielog.pose

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.lutielog.LutieLogApp
import com.example.lutielog.ui.theme.LutieLogTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val VISION_SESSION = "vision.session"
internal const val VISION_EXERCISE = "vision.exercise"
internal const val VISION_SET = "vision.set"
internal const val VISION_RULE = "vision.rule"
internal const val VISION_REPS = "vision.reps"

class PoseCaptureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val exercise = ExerciseVision.byId(intent.getStringExtra(VISION_RULE)) ?: run { finish(); return }
        enableEdgeToEdge()
        val themes = (application as LutieLogApp).themeController
        setContent {
            val theme by themes.activeTheme.collectAsState()
            val follow by themes.followSystem.collectAsState()
            LutieLogTheme(theme, theme.useDarkColors(isSystemInDarkTheme(), follow)) {
                PoseScreen(exercise, this, onCancel = ::finish) { reps, record ->
                    val result = Intent().putExtra(VISION_REPS, reps)
                        .putExtra(VISION_SESSION, intent.getLongExtra(VISION_SESSION, -1))
                        .putExtra(VISION_EXERCISE, intent.getLongExtra(VISION_EXERCISE, -1))
                        .putExtra(VISION_SET, intent.getStringExtra(VISION_SET))
                    record?.putResult(this, result)
                    setResult(Activity.RESULT_OK, result)
                    finish()
                }
            }
        }
    }
}

@Composable
internal fun PoseScreen(exercise: VisionExercise, owner: ComponentActivity, onCancel: () -> Unit,
    onAccept: (Int, PoseScoreRecord?) -> Unit) {
    val context = LocalContext.current
    var source by remember { mutableStateOf<PoseSource?>(null) }
    var frame by remember { mutableStateOf<PoseFrame?>(null) }
    var count by rememberSaveable { mutableIntStateOf(0) }
    val cacheId = rememberSaveable { UUID.randomUUID().toString() }
    val ledger = remember(cacheId) { File(context.cacheDir, "pose-review-$cacheId") }
    val saver = remember(ledger, exercise.id) {
        Saver<FormReport, String>(save = { form ->
            try {
                val data = PoseScoreRecord(exercise.id, count, form).encode()
                if (data.length <= 24_000) data else {
                    ledger.writeText(data)
                    "@file"
                }
            } catch (_: IOException) { null }
        }, restore = { saved ->
            val encoded = if (saved == "@file") runCatching { ledger.readText() }.getOrNull() else saved
            PoseScoreRecord.decode(encoded)?.form
        })
    }
    var report by rememberSaveable(stateSaver = saver) { mutableStateOf(FormReport()) }
    DisposableEffect(ledger, owner) { onDispose { if (owner.isFinishing) ledger.delete() } }
    var wasCapturing by rememberSaveable { mutableStateOf(false) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var lens by remember { mutableStateOf<PoseCamera?>(null) }
    var candidateVideo by rememberSaveable { mutableStateOf<String?>(null) }
    var sideView by rememberSaveable { mutableStateOf(false) }
    var customDepth by rememberSaveable { mutableStateOf(false) }
    var thighDegrees by rememberSaveable { mutableFloatStateOf(0f) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    val captureLock = remember { Mutex() }

    fun start(input: PoseSource) {
        error = null
        saveFailed = false
        candidateVideo = null
        report = FormReport()
        count = 0
        frame = null
        reviewing = false
        lens = null
        wasCapturing = true
        source = input
    }
    fun review() {
        source = null
        frame = null
        lens = null
        manual = count.toString()
        wasCapturing = false
        reviewing = true
    }
    LaunchedEffect(Unit) {
        // Restore completed reps after activity recreation without reopening the camera.
        if (wasCapturing && source == null) review()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) start(PoseSource.Camera())
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { error = null; candidateVideo = uri.toString() }
    }
    val active = source
    val prefs = remember { context.getSharedPreferences("pose_options", 0) }
    var keepFrames by remember { mutableStateOf(prefs.getBoolean("frames", false)) }
    var voice by remember { mutableStateOf(prefs.getBoolean("voice", true)) }
    val speaker = rememberScoreVoice(voice)
    val lastRep = report.rows.lastOrNull()
    val segmentStart = remember(active) { count }
    val finishedRep = lastRep?.takeUnless { it.pendingReturn }
    LaunchedEffect(active, finishedRep?.number, finishedRep?.pendingReturn) {
        if (active != null && finishedRep != null && finishedRep.number == count && count > segmentStart) {
            kotlinx.coroutines.delay(650)
            val final = report.rows.lastOrNull() ?: return@LaunchedEffect
            if (final.number == finishedRep.number) speaker?.say(final.spoken())
        }
    }
    DisposableEffect(active, speaker) { onDispose { speaker?.stop() } }
    val cameraTilt = rememberCameraTilt(owner, active is PoseSource.Camera)
    val isLevel = if (active is PoseSource.Video) active.horizontalDegrees != null else cameraTilt.aligned
    val setup by rememberUpdatedState(FormSetup(isLevel, sideView,
        if (customDepth) sin(Math.toRadians(thighDegrees.toDouble())) else 0.0, keepFrames))
    val viewLabel = if (exercise.id == "pull-up") "机位在斜侧方，可看清身体前后摆动" else "机位在身体侧面，可看清同侧关节"
    DisposableEffect(owner, active) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && active != null) review()
        }
        owner.lifecycle.addObserver(observer)
        if (active != null) owner.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            owner.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    LaunchedEffect(active) {
        if (active == null) return@LaunchedEffect
        try {
            captureLock.withLock {
                val previousSegments = report
                var lastSegment: FormReport? = null
                analyzeSource(context.applicationContext, owner, active, exercise.newCounter(count),
                    onCameraReady = { if (source === active) lens = it }, scoringSetup = { setup }) { result ->
                    withContext(Dispatchers.Main.immediate) {
                        if (source === active) {
                            frame = result
                            count = result.reading.reps
                            if (result.reading.form !== lastSegment) {
                                lastSegment = result.reading.form
                                report = previousSegments.merge(result.reading.form)
                            }
                        }
                    }
                }
            }
            if (source == active) review()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e("PoseCapture", "Unable to analyze selected source", failure)
            if (source == active) {
                error = if (active is PoseSource.Video) "视频读取或分析中断，可以换一个本地视频重试。"
                    else "相机或姿态模型未能启动，请检查相机权限或改用本地视频。"
                if (count > 0) review() else { source = null; frame = null; wasCapturing = false }
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(exercise.captureTitle, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold)
                TextButton(onClick = onCancel) { Text("返回训练") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when {
                active != null -> {
                    val latest = frame
                    val liveLens = lens.takeIf { active is PoseSource.Camera }
                    Box(Modifier.fillMaxWidth().heightIn(max = 370.dp).aspectRatio(0.88f)
                        .then(if (liveLens == null) Modifier else Modifier.pointerInput(liveLens) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) {
                                        liveLens.zoomBy(event.calculateZoom())
                                        event.changes.forEach { it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        })
                        .clip(RoundedCornerShape(18.dp)).background(Color(0xff121616)), contentAlignment = Alignment.Center) {
                        if (latest == null) Text("正在准备画面…", color = Color.White)
                        else SkeletonView(latest)
                    }
                    if (liveLens != null) {
                        val zoom by liveLens.zoom.collectAsState()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(String.format(Locale.ROOT, "%.1f×", zoom.ratio), style = MaterialTheme.typography.labelLarge)
                            Slider(value = ln(zoom.ratio), onValueChange = { liveLens.zoomTo(exp(it)) },
                                valueRange = ln(zoom.min)..ln(zoom.max), modifier = Modifier.weight(1f)
                                    .semantics { contentDescription = "镜头缩放" })
                            if (liveLens.canFlip) TextButton(onClick = {
                                lens = null
                                frame = null
                                sideView = false
                                source = PoseSource.Camera(preferFront = !liveLens.front)
                            }) { Text(if (liveLens.front) "切到后置" else "切到前置") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("${count} 次", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                        latest?.reading?.angle?.let { Text("${exercise.angleLabel} ${it}°", style = MaterialTheme.typography.titleMedium) }
                    }
                    Text(latest?.reading?.hint?.let(::shortPoseHint) ?: "准备中")
                    if (active is PoseSource.Camera) {
                        Text(when {
                            cameraTilt.degrees == null -> "水平参照不可用"
                            isLevel -> "手机已调平"
                            else -> "手机侧倾 ${cameraTilt.degrees}°，请调至 5° 以内"
                        }, style = MaterialTheme.typography.bodySmall)
                        CheckOption(viewLabel, sideView) { sideView = it }
                    }
                    report.rows.lastOrNull()?.let { last ->
                        Text("第 ${last.number} 次 · " + (last.total?.let { "$it 分" }
                            ?: if (last.pendingReturn) "等待回落" else "部分可评"), fontWeight = FontWeight.SemiBold)
                    }
                    latest?.durationMs?.let { total ->
                        Text("视频进度  ${latest.timeMs / 1000} / ${(total + 999) / 1000} 秒",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(onClick = ::review) { Text("结束并核对") }
                }
                reviewing -> {
                    Text("识别到 ${count} 次", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("回填后点「完成本组」保存")
                    OutlinedTextField(value = manual, onValueChange = { manual = it.filter { c -> c in '0'..'9' }.take(4) },
                        singleLine = true, label = { Text("本组次数") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    val reps = manual.toIntOrNull()
                    Button(enabled = reps != null && reps in 1..9999, onClick = {
                        if (reps != null) {
                            try {
                                onAccept(reps, if (report.rows.isEmpty() && report.partialCount == 0) null else PoseScoreRecord(exercise.id, count, report))
                            } catch (_: IOException) {
                                saveFailed = true
                                error = "评分明细暂时无法保存，可以重试或仅回填次数。"
                            }
                        }
                    }) { Text("回填次数") }
                    if (saveFailed && reps != null && reps in 1..9999)
                        TextButton(onClick = { onAccept(reps, null) }) { Text("仅回填次数") }
                    FormReview(report, count, reps ?: count)
                    TextButton(onClick = { reviewing = false; error = null }) { Text("重新识别") }
                }
                candidateVideo != null -> {
                    val uri = Uri.parse(requireNotNull(candidateVideo))
                    CheckOption(viewLabel, sideView) { sideView = it }
                    VideoReference(uri, onStart = { start(PoseSource.Video(uri, it)) }, onCancel = { candidateVideo = null })
                }
                else -> {
                    Text(exercise.exerciseName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(exercise.cameraGuide, style = MaterialTheme.typography.bodyLarge)
                    Text("拍摄时先保持起始姿势约 1 秒，建立本组评分基准。")
                    CheckOption(viewLabel, sideView) { sideView = it }
                    CheckOption("保留骨架关键帧", keepFrames) { keepFrames = it; prefs.edit().putBoolean("frames", it).apply() }
                    CheckOption("评分语音", voice) { voice = it; prefs.edit().putBoolean("voice", it).apply() }
                    if (speaker?.ready == false) Text("请在系统中启用中文语音")
                    if (exercise.id == "bodyweight-squat") {
                        CheckOption("使用教师指定的深蹲深度", customDepth) { customDepth = it }
                        if (customDepth) {
                            Text("最低点大腿高于水平线 ${thighDegrees.roundToInt()}°")
                            Slider(thighDegrees, onValueChange = { thighDegrees = it.roundToInt().toFloat() }, valueRange = 0f..40f)
                        }
                    }
                    Button(onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                            start(PoseSource.Camera())
                        else permission.launch(Manifest.permission.CAMERA)
                    }) { Text("打开相机") }
                    OutlinedButton(onClick = { picker.launch(arrayOf("video/*")) }) { Text("选择本地视频") }
                    if (denied) {
                        Text("相机权限尚未开启，仍可选择视频。")
                        TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null))) }) { Text("打开应用设置") }
                    }
                    Text("画面仅在手机上分析，相机画面不录制。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val connections = listOf(5 to 6, 5 to 7, 7 to 9, 6 to 8, 8 to 10, 5 to 11, 6 to 12, 11 to 12,
    11 to 13, 13 to 15, 12 to 14, 14 to 16)

@Composable
private fun SkeletonView(frame: PoseFrame) {
    val bitmap = remember(frame.bitmap) { frame.bitmap.asImageBitmap() }
    Canvas(Modifier.fillMaxSize()) {
        val factor = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val left = (size.width - bitmap.width * factor) / 2
        val top = (size.height - bitmap.height * factor) / 2
        withTransform({
            translate(left, top)
            if (frame.mirrored) translate(bitmap.width * factor, 0f)
            scale(if (frame.mirrored) -factor else factor, factor, Offset.Zero)
        }) {
            drawImage(bitmap)
            val person = frame.people.singleOrNull() ?: return@withTransform
            val lime = Color(0xffb9f265)
            for ((a, b) in connections) {
                val first = person.joints[a]
                val second = person.joints[b]
                if (minOf(first.confidence, second.confidence) >= 0.45f)
                    drawLine(lime, Offset(first.x, first.y), Offset(second.x, second.y), 2.3.dp.toPx() / factor)
            }
            for (joint in person.joints.drop(5)) if (joint.confidence >= 0.45f)
                drawCircle(Color.White, 2.4.dp.toPx() / factor, Offset(joint.x, joint.y))
        }
    }
}

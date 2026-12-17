package com.example.lutielog.pose

import android.content.Context
import android.speech.tts.TextToSpeech

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

internal fun shortPoseHint(hint: String) = when {
    "评分基准" in hint -> "保持 1 秒"
    "多人" in hint -> "请单人入镜"
    "入镜" in hint -> "关节入镜"
    "站起完成" in hint -> "站起"
    "撑起完成" in hint -> "撑起"
    "已计一次" in hint -> "回到悬垂"
    "可以下蹲" in hint -> "可以下蹲"
    else -> hint
}

internal fun FormRep.spoken(): String {
    val weak = metrics.filter { it.score != null && it.score < 85 }
        .maxByOrNull { it.weight * (100 - requireNotNull(it.score)) }
    val hint = when (weak?.label) {
        "下蹲深度" -> "留意下蹲深度"
        "起身回位" -> "回到起始站姿"
        "肩髋起身协调", "躯干成线" -> "肩髋一起动"
        "下降幅度" -> "留意下降幅度"
        "顶部伸展" -> "推回起始位置"
        "悬垂伸展" -> "回到起始悬垂"
        "上拉幅度（估计）" -> "留意上拉高度"
        "摆动控制" -> "减少摆动"
        else -> null
    }
    return listOfNotNull(if (partial) "第${number}次半程" else "第${number}次", total?.let { "${it}分" } ?: if (metrics.any { it.score != null }) "部分可评" else "画面不清", hint).joinToString("，")
}

internal class ScoreVoice(context: Context, onPlayed: () -> Unit = {}) {
    var ready by mutableStateOf<Boolean?>(null)
        private set
    private var closed = false
    private var engine: TextToSpeech? = null
    init {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        engine = TextToSpeech(context.applicationContext) { status ->
            main.post {
                if (!closed) {
                    ready = status == TextToSpeech.SUCCESS &&
                        (engine?.setLanguage(Locale.SIMPLIFIED_CHINESE) ?: -1) >= 0
                    engine?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { onPlayed() }
                        @Deprecated("Android callback")
                        override fun onError(id: String?) { main.post { if (!closed) ready = false } }
                    })
                }
            }
        }
    }
    fun say(text: String) {
        if (ready == true && engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pose") == TextToSpeech.ERROR) ready = false
    }
    fun stop() { engine?.stop() }
    fun close() { closed = true; stop(); engine?.shutdown() }
}

@Composable
internal fun rememberScoreVoice(enabled: Boolean): ScoreVoice? {
    val context = LocalContext.current
    val speaker = remember(enabled, context) { if (enabled) ScoreVoice(context) else null }
    DisposableEffect(speaker) { onDispose { speaker?.close() } }
    return speaker
}

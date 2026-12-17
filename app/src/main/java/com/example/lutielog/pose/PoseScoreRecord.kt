package com.example.lutielog.pose

import android.content.Context
import android.content.Intent
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal const val VISION_SCORE = "vision.score"
private const val SCORE_FILE = "vision.scoreFile"
private const val FORMAT = "form1."

/** A versioned snapshot of the machine's observations. WorkoutSet.reps holds the confirmed count. */
internal data class PoseScoreRecord(val ruleId: String, val detected: Int, val form: FormReport) {
    private fun encodeRows(items: List<FormRep>): JSONArray {
        val rows = JSONArray()
        for (row in items) {
            val metrics = JSONArray()
            for (m in row.metrics) {
                metrics.put(JSONArray().put(m.label).put(m.weight).put(m.value ?: JSONObject.NULL)
                    .put(m.score ?: JSONObject.NULL).put(m.note))
            }
            rows.put(JSONArray().put(row.number).put(row.pendingReturn).put(metrics).put(row.partial)
                .put(JSONArray().apply { row.frames.forEach { put(JSONArray().put(it.phase).put(JSONArray(it.points))) } }))
        }
        return rows
    }

    fun encode(): String {
        val json = JSONArray().put(ruleId).put(detected).put(form.partialCount)
            .put(encodeRows(form.rows)).put(encodeRows(form.partialRows))
        val compressed = ByteArrayOutputStream()
        GZIPOutputStream(compressed).bufferedWriter(Charsets.UTF_8).use { it.write(json.toString()) }
        return FORMAT + Base64.encodeToString(compressed.toByteArray(), Base64.NO_WRAP)
    }

    fun putResult(context: Context, result: Intent) {
        val encoded = encode()
        if (encoded.length <= 32_768) {
            result.putExtra(VISION_SCORE, encoded)
        } else {
            val id = UUID.randomUUID().toString()
            File(context.cacheDir, "score-result-$id").writeText(encoded)
            result.putExtra(SCORE_FILE, id)
        }
    }

    companion object {
        fun decode(encoded: String?): PoseScoreRecord? {
            if (encoded == null || !encoded.startsWith(FORMAT)) return null
            return runCatching {
                val compressed = Base64.decode(encoded.substring(FORMAT.length), Base64.DEFAULT)
                val json = GZIPInputStream(compressed.inputStream()).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val data = JSONArray(json)
                val detected = data.getInt(1)
                val partials = data.getInt(2)
                require(detected >= 0 && partials >= 0)
                fun readRows(entries: JSONArray) = List(entries.length()) { index ->
                    val entry = entries.getJSONArray(index)
                    val metrics = entry.getJSONArray(2)
                    val items = List(metrics.length()) { i ->
                        val m = metrics.getJSONArray(i)
                        FormMetric(m.getString(0), m.getInt(1),
                            if (m.isNull(2)) null else m.getDouble(2),
                            if (m.isNull(3)) null else m.getDouble(3), m.getString(4))
                    }
                    val frames = entry.optJSONArray(4)
                    val snapshots = List(frames?.length() ?: 0) { n ->
                        val sample = frames!!.getJSONArray(n)
                        val coords = sample.getJSONArray(1)
                        SkeletonFrame(sample.getString(0), List(coords.length()) { coords.getInt(it) })
                    }
                    FormRep(entry.getInt(0), items, entry.getBoolean(1), entry.optBoolean(3, false), snapshots)
                }
                val rows = readRows(data.getJSONArray(3))
                val partialRows = data.optJSONArray(4)?.let { readRows(it) }.orEmpty()
                PoseScoreRecord(data.getString(0), detected, FormReport(rows, partials, partialRows))
            }.getOrNull()
        }
    }
}

internal fun readPoseScoreResult(context: Context, result: Intent): String? {
    result.getStringExtra(VISION_SCORE)?.let { return it }
    val id = result.getStringExtra(SCORE_FILE) ?: return null
    if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return null
    val file = File(context.cacheDir, "score-result-$id")
    return runCatching { file.readText() }.getOrNull()?.also { file.delete() }
}

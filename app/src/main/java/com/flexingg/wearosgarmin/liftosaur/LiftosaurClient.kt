package com.flexingg.wearosgarmin.liftosaur

import android.content.Context
import com.flexingg.wearosgarmin.hc.WorkoutSet
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class LiftosaurSetEntry(
    val exerciseName: String,
    val reps: Int,
    val weightKg: Double?,
    val weightUnit: String,
)

data class LiftosaurHistoryRecord(
    val startEpochSec: Double,
    val durationSec: Double,
    val program: String?,
    val dayName: String?,
    val sets: List<LiftosaurSetEntry>,
) {
    fun suggestedActivityName(): String? {
        val d = dayName?.trim().takeIf { !it.isNullOrBlank() }
        val p = program?.trim().takeIf { !it.isNullOrBlank() }
        if (d != null && !d.matches(Regex("^Day\\s+\\d+$", RegexOption.IGNORE_CASE))) {
            return d
        }
        if (p != null && d != null) return "$p - $d"
        return d ?: p
    }
}

data class LiftosaurMatch(
    val activityName: String?,
    val sets: List<WorkoutSet>,
)

object LiftosaurParser {
    private val SET_CHUNK_RE = Regex("""(\d+)\s*x\s*(\d+)(?:\|(\d+))?\+?(?:\s+(\d+(?:\.\d+)?)\s*(lb|kg)?)?""")
    private val PROGRAM_RE = Regex("""program:\s*"([^"]+)"""")
    private val DAY_NAME_RE = Regex("""dayName:\s*"([^"]+)"""")
    private val DURATION_RE = Regex("""duration:\s*(\d+)s""")
    private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX")

    fun parseHistoryEnvelope(envelopeJson: String): List<LiftosaurHistoryRecord> {
        val root = JSONObject(envelopeJson)
        val arr = root.optJSONArray("records") ?: return emptyList()
        val out = ArrayList<LiftosaurHistoryRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            val text = rec.optString("text", "")
            if (text.isBlank()) continue
            parseLiftohistory(text)?.let { out.add(it) }
        }
        return out
    }

    fun parseLiftohistory(text: String): LiftosaurHistoryRecord? {
        var startSec: Double? = null
        var durationSec = 3600.0
        var program: String? = null
        var dayName: String? = null
        val sets = ArrayList<LiftosaurSetEntry>()

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("//") || line.startsWith("}")) continue
            if ("/ exercises: {" in line) {
                val dateStr = line.substringBefore(" / ").trim()
                startSec = parseTimestampSec(dateStr)
                program = PROGRAM_RE.find(line)?.groupValues?.get(1)
                dayName = DAY_NAME_RE.find(line)?.groupValues?.get(1)
                durationSec = DURATION_RE.find(line)?.groupValues?.get(1)?.toDoubleOrNull() ?: 3600.0
                continue
            }
            if (" / " !in line) continue
            val exName = line.substringBefore(" / ").trim()
            val rest = line.substringAfter(" / ")
            val done = rest.substringBefore(" / target:").substringBefore(" / warmup:")
            for (chunk in done.split(",")) {
                val c = chunk.trim()
                val m = SET_CHUNK_RE.find(c) ?: continue
                val count = m.groupValues[1].toIntOrNull() ?: continue
                val reps = m.groupValues[2].toIntOrNull() ?: continue
                val weightRaw = m.groupValues[4].toDoubleOrNull()
                val unit = m.groupValues[5].ifBlank { "lb" }.lowercase()
                val weightKg = weightRaw?.takeIf { it > 0.0 }?.let { w ->
                    if (unit == "kg") w else w / 2.20462262
                }
                repeat(count) {
                    sets.add(
                        LiftosaurSetEntry(
                            exerciseName = exName,
                            reps = reps,
                            weightKg = weightKg,
                            weightUnit = unit,
                        )
                    )
                }
            }
        }
        val ts = startSec ?: return null
        return LiftosaurHistoryRecord(
            startEpochSec = ts,
            durationSec = durationSec,
            program = program,
            dayName = dayName,
            sets = sets,
        )
    }

    fun matchAndBuildSets(
        records: List<LiftosaurHistoryRecord>,
        workoutStartSec: Double,
        workoutEndSec: Double,
        toleranceSec: Double = 7200.0,
    ): LiftosaurMatch? {
        val best = records
            .filter { r ->
                val rEnd = r.startEpochSec + r.durationSec
                val overlaps = r.startEpochSec <= workoutEndSec + 900.0 && rEnd >= workoutStartSec - 900.0
                val closeStart = abs(r.startEpochSec - workoutStartSec) <= toleranceSec
                overlaps || closeStart
            }
            .minByOrNull { abs(it.startEpochSec - workoutStartSec) }
            ?: return null

        val n = best.sets.size
        val workoutSets = if (n == 0) {
            emptyList()
        } else {
            val totalDur = max(60.0, workoutEndSec - workoutStartSec)
            val slot = totalDur / n.toDouble()
            val activeDur = min(35.0, max(5.0, slot * 0.35))
            best.sets.mapIndexed { idx, s ->
                val a = workoutStartSec + idx * slot
                val b = min(workoutEndSec - 1.0, a + activeDur)
                WorkoutSet(
                    startSec = a,
                    endSec = max(a + 1.0, b),
                    segmentType = null,
                    reps = s.reps,
                    weightKg = s.weightKg,
                    exerciseName = s.exerciseName,
                    weightUnit = s.weightUnit,
                )
            }
        }
        return LiftosaurMatch(
            activityName = best.suggestedActivityName(),
            sets = workoutSets,
        )
    }

    private fun parseTimestampSec(raw: String): Double? {
        return try {
            OffsetDateTime.parse(raw, DATE_FMT).toEpochSecond().toDouble()
        } catch (_: Exception) {
            try {
                Instant.parse(raw).epochSecond.toDouble()
            } catch (_: Exception) {
                try {
                    OffsetDateTime.parse(raw.replace(" ", "T")).toEpochSecond().toDouble()
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}

class LiftosaurClient(context: Context) {
    companion object {
        private const val MCP_URL = "https://www.liftosaur.com/mcp"
    }

    private val prefs = context.getSharedPreferences("liftosaur_prefs", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun getApiKey(): String = prefs.getString("api_key", "")?.trim().orEmpty()

    fun setApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).apply()
    }

    fun isConfigured(): Boolean = getApiKey().isNotBlank()

    fun fetchRecentHistory(limit: Int = 20): Result<List<LiftosaurHistoryRecord>> {
        val key = getApiKey()
        if (key.isBlank()) return Result.failure(IllegalStateException("No Liftosaur API key configured"))

        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "tools/call")
            .put(
                "params",
                JSONObject()
                    .put("name", "get_history")
                    .put("arguments", JSONObject().put("limit", limit.toString()))
            )
            .toString()

        val req = Request.Builder()
            .url(MCP_URL)
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        return try {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("Liftosaur HTTP ${resp.code}: ${raw.take(160)}"))
                }
                val outer = JSONObject(raw)
                if (outer.has("error")) {
                    return Result.failure(IllegalStateException("Liftosaur error: ${outer.get("error")}"))
                }
                val text = outer.getJSONObject("result")
                    .getJSONArray("content")
                    .getJSONObject(0)
                    .getString("text")
                Result.success(LiftosaurParser.parseHistoryEnvelope(text))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun findMatchForWorkout(startSec: Double, endSec: Double): LiftosaurMatch? {
        if (!isConfigured()) return null
        val records = fetchRecentHistory(limit = 20).getOrNull() ?: return null
        return LiftosaurParser.matchAndBuildSets(records, startSec, endSec)
    }
}

package com.flexingg.wearosgarmin.garmin

import android.content.Context
import android.util.Base64
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class GarminTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    val clientId: String,
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec >= (expiresAtEpochSec - 60L)
}

data class GarminActivityRef(
    val activityId: Long,
    val activityName: String,
    val startEpochSec: Long,
    val durationSec: Double,
)

sealed class GarminUploadResult {
    data class Success(
        val message: String,
        val activityId: Long? = null,
        val renamedTo: String? = null,
    ) : GarminUploadResult()
    data object Duplicate : GarminUploadResult()
    data class AuthRequired(val reason: String) : GarminUploadResult()
    data class Error(val message: String) : GarminUploadResult()
}

class GarminAuthClient(context: Context) {

    companion object {
        const val MOBILE_SSO_URL =
            "https://sso.garmin.com/mobile/sso/en_US/sign-in?clientId=GCM_ANDROID_DARK&service=https://mobile.integration.garmin.com/gcm/android"
        const val SERVICE_URL = "https://mobile.integration.garmin.com/gcm/android"
        private const val DI_TOKEN_URL = "https://diauth.garmin.com/di-oauth2-service/oauth/token"
        private const val UPLOAD_FIT_URL = "https://connectapi.garmin.com/upload-service/upload/.fit"
        private const val ACTIVITY_SEARCH_URL =
            "https://connectapi.garmin.com/activitylist-service/activities/search/activities"
        private const val ACTIVITY_SERVICE_URL = "https://connectapi.garmin.com/activity-service/activity"
        private const val GRANT_SERVICE_TICKET =
            "https://connectapi.garmin.com/di-oauth2-service/oauth/grant/service_ticket"
        private const val USER_AGENT = "GCM-Android-5.7.2.1"

        private val GMT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        private val CLIENT_IDS = listOf(
            "GARMIN_CONNECT_MOBILE_ANDROID_DI_2025Q2",
            "GARMIN_CONNECT_MOBILE_ANDROID_DI_2024Q4",
            "GARMIN_CONNECT_MOBILE_ANDROID_DI",
        )
    }

    private val prefs = context.getSharedPreferences("garmin_di_auth", Context.MODE_PRIVATE)
    private val debugLog = com.flexingg.wearosgarmin.sync.SyncDebugLog(context)
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    fun loadTokens(): GarminTokens? {
        val access = prefs.getString("access_token", null) ?: return null
        val refresh = prefs.getString("refresh_token", null) ?: return null
        val clientId = prefs.getString("client_id", null) ?: return null
        val expiresAt = prefs.getLong("expires_at", 0L)
        return GarminTokens(access, refresh, expiresAt, clientId)
    }

    fun isSignedIn(): Boolean = loadTokens() != null

    fun signOut() {
        prefs.edit().clear().apply()
    }

    private fun saveTokens(tokens: GarminTokens) {
        prefs.edit()
            .putString("access_token", tokens.accessToken)
            .putString("refresh_token", tokens.refreshToken)
            .putString("client_id", tokens.clientId)
            .putLong("expires_at", tokens.expiresAtEpochSec)
            .apply()
    }

    fun exchangeServiceTicket(serviceTicket: String): Result<GarminTokens> {
        var lastErr = "Token exchange failed"
        for (clientId in CLIENT_IDS) {
            val basic = Base64.encodeToString("$clientId:".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val body = FormBody.Builder()
                .add("client_id", clientId)
                .add("service_ticket", serviceTicket)
                .add("grant_type", GRANT_SERVICE_TICKET)
                .add("service_url", SERVICE_URL)
                .build()
            val req = Request.Builder()
                .url(DI_TOKEN_URL)
                .header("Authorization", "Basic $basic")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .post(body)
                .build()
            try {
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val tokens = parseTokenResponse(raw, clientId, fallbackRefresh = null)
                        saveTokens(tokens)
                        return Result.success(tokens)
                    }
                    lastErr = "HTTP ${resp.code} ($clientId): ${raw.take(180)}"
                }
            } catch (e: Exception) {
                lastErr = e.message ?: "Network error"
            }
        }
        return Result.failure(IllegalStateException(lastErr))
    }

    fun refreshTokens(current: GarminTokens): Result<GarminTokens> {
        val basic = Base64.encodeToString("${current.clientId}:".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", current.clientId)
            .add("refresh_token", current.refreshToken)
            .build()
        val req = Request.Builder()
            .url(DI_TOKEN_URL)
            .header("Authorization", "Basic $basic")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(body)
            .build()
        return try {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val updated = parseTokenResponse(raw, current.clientId, fallbackRefresh = current.refreshToken)
                    saveTokens(updated)
                    Result.success(updated)
                } else {
                    Result.failure(IllegalStateException("Refresh HTTP ${resp.code}: ${raw.take(180)}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun validAccessToken(): Pair<GarminTokens?, String?> {
        var tokens = loadTokens() ?: return null to "Sign in to Garmin Connect first"
        if (tokens.isExpired()) {
            val refreshed = refreshTokens(tokens)
            if (refreshed.isSuccess) {
                tokens = refreshed.getOrThrow()
            } else {
                signOut()
                return null to "Garmin session expired — please sign in again"
            }
        }
        return tokens to null
    }

    fun findOverlappingActivity(
        startEpochSec: Long,
        durationSec: Double,
        slackSec: Long = 60L,
    ): GarminActivityRef? {
        val (tokens, _) = validAccessToken()
        if (tokens == null) return null
        val activities = listActivitiesAround(tokens.accessToken, startEpochSec)
        val endSec = startEpochSec + durationSec.toLong()
        return activities.firstOrNull { a ->
            val aEnd = a.startEpochSec + a.durationSec.toLong()
            a.startEpochSec < endSec + slackSec && startEpochSec < aEnd + slackSec
        }
    }

    fun uploadFit(
        fitBytes: ByteArray,
        fileName: String,
        customActivityName: String? = null,
        startEpochSec: Long? = null,
    ): GarminUploadResult {
        val (tokensInitial, err) = validAccessToken()
        var tokens = tokensInitial ?: return GarminUploadResult.AuthRequired(err ?: "Sign in required")

        var result = executeUpload(tokens.accessToken, fitBytes, fileName)
        if (result is GarminUploadResult.AuthRequired) {
            val refreshed = refreshTokens(tokens)
            if (refreshed.isSuccess) {
                tokens = refreshed.getOrThrow()
                result = executeUpload(tokens.accessToken, fitBytes, fileName)
            } else {
                signOut()
                return GarminUploadResult.AuthRequired("Garmin session expired — please sign in again")
            }
        }

        if (result is GarminUploadResult.Success) {
            var actId = result.activityId
            if (actId == null && startEpochSec != null) {
                // Garmin processes HTTP 202 uploads asynchronously; confirm the activity actually landed
                for (attempt in 0 until 3) {
                    try {
                        Thread.sleep(2500L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    val recent = listActivitiesAround(tokens.accessToken, startEpochSec)
                    actId = recent.minByOrNull { abs(it.startEpochSec - startEpochSec) }
                        ?.takeIf { abs(it.startEpochSec - startEpochSec) <= 120L }
                        ?.activityId
                    debugLog.log("VERIFY", "attempt=${attempt + 1} recent=${recent.size} matchedActId=$actId")
                    if (actId != null) break
                }
                if (actId == null) {
                    return GarminUploadResult.Error(
                        "Garmin accepted upload ($fileName) but activity did not appear — check Debug Log"
                    )
                }
            }
            if (actId != null && !customActivityName.isNullOrBlank()) {
                val renamed = renameActivity(tokens.accessToken, actId, customActivityName)
                debugLog.log("RENAME", "actId=$actId name=\"$customActivityName\" ok=$renamed")
                if (renamed) {
                    return result.copy(activityId = actId, renamedTo = customActivityName)
                }
            }
            return result.copy(activityId = actId)
        }
        return result
    }

    private fun executeUpload(accessToken: String, fitBytes: ByteArray, fileName: String): GarminUploadResult {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                fileName,
                fitBytes.toRequestBody("application/octet-stream".toMediaType())
            )
            .build()

        val req = Request.Builder()
            .url(UPLOAD_FIT_URL)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", USER_AGENT)
            .header("NK", "NT")
            .header("Accept", "application/json")
            .post(multipart)
            .build()

        return try {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                debugLog.log("UPLOAD", "$fileName (${fitBytes.size}B) -> HTTP ${resp.code}: ${raw.take(400)}")
                when (resp.code) {
                    in 200..299 -> parseUploadResponse(raw, fileName)
                    409 -> GarminUploadResult.Duplicate
                    401, 403 -> GarminUploadResult.AuthRequired("HTTP ${resp.code}")
                    else -> GarminUploadResult.Error("Upload failed (HTTP ${resp.code}): ${raw.take(180)}")
                }
            }
        } catch (e: Exception) {
            debugLog.log("UPLOAD", "$fileName exception: ${e.message}")
            GarminUploadResult.Error("Network error: ${e.message}")
        }
    }

    private fun parseUploadResponse(raw: String, fileName: String): GarminUploadResult {
        return try {
            val root = JSONObject(raw)
            val dir = root.optJSONObject("detailedImportResult")
            if (dir != null) {
                val failures = dir.optJSONArray("failures")
                if (failures != null && failures.length() > 0) {
                    val f0 = failures.optJSONObject(0)
                    val msgs = f0?.optJSONArray("messages")
                    val firstMsg = msgs?.optJSONObject(0)
                    val code = firstMsg?.optInt("code", -1) ?: -1
                    val content = firstMsg?.optString("content", "").orEmpty()
                    if (code == 202 || content.contains("Duplicate", ignoreCase = true)) {
                        return GarminUploadResult.Duplicate
                    }
                    val errText = if (content.isNotBlank()) "Garmin rejected FIT ($code): $content" else "Garmin rejected FIT: ${raw.take(200)}"
                    return GarminUploadResult.Error(errText)
                }
                val successes = dir.optJSONArray("successes")
                if (successes != null && successes.length() > 0) {
                    val id = successes.getJSONObject(0).optLong("internalId", -1L)
                    return GarminUploadResult.Success(
                        "Uploaded $fileName to Garmin Connect",
                        activityId = if (id > 0L) id else null,
                    )
                }
                // Async processing (uploadId returned, successes/failures empty)
                val uploadId = dir.optLong("uploadId", -1L)
                if (uploadId > 0L) {
                    return GarminUploadResult.Success("Uploaded $fileName (uploadId=$uploadId)", activityId = null)
                }
            }
            GarminUploadResult.Success("Uploaded $fileName to Garmin Connect", activityId = null)
        } catch (e: Exception) {
            debugLog.log("UPLOAD", "JSON parse note: ${e.message}")
            GarminUploadResult.Success("Uploaded $fileName to Garmin Connect", activityId = null)
        }
    }

    private fun listActivitiesAround(accessToken: String, centerEpochSec: Long): List<GarminActivityRef> {
        val day = Instant.ofEpochSecond(centerEpochSec).atOffset(ZoneOffset.UTC).toLocalDate()
        val startDate = day.minusDays(1).toString()
        val endDate = day.plusDays(1).toString()
        val url = "$ACTIVITY_SEARCH_URL?startDate=$startDate&endDate=$endDate&limit=20"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", USER_AGENT)
            .header("NK", "NT")
            .header("Accept", "application/json")
            .get()
            .build()
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val raw = resp.body?.string().orEmpty()
                val arr = JSONArray(raw)
                val out = ArrayList<GarminActivityRef>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optLong("activityId", -1L)
                    if (id <= 0L) continue
                    val startGmt = obj.optString("startTimeGMT", "")
                    val stSec = parseGmtStartSec(startGmt) ?: continue
                    out.add(
                        GarminActivityRef(
                            activityId = id,
                            activityName = obj.optString("activityName", ""),
                            startEpochSec = stSec,
                            durationSec = obj.optDouble("duration", 0.0),
                        )
                    )
                }
                out
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun renameActivity(accessToken: String, activityId: Long, newName: String): Boolean {
        val bodyJson = JSONObject()
            .put("activityId", activityId)
            .put("activityName", newName)
            .toString()
        val req = Request.Builder()
            .url("$ACTIVITY_SERVICE_URL/$activityId")
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", USER_AGENT)
            .header("NK", "NT")
            .header("Accept", "application/json")
            .put(bodyJson.toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            http.newCall(req).execute().use { resp -> resp.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    private fun parseInternalIdFromUpload(raw: String): Long? {
        return try {
            val obj = JSONObject(raw).optJSONObject("detailedImportResult") ?: return null
            val successes = obj.optJSONArray("successes") ?: return null
            if (successes.length() == 0) return null
            val id = successes.getJSONObject(0).optLong("internalId", -1L)
            if (id > 0L) id else null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseGmtStartSec(raw: String): Long? {
        if (raw.isBlank()) return null
        return try {
            LocalDateTime.parse(raw.trim(), GMT_TIME_FMT).toEpochSecond(ZoneOffset.UTC)
        } catch (_: Exception) {
            try {
                Instant.parse(raw.trim()).epochSecond
            } catch (_: Exception) {
                null
            }
        }
    }

    internal fun parseTokenResponse(
        jsonRaw: String,
        clientId: String,
        fallbackRefresh: String?,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): GarminTokens {
        val obj = JSONObject(jsonRaw)
        val access = obj.getString("access_token")
        val refresh = obj.optString("refresh_token").takeIf { it.isNotBlank() }
            ?: fallbackRefresh
            ?: error("Missing refresh_token in Garmin DI response")
        val expiresIn = obj.optLong("expires_in", 3600L)
        return GarminTokens(
            accessToken = access,
            refreshToken = refresh,
            expiresAtEpochSec = nowEpochSec + expiresIn,
            clientId = clientId,
        )
    }
}

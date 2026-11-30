package com.flexingg.wearosgarmin.garmin

import android.content.Context
import android.util.Base64
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GarminTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    val clientId: String,
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec >= (expiresAtEpochSec - 60L)
}

sealed class GarminUploadResult {
    data class Success(val message: String) : GarminUploadResult()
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
        private const val GRANT_SERVICE_TICKET =
            "https://connectapi.garmin.com/di-oauth2-service/oauth/grant/service_ticket"
        private const val USER_AGENT = "GCM-Android-5.7.2.1"

        private val CLIENT_IDS = listOf(
            "GARMIN_CONNECT_MOBILE_ANDROID_DI_2025Q2",
            "GARMIN_CONNECT_MOBILE_ANDROID_DI_2024Q4",
            "GARMIN_CONNECT_MOBILE_ANDROID_DI",
        )
    }

    private val prefs = context.getSharedPreferences("garmin_di_auth", Context.MODE_PRIVATE)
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
                    // Always persist rotated refresh_token!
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

    fun uploadFit(fitBytes: ByteArray, fileName: String): GarminUploadResult {
        var tokens = loadTokens()
            ?: return GarminUploadResult.AuthRequired("Sign in to Garmin Connect first")

        if (tokens.isExpired()) {
            val refreshed = refreshTokens(tokens)
            if (refreshed.isSuccess) {
                tokens = refreshed.getOrThrow()
            } else {
                signOut()
                return GarminUploadResult.AuthRequired("Garmin session expired — please sign in again")
            }
        }

        val firstTry = executeUpload(tokens.accessToken, fitBytes, fileName)
        if (firstTry is GarminUploadResult.AuthRequired) {
            val refreshed = refreshTokens(tokens)
            if (refreshed.isSuccess) {
                return executeUpload(refreshed.getOrThrow().accessToken, fitBytes, fileName)
            }
            signOut()
            return GarminUploadResult.AuthRequired("Garmin session expired — please sign in again")
        }
        return firstTry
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
                when (resp.code) {
                    in 200..299 -> GarminUploadResult.Success("Uploaded $fileName to Garmin Connect")
                    409 -> GarminUploadResult.Duplicate
                    401, 403 -> GarminUploadResult.AuthRequired("HTTP ${resp.code}")
                    else -> GarminUploadResult.Error("Upload failed (HTTP ${resp.code}): ${raw.take(180)}")
                }
            }
        } catch (e: Exception) {
            GarminUploadResult.Error("Network error: ${e.message}")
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

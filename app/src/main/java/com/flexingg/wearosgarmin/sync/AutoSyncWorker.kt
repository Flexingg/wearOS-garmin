package com.flexingg.wearosgarmin.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.flexingg.wearosgarmin.MainActivity
import com.flexingg.wearosgarmin.fit.FitBuilder
import com.flexingg.wearosgarmin.fit.TemplateStore
import com.flexingg.wearosgarmin.garmin.GarminAuthClient
import com.flexingg.wearosgarmin.garmin.GarminUploadResult
import com.flexingg.wearosgarmin.hc.HealthConnectRepo
import com.flexingg.wearosgarmin.liftosaur.LiftosaurClient
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class AutoSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val CHANNEL_ID = "garmin_auto_sync"
        private const val SETTLE_DELAY_MS = 15L * 60L * 1000L // wait 15 min after workout ends
        private const val MAX_UPLOADS_PER_RUN = 3
    }

    override suspend fun doWork(): Result {
        val syncPrefs = AutoSyncPrefs(applicationContext)
        val st = syncPrefs.status()
        if (!st.enabled) return Result.success()

        val hcRepo = HealthConnectRepo(applicationContext)
        val templateStore = TemplateStore(applicationContext)
        val garminAuth = GarminAuthClient(applicationContext)
        val liftosaur = LiftosaurClient(applicationContext)

        val templates = templateStore.status()
        if (!templates.isReady) {
            syncPrefs.recordRun("Skipped: no watch templates")
            return Result.success()
        }
        if (!garminAuth.isSignedIn()) {
            syncPrefs.recordRun("Paused: Garmin sign-in needed")
            return Result.success()
        }
        val hasPerms = try {
            hcRepo.hasAllPermissions()
        } catch (_: Exception) {
            false
        }
        if (!hasPerms) {
            syncPrefs.recordRun("Skipped: Health Connect permissions missing")
            return Result.success()
        }

        val nowMs = System.currentTimeMillis()
        val exported = syncPrefs.exportedIds()
        val workouts = try {
            hcRepo.listRecentWorkouts(daysBack = 7, exportedIds = exported)
        } catch (e: Exception) {
            syncPrefs.recordRun("HC read failed: ${e.message?.take(60)}")
            return Result.success()
        }

        // Only sync settled workouts newer than enabledSinceMs, oldest first
        val candidates = workouts
            .filter { w ->
                !w.alreadyExported &&
                    w.startEpochMs >= st.enabledSinceMs &&
                    (nowMs - w.endEpochMs) >= SETTLE_DELAY_MS
            }
            .sortedBy { it.startEpochMs }
            .take(MAX_UPLOADS_PER_RUN)

        if (candidates.isEmpty()) {
            syncPrefs.recordRun("Up to date (0 new)")
            return Result.success()
        }

        var uploaded = 0
        var skippedOverlap = 0
        var needsRouteCount = 0

        for ((idx, w) in candidates.withIndex()) {
            if (idx > 0) delay(1500L) // polite spacing between Garmin API calls

            if (w.sport.moving && w.needsRouteConsent) {
                needsRouteCount++
                continue
            }

            // Server-side overlap check: never double-count if user wore their Venu 2
            val startSec = w.startEpochMs / 1000L
            val durSec = (w.endEpochMs - w.startEpochMs) / 1000.0
            val overlap = garminAuth.findOverlappingActivity(startSec, durSec)
            if (overlap != null) {
                syncPrefs.markExported(w.id)
                skippedOverlap++
                continue
            }

            try {
                var session = hcRepo.loadSessionData(w, consentedRoute = null)
                var customName: String? = null
                if (!session.sport.moving && liftosaur.isConfigured()) {
                    val match = liftosaur.findMatchForWorkout(session.startSec, session.endSec)
                    if (match != null) {
                        if (match.sets.isNotEmpty()) {
                            session = session.copy(sets = match.sets)
                        }
                        customName = match.activityName
                    }
                }

                val primary = if (session.sport.moving) {
                    templates.walk ?: templates.strength
                } else {
                    templates.strength ?: templates.walk
                } ?: continue
                val fallback = if (session.sport.moving) templates.strength else templates.walk

                val mappingStore = com.flexingg.wearosgarmin.fit.ExerciseMappingStore(applicationContext)
                val built = FitBuilder.build(
                    session = session,
                    templateBytes = primary.file.readBytes(),
                    tizFallbackTemplateBytes = fallback?.file?.readBytes(),
                    customExerciseMap = mappingStore.toResolverMap(),
                )
                val stamp = Instant.ofEpochMilli(w.startEpochMs)
                    .atOffset(ZoneOffset.ofTotalSeconds(w.utcOffsetSec))
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.US))
                val fileName = "${session.sport.key}_${stamp}.fit"

                when (val res = garminAuth.uploadFit(built.bytes, fileName, customName, startSec)) {
                    is GarminUploadResult.Success -> {
                        syncPrefs.markExported(w.id)
                        uploaded++
                        val label = res.renamedTo ?: customName ?: session.sport.name
                        notifyUser("Uploaded to Garmin", "$label (${built.hrSamples} HR pts)")
                    }
                    is GarminUploadResult.Duplicate -> {
                        syncPrefs.markExported(w.id)
                        skippedOverlap++
                    }
                    is GarminUploadResult.AuthRequired -> {
                        syncPrefs.setEnabled(false)
                        syncPrefs.recordRun("Paused: Garmin session expired")
                        notifyUser("Garmin sign-in needed", "Auto-sync paused — open app to sign in again")
                        return Result.success()
                    }
                    is GarminUploadResult.Error -> {
                        syncPrefs.recordRun("Error: ${res.message.take(60)}")
                        return Result.success()
                    }
                }
            } catch (e: Exception) {
                syncPrefs.recordRun("Error: ${e.message?.take(60)}")
                return Result.success()
            }
        }

        if (needsRouteCount > 0) {
            notifyUser(
                "Walk ready for Garmin",
                "Tap to grant GPS route & upload (or enable 'Allow all the time' for Exercise routes in Health Connect)"
            )
        }

        val parts = ArrayList<String>()
        if (uploaded > 0) parts.add("$uploaded uploaded")
        if (skippedOverlap > 0) parts.add("$skippedOverlap overlap skipped")
        if (needsRouteCount > 0) parts.add("$needsRouteCount walk needs GPS consent")
        syncPrefs.recordRun(parts.joinToString(", ").ifBlank { "Up to date" })
        return Result.success()
    }

    private fun notifyUser(title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Garmin Auto-Sync",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        nm.createNotificationChannel(channel)

        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(applicationContext).notify((System.currentTimeMillis() % 10000).toInt(), notif)
    }
}

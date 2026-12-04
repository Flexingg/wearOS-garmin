package com.flexingg.wearosgarmin.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

data class AutoSyncStatus(
    val enabled: Boolean,
    val enabledSinceMs: Long,
    val lastRunMs: Long,
    val lastResult: String,
    val syncWalksWithoutGps: Boolean = true,
)

class AutoSyncPrefs(private val context: Context) {
    companion object {
        private const val UNIQUE_WORK_NAME = "wearos_garmin_auto_sync"
    }

    private val prefs = context.getSharedPreferences("wearos_garmin", Context.MODE_PRIVATE)

    fun status(): AutoSyncStatus = AutoSyncStatus(
        enabled = prefs.getBoolean("auto_sync_enabled", false),
        enabledSinceMs = prefs.getLong("auto_sync_since_ms", 0L),
        lastRunMs = prefs.getLong("auto_sync_last_run_ms", 0L),
        lastResult = prefs.getString("auto_sync_last_result", "Never run") ?: "Never run",
        syncWalksWithoutGps = prefs.getBoolean("sync_walks_without_gps", true),
    )

    fun setSyncWalksWithoutGps(enabled: Boolean) {
        prefs.edit().putBoolean("sync_walks_without_gps", enabled).apply()
    }

    fun setEnabled(enabled: Boolean) {
        val editor = prefs.edit().putBoolean("auto_sync_enabled", enabled)
        if (enabled && prefs.getLong("auto_sync_since_ms", 0L) == 0L) {
            // Default to local start of today so a morning workout isn't skipped when turning Auto-Sync on
            val startOfTodayMs = java.time.LocalDate.now()
                .atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
            editor.putLong("auto_sync_since_ms", startOfTodayMs)
        }
        editor.apply()
        if (enabled) schedulePeriodic() else cancelPeriodic()
    }

    fun recordRun(resultSummary: String) {
        prefs.edit()
            .putLong("auto_sync_last_run_ms", System.currentTimeMillis())
            .putString("auto_sync_last_result", resultSummary)
            .apply()
    }

    fun exportedIds(): Set<String> =
        prefs.getStringSet("exported_ids", emptySet()).orEmpty()

    fun markExported(id: String) {
        val updated = HashSet(exportedIds()).apply { add(id) }
        prefs.edit().putStringSet("exported_ids", updated).apply()
    }

    fun schedulePeriodic() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = PeriodicWorkRequestBuilder<AutoSyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            req,
        )
    }

    fun cancelPeriodic() {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
    }

    fun runOnceNow() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<AutoSyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueue(req)
    }
}

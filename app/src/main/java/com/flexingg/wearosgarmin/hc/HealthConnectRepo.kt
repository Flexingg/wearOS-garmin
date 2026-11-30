package com.flexingg.wearosgarmin.hc

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.flexingg.wearosgarmin.fit.FitMappings
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KClass

enum class HcAvailability {
    AVAILABLE,
    UPDATE_REQUIRED,
    UNAVAILABLE,
}

class HealthConnectRepo(private val context: Context) {

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
    )

    val backgroundReadPermission: String = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    fun availability(): HcAvailability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> HcAvailability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HcAvailability.UPDATE_REQUIRED
        else -> HcAvailability.UNAVAILABLE
    }

    private fun client(): HealthConnectClient = HealthConnectClient.getOrCreate(context)

    suspend fun hasAllPermissions(): Boolean {
        if (availability() != HcAvailability.AVAILABLE) return false
        val granted = client().permissionController.getGrantedPermissions()
        return granted.containsAll(requiredPermissions)
    }

    suspend fun hasBackgroundReadPermission(): Boolean {
        if (availability() != HcAvailability.AVAILABLE) return false
        val granted = client().permissionController.getGrantedPermissions()
        return backgroundReadPermission in granted
    }

    suspend fun listRecentWorkouts(daysBack: Long = 30, exportedIds: Set<String> = emptySet()): List<WorkoutSummary> {
        val now = Instant.now()
        val start = now.minus(daysBack, ChronoUnit.DAYS)
        val records = readAll(ExerciseSessionRecord::class, TimeRangeFilter.between(start, now))

        return records
            .filter { it.metadata.dataOrigin.packageName !in FitMappings.EXCLUDED_PACKAGES }
            .mapNotNull { rec ->
                val routeRes = rec.exerciseRouteResult
                val hasAnyRoute = routeRes is ExerciseRouteResult.Data || routeRes is ExerciseRouteResult.ConsentRequired
                val sport = FitMappings.resolveSport(rec.exerciseType, rec.title, hasAnyRoute)
                    ?: return@mapNotNull null
                val offset = rec.startZoneOffset?.totalSeconds
                    ?: ZoneId.systemDefault().rules.getOffset(rec.startTime).totalSeconds
                WorkoutSummary(
                    id = rec.metadata.id,
                    sport = sport,
                    title = rec.title,
                    sourcePackage = rec.metadata.dataOrigin.packageName,
                    startEpochMs = rec.startTime.toEpochMilli(),
                    endEpochMs = rec.endTime.toEpochMilli(),
                    utcOffsetSec = offset,
                    needsRouteConsent = routeRes is ExerciseRouteResult.ConsentRequired,
                    hasRouteData = routeRes is ExerciseRouteResult.Data,
                    alreadyExported = rec.metadata.id in exportedIds,
                )
            }
            .sortedByDescending { it.startEpochMs }
    }

    suspend fun loadSessionData(
        workout: WorkoutSummary,
        consentedRoute: ExerciseRoute? = null,
    ): SessionData {
        val start = Instant.ofEpochMilli(workout.startEpochMs)
        val end = Instant.ofEpochMilli(workout.endEpochMs)
        val filter = TimeRangeFilter.between(start, end)

        // Re-read the exact ExerciseSessionRecord to get laps, segments, and route
        val sessions = readAll(
            ExerciseSessionRecord::class,
            TimeRangeFilter.between(start.minusSeconds(5), end.plusSeconds(5))
        )
        val sessionRec = sessions.firstOrNull { it.metadata.id == workout.id }
        val srcPkg = workout.sourcePackage

        // Heart rate
        val hrRecs = readAll(HeartRateRecord::class, filter)
            .filter { it.metadata.dataOrigin.packageName !in FitMappings.EXCLUDED_PACKAGES }
        val hrSame = hrRecs.filter { it.metadata.dataOrigin.packageName == srcPkg }
        val hrUse = hrSame.ifEmpty { hrRecs }
        val hrPoints = hrUse
            .flatMap { it.samples }
            .filter { !it.time.isBefore(start) && !it.time.isAfter(end) }
            .map { HrPoint(it.time.toEpochMilli() / 1000.0, it.beatsPerMinute.toDouble()) }
            .sortedBy { it.timeSec }

        // Route
        val hcRoute = consentedRoute
            ?: (sessionRec?.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute
        val routePoints = hcRoute?.route?.map { loc ->
            RoutePoint(
                timeSec = loc.time.toEpochMilli() / 1000.0,
                lat = loc.latitude,
                lon = loc.longitude,
                altMeters = loc.altitude?.inMeters,
            )
        }?.sortedBy { it.timeSec } ?: emptyList()

        // Steps
        val stepRecs = preferSameApp(readAll(StepsRecord::class, filter), srcPkg)
        val steps = stepRecs.map {
            IntervalValue(
                startSec = it.startTime.toEpochMilli() / 1000.0,
                endSec = it.endTime.toEpochMilli() / 1000.0,
                value = it.count.toDouble(),
            )
        }

        // Distance (used by FitBuilder when there is no GPS route)
        val distRecs = preferSameApp(readAll(DistanceRecord::class, filter), srcPkg)
        val distances = distRecs.map {
            IntervalValue(
                startSec = it.startTime.toEpochMilli() / 1000.0,
                endSec = it.endTime.toEpochMilli() / 1000.0,
                value = it.distance.inMeters,
            )
        }

        // Calories (prefer TotalCaloriesBurned, fall back to ActiveCaloriesBurned)
        val aMs = workout.startEpochMs.toDouble()
        val bMs = workout.endEpochMs.toDouble()
        val totalCalRecs = preferSameApp(readAll(TotalCaloriesBurnedRecord::class, filter), srcPkg)
        val activeCalRecs = preferSameApp(readAll(ActiveCaloriesBurnedRecord::class, filter), srcPkg)
        val totalKcal = when {
            totalCalRecs.isNotEmpty() -> totalCalRecs.sumOf { r ->
                r.energy.inKilocalories * overlapFrac(
                    aMs, bMs,
                    r.startTime.toEpochMilli().toDouble(),
                    r.endTime.toEpochMilli().toDouble()
                )
            }
            activeCalRecs.isNotEmpty() -> activeCalRecs.sumOf { r ->
                r.energy.inKilocalories * overlapFrac(
                    aMs, bMs,
                    r.startTime.toEpochMilli().toDouble(),
                    r.endTime.toEpochMilli().toDouble()
                )
            }
            else -> null
        }

        // Laps & Segments (pauses + strength sets)
        val laps = sessionRec?.laps?.map {
            TimeRange(it.startTime.toEpochMilli() / 1000.0, it.endTime.toEpochMilli() / 1000.0)
        } ?: emptyList()

        val pauses = ArrayList<TimeRange>()
        val sets = ArrayList<WorkoutSet>()
        sessionRec?.segments?.sortedBy { it.startTime }?.forEach { seg ->
            val sa = seg.startTime.toEpochMilli() / 1000.0
            val sb = seg.endTime.toEpochMilli() / 1000.0
            if (seg.segmentType in FitMappings.HC_REST_SEGMENTS) {
                if (seg.segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE) {
                    pauses.add(TimeRange(sa, sb))
                }
            } else if (!workout.sport.moving || seg.repetitions > 0) {
                sets.add(
                    WorkoutSet(
                        startSec = sa,
                        endSec = sb,
                        segmentType = seg.segmentType,
                        reps = seg.repetitions.takeIf { it > 0 },
                    )
                )
            }
        }

        return SessionData(
            id = workout.id,
            sport = workout.sport,
            title = workout.title,
            sourcePackage = workout.sourcePackage,
            startSec = workout.startEpochMs / 1000.0,
            endSec = workout.endEpochMs / 1000.0,
            utcOffsetSec = workout.utcOffsetSec,
            totalCaloriesKcal = totalKcal,
            heartRate = hrPoints,
            route = routePoints,
            steps = steps,
            distance = distances,
            laps = if (laps.size > 1) laps else emptyList(),
            pauses = pauses,
            sets = sets,
        )
    }

    private suspend fun <T : Record> readAll(
        recordType: KClass<T>,
        filter: TimeRangeFilter,
    ): List<T> {
        val c = client()
        val out = ArrayList<T>()
        var pageToken: String? = null
        do {
            val resp = c.readRecords(
                ReadRecordsRequest(
                    recordType = recordType,
                    timeRangeFilter = filter,
                    pageToken = pageToken,
                )
            )
            out.addAll(resp.records)
            pageToken = resp.pageToken
        } while (pageToken != null)
        return out
    }

    private fun <T : Record> preferSameApp(records: List<T>, srcPkg: String): List<T> {
        val nonGarmin = records.filter { it.metadata.dataOrigin.packageName !in FitMappings.EXCLUDED_PACKAGES }
        val same = nonGarmin.filter { it.metadata.dataOrigin.packageName == srcPkg }
        return same.ifEmpty { nonGarmin }
    }

    private fun overlapFrac(a: Double, b: Double, x: Double, y: Double): Double {
        if (y <= x) return if (x in a..b) 1.0 else 0.0
        return max(0.0, min(b, y) - max(a, x)) / (y - x)
    }
}

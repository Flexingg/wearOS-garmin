package com.flexingg.wearosgarmin.hc

import com.flexingg.wearosgarmin.fit.FitSportSpec

data class HrPoint(val timeSec: Double, val bpm: Double)
data class RoutePoint(val timeSec: Double, val lat: Double, val lon: Double, val altMeters: Double?)
data class IntervalValue(val startSec: Double, val endSec: Double, val value: Double)
data class TimeRange(val startSec: Double, val endSec: Double)

data class WorkoutSet(
    val startSec: Double,
    val endSec: Double,
    val segmentType: Int?,
    val reps: Int?,
    val weightKg: Double? = null,
    val exerciseName: String? = null,
    val weightUnit: String = "lb",
)

data class SessionData(
    val id: String,
    val sport: FitSportSpec,
    val title: String?,
    val sourcePackage: String,
    val startSec: Double,
    val endSec: Double,
    val utcOffsetSec: Int,
    val totalCaloriesKcal: Double?,
    val heartRate: List<HrPoint>,
    val route: List<RoutePoint>,
    val steps: List<IntervalValue>,
    val distance: List<IntervalValue>,
    val laps: List<TimeRange>,
    val pauses: List<TimeRange>,
    val sets: List<WorkoutSet>,
    val hrMaxGapSec: Double = 10.0,
)

data class LiftosaurPairingInfo(
    val workoutName: String?,
    val setCount: Int,
    val exerciseNames: List<String>,
)

data class WorkoutSummary(
    val id: String,
    val sport: FitSportSpec,
    val title: String?,
    val sourcePackage: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val utcOffsetSec: Int,
    val needsRouteConsent: Boolean,
    val hasRouteData: Boolean,
    val alreadyExported: Boolean = false,
    val liftosaurPairing: LiftosaurPairingInfo? = null,
)

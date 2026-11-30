package com.flexingg.wearosgarmin.fit

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord

data class FitSportSpec(
    val key: String,
    val sport: Int,
    val subSport: Int,
    val name: String,
    val moving: Boolean,
)

object FitMappings {
    val WALKING = FitSportSpec("walking", sport = 11, subSport = 0, name = "Walk", moving = true)
    val STRENGTH = FitSportSpec("strength", sport = 10, subSport = 20, name = "Strength", moving = false)

    val SUPPORTED_HC_EXERCISE_TYPES: Map<Int, FitSportSpec> = mapOf(
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING to WALKING,
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to STRENGTH,
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING to STRENGTH,
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS to STRENGTH,
    )

    val EXCLUDED_PACKAGES = setOf(
        "com.garmin.android.apps.connectmobile",
        "com.garmin.connectiq",
    )

    val HC_REST_SEGMENTS = setOf(
        ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE,
        ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
    )

    private val FIT_CATEGORY = mapOf(
        "bench_press" to 0,
        "calf_raise" to 1,
        "cardio" to 2,
        "carry" to 3,
        "chop" to 4,
        "core" to 5,
        "crunch" to 6,
        "curl" to 7,
        "deadlift" to 8,
        "flye" to 9,
        "hip_raise" to 10,
        "hip_stability" to 11,
        "hip_swing" to 12,
        "hyperextension" to 13,
        "lateral_raise" to 14,
        "leg_curl" to 15,
        "leg_raise" to 16,
        "lunge" to 17,
        "olympic_lift" to 18,
        "plank" to 19,
        "plyo" to 20,
        "pull_up" to 21,
        "push_up" to 22,
        "row" to 23,
        "shoulder_press" to 24,
        "shoulder_stability" to 25,
        "shrug" to 26,
        "sit_up" to 27,
        "squat" to 28,
        "total_body" to 29,
        "triceps_extension" to 30,
        "warm_up" to 31,
        "run" to 32,
        "unknown" to 65534,
    )

    private val HC_SEGMENT_TO_FIT = mapOf(
        1 to "curl", 2 to "hyperextension", 3 to "total_body", 4 to "shoulder_press",
        5 to "bench_press", 6 to "sit_up", 9 to "total_body", 10 to "crunch",
        11 to "deadlift", 12 to "triceps_extension", 13 to "curl", 14 to "curl",
        15 to "lateral_raise", 16 to "lateral_raise", 17 to "row", 18 to "triceps_extension",
        19 to "triceps_extension", 20 to "triceps_extension", 22 to "core", 23 to "lateral_raise",
        25 to "hip_raise", 27 to "cardio", 28 to "cardio", 29 to "hip_swing",
        30 to "lateral_raise", 31 to "pull_up", 32 to "leg_curl", 33 to "unknown",
        34 to "squat", 35 to "leg_raise", 36 to "lunge", 37 to "cardio",
        41 to "plank", 42 to "pull_up", 48 to "shoulder_press", 49 to "triceps_extension",
        50 to "sit_up", 51 to "squat", 63 to "core", 65 to "olympic_lift",
    )

    fun segmentTypeToFitCategory(segmentType: Int?): Int {
        val name = segmentType?.let { HC_SEGMENT_TO_FIT[it] } ?: "unknown"
        return FIT_CATEGORY[name] ?: 65534
    }
}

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
        ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT to STRENGTH,
        ExerciseSessionRecord.EXERCISE_TYPE_EXERCISE_CLASS to STRENGTH,
        ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP to STRENGTH,
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING to STRENGTH,
    )

    fun resolveSport(exerciseType: Int, title: String?, hasRoute: Boolean): FitSportSpec? {
        if (exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT) {
            val t = title?.lowercase().orEmpty()
            return if ("walk" in t || hasRoute) WALKING else STRENGTH
        }
        return SUPPORTED_HC_EXERCISE_TYPES[exerciseType]
    }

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

    private val LIFTOSAUR_TO_FIT: List<Pair<String, String>> = listOf(
        "incline bench" to "bench_press",
        "decline bench" to "bench_press",
        "bench press" to "bench_press",
        "chest press" to "bench_press",
        "floor press" to "bench_press",
        "romanian deadlift" to "deadlift",
        "rdl" to "deadlift",
        "sumo deadlift" to "deadlift",
        "deadlift" to "deadlift",
        "front squat" to "squat",
        "goblet squat" to "squat",
        "bulgarian split squat" to "lunge",
        "split squat" to "lunge",
        "hack squat" to "squat",
        "leg press" to "squat",
        "squat" to "squat",
        "overhead press" to "shoulder_press",
        "shoulder press" to "shoulder_press",
        "arnold press" to "shoulder_press",
        "military press" to "shoulder_press",
        "lateral raise" to "lateral_raise",
        "front raise" to "lateral_raise",
        "rear delt" to "flye",
        "face pull" to "row",
        "chest fly" to "flye",
        "pec deck" to "flye",
        "fly" to "flye",
        "hammer curl" to "curl",
        "preacher curl" to "curl",
        "bicep curl" to "curl",
        "curl" to "curl",
        "tricep" to "triceps_extension",
        "skullcrusher" to "triceps_extension",
        "pushdown" to "triceps_extension",
        "dip" to "triceps_extension",
        "chin up" to "pull_up",
        "pull up" to "pull_up",
        "lat pulldown" to "pull_up",
        "pulldown" to "pull_up",
        "pendlay row" to "row",
        "bent over row" to "row",
        "cable row" to "row",
        "seated row" to "row",
        "t-bar row" to "row",
        "row" to "row",
        "push up" to "push_up",
        "lunge" to "lunge",
        "step up" to "lunge",
        "leg curl" to "leg_curl",
        "hamstring curl" to "leg_curl",
        "leg extension" to "squat",
        "calf raise" to "calf_raise",
        "hip thrust" to "hip_raise",
        "glute bridge" to "hip_raise",
        "shrug" to "shrug",
        "plank" to "plank",
        "crunch" to "crunch",
        "sit up" to "sit_up",
        "leg raise" to "leg_raise",
        "hanging knee" to "leg_raise",
        "back extension" to "hyperextension",
        "hyperextension" to "hyperextension",
        "kettlebell swing" to "hip_swing",
        "farmer" to "carry",
        "clean" to "olympic_lift",
        "snatch" to "olympic_lift",
        "cable crunch" to "crunch",
        "ab wheel" to "core",
        "pallof" to "core",
    )

    fun segmentTypeToFitCategory(segmentType: Int?): Int {
        val name = segmentType?.let { HC_SEGMENT_TO_FIT[it] } ?: "unknown"
        return FIT_CATEGORY[name] ?: 65534
    }

    fun exerciseNameToFitCategory(exerciseName: String?): Int {
        if (exerciseName.isNullOrBlank()) return 65534
        val s = exerciseName.trim().lowercase()
        FIT_CATEGORY[s]?.let { return it }
        val base = s.substringBefore(',').trim()
        for ((kw, cat) in LIFTOSAUR_TO_FIT) {
            if (kw in base || kw in s) {
                return FIT_CATEGORY[cat] ?: 65534
            }
        }
        return 65534
    }
}

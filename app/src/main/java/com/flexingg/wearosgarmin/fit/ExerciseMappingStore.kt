package com.flexingg.wearosgarmin.fit

import android.content.Context
import org.json.JSONObject

data class GarminCategoryOption(
    val id: Int,
    val label: String,
)

data class ResolvedExercise(
    val liftosaurName: String,
    val garminCategoryId: Int,
    val garminLabel: String,
    val isCustom: Boolean,
)

class ExerciseMappingStore(context: Context) {
    private val prefs = context.getSharedPreferences("exercise_mappings", Context.MODE_PRIVATE)

    companion object {
        val ALL_GARMIN_CATEGORIES: List<GarminCategoryOption> = listOf(
            GarminCategoryOption(0, "Bench Press"),
            GarminCategoryOption(1, "Calf Raise"),
            GarminCategoryOption(2, "Cardio"),
            GarminCategoryOption(3, "Carry"),
            GarminCategoryOption(4, "Chop"),
            GarminCategoryOption(5, "Core"),
            GarminCategoryOption(6, "Crunch"),
            GarminCategoryOption(7, "Curl"),
            GarminCategoryOption(8, "Deadlift"),
            GarminCategoryOption(9, "Flye"),
            GarminCategoryOption(10, "Hip Raise"),
            GarminCategoryOption(11, "Hip Stability"),
            GarminCategoryOption(12, "Hip Swing"),
            GarminCategoryOption(13, "Hyperextension"),
            GarminCategoryOption(14, "Lateral Raise"),
            GarminCategoryOption(15, "Leg Curl"),
            GarminCategoryOption(16, "Leg Raise"),
            GarminCategoryOption(17, "Lunge"),
            GarminCategoryOption(18, "Olympic Lift"),
            GarminCategoryOption(19, "Plank"),
            GarminCategoryOption(20, "Plyo"),
            GarminCategoryOption(21, "Pull Up"),
            GarminCategoryOption(22, "Push Up"),
            GarminCategoryOption(23, "Row"),
            GarminCategoryOption(24, "Shoulder Press"),
            GarminCategoryOption(25, "Shoulder Stability"),
            GarminCategoryOption(26, "Shrug"),
            GarminCategoryOption(27, "Sit Up"),
            GarminCategoryOption(28, "Squat"),
            GarminCategoryOption(29, "Total Body"),
            GarminCategoryOption(30, "Triceps Extension"),
            GarminCategoryOption(31, "Warm Up"),
            GarminCategoryOption(32, "Run"),
            GarminCategoryOption(65534, "Unknown"),
        )

        private val LABEL_BY_ID: Map<Int, String> = ALL_GARMIN_CATEGORIES.associate { it.id to it.label }

        fun labelFor(categoryId: Int): String = LABEL_BY_ID[categoryId] ?: "Unknown"

        fun normalizeKey(name: String): String =
            name.trim().lowercase().replace(Regex("\\s+"), " ")
    }

    fun getCustomMappings(): Map<String, Int> {
        val raw = prefs.getString("custom_map_json", "{}").orEmpty()
        return try {
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, Int>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = obj.getInt(k)
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun setCustomMapping(liftosaurName: String, garminCategoryId: Int) {
        val key = liftosaurName.trim()
        if (key.isBlank()) return
        val map = getCustomMappings().toMutableMap()
        // Remove any case-insensitive duplicate before setting
        val norm = normalizeKey(key)
        map.keys.filter { normalizeKey(it) == norm }.forEach { map.remove(it) }
        map[key] = garminCategoryId
        save(map)
    }

    fun removeCustomMapping(liftosaurName: String) {
        val norm = normalizeKey(liftosaurName)
        val map = getCustomMappings().toMutableMap()
        map.keys.filter { normalizeKey(it) == norm }.forEach { map.remove(it) }
        save(map)
    }

    fun resolve(liftosaurName: String?): ResolvedExercise {
        val display = liftosaurName?.trim().orEmpty()
        if (display.isBlank()) {
            return ResolvedExercise("", 65534, "Unknown", isCustom = false)
        }
        val norm = normalizeKey(display)
        val custom = getCustomMappings()
        // Match exact or base name (before comma) against custom overrides
        val exactHit = custom.entries.firstOrNull { normalizeKey(it.key) == norm }
        if (exactHit != null) {
            return ResolvedExercise(display, exactHit.value, labelFor(exactHit.value), isCustom = true)
        }
        val baseNorm = norm.substringBefore(',').trim()
        val baseHit = custom.entries.firstOrNull { normalizeKey(it.key) == baseNorm }
        if (baseHit != null) {
            return ResolvedExercise(display, baseHit.value, labelFor(baseHit.value), isCustom = true)
        }
        val autoId = FitMappings.exerciseNameToFitCategory(display)
        return ResolvedExercise(display, autoId, labelFor(autoId), isCustom = false)
    }

    fun toResolverMap(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for ((k, v) in getCustomMappings()) {
            out[normalizeKey(k)] = v
        }
        return out
    }

    private fun save(map: Map<String, Int>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs.edit().putString("custom_map_json", obj.toString()).apply()
    }
}

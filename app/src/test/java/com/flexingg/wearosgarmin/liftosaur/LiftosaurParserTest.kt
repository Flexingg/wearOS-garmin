package com.flexingg.wearosgarmin.liftosaur

import com.flexingg.wearosgarmin.fit.FitMappings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiftosaurParserTest {

    @Test
    fun parsesLiftohistoryAndMatchesWorkout() {
        val sampleText = """
            2026-11-30 10:00:43 +00:00 / program: "GZCLP" / dayName: "Upper A" / week: 3 / dayInWeek: 1 / duration: 3190s / exercises: {
              Overhead Press / 1x5 120lb, 2x10 95lb / warmup: 1x5 60lb / target: 1x5 120lb 180s
              Reverse Lunge, Barbell / 3x8|8 100lb / target: 3x8 100lb 90s
              Lat Pulldown / 2x12 50kg
            }
        """.trimIndent()

        val rec = LiftosaurParser.parseLiftohistory(sampleText)
        assertNotNull(rec)
        rec!!
        assertEquals("Upper A", rec.suggestedActivityName())
        assertEquals(8, rec.sets.size) // 1 + 2 + 3 + 2
        assertEquals("Overhead Press", rec.sets[0].exerciseName)
        assertEquals(5, rec.sets[0].reps)
        assertTrue((rec.sets[0].weightKg ?: 0.0) in 54.0..55.0)
        assertEquals("lb", rec.sets[0].weightUnit)
        assertEquals(50.0, rec.sets[7].weightKg!!, 0.01)
        assertEquals("kg", rec.sets[7].weightUnit)

        // Match against a Health Connect workout starting 30s later
        val start = rec.startEpochSec + 30.0
        val end = start + 3192.0
        val match = LiftosaurParser.matchAndBuildSets(listOf(rec), start, end)
        assertNotNull(match)
        assertEquals("Upper A", match!!.activityName)
        assertEquals(8, match.sets.size)
        assertEquals(24, FitMappings.exerciseNameToFitCategory(match.sets[0].exerciseName)) // shoulder_press
        assertEquals(17, FitMappings.exerciseNameToFitCategory(match.sets[3].exerciseName)) // lunge
        assertEquals(21, FitMappings.exerciseNameToFitCategory(match.sets[6].exerciseName)) // pull_up
    }

    @Test
    fun genericDayNameIncludesProgramName() {
        val sampleText = """
            2026-11-30 10:00:00 +00:00 / program: "5/3/1 BBB" / dayName: "Day 1" / duration: 3000s / exercises: {
              Squat, Barbell / 3x5 225lb
            }
        """.trimIndent()
        val rec = LiftosaurParser.parseLiftohistory(sampleText)!!
        assertEquals("5/3/1 BBB - Day 1", rec.suggestedActivityName())
    }
}

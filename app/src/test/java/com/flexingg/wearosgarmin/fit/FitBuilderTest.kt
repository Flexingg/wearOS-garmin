package com.flexingg.wearosgarmin.fit

import com.flexingg.wearosgarmin.hc.HrPoint
import com.flexingg.wearosgarmin.hc.RoutePoint
import com.flexingg.wearosgarmin.hc.SessionData
import com.flexingg.wearosgarmin.hc.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitBuilderTest {

    private fun makeSyntheticTemplate(isWalk: Boolean, includeTiz: Boolean = true): ByteArray {
        val w = FitWriter(protocolVersion = 0x10, profileVersion = 21115)
        val ts = unixToFit(1764000000.0)
        // file_id (0)
        w.writeSized(0, listOf(
            FitWriter.SizedField(3, 0x8C, 1234567890L),
            FitWriter.SizedField(4, 0x86, ts),
            FitWriter.SizedField(1, 0x84, 1L),
            FitWriter.SizedField(2, 0x84, 3704L),
            FitWriter.SizedField(0, 0x00, 4L),
        ))
        // file_creator (49)
        w.writeSized(49, listOf(FitWriter.SizedField(0, 0x84, 1905L)))
        // event timer start (21)
        w.writeSized(21, listOf(
            FitWriter.SizedField(253, 0x86, ts),
            FitWriter.SizedField(3, 0x86, 0L),
            FitWriter.SizedField(0, 0x00, 0L),
            FitWriter.SizedField(1, 0x00, 0L),
            FitWriter.SizedField(4, 0x02, 0L),
        ))
        // device_info creator (23)
        w.writeSized(23, listOf(
            FitWriter.SizedField(253, 0x86, ts),
            FitWriter.SizedField(3, 0x8C, 1234567890L),
            FitWriter.SizedField(2, 0x84, 1L),
            FitWriter.SizedField(4, 0x84, 3704L),
            FitWriter.SizedField(5, 0x84, 1905L),
            FitWriter.SizedField(0, 0x02, 0L),
            FitWriter.SizedField(25, 0x00, 5L),
        ))
        // sport (12)
        w.writeSized(12, listOf(
            FitWriter.SizedField(3, 0x07, if (isWalk) "Walk" else "Strength", 32),
            FitWriter.SizedField(0, 0x00, if (isWalk) 11L else 10L),
            FitWriter.SizedField(1, 0x00, if (isWalk) 0L else 20L),
        ))
        // record (20)
        if (isWalk) {
            w.writeSized(20, listOf(
                FitWriter.SizedField(253, 0x86, ts),
                FitWriter.SizedField(0, 0x85, degToSemicircles(33.5)),
                FitWriter.SizedField(1, 0x85, degToSemicircles(-81.8)),
                FitWriter.SizedField(5, 0x86, 0L),
                FitWriter.SizedField(73, 0x86, 1000L),
                FitWriter.SizedField(78, 0x86, 2500L),
                FitWriter.SizedField(87, 0x84, null),
                FitWriter.SizedField(3, 0x02, 90L),
                FitWriter.SizedField(4, 0x02, null),
                FitWriter.SizedField(53, 0x02, null),
            ))
            w.writeSized(160, listOf(
                FitWriter.SizedField(3, 0x86, 2500L),
                FitWriter.SizedField(4, 0x86, 1000L),
            ))
            w.writeSized(19, listOf(
                FitWriter.SizedField(253, 0x86, ts + 60),
                FitWriter.SizedField(254, 0x84, 0L),
                FitWriter.SizedField(0, 0x00, 9L),
                FitWriter.SizedField(1, 0x00, 1L),
                FitWriter.SizedField(2, 0x86, ts),
                FitWriter.SizedField(3, 0x85, degToSemicircles(33.5)),
                FitWriter.SizedField(4, 0x85, degToSemicircles(-81.8)),
                FitWriter.SizedField(5, 0x85, degToSemicircles(33.5)),
                FitWriter.SizedField(6, 0x85, degToSemicircles(-81.8)),
                FitWriter.SizedField(7, 0x86, 60000L),
                FitWriter.SizedField(8, 0x86, 60000L),
                FitWriter.SizedField(9, 0x86, 10000L),
                FitWriter.SizedField(10, 0x86, null),
                FitWriter.SizedField(11, 0x84, 10L),
                FitWriter.SizedField(15, 0x02, 90L),
                FitWriter.SizedField(16, 0x02, 100L),
                FitWriter.SizedField(21, 0x84, 0L),
                FitWriter.SizedField(22, 0x84, 0L),
                FitWriter.SizedField(24, 0x00, 7L),
                FitWriter.SizedField(25, 0x00, 11L),
                FitWriter.SizedField(39, 0x00, 0L),
                FitWriter.SizedField(110, 0x86, 1000L),
                FitWriter.SizedField(111, 0x86, 1000L),
                FitWriter.SizedField(112, 0x86, 2500L),
                FitWriter.SizedField(113, 0x86, 2500L),
                FitWriter.SizedField(114, 0x86, 2500L),
            ))
        } else {
            w.writeSized(20, listOf(
                FitWriter.SizedField(253, 0x86, ts),
                FitWriter.SizedField(5, 0x86, 0L),
                FitWriter.SizedField(3, 0x02, 95L),
                FitWriter.SizedField(136, 0x02, 95L),
            ))
        }
        // closing device_info (23)
        w.writeSized(23, listOf(
            FitWriter.SizedField(253, 0x86, ts + 60),
            FitWriter.SizedField(3, 0x8C, 1234567890L),
            FitWriter.SizedField(2, 0x84, 1L),
            FitWriter.SizedField(4, 0x84, 3704L),
            FitWriter.SizedField(5, 0x84, 1905L),
            FitWriter.SizedField(0, 0x02, 0L),
            FitWriter.SizedField(25, 0x00, 5L),
        ))
        // session (18)
        w.writeSized(18, listOf(
            FitWriter.SizedField(253, 0x86, ts + 61),
            FitWriter.SizedField(254, 0x84, 0L),
            FitWriter.SizedField(0, 0x00, 9L),
            FitWriter.SizedField(1, 0x00, 1L),
            FitWriter.SizedField(2, 0x86, ts),
            FitWriter.SizedField(5, 0x00, if (isWalk) 11L else 10L),
            FitWriter.SizedField(6, 0x00, if (isWalk) 0L else 20L),
            FitWriter.SizedField(7, 0x86, 60000L),
            FitWriter.SizedField(8, 0x86, 60000L),
            FitWriter.SizedField(9, 0x86, 0L),
            FitWriter.SizedField(10, 0x86, 0L),
            FitWriter.SizedField(11, 0x84, 50L),
            FitWriter.SizedField(16, 0x02, 95L),
            FitWriter.SizedField(17, 0x02, 120L),
            FitWriter.SizedField(22, 0x84, 0L),
            FitWriter.SizedField(23, 0x84, 0L),
            FitWriter.SizedField(25, 0x84, 0L),
            FitWriter.SizedField(26, 0x84, 1L),
            FitWriter.SizedField(28, 0x00, 0L),
            FitWriter.SizedField(78, 0x86, 0L),
            FitWriter.SizedField(110, 0x07, if (isWalk) "Walk" else "Strength", 32),
            FitWriter.SizedField(124, 0x86, 0L),
            FitWriter.SizedField(125, 0x86, 0L),
            FitWriter.SizedField(151, 0x84, 0L),
        ))
        if (includeTiz) {
            w.writeSized(216, listOf(
                FitWriter.SizedField(253, 0x86, ts + 61),
                FitWriter.SizedField(2, 0x86, listOf(60000L, 0L, 0L, 0L, 0L, 0L, 0L)),
                FitWriter.SizedField(0, 0x84, 18L),
                FitWriter.SizedField(1, 0x84, 0L),
                FitWriter.SizedField(6, 0x02, listOf(100L, 119L, 139L, 159L, 179L, 199L)),
                FitWriter.SizedField(10, 0x00, 1L),
                FitWriter.SizedField(11, 0x02, 199L),
                FitWriter.SizedField(12, 0x02, 54L),
            ))
        }
        // activity (34)
        w.writeSized(34, listOf(
            FitWriter.SizedField(253, 0x86, ts + 61),
            FitWriter.SizedField(0, 0x86, 60000L),
            FitWriter.SizedField(1, 0x84, 1L),
            FitWriter.SizedField(2, 0x00, 0L),
            FitWriter.SizedField(3, 0x00, 26L),
            FitWriter.SizedField(4, 0x00, 1L),
            FitWriter.SizedField(5, 0x86, ts + 61 - 18000),
        ))
        return w.toBytes()
    }

    @Test
    fun buildsValidWalkFitWithTizFallback() {
        val walkTplNoTiz = makeSyntheticTemplate(isWalk = true, includeTiz = false)
        val strengthTplWithTiz = makeSyntheticTemplate(isWalk = false, includeTiz = true)
        val t0 = 1795988280.0
        val session = SessionData(
            id = "walk-1",
            sport = FitMappings.WALKING,
            title = "Evening Walk",
            sourcePackage = "com.fitbit.FitbitMobile",
            startSec = t0,
            endSec = t0 + 120.0,
            utcOffsetSec = -18000,
            totalCaloriesKcal = 85.0,
            heartRate = (0..120 step 2).map { HrPoint(t0 + it, 95.0 + (it % 20)) },
            route = (0..120).map { RoutePoint(t0 + it, 33.6 + it * 0.00001, -81.84, 10.0 + it * 0.05) },
            steps = emptyList(),
            distance = emptyList(),
            laps = emptyList(),
            pauses = emptyList(),
            sets = emptyList(),
        )

        val built = FitBuilder.build(session, walkTplNoTiz, tizFallbackTemplateBytes = strengthTplWithTiz)
        val parsed = readFit(built.bytes)

        assertTrue("CRC must be valid", parsed.crcOk)
        assertEquals(3704L, parsed.byNum(0).first().fields[2])
        assertEquals(1234567890L, parsed.byNum(0).first().fields[3])
        assertEquals(11L, parsed.byNum(18).first().fields[5])
        assertTrue("Distance should be > 100m", built.distanceMeters > 100.0)
        assertEquals(121, built.hrSamples)
        assertTrue("TIZ should be borrowed from strength template", parsed.byNum(216).isNotEmpty())
    }

    @Test
    fun buildsValidStrengthFitWithSets() {
        val strengthTpl = makeSyntheticTemplate(isWalk = false, includeTiz = true)
        val t0 = 1796032843.0
        val session = SessionData(
            id = "lift-1",
            sport = FitMappings.STRENGTH,
            title = "Morning Lift",
            sourcePackage = "com.fitbit.FitbitMobile",
            startSec = t0,
            endSec = t0 + 300.0,
            utcOffsetSec = -18000,
            totalCaloriesKcal = 120.0,
            heartRate = (0..300 step 2).map { HrPoint(t0 + it, 88.0 + (it % 30)) },
            route = emptyList(),
            steps = emptyList(),
            distance = emptyList(),
            laps = emptyList(),
            pauses = emptyList(),
            sets = listOf(
                WorkoutSet(t0 + 10.0, t0 + 40.0, segmentType = 5, reps = 8),
                WorkoutSet(t0 + 120.0, t0 + 150.0, segmentType = 5, reps = 8),
            ),
        )

        val built = FitBuilder.build(session, strengthTpl)
        val parsed = readFit(built.bytes)

        assertTrue("CRC must be valid", parsed.crcOk)
        assertEquals(10L, parsed.byNum(18).first().fields[5])
        assertEquals(20L, parsed.byNum(18).first().fields[6])
        assertEquals(16L, parsed.byNum(18).first().fields[10]) // total reps
        assertTrue("Should emit active + rest set messages", parsed.byNum(225).size >= 2)
    }
}

package com.flexingg.wearosgarmin.fit

import com.flexingg.wearosgarmin.hc.SessionData
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

private val PREAMBLE_COPY = setOf(0, 49, 288, 327, 326, 23, 22, 141, 2, 3, 79, 12, 13, 7)
private const val MILE_METERS = 1609.344

data class FitBuildResult(
    val bytes: ByteArray,
    val recordCount: Int,
    val lapCount: Int,
    val setCount: Int,
    val distanceMeters: Double,
    val hrSamples: Int,
)

class ParsedTemplate(val fit: FitFile) {
    val layouts: Map<Int, List<List<FitFieldDef>>>
    val preamble: List<FitMessage>
    val closingDeviceInfo: List<FitMessage>
    val tizProto: Map<Int, Any?>?
    val sessionProto: FitMessage?

    init {
        val layMap = LinkedHashMap<Int, MutableList<List<FitFieldDef>>>()
        for (ev in fit.events) {
            if (ev is FitEvent.Def) {
                val list = layMap.getOrPut(ev.def.globalNum) { ArrayList() }
                if (ev.def.fields !in list) list.add(ev.def.fields)
            }
        }
        layouts = layMap
        val msgs = fit.messages
        val firstRec = msgs.indexOfFirst { it.globalNum == 20 }.let { if (it < 0) msgs.size else it }
        preamble = msgs.subList(0, firstRec).filter { it.globalNum in PREAMBLE_COPY || it.globalNum == 21 }

        val tail = ArrayList<FitMessage>()
        for (m in msgs.asReversed()) {
            if (m.globalNum == 23) tail.add(m) else if (tail.isNotEmpty()) break
        }
        closingDeviceInfo = tail.asReversed()
        tizProto = fit.byNum(216).firstOrNull()?.fields
        sessionProto = fit.byNum(18).firstOrNull()
    }

    fun layout(gnum: Int, want: Set<Int> = emptySet(), avoid: Set<Int> = emptySet()): List<FitFieldDef>? {
        val lays = layouts[gnum].orEmpty()
        for (lay in lays) {
            val nums = lay.map { it.num }.toSet()
            if ((want.isEmpty() || nums.containsAll(want)) && (avoid.isEmpty() || nums.none { it in avoid })) {
                return lay
            }
        }
        return lays.firstOrNull()
    }

    fun localOffsetSec(): Int {
        val a = fit.byNum(34).firstOrNull() ?: return 0
        val localTs = (a.fields[5] as? Number)?.toLong() ?: return 0
        val utcTs = (a.fields[253] as? Number)?.toLong() ?: return 0
        return (localTs - utcTs).toInt()
    }
}

object FitBuilder {

    fun build(
        session: SessionData,
        templateBytes: ByteArray,
        tizFallbackTemplateBytes: ByteArray? = null,
        customExerciseMap: Map<String, Int> = emptyMap(),
    ): FitBuildResult {
        val tpl = ParsedTemplate(readFit(templateBytes))
        val tizTpl = if (tpl.tizProto == null && tizFallbackTemplateBytes != null) {
            val alt = ParsedTemplate(readFit(tizFallbackTemplateBytes))
            if (alt.tizProto != null && alt.layout(216) != null) alt else tpl
        } else {
            tpl
        }

        val sp = session.sport
        val start = session.startSec
        val end = max(session.endSec, start + 1.0)
        val sFit = unixToFit(start)
        val eFit = unixToFit(end)
        val utcOff = if (session.utcOffsetSec != 0) session.utcOffsetSec else tpl.localOffsetSec()

        val hr = session.heartRate.sortedBy { it.timeSec }
        val route = session.route.sortedBy { it.timeSec }
        val pauses = session.pauses
        val steps = session.steps
        val distIv = session.distance
        val hrGap = session.hrMaxGapSec
        val hasSteps = steps.isNotEmpty()

        fun isPaused(t: Double): Boolean = pauses.any { t >= it.startSec && t < it.endSec }

        val secs = ArrayList<Long>()
        var secT = start.toLong()
        val endLong = end.toLong()
        while (secT <= endLong) {
            if (!isPaused(secT.toDouble())) secs.add(secT)
            secT++
        }

        val latTs = DoubleArray(route.size) { route[it].timeSec }
        val latVs = DoubleArray(route.size) { route[it].lat }
        val lonVs = DoubleArray(route.size) { route[it].lon }
        val altRoute = route.filter { it.altMeters != null }
        val altTs = DoubleArray(altRoute.size) { altRoute[it].timeSec }
        val altVs = DoubleArray(altRoute.size) { altRoute[it].altMeters!! }
        val hrTs = DoubleArray(hr.size) { hr[it].timeSec }
        val hrVs = DoubleArray(hr.size) { hr[it].bpm }

        fun distRate(t: Double): Double =
            distIv.sumOf { if (t >= it.startSec && t < it.endSec) it.value / max(1.0, it.endSec - it.startSec) else 0.0 }

        fun stepRate(t: Double): Double =
            steps.sumOf { if (t >= it.startSec && t < it.endSec) it.value / max(1.0, it.endSec - it.startSec) else 0.0 }

        class Rec(
            val t: Double,
            val lat: Double?,
            val lon: Double?,
            val alt: Double?,
            val dist: Double,
            val hr: Int?,
            val cad: Double?,
            var speed: Double? = null,
        )

        var cumDist = 0.0
        var prevLat: Double? = null
        var prevLon: Double? = null
        val recs = ArrayList<Rec>(secs.size)

        for (tLong in secs) {
            val t = tLong.toDouble()
            val lat = interp(latTs, latVs, t, 30.0)
            val lon = interp(latTs, lonVs, t, 30.0)
            val alt = interp(altTs, altVs, t, 60.0)
            if (route.isNotEmpty() && lat != null && lon != null && prevLat != null && prevLon != null) {
                val seg = haversine(prevLat, prevLon, lat, lon)
                if (seg < 50.0) cumDist += seg
            } else if (route.isEmpty() && sp.moving) {
                cumDist += distRate(t)
            }
            if (lat != null && lon != null) {
                prevLat = lat
                prevLon = lon
            }
            val h = interp(hrTs, hrVs, t, hrGap)
            val spm = if (hasSteps) stepRate(t) * 60.0 else 0.0
            val cad = if (sp.moving && hasSteps) (if (spm > 0.0) spm / 2.0 else 0.0) else null
            recs.add(Rec(t, lat, lon, alt, cumDist, h?.roundToInt(), cad))
        }

        for (i in recs.indices) {
            val j0 = max(0, i - 5)
            val j1 = min(recs.size - 1, i + 5)
            val dt = recs[j1].t - recs[j0].t
            recs[i].speed = if (sp.moving) {
                if (dt > 0.0) (recs[j1].dist - recs[j0].dist) / dt else 0.0
            } else {
                null
            }
        }

        val totalDist = recs.lastOrNull()?.dist ?: 0.0
        val totalSteps = steps.sumOf { it.value }
        val timerTime = max(0, recs.size - 1).toDouble()
        val elapsed = end - start

        val w = FitWriter(protocolVersion = tpl.fit.protocolVersion, profileVersion = tpl.fit.profileVersion)

        // ---- Preamble (cloned from watch template)
        for (m in tpl.preamble) {
            when (m.globalNum) {
                0 -> copyMsg(w, m, overrides = mapOf(4 to sFit))
                21 -> copyMsg(w, m, ts = sFit)
                12 -> {
                    val ov = if (sp.name != m.fields[3]) mapOf(0 to sp.sport, 1 to sp.subSport, 3 to sp.name) else null
                    copyMsg(w, m, overrides = ov)
                }
                else -> copyMsg(w, m, ts = if (253 in m.fields) sFit else null)
            }
        }

        val hrBounds = tizTpl.tizProto
        val tizLayout = tizTpl.layout(216)

        fun emitTiz(refMesg: Int, refIdx: Int, tsFit: Long, a: Double, b: Double) {
            if (hrBounds == null || tizLayout == null) return
            val bounds = (hrBounds[6] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()
            val zones = LongArray(7)
            for (r in recs) {
                if (r.t >= a && r.t < b && r.hr != null) {
                    val z = bounds.count { r.hr > it }.coerceAtMost(6)
                    zones[z] += 1000L
                }
            }
            val vals = HashMap(hrBounds)
            vals[253] = tsFit
            vals[0] = refMesg
            vals[1] = refIdx
            vals[2] = zones.toList()
            emit(w, 216, tizLayout, vals)
        }

        // ---- Records, GPS metadata, Laps, Sets
        val recLayHr = tpl.layout(20, want = setOf(3))!!
        val recLayNoHr = tpl.layout(20, avoid = setOf(3)) ?: recLayHr
        val gpsLay = tpl.layout(160)
        val lapLay = tpl.layout(19)
        val eventLay = tpl.layout(21)!!

        val lapBounds = ArrayList<Double>()
        if (sp.moving && lapLay != null) {
            if (session.laps.isNotEmpty()) {
                for (l in session.laps) lapBounds.add(l.endSec)
            } else {
                var nxt = MILE_METERS
                for (r in recs) {
                    if (r.dist >= nxt) {
                        lapBounds.add(r.t)
                        nxt += MILE_METERS
                    }
                }
            }
        }
        val finalLapBounds = lapBounds.filter { it < end } + end

        fun stepCycles(a: Double, b: Double): Double =
            steps.sumOf { s ->
                val ov = max(0.0, min(b, s.endSec) - max(a, s.startSec))
                s.value * ov / max(1.0, s.endSec - s.startSec)
            } / 2.0

        data class LapSummary(
            val start: Double, val end: Double, val idx: Int, val trigger: Int,
            val dist: Double, val timer: Double, val elapsed: Double, val cycles: Double,
            val hrAvg: Double?, val hrMax: Int?, val cadAvg: Double?, val cadMax: Double?,
            val spdAvg: Double?, val spdMax: Double?, val asc: Double?, val desc: Double?,
            val altMin: Double?, val altMax: Double?, val altAvg: Double?,
            val nec: Pair<Double, Double>?, val swc: Pair<Double, Double>?,
            val first: Pair<Double, Double>?, val last: Pair<Double, Double>?,
        )

        fun summarizeLap(a: Double, b: Double, idx: Int, trigger: Int): LapSummary {
            val rs = recs.filter { it.t >= a && it.t <= b }
            val hrs = rs.mapNotNull { it.hr }
            val lats = rs.mapNotNull { it.lat }
            val lons = rs.mapNotNull { it.lon }
            val alts = rs.mapNotNull { it.alt }
            val (asc, desc) = climb(alts)
            val d = if (rs.isNotEmpty()) rs.last().dist - rs.first().dist else 0.0
            val timer = max(0, rs.size - 1).toDouble()
            val cyc = stepCycles(a, b)
            val spds = rs.mapNotNull { it.speed }
            val cads = rs.mapNotNull { it.cad }.filter { it > 0.0 }
            val firstPos = rs.firstOrNull { it.lat != null && it.lon != null }
            val lastPos = rs.lastOrNull { it.lat != null && it.lon != null }
            return LapSummary(
                start = a, end = b, idx = idx, trigger = trigger, dist = d, timer = timer,
                elapsed = b - a, cycles = cyc,
                hrAvg = if (hrs.isNotEmpty()) hrs.average() else null,
                hrMax = hrs.maxOrNull(),
                cadAvg = if (cads.isNotEmpty()) cads.average() else null,
                cadMax = cads.maxOrNull(),
                spdAvg = if (timer > 0) d / timer else null,
                spdMax = spds.maxOrNull(),
                asc = asc, desc = desc,
                altMin = alts.minOrNull(), altMax = alts.maxOrNull(),
                altAvg = if (alts.isNotEmpty()) alts.average() else null,
                nec = if (lats.isNotEmpty()) lats.max() to lons.max() else null,
                swc = if (lats.isNotEmpty()) lats.min() to lons.min() else null,
                first = firstPos?.let { it.lat!! to it.lon!! },
                last = lastPos?.let { it.lat!! to it.lon!! },
            )
        }

        fun emitLap(l: LapSummary, cal: Int?) {
            if (lapLay == null) return
            val v = HashMap<Int, Any?>()
            v[253] = unixToFit(l.end)
            v[254] = l.idx
            v[0] = 9
            v[1] = 1
            v[2] = unixToFit(l.start)
            v[7] = scaled(l.elapsed, 1000.0)
            v[8] = scaled(l.timer, 1000.0)
            v[9] = scaled(l.dist, 100.0)
            v[10] = if (hasSteps) l.cycles.toLong() else null
            v[11] = cal
            v[15] = scaled(l.hrAvg, 1.0)
            v[16] = l.hrMax
            v[17] = l.cadAvg?.toInt()
            v[18] = l.cadMax?.toInt()
            v[21] = scaled(l.asc, 1.0)
            v[22] = scaled(l.desc, 1.0)
            v[24] = l.trigger
            v[25] = sp.sport
            v[39] = sp.subSport
            v[110] = scaled(l.spdAvg, 1000.0)
            v[111] = scaled(l.spdMax, 1000.0)
            v[112] = scaled(l.altAvg, 5.0, 500.0)
            v[113] = scaled(l.altMin, 5.0, 500.0)
            v[114] = scaled(l.altMax, 5.0, 500.0)
            v[80] = l.cadAvg?.let { ((it % 1.0) * 128.0).toInt() }
            if (l.first != null && l.last != null && l.nec != null && l.swc != null) {
                v[3] = degToSemicircles(l.first.first)
                v[4] = degToSemicircles(l.first.second)
                v[5] = degToSemicircles(l.last.first)
                v[6] = degToSemicircles(l.last.second)
                v[27] = degToSemicircles(l.nec.first)
                v[28] = degToSemicircles(l.nec.second)
                v[29] = degToSemicircles(l.swc.first)
                v[30] = degToSemicircles(l.swc.second)
            }
            emit(w, 19, lapLay, v)
        }

        // ---- Strength sets
        val setLay = tpl.layout(225) ?: listOf(
            FitFieldDef(254, 4, 0x86), FitFieldDef(0, 4, 0x86), FitFieldDef(6, 4, 0x86),
            FitFieldDef(7, 4, 0x84), FitFieldDef(8, 4, 0x84), FitFieldDef(3, 2, 0x84),
            FitFieldDef(4, 2, 0x84), FitFieldDef(9, 2, 0x84), FitFieldDef(10, 2, 0x84),
            FitFieldDef(11, 2, 0x84), FitFieldDef(12, 2, 0x84), FitFieldDef(13, 2, 0x84),
            FitFieldDef(2, 2, 0x0A), FitFieldDef(5, 1, 0x02),
        )
        val sortedSets = session.sets.sortedBy { it.startSec }
        val setMsgs = ArrayList<Map<Int, Any?>>()
        var setIdx = 0
        for (i in sortedSets.indices) {
            val s = sortedSets[i]
            val rawNxt = if (i + 1 < sortedSets.size) sortedSets[i + 1].startSec else end
            val nxt = max(s.endSec, rawNxt)
            val cat = if (!s.exerciseName.isNullOrBlank()) {
                val norm = ExerciseMappingStore.normalizeKey(s.exerciseName)
                val baseNorm = norm.substringBefore(',').trim()
                customExerciseMap[norm]
                    ?: customExerciseMap[baseNorm]
                    ?: FitMappings.exerciseNameToFitCategory(s.exerciseName)
            } else {
                FitMappings.segmentTypeToFitCategory(s.segmentType)
            }
            // FIT SDK fit_base_unit: 0 = kilogram, 1 = pound
            val unitCode = if (s.weightKg != null) (if (s.weightUnit.equals("kg", ignoreCase = true)) 0 else 1) else null
            setMsgs.add(
                mapOf(
                    254 to unixToFit(nxt),
                    0 to scaled(max(1.0, s.endSec - s.startSec), 1000.0),
                    6 to unixToFit(s.startSec),
                    7 to listOf(cat, null),
                    8 to listOf(null, null),
                    3 to s.reps,
                    4 to scaled(s.weightKg, 16.0),
                    9 to unitCode,
                    10 to setIdx,
                    5 to 1,
                )
            )
            setIdx++
            if (nxt - s.endSec >= 1.0) {
                setMsgs.add(
                    mapOf(
                        254 to unixToFit(nxt),
                        0 to scaled(nxt - s.endSec, 1000.0),
                        6 to unixToFit(s.endSec),
                        10 to setIdx,
                        5 to 0,
                    )
                )
                setIdx++
            }
        }
        val pendingSets = ArrayDeque(setMsgs)

        fun emitSet(v: Map<Int, Any?>) {
            emit(w, 225, setLay, v)
            val a = ((v[6] as Number).toLong() + FIT_EPOCH_OFFSET).toDouble()
            val durSec = ((v[0] as Number).toLong()) / 1000.0
            emitTiz(216, (v[10] as Number).toInt(), (v[254] as Number).toLong(), a, a + durSec)
        }

        val totalKcal = session.totalCaloriesKcal
        val lapsOut = ArrayList<LapSummary>()
        var lapStart = start
        var lapI = 0
        var prevT: Double? = null

        for (r in recs) {
            if (prevT != null && r.t - prevT > 1.0) {
                emit(w, 21, eventLay, mapOf(253 to unixToFit(prevT + 1.0), 3 to 0, 0 to 0, 1 to 4, 4 to 0))
                emit(w, 21, eventLay, mapOf(253 to unixToFit(r.t), 3 to 0, 0 to 0, 1 to 0, 4 to 0))
            }
            prevT = r.t
            val lay = if (r.hr != null) recLayHr else recLayNoHr
            val v = HashMap<Int, Any?>()
            v[253] = unixToFit(r.t)
            v[5] = scaled(r.dist, 100.0)
            v[3] = r.hr
            v[136] = r.hr
            v[73] = scaled(r.speed, 1000.0)
            v[78] = scaled(r.alt, 5.0, 500.0)
            v[4] = r.cad?.toInt()
            v[53] = r.cad?.let { ((it % 1.0) * 128.0).toInt() }
            v[87] = if (sp.moving && hasSteps) {
                val stride = if (r.cad != null && r.cad > 0.0 && r.speed != null) r.speed!! / (r.cad / 60.0) else 0.0
                scaled(stride, 100.0)
            } else {
                null
            }
            if (r.lat != null && r.lon != null) {
                v[0] = degToSemicircles(r.lat)
                v[1] = degToSemicircles(r.lon)
            }
            emit(w, 20, lay, v)

            val rFitTs = unixToFit(r.t)
            while (pendingSets.isNotEmpty() && (pendingSets.first()[254] as Number).toLong() <= rFitTs && rFitTs < eFit) {
                emitSet(pendingSets.removeFirst())
            }
            if (gpsLay != null && r.lat != null) {
                emit(w, 160, gpsLay, mapOf(3 to scaled(r.alt, 5.0, 500.0), 4 to scaled(r.speed, 1000.0)))
            }
            if (lapLay != null && sp.moving && lapI < finalLapBounds.size - 1 && r.t >= finalLapBounds[lapI]) {
                val l = summarizeLap(lapStart, r.t, lapI, if (session.laps.isEmpty()) 2 else 0)
                lapsOut.add(l)
                val cal = totalKcal?.let { (it * l.timer / max(1.0, timerTime)).roundToInt() }
                emitLap(l, cal)
                emitTiz(19, lapI, rFitTs, lapStart, r.t)
                lapStart = r.t + 1.0
                lapI++
            }
        }

        // ---- Closing
        var finalLap: LapSummary? = null
        var finalLapCal: Int? = null
        if (lapLay != null && sp.moving) {
            val l = summarizeLap(lapStart, end, lapI, 7)
            lapsOut.add(l)
            finalLap = l
            finalLapCal = totalKcal?.let { (it * l.timer / max(1.0, timerTime)).roundToInt() }
        }
        emit(w, 21, eventLay, mapOf(253 to eFit, 3 to 0, 0 to 0, 1 to 4, 4 to 0))
        for (m in tpl.closingDeviceInfo) {
            copyMsg(w, m, ts = eFit)
        }
        while (pendingSets.isNotEmpty()) {
            emitSet(pendingSets.removeFirst())
        }
        if (lapLay != null && sp.moving && finalLap != null) {
            emitLap(finalLap, finalLapCal)
            emitTiz(19, lapI, eFit, finalLap.start, end + 1.0)
        }

        // ---- Session + Activity
        val hrs = recs.mapNotNull { it.hr }
        val lats = recs.mapNotNull { it.lat }
        val lons = recs.mapNotNull { it.lon }
        val alts = recs.mapNotNull { it.alt }
        val cads = recs.mapNotNull { it.cad }.filter { it > 0.0 }
        val spds = recs.mapNotNull { it.speed }.filter { it > 0.0 }
        val activeSets = setMsgs.filter { (it[5] as? Number)?.toInt() == 1 }

        val sess = HashMap<Int, Any?>()
        sess[253] = eFit + 1
        sess[254] = 0
        sess[0] = 9
        sess[1] = 1
        sess[2] = sFit
        sess[5] = sp.sport
        sess[6] = sp.subSport
        sess[7] = scaled(elapsed, 1000.0)
        sess[8] = scaled(timerTime, 1000.0)
        sess[9] = scaled(totalDist, 100.0)
        sess[11] = totalKcal?.roundToInt()
        sess[16] = if (hrs.isNotEmpty()) hrs.average().roundToInt() else null
        sess[17] = hrs.maxOrNull()
        sess[25] = 0
        sess[26] = if (sp.moving) max(1, lapsOut.size) else setMsgs.size
        sess[28] = 0
        sess[110] = sp.name
        sess[152] = 0
        sess[81] = 0
        sess[184] = 0

        if (sp.moving) {
            val (asc, desc) = climb(alts)
            sess[10] = if (hasSteps) (totalSteps / 2.0).toLong() else null
            sess[124] = scaled(if (timerTime > 0) totalDist / timerTime else 0.0, 1000.0)
            sess[125] = scaled(spds.maxOrNull() ?: 0.0, 1000.0)
            sess[18] = if (cads.isNotEmpty()) cads.average().toInt() else null
            sess[19] = cads.maxOrNull()?.toInt()
            sess[92] = if (cads.isNotEmpty()) ((cads.average() % 1.0) * 128.0).toInt() else null
            sess[93] = if (cads.isNotEmpty()) 0 else null
            sess[22] = scaled(asc, 1.0)
            sess[23] = scaled(desc, 1.0)
            if (lats.isNotEmpty()) {
                val fr = recs.first { it.lat != null && it.lon != null }
                val lr = recs.last { it.lat != null && it.lon != null }
                sess[3] = degToSemicircles(fr.lat!!)
                sess[4] = degToSemicircles(fr.lon!!)
                sess[38] = degToSemicircles(lr.lat!!)
                sess[39] = degToSemicircles(lr.lon!!)
                sess[29] = degToSemicircles(lats.max())
                sess[30] = degToSemicircles(lons.max())
                sess[31] = degToSemicircles(lats.min())
                sess[32] = degToSemicircles(lons.min())
            }
        } else {
            val totalReps = activeSets.sumOf { (it[3] as? Number)?.toLong() ?: 0L }
            val activeMs = activeSets.sumOf { (it[0] as? Number)?.toLong() ?: 0L }
            sess[9] = 0L
            sess[10] = totalReps
            sess[124] = 0L
            sess[78] = activeMs
            sess[151] = activeSets.size
        }

        val sessLay = tpl.sessionProto!!.definition.fields
        emit(w, 18, sessLay, sess)
        emitTiz(18, 0, eFit + 1, start, end + 1.0)
        emit(
            w, 34, tpl.layout(34)!!,
            mapOf(
                253 to eFit + 1,
                0 to scaled(timerTime, 1000.0),
                1 to 1,
                2 to 0,
                3 to 26,
                4 to 1,
                5 to eFit + 1 + utcOff,
            )
        )

        return FitBuildResult(
            bytes = w.toBytes(),
            recordCount = recs.size,
            lapCount = lapsOut.size,
            setCount = setMsgs.size,
            distanceMeters = totalDist,
            hrSamples = hrs.size,
        )
    }

    private fun emit(w: FitWriter, gnum: Int, layout: List<FitFieldDef>, values: Map<Int, Any?>) {
        val fields = ArrayList<FitWriter.SizedField>(layout.size)
        for (fd in layout) {
            val info = FitBaseTypes.get(fd.base)
            val v = values[fd.num]
            if (info.isString) {
                fields.add(FitWriter.SizedField(fd.num, fd.base, v, fd.size))
                continue
            }
            val n = if (info.size > 0) fd.size / info.size else 1
            val normalized: Any? = if (n > 1) {
                val list = when (v) {
                    is List<*> -> v
                    else -> listOf(v)
                }
                List(n) { idx -> if (idx < list.size) list[idx] else null }
            } else {
                v
            }
            fields.add(FitWriter.SizedField(fd.num, fd.base, normalized, null))
        }
        w.writeSized(gnum, fields)
    }

    private fun copyMsg(w: FitWriter, m: FitMessage, ts: Long? = null, overrides: Map<Int, Any?>? = null) {
        val vals = HashMap(m.fields)
        if (ts != null && 253 in vals) vals[253] = ts
        if (overrides != null) vals.putAll(overrides)
        emit(w, m.globalNum, m.definition.fields, vals)
    }

    private fun scaled(v: Double?, scale: Double, offset: Double = 0.0): Long? =
        v?.let { ((it + offset) * scale).roundToLong() }

    private fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371008.8
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2.0 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    private fun climb(alts: List<Double>, band: Double = 3.0): Pair<Double?, Double?> {
        if (alts.isEmpty()) return null to null
        var asc = 0.0
        var desc = 0.0
        var ref = alts[0]
        for (i in 1 until alts.size) {
            val a = alts[i]
            if (a - ref >= band) {
                asc += a - ref
                ref = a
            } else if (ref - a >= band) {
                desc += ref - a
                ref = a
            }
        }
        return asc to desc
    }

    private fun interp(ts: DoubleArray, vs: DoubleArray, t: Double, maxGap: Double): Double? {
        if (ts.isEmpty()) return null
        var lo = 0
        var hi = ts.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (ts[mid] < t) lo = mid + 1 else hi = mid
        }
        val i = lo
        if (i < ts.size && abs(ts[i] - t) < 0.5) return vs[i]
        if (i == 0 || i == ts.size) {
            val j = if (i == 0) 0 else ts.size - 1
            return if (abs(ts[j] - t) <= maxGap / 2.0) vs[j] else null
        }
        val t0 = ts[i - 1]
        val t1 = ts[i]
        if (t1 - t0 > maxGap || t1 == t0) return null
        return vs[i - 1] + (vs[i] - vs[i - 1]) * (t - t0) / (t1 - t0)
    }
}

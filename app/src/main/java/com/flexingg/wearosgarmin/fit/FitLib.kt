package com.flexingg.wearosgarmin.fit

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val FIT_EPOCH_OFFSET = 631065600L // seconds between 1970-01-01 and 1989-12-31

data class BaseTypeInfo(
    val base: Int,
    val size: Int,
    val invalid: Long?, // null for float/double/string
    val isSigned: Boolean = false,
    val isString: Boolean = false,
    val isFloat: Boolean = false,
)

object FitBaseTypes {
    val TABLE: Map<Int, BaseTypeInfo> = mapOf(
        0x00 to BaseTypeInfo(0x00, 1, 0xFFL),                                // enum
        0x01 to BaseTypeInfo(0x01, 1, 0x7FL, isSigned = true),               // sint8
        0x02 to BaseTypeInfo(0x02, 1, 0xFFL),                                // uint8
        0x83 to BaseTypeInfo(0x83, 2, 0x7FFFL, isSigned = true),             // sint16
        0x84 to BaseTypeInfo(0x84, 2, 0xFFFFL),                              // uint16
        0x85 to BaseTypeInfo(0x85, 4, 0x7FFFFFFFL, isSigned = true),         // sint32
        0x86 to BaseTypeInfo(0x86, 4, 0xFFFFFFFFL),                          // uint32
        0x07 to BaseTypeInfo(0x07, 1, 0x00L, isString = true),               // string
        0x88 to BaseTypeInfo(0x88, 4, null, isFloat = true),                 // float32
        0x89 to BaseTypeInfo(0x89, 8, null, isFloat = true),                 // float64
        0x0A to BaseTypeInfo(0x0A, 1, 0x00L),                                // uint8z
        0x8B to BaseTypeInfo(0x8B, 2, 0x0000L),                              // uint16z
        0x8C to BaseTypeInfo(0x8C, 4, 0x00000000L),                          // uint32z
        0x0D to BaseTypeInfo(0x0D, 1, 0xFFL),                                // byte
        0x8E to BaseTypeInfo(0x8E, 8, Long.MAX_VALUE, isSigned = true),      // sint64
        0x8F to BaseTypeInfo(0x8F, 8, -1L),                                  // uint64
        0x90 to BaseTypeInfo(0x90, 8, 0L),                                   // uint64z
    )

    private val FALLBACK = BaseTypeInfo(0x02, 1, 0xFFL)
    fun get(base: Int): BaseTypeInfo = TABLE[base] ?: FALLBACK
}

private val CRC_TABLE = intArrayOf(
    0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
    0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
)

fun fitCrc16(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
    var crc = 0
    for (i in offset until offset + length) {
        val b = data[i].toInt() and 0xFF
        var tmp = CRC_TABLE[crc and 0xF]
        crc = (crc ushr 4) and 0x0FFF
        crc = crc xor tmp xor CRC_TABLE[b and 0xF]
        tmp = CRC_TABLE[crc and 0xF]
        crc = (crc ushr 4) and 0x0FFF
        crc = crc xor tmp xor CRC_TABLE[(b ushr 4) and 0xF]
    }
    return crc and 0xFFFF
}

fun unixToFit(tsSeconds: Double): Long = tsSeconds.toLong() - FIT_EPOCH_OFFSET
fun fitToUnix(tsFit: Long): Long = tsFit + FIT_EPOCH_OFFSET
fun degToSemicircles(deg: Double): Long = (deg * 2147483648.0 / 180.0).roundToLong()
fun semicirclesToDeg(sc: Long): Double = sc.toDouble() * 180.0 / 2147483648.0

data class FitFieldDef(val num: Int, val size: Int, val base: Int)

data class FitDefinition(
    val local: Int,
    val globalNum: Int,
    val littleEndian: Boolean,
    val fields: List<FitFieldDef>,
    val devFields: List<Triple<Int, Int, Int>> = emptyList(),
)

data class FitMessage(
    val globalNum: Int,
    val local: Int,
    val fields: Map<Int, Any?>,
    val definition: FitDefinition,
)

sealed class FitEvent {
    data class Def(val def: FitDefinition) : FitEvent()
    data class Msg(val msg: FitMessage) : FitEvent()
}

data class FitFile(
    val headerSize: Int,
    val protocolVersion: Int,
    val profileVersion: Int,
    val dataSize: Int,
    val crcOk: Boolean,
    val events: List<FitEvent>,
) {
    val messages: List<FitMessage> by lazy {
        events.mapNotNull { (it as? FitEvent.Msg)?.msg }
    }

    fun byNum(globalNum: Int): List<FitMessage> = messages.filter { it.globalNum == globalNum }
}

private fun decodeFieldValue(data: ByteArray, pos: Int, fd: FitFieldDef, le: Boolean): Any? {
    val info = FitBaseTypes.get(fd.base)
    if (info.isString) {
        var end = pos
        val limit = (pos + fd.size).coerceAtMost(data.size)
        while (end < limit && data[end].toInt() != 0) end++
        if (end == pos) return null
        return String(data, pos, end - pos, Charsets.UTF_8)
    }
    val n = if (info.size > 0) fd.size / info.size else 0
    if (n == 0) {
        return data.copyOfRange(pos, (pos + fd.size).coerceAtMost(data.size))
    }
    val buf = ByteBuffer.wrap(data, pos, n * info.size)
        .order(if (le) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
    val vals = ArrayList<Any?>(n)
    for (i in 0 until n) {
        val v: Any? = when (fd.base) {
            0x01 -> {
                val raw = buf.get().toLong()
                if (raw == info.invalid) null else raw
            }
            0x00, 0x02, 0x0A, 0x0D -> {
                val raw = (buf.get().toInt() and 0xFF).toLong()
                if (raw == info.invalid) null else raw
            }
            0x83 -> {
                val raw = buf.short.toLong()
                if (raw == info.invalid) null else raw
            }
            0x84, 0x8B -> {
                val raw = (buf.short.toInt() and 0xFFFF).toLong()
                if (raw == info.invalid) null else raw
            }
            0x85 -> {
                val raw = buf.int.toLong()
                if (raw == info.invalid) null else raw
            }
            0x86, 0x8C -> {
                val raw = buf.int.toLong() and 0xFFFFFFFFL
                if (raw == info.invalid) null else raw
            }
            0x88 -> {
                val rawBits = buf.int
                if (rawBits == -1) null else java.lang.Float.intBitsToFloat(rawBits).takeIf { !it.isNaN() }
            }
            0x89 -> {
                val rawBits = buf.long
                if (rawBits == -1L) null else java.lang.Double.longBitsToDouble(rawBits).takeIf { !it.isNaN() }
            }
            0x8E, 0x8F, 0x90 -> {
                val raw = buf.long
                if (raw == info.invalid) null else raw
            }
            else -> {
                val raw = (buf.get().toInt() and 0xFF).toLong()
                if (raw == 0xFFL) null else raw
            }
        }
        vals.add(v)
    }
    return if (n == 1) vals[0] else vals
}

fun readFit(data: ByteArray): FitFile {
    require(data.size >= 14) { "FIT file too small (${data.size} bytes)" }
    val hsize = data[0].toInt() and 0xFF
    val proto = data[1].toInt() and 0xFF
    val hdrBuf = ByteBuffer.wrap(data, 0, hsize).order(ByteOrder.LITTLE_ENDIAN)
    val profile = hdrBuf.getShort(2).toInt() and 0xFFFF
    val dsize = hdrBuf.getInt(4)
    require(
        data[8] == '.'.code.toByte() &&
            data[9] == 'F'.code.toByte() &&
            data[10] == 'I'.code.toByte() &&
            data[11] == 'T'.code.toByte()
    ) { "Not a FIT file" }
    val end = hsize + dsize
    require(end + 2 <= data.size) { "Truncated FIT file" }
    val expectedCrc = (data[end].toInt() and 0xFF) or ((data[end + 1].toInt() and 0xFF) shl 8)
    val crcOk = fitCrc16(data, 0, end) == expectedCrc

    val defs = HashMap<Int, FitDefinition>()
    val events = ArrayList<FitEvent>()
    var pos = hsize
    var lastTs: Long? = null

    while (pos < end) {
        val h = data[pos++].toInt() and 0xFF
        if ((h and 0x80) != 0) {
            val local = (h ushr 5) and 0x3
            val offset = h and 0x1F
            val d = defs[local] ?: error("Missing definition for local $local")
            val (vals, nextPos) = readFitData(data, pos, d)
            pos = nextPos
            lastTs?.let { prev ->
                var ts = (prev and 0x1FL.inv()) + offset
                if (offset < (prev and 0x1FL)) ts += 0x20L
                vals[253] = ts
                lastTs = ts
            }
            events.add(FitEvent.Msg(FitMessage(d.globalNum, local, vals, d)))
            continue
        }
        val local = h and 0x0F
        if ((h and 0x40) != 0) {
            val hasDev = (h and 0x20) != 0
            val arch = data[pos + 1].toInt() and 0xFF
            val le = arch == 0
            val gnum = if (le) {
                (data[pos + 2].toInt() and 0xFF) or ((data[pos + 3].toInt() and 0xFF) shl 8)
            } else {
                ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
            }
            val nf = data[pos + 4].toInt() and 0xFF
            pos += 5
            val fds = ArrayList<FitFieldDef>(nf)
            for (i in 0 until nf) {
                fds.add(
                    FitFieldDef(
                        num = data[pos].toInt() and 0xFF,
                        size = data[pos + 1].toInt() and 0xFF,
                        base = data[pos + 2].toInt() and 0xFF,
                    )
                )
                pos += 3
            }
            val devs = ArrayList<Triple<Int, Int, Int>>()
            if (hasDev) {
                val nd = data[pos++].toInt() and 0xFF
                for (i in 0 until nd) {
                    devs.add(
                        Triple(
                            data[pos].toInt() and 0xFF,
                            data[pos + 1].toInt() and 0xFF,
                            data[pos + 2].toInt() and 0xFF,
                        )
                    )
                    pos += 3
                }
            }
            val d = FitDefinition(local, gnum, le, fds, devs)
            defs[local] = d
            events.add(FitEvent.Def(d))
        } else {
            val d = defs[local] ?: error("Missing definition for local $local")
            val (vals, nextPos) = readFitData(data, pos, d)
            pos = nextPos
            (vals[253] as? Number)?.let { lastTs = it.toLong() }
            events.add(FitEvent.Msg(FitMessage(d.globalNum, local, vals, d)))
        }
    }
    return FitFile(hsize, proto, profile, dsize, crcOk, events)
}

private fun readFitData(data: ByteArray, startPos: Int, d: FitDefinition): Pair<MutableMap<Int, Any?>, Int> {
    val vals = LinkedHashMap<Int, Any?>(d.fields.size)
    var pos = startPos
    for (fd in d.fields) {
        vals[fd.num] = decodeFieldValue(data, pos, fd, d.littleEndian)
        pos += fd.size
    }
    for ((_, size, _) in d.devFields) {
        pos += size
    }
    return vals to pos
}

class FitWriter(
    private val protocolVersion: Int = 0x10,
    private val profileVersion: Int = 21115,
) {
    private val body = ByteArrayOutputStream()
    private val layouts = HashMap<Int, LayoutKey>()
    private val localFor = HashMap<LayoutKey, Int>()
    private var nextLocal = 0

    private data class FieldSig(val num: Int, val size: Int, val base: Int)
    private data class LayoutKey(val globalNum: Int, val fields: List<FieldSig>)

    data class SizedField(val num: Int, val base: Int, val value: Any?, val sizeHint: Int? = null)

    fun writeSized(globalNum: Int, fields: List<SizedField>) {
        val encoded = fields.map { f ->
            val bytes = encodeField(f.base, f.value, f.sizeHint)
            Triple(f.num, f.base, bytes)
        }
        val key = LayoutKey(globalNum, encoded.map { (n, b, bytes) -> FieldSig(n, bytes.size, b) })
        var local = localFor[key]
        if (local == null || layouts[local] != key) {
            local = nextLocal
            nextLocal = (nextLocal + 1) % 16
            layouts[local]?.let { old -> localFor.remove(old) }
            layouts[local] = key
            localFor[key] = local

            body.write(0x40 or local)
            body.write(0) // reserved
            body.write(0) // little endian
            body.write(globalNum and 0xFF)
            body.write((globalNum ushr 8) and 0xFF)
            body.write(encoded.size and 0xFF)
            for (sig in key.fields) {
                body.write(sig.num and 0xFF)
                body.write(sig.size and 0xFF)
                body.write(sig.base and 0xFF)
            }
        }
        body.write(local)
        for ((_, _, bytes) in encoded) {
            body.write(bytes)
        }
    }

    private fun encodeField(base: Int, value: Any?, sizeHint: Int?): ByteArray {
        if (value is ByteArray) return value
        val info = FitBaseTypes.get(base)
        if (info.isString) {
            val raw = ((value as? String) ?: "").toByteArray(Charsets.UTF_8) + byteArrayOf(0)
            if (sizeHint == null) return raw
            val out = ByteArray(sizeHint)
            raw.copyInto(out, 0, 0, minOf(raw.size, sizeHint))
            return out
        }
        val list: List<Any?> = when (value) {
            is List<*> -> value
            else -> listOf(value)
        }
        val out = ByteBuffer.allocate(list.size * info.size).order(ByteOrder.LITTLE_ENDIAN)
        for (item in list) {
            when (base) {
                0x00, 0x01, 0x02, 0x0A, 0x0D -> {
                    val v = (item as? Number)?.toLong() ?: (info.invalid ?: 0xFFL)
                    out.put((v and 0xFFL).toByte())
                }
                0x83, 0x84, 0x8B -> {
                    val v = (item as? Number)?.toLong() ?: (info.invalid ?: 0xFFFFL)
                    out.putShort((v and 0xFFFFL).toShort())
                }
                0x85, 0x86, 0x8C -> {
                    val v = (item as? Number)?.toLong() ?: (info.invalid ?: 0xFFFFFFFFL)
                    out.putInt((v and 0xFFFFFFFFL).toInt())
                }
                0x88 -> {
                    val f = (item as? Number)?.toFloat()
                    if (f == null || f.isNaN()) out.putInt(-1) else out.putFloat(f)
                }
                0x89 -> {
                    val d = (item as? Number)?.toDouble()
                    if (d == null || d.isNaN()) out.putLong(-1L) else out.putDouble(d)
                }
                0x8E, 0x8F, 0x90 -> {
                    val v = (item as? Number)?.toLong() ?: (info.invalid ?: -1L)
                    out.putLong(v)
                }
                else -> {
                    val v = (item as? Number)?.toLong() ?: 0xFFL
                    out.put((v and 0xFFL).toByte())
                }
            }
        }
        return out.array()
    }

    fun toBytes(): ByteArray {
        val bodyBytes = body.toByteArray()
        val hdr = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put(14.toByte())
        hdr.put(protocolVersion.toByte())
        hdr.putShort(profileVersion.toShort())
        hdr.putInt(bodyBytes.size)
        hdr.put('.'.code.toByte())
        hdr.put('F'.code.toByte())
        hdr.put('I'.code.toByte())
        hdr.put('T'.code.toByte())
        val hdrCrc = fitCrc16(hdr.array(), 0, 12)
        hdr.putShort(hdrCrc.toShort())

        val combined = ByteArray(14 + bodyBytes.size + 2)
        hdr.array().copyInto(combined, 0)
        bodyBytes.copyInto(combined, 14)
        val totalCrc = fitCrc16(combined, 0, 14 + bodyBytes.size)
        combined[14 + bodyBytes.size] = (totalCrc and 0xFF).toByte()
        combined[14 + bodyBytes.size + 1] = ((totalCrc ushr 8) and 0xFF).toByte()
        return combined
    }
}

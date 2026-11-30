package com.flexingg.wearosgarmin.fit

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipInputStream

data class TemplateInfo(
    val file: File,
    val isWalk: Boolean,
    val isStrength: Boolean,
    val productId: Int?,
    val firmware: Int?,
    val hasTiz: Boolean,
)

data class TemplateStatus(
    val walk: TemplateInfo?,
    val strength: TemplateInfo?,
) {
    val isReady: Boolean get() = walk != null || strength != null
    val hasBoth: Boolean get() = walk != null && strength != null
}

class TemplateStore(private val context: Context) {
    private val dir: File = File(context.filesDir, "templates").apply { mkdirs() }

    fun status(): TemplateStatus {
        var walk: TemplateInfo? = null
        var strength: TemplateInfo? = null
        dir.listFiles()?.sortedBy { it.name }?.forEach { file ->
            if (!file.isFile || !file.name.endsWith(".fit", ignoreCase = true)) return@forEach
            val info = inspect(file) ?: return@forEach
            if (info.isWalk && walk == null) walk = info
            else if (info.isStrength && strength == null) strength = info
        }
        return TemplateStatus(walk = walk, strength = strength)
    }

    fun importFromUris(uris: List<Uri>): Pair<Int, String?> {
        var imported = 0
        var lastError: String? = null
        for (uri in uris) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                val fitBlobs = extractFits(raw)
                for (blob in fitBlobs) {
                    val f = readFit(blob)
                    if (f.byNum(18).isEmpty()) continue
                    val isWalk = f.byNum(19).isNotEmpty() && f.byNum(20).any { it.fields[0] != null }
                    val isStrength = f.byNum(225).isNotEmpty() ||
                        ((f.byNum(12).firstOrNull()?.fields?.get(0) as? Number)?.toInt() == 10)
                    val targetName = when {
                        isWalk -> "walk_template.fit"
                        isStrength -> "strength_template.fit"
                        else -> "template_${System.currentTimeMillis()}.fit"
                    }
                    File(dir, targetName).writeBytes(blob)
                    imported++
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Failed to read template"
            }
        }
        return imported to lastError
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun extractFits(raw: ByteArray): List<ByteArray> {
        if (raw.size >= 12 &&
            raw[8] == '.'.code.toByte() &&
            raw[9] == 'F'.code.toByte() &&
            raw[10] == 'I'.code.toByte() &&
            raw[11] == 'T'.code.toByte()
        ) {
            return listOf(raw)
        }
        // Try ZIP (Garmin Connect "Export Original")
        val out = ArrayList<ByteArray>()
        ZipInputStream(raw.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".fit", ignoreCase = true)) {
                    out.add(zis.readBytes())
                }
                zis.closeEntry()
            }
        }
        return out
    }

    private fun inspect(file: File): TemplateInfo? {
        return try {
            val f = readFit(file.readBytes())
            if (f.byNum(18).isEmpty()) return null
            val isWalk = f.byNum(19).isNotEmpty() && f.byNum(20).any { it.fields[0] != null }
            val isStrength = !isWalk && (
                f.byNum(225).isNotEmpty() ||
                    ((f.byNum(12).firstOrNull()?.fields?.get(0) as? Number)?.toInt() == 10)
                )
            val fid = f.byNum(0).firstOrNull()?.fields
            val fc = f.byNum(49).firstOrNull()?.fields
            TemplateInfo(
                file = file,
                isWalk = isWalk,
                isStrength = isStrength,
                productId = (fid?.get(2) as? Number)?.toInt(),
                firmware = (fc?.get(0) as? Number)?.toInt(),
                hasTiz = f.byNum(216).isNotEmpty(),
            )
        } catch (_: Exception) {
            null
        }
    }
}

package com.flexingg.wearosgarmin.sync

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class SyncDebugLog(context: Context) {
    companion object {
        private const val MAX_LINES = 80
        private val FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.US)
    }

    private val prefs = context.getSharedPreferences("wearos_garmin_debug", Context.MODE_PRIVATE)

    @Synchronized
    fun log(tag: String, message: String) {
        val ts = Instant.now().atZone(ZoneId.systemDefault()).format(FMT)
        val entry = "[$ts] $tag: $message"
        val current = getLines().toMutableList()
        current.add(entry)
        val trimmed = if (current.size > MAX_LINES) current.takeLast(MAX_LINES) else current
        prefs.edit().putString("lines", trimmed.joinToString("\n")).apply()
    }

    @Synchronized
    fun getLines(): List<String> {
        val raw = prefs.getString("lines", "").orEmpty()
        return if (raw.isBlank()) emptyList() else raw.lines()
    }

    @Synchronized
    fun dumpText(): String = getLines().joinToString("\n")

    @Synchronized
    fun clear() {
        prefs.edit().remove("lines").apply()
    }
}

package com.gc.castscreen.util

import java.util.Locale

/** UPnP 时间格式("H:MM:SS"/"H:MM:SS.mmm")与毫秒互转 */
object TimeUtils {

    /** ms → "H:MM:SS"。负值/未知返回 "0:00:00" */
    fun toTimeString(ms: Long): String {
        if (ms <= 0) return "0:00:00"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    }

    /** "H:MM:SS[.mmm]" → ms,解析失败返回 -1。宽容处理 "MM:SS" 与纯秒数 */
    fun parseTimeString(str: String?): Long {
        val s = str?.trim().takeUnless { it.isNullOrEmpty() } ?: return -1
        if (s == "NOT_IMPLEMENTED") return -1
        return try {
            var millis = 0L
            val dotIdx = s.indexOf('.')
            val main = if (dotIdx >= 0) {
                val frac = s.substring(dotIdx + 1).takeWhile { it.isDigit() }
                if (frac.isNotEmpty()) millis = frac.padEnd(3, '0').take(3).toLong()
                s.substring(0, dotIdx)
            } else s
            val parts = main.split(":")
            var sec = 0L
            for (p in parts) sec = sec * 60 + p.trim().toLong()
            sec * 1000 + millis
        } catch (e: Exception) {
            -1
        }
    }
}

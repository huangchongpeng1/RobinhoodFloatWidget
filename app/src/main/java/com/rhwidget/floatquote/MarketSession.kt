package com.rhwidget.floatquote

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

enum class MarketSession(val label: String) {
    OPEN("盘中"),
    PRE("盘前"),
    POST("盘后"),
    OVER("夜盘"),
    CLOSED("休市")
}

object MarketSessionUtil {
    val ET_ZONE: ZoneId = ZoneId.of("America/New_York")
    val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun etNow(): ZonedDateTime = ZonedDateTime.now(ET_ZONE)

    fun parseTimestamp(raw: String?): ZonedDateTime? {
        if (raw.isNullOrBlank()) return null
        return try {
            Instant.parse(raw).atZone(ET_ZONE)
        } catch (_: Exception) {
            try {
                ZonedDateTime.parse(raw).withZoneSameInstant(ET_ZONE)
            } catch (_: Exception) {
                null
            }
        }
    }

    fun currentSession(now: ZonedDateTime = etNow()): MarketSession {
        val wd = now.dayOfWeek
        val hm = now.hour * 60 + now.minute
        if (wd == DayOfWeek.SATURDAY) return MarketSession.CLOSED
        if (wd == DayOfWeek.SUNDAY) {
            return if (hm >= 20 * 60) MarketSession.OVER else MarketSession.CLOSED
        }
        return when {
            hm < 4 * 60 -> MarketSession.OVER
            hm < 9 * 60 + 30 -> MarketSession.PRE
            hm < 16 * 60 -> MarketSession.OPEN
            hm < 20 * 60 -> MarketSession.POST
            wd.value <= DayOfWeek.THURSDAY.value -> MarketSession.OVER
            else -> MarketSession.CLOSED
        }
    }
}

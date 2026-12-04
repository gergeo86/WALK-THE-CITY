package com.walkthecity.app

import java.time.DayOfWeek
import java.time.ZonedDateTime
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

fun distanceMeters(
    latitude1: Double,
    longitude1: Double,
    latitude2: Double,
    longitude2: Double
): Double {
    val earthRadius = 6_371_000.0
    val lat1 = Math.toRadians(latitude1)
    val lat2 = Math.toRadians(latitude2)
    val deltaLat = Math.toRadians(latitude2 - latitude1)
    val deltaLon = Math.toRadians(longitude2 - longitude1)

    val a = sin(deltaLat / 2) * sin(deltaLat / 2) +
        cos(lat1) * cos(lat2) *
        sin(deltaLon / 2) * sin(deltaLon / 2)

    return earthRadius * 2 * atan2(sqrt(a), sqrt(1 - a))
}

fun formatDistance(meters: Double): String = when {
    !meters.isFinite() || meters < 0 -> "—"
    meters < 1000 -> "${meters.toInt()} m"
    else -> String.format(
        java.util.Locale.getDefault(),
        "%.1f km",
        meters / 1000.0
    )
}

enum class OpeningStatus {
    OPEN, CLOSED, UNKNOWN
}

object PlaceOpeningHours {
    private val dayOrder = listOf(
        DayOfWeek.MONDAY,
        DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY,
        DayOfWeek.FRIDAY,
        DayOfWeek.SATURDAY,
        DayOfWeek.SUNDAY
    )

    private val dayTokens = mapOf(
        "Mo" to DayOfWeek.MONDAY,
        "Tu" to DayOfWeek.TUESDAY,
        "We" to DayOfWeek.WEDNESDAY,
        "Th" to DayOfWeek.THURSDAY,
        "Fr" to DayOfWeek.FRIDAY,
        "Sa" to DayOfWeek.SATURDAY,
        "Su" to DayOfWeek.SUNDAY
    )

    private val timePattern =
        Regex("\\d{1,2}:\\d{2}-\\d{1,2}:\\d{2}")

    fun status(openingHours: String?): OpeningStatus =
        status(openingHours, ZonedDateTime.now())

    fun status(
        openingHours: String?,
        now: ZonedDateTime
    ): OpeningStatus {
        val raw = openingHours
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return OpeningStatus.UNKNOWN

        if (raw == "24/7") return OpeningStatus.OPEN

        if (
            raw.contains("PH", true) ||
            raw.contains("SH", true) ||
            raw.contains("sunrise", true) ||
            raw.contains("sunset", true) ||
            raw.contains("week", true) ||
            raw.contains("easter", true) ||
            raw.contains("school", true)
        ) return OpeningStatus.UNKNOWN

        val today = now.dayOfWeek
        val currentMinutes = now.hour * 60 + now.minute

        val rules = raw.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (rules.isEmpty()) return OpeningStatus.UNKNOWN

        var matchedAnyRule = false
        var openNow = false

        for (rule in rules) {
            val parts = rule.split(Regex("\\s+"), limit = 2)

            val dayExpression: String?
            val schedule: String

            if (parts.size == 1) {
                dayExpression = null
                schedule = parts[0]
            } else {
                dayExpression = parts[0]
                schedule = parts[1]
            }

            val days = if (dayExpression == null) {
                dayOrder.toSet()
            } else {
                parseDays(dayExpression)
                    ?: return OpeningStatus.UNKNOWN
            }

            if (
                schedule.equals("off", true) ||
                schedule.equals("closed", true)
            ) {
                if (today in days) {
                    matchedAnyRule = true
                    openNow = false
                }
                continue
            }

            if (schedule.equals("open", true)) {
                return OpeningStatus.UNKNOWN
            }

            val intervals = schedule.split(',')
                .map { it.trim() }

            if (
                intervals.isEmpty() ||
                intervals.any { !timePattern.matches(it) }
            ) {
                return OpeningStatus.UNKNOWN
            }

            if (today in days) matchedAnyRule = true

            for (interval in intervals) {
                val bounds = interval.split('-')

                val start = parseTime(bounds[0])
                    ?: return OpeningStatus.UNKNOWN
                val end = parseTime(bounds[1])
                    ?: return OpeningStatus.UNKNOWN

                // Overnight schedules are not interpreted by this basic parser.
                if (end <= start) return OpeningStatus.UNKNOWN

                if (
                    today in days &&
                    currentMinutes >= start &&
                    currentMinutes < end
                ) {
                    openNow = true
                }
            }
        }

        if (!matchedAnyRule) return OpeningStatus.CLOSED

        return if (openNow) {
            OpeningStatus.OPEN
        } else {
            OpeningStatus.CLOSED
        }
    }

    private fun parseTime(value: String): Int? {
        val pieces = value.split(':')
        if (pieces.size != 2) return null

        val hour = pieces[0].toIntOrNull() ?: return null
        val minute = pieces[1].toIntOrNull() ?: return null

        if (
            hour !in 0..24 ||
            minute !in 0..59 ||
            (hour == 24 && minute != 0)
        ) return null

        return hour * 60 + minute
    }

    private fun parseDays(expression: String): Set<DayOfWeek>? {
        val result = mutableSetOf<DayOfWeek>()

        for (part in expression.split(',')) {
            val range = part.split('-')
            if (range.size !in 1..2) return null

            val start = dayTokens[range[0]] ?: return null
            val end = if (range.size == 2) {
                dayTokens[range[1]] ?: return null
            } else {
                start
            }

            var index = dayOrder.indexOf(start)
            val endIndex = dayOrder.indexOf(end)
            var safety = 0

            while (true) {
                result.add(dayOrder[index])
                if (index == endIndex) break

                index = (index + 1) % dayOrder.size
                if (++safety > 7) return null
            }
        }

        return result.takeIf { it.isNotEmpty() }
    }
}

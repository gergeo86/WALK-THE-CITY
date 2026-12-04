package com.walkthecity.app.data.places

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

enum class OpeningStatus {
    OPEN,
    CLOSED,
    UNKNOWN
}

fun distanceMeters(
    latitude1: Double,
    longitude1: Double,
    latitude2: Double,
    longitude2: Double
): Double {
    val earthRadius = 6371000.0
    val lat1 = Math.toRadians(latitude1)
    val lat2 = Math.toRadians(latitude2)
    val deltaLat = Math.toRadians(latitude2 - latitude1)
    val deltaLon = Math.toRadians(longitude2 - longitude1)

    val a = kotlin.math.sin(deltaLat / 2) * kotlin.math.sin(deltaLat / 2) +
        kotlin.math.cos(lat1) * kotlin.math.cos(lat2) *
        kotlin.math.sin(deltaLon / 2) * kotlin.math.sin(deltaLon / 2)

    return earthRadius * 2 * kotlin.math.atan2(
        kotlin.math.sqrt(a),
        kotlin.math.sqrt(1 - a)
    )
}

fun formatDistance(meters: Double): String =
    if (meters < 1000) "${meters.toInt()} m"
    else "%.1f km".format(meters / 1000.0)

object PlaceOpeningHours {
    private val dayNames = mapOf(
        "Mo" to DayOfWeek.MONDAY,
        "Tu" to DayOfWeek.TUESDAY,
        "We" to DayOfWeek.WEDNESDAY,
        "Th" to DayOfWeek.THURSDAY,
        "Fr" to DayOfWeek.FRIDAY,
        "Sa" to DayOfWeek.SATURDAY,
        "Su" to DayOfWeek.SUNDAY
    )

    private val timeRange = Regex(
        """^(\d{1,2}:\d{2})-(\d{1,2}:\d{2})$"""
    )

    fun status(
        expression: String?,
        now: ZonedDateTime = ZonedDateTime.now()
    ): OpeningStatus {
        if (expression.isNullOrBlank()) return OpeningStatus.UNKNOWN

        val input = expression.trim()
        if (input == "24/7") return OpeningStatus.OPEN

        // Do not guess when special OSM opening-hours syntax is present.
        if (Regex("""\b(PH|SH|sunrise|sunset|easter|week)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(input)
        ) return OpeningStatus.UNKNOWN

        val rules = input.split(";").map { it.trim() }.filter { it.isNotEmpty() }
        if (rules.isEmpty()) return OpeningStatus.UNKNOWN

        var hasValidRule = false
        var anyOpen = false

        for (rule in rules) {
            val parts = rule.split(Regex("""\s+"""), limit = 2)
            if (parts.isEmpty()) return OpeningStatus.UNKNOWN

            val first = parts[0]
            val looksLikeDay = dayNames.keys.any { first.startsWith(it) }

            val selectedDays: Set<DayOfWeek>?
            val schedule: String

            if (looksLikeDay) {
                selectedDays = parseDays(first) ?: return OpeningStatus.UNKNOWN
                schedule = parts.getOrNull(1) ?: return OpeningStatus.UNKNOWN
            } else {
                selectedDays = null
                schedule = rule
            }

            val normalized = schedule.trim().lowercase()
            if (normalized != "off" && normalized != "closed") {
                val ranges = schedule.split(",").map { it.trim() }
                if (ranges.isEmpty() || ranges.any { !timeRange.matches(it) }) {
                    return OpeningStatus.UNKNOWN
                }
            }

            hasValidRule = true

            if (selectedDays != null && now.dayOfWeek !in selectedDays) {
                continue
            }

            if (normalized == "off" || normalized == "closed") {
                continue
            }

            for (range in schedule.split(",").map { it.trim() }) {
                val match = timeRange.matchEntire(range) ?: return OpeningStatus.UNKNOWN
                val start = parseTime(match.groupValues[1]) ?: return OpeningStatus.UNKNOWN
                val end = parseTime(match.groupValues[2]) ?: return OpeningStatus.UNKNOWN

                // Overnight ranges are deliberately left unknown rather than
                // incorrectly reporting a business as open or closed.
                if (!end.isAfter(start)) return OpeningStatus.UNKNOWN

                val current = now.toLocalTime()
                if (!current.isBefore(start) && current.isBefore(end)) {
                    anyOpen = true
                }
            }
        }

        if (!hasValidRule) return OpeningStatus.UNKNOWN
        return if (anyOpen) OpeningStatus.OPEN else OpeningStatus.CLOSED
    }

    private fun parseTime(value: String): LocalTime? {
        return try {
            if (value == "24:00") LocalTime.MAX else LocalTime.parse(value)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseDays(expression: String): Set<DayOfWeek>? {
        val result = mutableSetOf<DayOfWeek>()

        for (segment in expression.split(",")) {
            val parts = segment.split("-")
            val start = dayNames[parts[0]] ?: return null

            if (parts.size == 1) {
                result.add(start)
                continue
            }
            if (parts.size != 2) return null

            val end = dayNames[parts[1]] ?: return null
            var current = start

            repeat(7) {
                result.add(current)
                if (current == end) return@repeat
                current = current.plus(1)
            }
        }

        return result.takeIf { it.isNotEmpty() }
    }
}

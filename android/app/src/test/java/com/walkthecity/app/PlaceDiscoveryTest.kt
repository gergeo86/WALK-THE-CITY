package com.walkthecity.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class PlaceDiscoveryTest {

    private fun time(value: String) = ZonedDateTime.parse(value)

    @Test
    fun identicalCoordinatesHaveZeroDistance() {
        assertEquals(
            0.0,
            distanceMeters(40.3006, 21.7889, 40.3006, 21.7889),
            0.01
        )
    }

    @Test
    fun distanceIsSymmetric() {
        val a = distanceMeters(40.3006, 21.7889, 40.3100, 21.8000)
        val b = distanceMeters(40.3100, 21.8000, 40.3006, 21.7889)
        assertEquals(a, b, 0.01)
        assertTrue(a > 0)
    }

    @Test
    fun distanceFormattingWorks() {
        assertEquals("250 m", formatDistance(250.0))
        assertTrue(formatDistance(2500.0).contains("km"))
        assertEquals("—", formatDistance(Double.NaN))
    }

    @Test
    fun twentyFourSevenIsAlwaysOpen() {
        assertEquals(
            OpeningStatus.OPEN,
            PlaceOpeningHours.status(
                "24/7",
                time("2026-12-07T03:00:00+02:00[Europe/Athens]")
            )
        )
    }

    @Test
    fun weekdayScheduleRecognizesOpenHours() {
        assertEquals(
            OpeningStatus.OPEN,
            PlaceOpeningHours.status(
                "Mo-Fr 09:00-17:00",
                time("2026-12-07T10:00:00+02:00[Europe/Athens]")
            )
        )
    }

    @Test
    fun weekdayScheduleRecognizesClosingTime() {
        assertEquals(
            OpeningStatus.CLOSED,
            PlaceOpeningHours.status(
                "Mo-Fr 09:00-17:00",
                time("2026-12-07T17:00:00+02:00[Europe/Athens]")
            )
        )
    }

    @Test
    fun weekdayScheduleExcludesSaturday() {
        assertEquals(
            OpeningStatus.CLOSED,
            PlaceOpeningHours.status(
                "Mo-Fr 09:00-17:00",
                time("2026-12-12T11:00:00+02:00[Europe/Athens]")
            )
        )
    }

    @Test
    fun missingHoursAreUnknown() {
        assertEquals(
            OpeningStatus.UNKNOWN,
            PlaceOpeningHours.status(null)
        )
        assertEquals(
            OpeningStatus.UNKNOWN,
            PlaceOpeningHours.status("")
        )
    }

    @Test
    fun unsupportedHoursAreUnknown() {
        assertEquals(
            OpeningStatus.UNKNOWN,
            PlaceOpeningHours.status(
                "Mo-Fr sunrise-sunset",
                time("2026-12-07T10:00:00+02:00[Europe/Athens]")
            )
        )
        assertEquals(
            OpeningStatus.UNKNOWN,
            PlaceOpeningHours.status(
                "Mo-Su 09:00-18:00; PH off",
                time("2026-12-07T10:00:00+02:00[Europe/Athens]")
            )
        )
    }
}

package com.walkthecity.app.data.cities

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CityTest {

    @Test
    fun kozaniCatalogEntryPreservesExistingMapConfiguration() {
        val city = CityCatalog.KOZANI

        assertEquals("kozani", city.id)
        assertEquals("Kozani", city.name)
        assertEquals("Κοζάνη", city.localizedName)
        assertEquals(40.3006, city.centerLatitude, 0.000001)
        assertEquals(21.7889, city.centerLongitude, 0.000001)
        assertEquals("walk-the-city-kozani-v1", city.offlinePackageId)
    }

    @Test
    fun boundsContainKozaniCenterAndRejectOutsideCoordinates() {
        val bounds = CityCatalog.KOZANI.bounds

        assertTrue(bounds.contains(40.3006, 21.7889))
        assertTrue(bounds.contains(40.27, 21.75))
        assertFalse(bounds.contains(40.269, 21.7889))
        assertFalse(bounds.contains(40.3006, 21.831))
    }

    @Test
    fun catalogFindsCitiesByStableId() {
        assertNotNull(CityCatalog.findById("kozani"))
        assertNull(CityCatalog.findById("unknown-city"))
    }

    @Test
    fun cityHasStableOfflinePackageIdentity() {
        assertEquals(
            "walk-the-city-kozani-v1",
            CityCatalog.findById("kozani")?.offlinePackageId
        )
    }
}

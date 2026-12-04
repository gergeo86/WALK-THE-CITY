package com.walkthecity.app.data.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceContactPolicyTest {

    @Test
    fun normalizesValidPhoneNumbers() {
        assertEquals(
            "+30 24610 12345",
            PlaceContactPolicy.normalizePhone("+30 24610 12345")
        )
    }

    @Test
    fun rejectsInvalidPhoneNumbers() {
        assertNull(PlaceContactPolicy.normalizePhone(null))
        assertNull(PlaceContactPolicy.normalizePhone(""))
        assertNull(PlaceContactPolicy.normalizePhone("123"))
        assertNull(PlaceContactPolicy.normalizePhone("call me"))
    }

    @Test
    fun normalizesValidEmail() {
        assertEquals(
            "info@example.gr",
            PlaceContactPolicy.normalizeEmail(" Info@Example.GR ")
        )
    }

    @Test
    fun rejectsInvalidEmail() {
        assertNull(PlaceContactPolicy.normalizeEmail(null))
        assertNull(PlaceContactPolicy.normalizeEmail("not-an-email"))
        assertNull(PlaceContactPolicy.normalizeEmail("person @example.gr"))
        assertNull(PlaceContactPolicy.normalizeEmail("person@example"))
    }

    @Test
    fun addsHttpsToBareWebsiteDomain() {
        assertEquals(
            "https://example.gr",
            PlaceContactPolicy.normalizeWebsite("example.gr")
        )
    }

    @Test
    fun preservesValidHttpAndHttpsWebsites() {
        assertEquals(
            "https://example.gr/contact",
            PlaceContactPolicy.normalizeWebsite("https://example.gr/contact")
        )
        assertEquals(
            "http://example.gr",
            PlaceContactPolicy.normalizeWebsite("http://example.gr")
        )
    }

    @Test
    fun rejectsUnsafeWebsiteSchemes() {
        assertNull(
            PlaceContactPolicy.normalizeWebsite("javascript:alert(1)")
        )
        assertNull(
            PlaceContactPolicy.normalizeWebsite("file:///etc/passwd")
        )
        assertNull(
            PlaceContactPolicy.normalizeWebsite("data:text/html,test")
        )
    }

    @Test
    fun rejectsMalformedWebsiteValues() {
        assertNull(PlaceContactPolicy.normalizeWebsite(null))
        assertNull(PlaceContactPolicy.normalizeWebsite(""))
        assertNull(PlaceContactPolicy.normalizeWebsite("not a website"))
        assertNull(
            PlaceContactPolicy.normalizeWebsite("https://user:pass@example.gr")
        )
    }
}

package com.walkthecity.app.data.places

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommonsImagePolicyTest {

    private val validUrl =
        "https://upload.wikimedia.org/wikipedia/commons/a/ab/example.jpg"

    @Test
    fun acceptsAttributedCreativeCommonsBy() {
        assertTrue(
            CommonsImagePolicy.isAllowed(
                validUrl,
                "CC BY 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun acceptsCreativeCommonsBySa() {
        assertTrue(
            CommonsImagePolicy.isAllowed(
                validUrl,
                "CC BY-SA 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun acceptsCcZero() {
        assertTrue(
            CommonsImagePolicy.isAllowed(
                validUrl,
                "CC0",
                "Wikimedia Commons"
            )
        )
    }

    @Test
    fun rejectsNonCommercialLicence() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                validUrl,
                "CC BY-NC 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun rejectsNoDerivativesLicence() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                validUrl,
                "CC BY-ND 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun rejectsMissingAttribution() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                validUrl,
                "CC BY 4.0",
                null
            )
        )
    }

    @Test
    fun rejectsNonCommonsHost() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                "https://example.com/photo.jpg",
                "CC BY 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun rejectsHttpUrl() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                "http://upload.wikimedia.org/wikipedia/commons/example.jpg",
                "CC BY 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun rejectsUntrustedCommonsPath() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                "https://upload.wikimedia.org/other/example.jpg",
                "CC BY 4.0",
                "Photographer Name"
            )
        )
    }

    @Test
    fun rejectsMissingImageOrLicence() {
        assertFalse(
            CommonsImagePolicy.isAllowed(
                null,
                "CC BY 4.0",
                "Photographer Name"
            )
        )

        assertFalse(
            CommonsImagePolicy.isAllowed(
                validUrl,
                null,
                "Photographer Name"
            )
        )
    }
}

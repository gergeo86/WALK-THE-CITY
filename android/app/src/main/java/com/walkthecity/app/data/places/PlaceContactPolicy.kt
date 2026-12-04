package com.walkthecity.app.data.places

import java.net.URI

object PlaceContactPolicy {

    fun normalizePhone(value: String?): String? {
        val raw = value?.trim()?.removePrefix("tel:") ?: return null
        if (raw.isBlank()) return null

        val cleaned = raw.filterNot { it.isISOControl() }.trim()
        val allowed = cleaned.all {
            it.isDigit() || it in "+()-. /"
        }

        val digitCount = cleaned.count { it.isDigit() }

        return cleaned.takeIf {
            allowed && digitCount >= 5
        }
    }

    fun normalizeEmail(value: String?): String? {
        val email = value?.trim()?.takeIf { it.isNotBlank() } ?: return null

        if (email.any { it.isWhitespace() || it.isISOControl() }) return null

        val pattern = Regex(
            """^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+$"""
        )

        return email.lowercase().takeIf { pattern.matches(it) }
    }

    fun normalizeWebsite(value: String?): String? {
        val raw = value?.trim()?.takeIf { it.isNotBlank() } ?: return null

        if (raw.any { it.isWhitespace() || it.isISOControl() }) return null

        val hasHttpScheme =
            raw.startsWith("https://", ignoreCase = true) ||
            raw.startsWith("http://", ignoreCase = true)

        // Reject every other explicitly supplied URI scheme.
        val explicitScheme = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""")
            .containsMatchIn(raw)

        if (explicitScheme && !hasHttpScheme) return null

        val candidate = if (hasHttpScheme) raw else "https://$raw"

        return runCatching {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase()

            if (scheme !in setOf("http", "https")) return null
            if (uri.host.isNullOrBlank()) return null
            if (uri.userInfo != null) return null

            uri.toASCIIString()
        }.getOrNull()
    }
}

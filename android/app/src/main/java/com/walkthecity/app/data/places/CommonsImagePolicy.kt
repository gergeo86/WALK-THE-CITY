package com.walkthecity.app.data.places

import java.net.URI
import java.util.Locale

object CommonsImagePolicy {

    fun isAllowed(
        imageUrl: String?,
        license: String?,
        attribution: String?
    ): Boolean {
        if (imageUrl.isNullOrBlank()) return false
        if (license.isNullOrBlank() || attribution.isNullOrBlank()) return false

        val normalizedLicense = license.trim()
            .uppercase(Locale.ROOT)

        // Non-commercial and no-derivatives licences are not accepted.
        if (Regex("""\b(NC|ND)\b""").containsMatchIn(normalizedLicense)) {
            return false
        }

        val approvedLicense =
            normalizedLicense == "CC0" ||
            normalizedLicense.contains("PUBLIC DOMAIN") ||
            normalizedLicense.startsWith("CC BY ") ||
            normalizedLicense.startsWith("CC BY-SA ")

        if (!approvedLicense) return false

        return runCatching {
            val uri = URI(imageUrl.trim())
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals("upload.wikimedia.org", ignoreCase = true) &&
                uri.userInfo == null &&
                uri.path.orEmpty().startsWith("/wikipedia/commons/") &&
                uri.path.orEmpty().length > "/wikipedia/commons/".length
        }.getOrDefault(false)
    }
}

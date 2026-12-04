package com.walkthecity.app.data.places

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class OverpassPlacesRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .build()

    suspend fun searchNearby(
        latitude: Double,
        longitude: Double,
        category: PlaceCategory,
        radiusMeters: Int = 1500
    ): List<Place> = withContext(Dispatchers.IO) {

        require(latitude in -90.0..90.0)
        require(longitude in -180.0..180.0)
        require(radiusMeters in 100..5000)

        val filter = category.filter

        val query = """
            [out:json][timeout:25];
            (
              node(around:$radiusMeters,$latitude,$longitude)$filter;
              way(around:$radiusMeters,$latitude,$longitude)$filter;
              relation(around:$radiusMeters,$latitude,$longitude)$filter;
            );
            out center tags;
        """.trimIndent()

        val body = FormBody.Builder()
            .add("data", query)
            .build()

        val request = Request.Builder()
            .url("https://overpass-api.de/api/interpreter")
            .post(body)
            .header("User-Agent", "WalkTheCity/0.1 (Android)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("OpenStreetMap search failed: HTTP ${response.code}")
            }

            val responseBody = response.body?.string()
                ?: throw IOException("Empty response from OpenStreetMap")

            val elements = JSONObject(responseBody).optJSONArray("elements")
                ?: return@withContext emptyList()

            val places = mutableListOf<Place>()

            for (i in 0 until elements.length()) {
                val element = elements.optJSONObject(i) ?: continue
                val tags = element.optJSONObject("tags") ?: continue

                val name = tags.optString("name", "").trim()
                if (name.isBlank()) continue

                val center = element.optJSONObject("center")
                val lat = if (center != null) {
                    center.optDouble("lat", Double.NaN)
                } else {
                    element.optDouble("lat", Double.NaN)
                }
                val lon = if (center != null) {
                    center.optDouble("lon", Double.NaN)
                } else {
                    element.optDouble("lon", Double.NaN)
                }

                if (!lat.isFinite() || !lon.isFinite()) continue

                val street = tags.optString("addr:street", "").trim()
                val houseNumber = tags.optString("addr:housenumber", "").trim()
                val addressParts = listOf(
                    listOf(street, houseNumber).filter { it.isNotBlank() }.joinToString(" "),
                    tags.optString("addr:postcode").trim(),
                    tags.optString("addr:city").trim().ifBlank {
                        tags.optString("addr:place").trim()
                    }
                ).filter { it.isNotBlank() }
                val address = addressParts.joinToString(", ").ifBlank { null }

                val license = tags.optString("image:license").trim()
                    .takeIf { it.isNotBlank() }
                val attribution = tags.optString("image:attribution").trim()
                    .ifBlank { tags.optString("image:copyright").trim() }
                    .takeIf { it.isNotBlank() }
                val rawImage = tags.optString("image").trim()

                val imageUrl = rawImage.takeIf {
                    CommonsImagePolicy.isAllowed(
                        imageUrl = it,
                        license = license,
                        attribution = attribution
                    )
                }

                val id = "${element.optString("type")}_${element.optLong("id")}"

                places.add(
                    Place(
                        id = id,
                        name = name,
                        category = category.label,
                        latitude = lat,
                        longitude = lon,
                        address = address,
                        openingHours = tags.optString("opening_hours").takeIf { it.isNotBlank() },
                        phone = PlaceContactPolicy.normalizePhone(
                            tags.optString("phone").takeIf { it.isNotBlank() }
                                ?: tags.optString("contact:phone").takeIf { it.isNotBlank() }
                        ),
                        website = PlaceContactPolicy.normalizeWebsite(
                            tags.optString("website").takeIf { it.isNotBlank() }
                                ?: tags.optString("contact:website").takeIf { it.isNotBlank() }
                        ),
                        cuisine = tags.optString("cuisine").takeIf { it.isNotBlank() },
                        wheelchairAccess = when (tags.optString("wheelchair").lowercase()) {
                            "yes", "designated" -> "Yes"
                            "no" -> "No"
                            "limited" -> "Limited"
                            else -> "Unknown"
                        },
                        description = tags.optString("description").takeIf { it.isNotBlank() },
                        email = PlaceContactPolicy.normalizeEmail(
                            tags.optString("email").takeIf { it.isNotBlank() }
                                ?: tags.optString("contact:email").takeIf { it.isNotBlank() }
                        ),
                        brand = tags.optString("brand").takeIf { it.isNotBlank() }
                            ?: tags.optString("operator").takeIf { it.isNotBlank() },
                        imageUrl = imageUrl,
                        imageAttribution = if (imageUrl != null) attribution else null,
                        imageLicense = if (imageUrl != null) license else null
                    )
                )
            }

            places.distinctBy { it.id }
                .sortedBy {
                    val results = FloatArray(1)
                    android.location.Location.distanceBetween(
                        latitude, longitude,
                        it.latitude, it.longitude,
                        results
                    )
                    results[0]
                }
                .take(40)
        }
    }
}

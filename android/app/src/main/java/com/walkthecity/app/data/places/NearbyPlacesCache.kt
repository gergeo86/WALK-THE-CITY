package com.walkthecity.app.data.places

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CachedNearbyPlaces(
    val places: List<Place>,
    val category: PlaceCategory,
    val radiusMeters: Int,
    val latitude: Double,
    val longitude: Double,
    val savedAtMillis: Long
)

class NearbyPlacesCache(
    context: Context,
    private val cityId: String
) {
    init {
        require(cityId.matches(Regex("[a-z0-9-]+"))) {
            "Invalid city ID"
        }
    }

    private val storageKey = "cache_$cityId"
    private val preferences = context.getSharedPreferences(
        "walk_the_city_nearby_cache",
        Context.MODE_PRIVATE
    )

    fun load(): CachedNearbyPlaces? {
        return runCatching {
            val scopedJson = preferences.getString(storageKey, null)
            val isLegacyKozaniCache = scopedJson == null && cityId == "kozani"
            val rawJson = scopedJson
                ?: if (isLegacyKozaniCache) preferences.getString("cache", null) else null
                ?: return null

            val root = JSONObject(rawJson)
            val storedCityId = root.optString("cityId")

            if (storedCityId.isNotBlank() && storedCityId != cityId) {
                return null
            }
            if (storedCityId.isBlank() && !isLegacyKozaniCache) {
                return null
            }

            val category = PlaceCategory.values().firstOrNull {
                it.name == root.optString("category")
            } ?: return null

            val radius = root.optInt("radiusMeters", 0)
            val latitude = root.optDouble("latitude", Double.NaN)
            val longitude = root.optDouble("longitude", Double.NaN)
            val savedAt = root.optLong("savedAtMillis", 0L)

            if (radius <= 0 || !latitude.isFinite() ||
                !longitude.isFinite() || savedAt <= 0L
            ) return null

            val array = root.optJSONArray("places") ?: JSONArray()
            val places = mutableListOf<Place>()

            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue

                val place = Place(
                    id = item.optString("id"),
                    name = item.optString("name"),
                    category = item.optString("category"),
                    latitude = item.optDouble("latitude", Double.NaN),
                    longitude = item.optDouble("longitude", Double.NaN),
                    address = item.optString("address").ifBlank { null },
                    openingHours = item.optString("openingHours").ifBlank { null },
                    phone = item.optString("phone").ifBlank { null },
                    website = item.optString("website").ifBlank { null },
                    cuisine = item.optString("cuisine").ifBlank { null },
                    wheelchairAccess = item.optString("wheelchairAccess", "Unknown"),
                    description = item.optString("description").ifBlank { null },
                    email = item.optString("email").ifBlank { null },
                    brand = item.optString("brand").ifBlank { null },
                    imageUrl = item.optString("imageUrl").ifBlank { null },
                    imageAttribution = item.optString("imageAttribution").ifBlank { null },
                    imageLicense = item.optString("imageLicense").ifBlank { null }
                )

                if (place.id.isNotBlank() &&
                    place.name.isNotBlank() &&
                    place.latitude.isFinite() &&
                    place.longitude.isFinite() &&
                    place.latitude in -90.0..90.0 &&
                    place.longitude in -180.0..180.0
                ) {
                    places.add(place)
                }
            }

            if (isLegacyKozaniCache) {
                root.put("cityId", cityId)
                preferences.edit()
                    .putString(storageKey, root.toString())
                    .remove("cache")
                    .apply()
            }

            CachedNearbyPlaces(
                places = places,
                category = category,
                radiusMeters = radius,
                latitude = latitude,
                longitude = longitude,
                savedAtMillis = savedAt
            )
        }.getOrNull()
    }

    fun save(
        places: List<Place>,
        category: PlaceCategory,
        radiusMeters: Int,
        latitude: Double,
        longitude: Double
    ) {
        if (radiusMeters <= 0 || !latitude.isFinite() || !longitude.isFinite()) {
            return
        }

        runCatching {
            val array = JSONArray()

            places.forEach { place ->
                array.put(
                    JSONObject().apply {
                        put("id", place.id)
                        put("name", place.name)
                        put("category", place.category)
                        put("latitude", place.latitude)
                        put("longitude", place.longitude)
                        put("address", place.address ?: "")
                        put("openingHours", place.openingHours ?: "")
                        put("phone", place.phone ?: "")
                        put("website", place.website ?: "")
                        put("cuisine", place.cuisine ?: "")
                        put("wheelchairAccess", place.wheelchairAccess)
                        put("description", place.description ?: "")
                        put("email", place.email ?: "")
                        put("brand", place.brand ?: "")
                        put("imageUrl", place.imageUrl ?: "")
                        put("imageAttribution", place.imageAttribution ?: "")
                        put("imageLicense", place.imageLicense ?: "")
                    }
                )
            }

            val root = JSONObject().apply {
                put("cityId", cityId)
                put("category", category.name)
                put("radiusMeters", radiusMeters)
                put("latitude", latitude)
                put("longitude", longitude)
                put("savedAtMillis", System.currentTimeMillis())
                put("places", array)
            }

            preferences.edit()
                .putString("cache", root.toString())
                .apply()
        }
    }

    fun clear() {
        preferences.edit().remove(storageKey).apply()
    }
}

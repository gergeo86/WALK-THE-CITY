package com.walkthecity.app.data.places

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class SavedPlacesStore(context: Context) {
    private val preferences = context.getSharedPreferences(
        "walk_the_city_saved_places",
        Context.MODE_PRIVATE
    )

    fun load(): List<Place> {
        val array = try {
            JSONArray(preferences.getString("places", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        val result = mutableListOf<Place>()

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            result.add(
                Place(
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
            )
        }

        return result.filter {
            it.id.isNotBlank() &&
            it.name.isNotBlank() &&
            it.latitude.isFinite() &&
            it.longitude.isFinite()
        }
    }

    fun save(places: List<Place>) {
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

        preferences.edit()
            .putString("places", array.toString())
            .apply()
    }
}

package com.walkthecity.app.data.places

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class WalkingRoute(
    val distanceKm: Double,
    val durationMinutes: Int,
    val coordinates: List<Pair<Double, Double>>,
    val instructions: List<String>
)

class WalkingRouteRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .build()

    suspend fun getWalkingRoute(
        startLatitude: Double,
        startLongitude: Double,
        endLatitude: Double,
        endLongitude: Double
    ): WalkingRoute = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("locations", org.json.JSONArray().apply {
                put(JSONObject().put("lat", startLatitude).put("lon", startLongitude))
                put(JSONObject().put("lat", endLatitude).put("lon", endLongitude))
            })
            put("costing", "pedestrian")
            put("units", "kilometers")
            put("directions_options", JSONObject().put("units", "kilometers"))
        }

        val body = payload.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())

        val request = Request.Builder()
            .url("https://valhalla1.openstreetmap.de/route")
            .post(body)
            .header("User-Agent", "WalkTheCity/0.1 (Android)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Walking route service returned HTTP ${response.code}")
            }

            val responseText = response.body?.string()
                ?: throw IOException("Empty walking route response")

            val root = JSONObject(responseText)
            if (root.has("error")) {
                throw IOException(root.optString("error", "Walking route unavailable"))
            }

            val trip = root.optJSONObject("trip")
                ?: throw IOException("No pedestrian route was returned")

            val summary = trip.optJSONObject("summary")
                ?: throw IOException("Route summary unavailable")

            val legs = trip.optJSONArray("legs")
                ?: throw IOException("Route directions unavailable")

            val instructions = mutableListOf<String>()
            for (i in 0 until legs.length()) {
                val maneuvers = legs.optJSONObject(i)
                    ?.optJSONArray("maneuvers") ?: continue

                for (j in 0 until maneuvers.length()) {
                    val instruction = maneuvers.optJSONObject(j)
                        ?.optString("instruction", "")
                        ?.trim()

                    if (!instruction.isNullOrBlank()) {
                        instructions.add(instruction)
                    }
                }
            }

            val shape = legs.optJSONObject(0)?.optString("shape", "")
                ?: throw IOException("Route geometry unavailable")

            val points = decodePolyline6(shape)
            if (points.size < 2) {
                throw IOException("The route geometry is invalid")
            }

            WalkingRoute(
                distanceKm = summary.optDouble("length", 0.0),
                durationMinutes = (summary.optDouble("time", 0.0) / 60.0).toInt(),
                coordinates = points,
                instructions = instructions
            )
        }
    }

    private fun decodePolyline6(encoded: String): List<Pair<Double, Double>> {
        val result = mutableListOf<Pair<Double, Double>>()
        var index = 0
        var latitude = 0
        var longitude = 0

        while (index < encoded.length) {
            var shift = 0
            var value = 0
            var chunk: Int

            do {
                if (index >= encoded.length) return emptyList()
                chunk = encoded[index++].code - 63
                value = value or ((chunk and 0x1f) shl shift)
                shift += 5
            } while (chunk >= 0x20)

            val deltaLat = if ((value and 1) != 0) {
                (value shr 1).inv()
            } else {
                value shr 1
            }
            latitude += deltaLat

            shift = 0
            value = 0

            do {
                if (index >= encoded.length) return emptyList()
                chunk = encoded[index++].code - 63
                value = value or ((chunk and 0x1f) shl shift)
                shift += 5
            } while (chunk >= 0x20)

            val deltaLon = if ((value and 1) != 0) {
                (value shr 1).inv()
            } else {
                value shr 1
            }
            longitude += deltaLon

            result.add(
                Pair(latitude / 1_000_000.0, longitude / 1_000_000.0)
            )
        }

        return result
    }
}

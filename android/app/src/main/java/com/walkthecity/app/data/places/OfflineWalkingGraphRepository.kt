package com.walkthecity.app.data.places

import com.walkthecity.app.data.cities.City

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.PriorityQueue
import java.util.concurrent.TimeUnit
import kotlin.math.*

private data class GraphNode(
    val id: Long,
    val latitude: Double,
    val longitude: Double
)

private data class GraphWay(
    val nodeIds: List<Long>,
    val forwardAllowed: Boolean,
    val backwardAllowed: Boolean
)

private data class CachedWalkingGraph(
    val nodes: Map<Long, GraphNode>,
    val adjacency: Map<Long, List<Pair<Long, Double>>>,
    val fileLength: Long,
    val fileModified: Long
)

class OfflineWalkingGraphRepository(
    context: Context,
    private val city: City
) {
    // Preserve the original Kozani filename for existing installations.
    private val graphFileName = if (city.id == "kozani") {
        "kozani-pedestrian-graph-v1.json"
    } else {
        "${city.id}-pedestrian-graph-v1.json"
    }
    private val graphFile = File(context.filesDir, graphFileName)

    private val graphLock = Any()

    @Volatile
    private var cachedGraph: CachedWalkingGraph? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    fun isGraphAvailable(): Boolean = isValidGraphFile(graphFile)


    private fun largestConnectedComponent(
        adjacency: Map<Long, List<Long>>
    ): Int {
        val visited = HashSet<Long>()
        var largest = 0

        for (start in adjacency.keys) {
            if (!visited.add(start)) continue

            var componentSize = 0
            val queue = ArrayDeque<Long>()
            queue.addLast(start)

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                componentSize++

                for (next in adjacency[current].orEmpty()) {
                    if (visited.add(next)) queue.addLast(next)
                }
            }

            largest = maxOf(largest, componentSize)
        }

        return largest
    }

    private fun isValidGraphFile(file: File): Boolean {
        return try {
            if (!file.exists() || file.length() < 100) return false

            val root = JSONObject(file.readText())
            if (root.optInt("version") != 1) return false
            if (root.optString("city") != city.name) return false
            val storedCityId = root.optString("cityId")
            if (storedCityId.isNotBlank() && storedCityId != city.id) return false

            val nodeArray = root.optJSONArray("nodes") ?: return false
            val wayArray = root.optJSONArray("ways") ?: return false
            if (nodeArray.length() < 10 || wayArray.length() == 0) return false

            val nodeIds = HashSet<Long>(nodeArray.length())
            val nodeCoordinates = HashMap<Long, GraphNode>(nodeArray.length())
            for (i in 0 until nodeArray.length()) {
                val node = nodeArray.optJSONObject(i) ?: continue
                val id = node.optLong("id", -1L)
                val lat = node.optDouble("lat", Double.NaN)
                val lon = node.optDouble("lon", Double.NaN)

                if (id > 0 && lat.isFinite() && lon.isFinite() &&
                    city.bounds.contains(lat, lon)
                ) {
                    nodeIds.add(id)
                    nodeCoordinates[id] = GraphNode(id, lat, lon)
                }
            }

            if (nodeIds.size < 10) return false

            var validEdges = 0
            val connectivity = HashMap<Long, MutableList<Long>>()

            for (i in 0 until wayArray.length()) {
                val way = wayArray.optJSONObject(i) ?: continue
                val refs = way.optJSONArray("nodes") ?: continue
                val forward = way.optBoolean("forward", true)
                val backward = way.optBoolean("backward", true)

                if (!forward && !backward) continue

                var previousId: Long? = null

                for (j in 0 until refs.length()) {
                    val currentId = refs.optLong(j, -1L)
                    if (!nodeIds.contains(currentId)) {
                        previousId = null
                        continue
                    }

                    val previous = previousId
                    if (previous != null && previous != currentId) {
                        connectivity.getOrPut(previous) { mutableListOf() }.add(currentId)
                        connectivity.getOrPut(currentId) { mutableListOf() }.add(previous)
                        validEdges++
                    }

                    previousId = currentId
                }
            }

            validEdges >= 10 &&
                largestConnectedComponent(connectivity) >= 10 &&
                OfflineGraphCoverage.hasAdequateCoverage(
                    nodeCoordinates.mapValues { (_, node) ->
                        node.latitude to node.longitude
                    },
                    connectivity,
                    city.bounds
                )
        } catch (_: Exception) {
            false
        }
    }

    suspend fun downloadGraph(): Int = withContext(Dispatchers.IO) {
        val bounds = city.bounds
        val query = """
            [out:json][timeout:90][bbox:${bounds.south},${bounds.west},${bounds.north},${bounds.east}];
            (
              way["highway"~"^(footway|path|pedestrian|steps|living_street|residential|service|unclassified|tertiary|tertiary_link|secondary|secondary_link|primary|primary_link|cycleway)$"];
            );
            out body;
            >;
            out skel qt;
        """.trimIndent()

        val request = Request.Builder()
            .url("https://overpass-api.de/api/interpreter")
            .post(query.toRequestBody("text/plain; charset=utf-8".toMediaType()))
            .header("User-Agent", "WalkTheCity/0.1 (Android)")
            .build()

        val responseText = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Pedestrian graph download failed (HTTP ${response.code})")
            }
            response.body?.string()
                ?: throw IOException("Empty pedestrian graph response")
        }

        val root = JSONObject(responseText)
        val elements = root.optJSONArray("elements")
            ?: throw IOException("Invalid pedestrian graph data")

        val nodes = LinkedHashMap<Long, GraphNode>()
        val ways = mutableListOf<GraphWay>()

        for (i in 0 until elements.length()) {
            val element = elements.optJSONObject(i) ?: continue
            if (element.optString("type") != "node") continue

            val id = element.optLong("id", -1L)
            val lat = element.optDouble("lat", Double.NaN)
            val lon = element.optDouble("lon", Double.NaN)

            if (id > 0 && lat.isFinite() && lon.isFinite() &&
                city.bounds.contains(lat, lon)
            ) {
                nodes[id] = GraphNode(id, lat, lon)
            }
        }

        val allowedHighways = setOf(
            "footway", "path", "pedestrian", "steps", "living_street",
            "residential", "service", "unclassified", "tertiary",
            "tertiary_link", "secondary", "secondary_link", "primary",
            "primary_link", "cycleway"
        )

        for (i in 0 until elements.length()) {
            val element = elements.optJSONObject(i) ?: continue
            if (element.optString("type") != "way") continue

            val tags = element.optJSONObject("tags") ?: continue
            if (tags.optString("highway") !in allowedHighways) continue

            val foot = tags.optString("foot").lowercase()
            val access = tags.optString("access").lowercase()
            val highway = tags.optString("highway").lowercase()

            if (foot in setOf("no", "private") ||
                (access in setOf("no", "private") &&
                    foot !in setOf("yes", "designated", "permissive")) ||
                tags.optString("construction").isNotBlank() ||
                tags.optString("proposed").isNotBlank()
            ) continue

            // Do not interpret motor-vehicle one-way restrictions as pedestrian restrictions.
            // OSM's explicit oneway:foot and directional foot tags do apply.
            val footOneway = tags.optString("oneway:foot").lowercase()
            val footForward = tags.optString("foot:forward").lowercase()
            val footBackward = tags.optString("foot:backward").lowercase()

            var forwardAllowed = footOneway !in setOf("-1", "reverse", "no")
            var backwardAllowed = footOneway !in setOf("yes", "1", "true")

            if (footForward in setOf("no", "private")) forwardAllowed = false
            if (footBackward in setOf("no", "private")) backwardAllowed = false

            // A way explicitly closed to pedestrians must never enter the graph.
            if (!forwardAllowed && !backwardAllowed) continue

            val refs = element.optJSONArray("nodes") ?: continue
            val ids = mutableListOf<Long>()

            for (j in 0 until refs.length()) {
                val id = refs.optLong(j, -1L)
                if (nodes.containsKey(id)) ids.add(id)
            }

            if (ids.size >= 2) {
                ways.add(GraphWay(ids, forwardAllowed, backwardAllowed))
            }
        }

        if (nodes.size < 10 || ways.isEmpty()) {
            throw IOException("The downloaded pedestrian network is incomplete")
        }

        val result = JSONObject().apply {
            put("version", 1)
            put("city", city.name)
            put("cityId", city.id)
            put("downloadedAt", System.currentTimeMillis())
            put("nodes", JSONArray().apply {
                nodes.values.forEach { node ->
                    put(JSONObject().apply {
                        put("id", node.id)
                        put("lat", node.latitude)
                        put("lon", node.longitude)
                    })
                }
            })
            put("ways", JSONArray().apply {
                ways.forEach { way ->
                    put(JSONObject().apply {
                        put("nodes", JSONArray().apply {
                            way.nodeIds.forEach { put(it) }
                        })
                        put("forward", way.forwardAllowed)
                        put("backward", way.backwardAllowed)
                    })
                }
            })
        }

        val temporary = File(graphFile.parentFile, graphFile.name + ".tmp")
        val backup = File(graphFile.parentFile, graphFile.name + ".bak")

        try {
            temporary.writeText(result.toString())

            if (!isValidGraphFile(temporary)) {
                throw IOException("The downloaded pedestrian network failed validation.")
            }

            if (backup.exists() && !backup.delete()) {
                throw IOException("Could not clear the previous graph backup.")
            }

            val hadPreviousGraph = graphFile.exists()
            if (hadPreviousGraph && !graphFile.renameTo(backup)) {
                throw IOException("Could not safely preserve the previous pedestrian network.")
            }

            if (!temporary.renameTo(graphFile)) {
                if (hadPreviousGraph) backup.renameTo(graphFile)
                throw IOException("Could not install the new pedestrian network.")
            }

            if (!isValidGraphFile(graphFile)) {
                graphFile.delete()
                if (hadPreviousGraph) backup.renameTo(graphFile)
                throw IOException("The saved pedestrian network failed validation.")
            }

            if (backup.exists()) backup.delete()
            cachedGraph = null
        } catch (error: Exception) {
            temporary.delete()
            if (!graphFile.exists() && backup.exists()) backup.renameTo(graphFile)
            throw error
        }

        nodes.size
    }

    suspend fun getWalkingRoute(
        startLatitude: Double,
        startLongitude: Double,
        endLatitude: Double,
        endLongitude: Double
    ): WalkingRoute = withContext(Dispatchers.Default) {
        val graph = loadGraph()
        val nodes = graph.nodes
        val adjacency = graph.adjacency

        val start = nearestNode(nodes.values, startLatitude, startLongitude)
        val end = nearestNode(nodes.values, endLatitude, endLongitude)

        if (start.second > 100.0) {
            throw IOException("Your location is too far from the downloaded pedestrian network.")
        }
        if (end.second > 100.0) {
            throw IOException("The destination is outside the downloaded pedestrian network.")
        }
        if (start.first.id == end.first.id) {
            throw IOException("You are already at the nearest mapped point.")
        }

        val routingNodes = nodes.mapValues { (_, node) ->
            OfflineAStarRouter.Node(node.id, node.latitude, node.longitude)
        }

        val routingAdjacency = adjacency.mapValues { (_, edges) ->
            edges.map { (destination, distance) ->
                OfflineAStarRouter.Edge(destination, distance)
            }
        }

        val path = OfflineAStarRouter.findPath(
            nodes = routingNodes,
            adjacency = routingAdjacency,
            startId = start.first.id,
            endId = end.first.id
        )

        val coordinates = path.mapNotNull { id ->
            nodes[id]?.let { it.latitude to it.longitude }
        }

        var distance = 0.0
        for (i in 0 until coordinates.size - 1) {
            distance += distanceMeters(
                coordinates[i].first, coordinates[i].second,
                coordinates[i + 1].first, coordinates[i + 1].second
            )
        }

        WalkingRoute(
            distanceKm = distance / 1000.0,
            durationMinutes = ceil(distance / 1000.0 / 4.5 * 60.0).toInt(),
            coordinates = coordinates,
            instructions = buildOfflineInstructions(coordinates)
        )
    }

    private fun buildOfflineInstructions(
        coordinates: List<Pair<Double, Double>>
    ): List<String> {
        if (coordinates.size < 2) {
            return listOf("Follow the mapped pedestrian path.")
        }

        val cumulative = DoubleArray(coordinates.size)

        for (i in 1 until coordinates.size) {
            val previous = coordinates[i - 1]
            val current = coordinates[i]

            cumulative[i] = cumulative[i - 1] + distanceMeters(
                previous.first, previous.second,
                current.first, current.second
            )
        }

        val instructions = mutableListOf<String>()
        instructions.add("Start by following the mapped pedestrian path.")

        val minimumSampleDistance = 8.0
        val minimumTurnAngle = 45.0
        val minimumInstructionSpacing = 15.0
        var lastInstructionDistance = 0.0

        for (i in 1 until coordinates.lastIndex) {
            var previousIndex = i - 1
            while (
                previousIndex > 0 &&
                cumulative[i] - cumulative[previousIndex] < minimumSampleDistance
            ) {
                previousIndex--
            }

            var nextIndex = i + 1
            while (
                nextIndex < coordinates.lastIndex &&
                cumulative[nextIndex] - cumulative[i] < minimumSampleDistance
            ) {
                nextIndex++
            }

            if (cumulative[i] - cumulative[previousIndex] < minimumSampleDistance ||
                cumulative[nextIndex] - cumulative[i] < minimumSampleDistance
            ) {
                continue
            }

            val previous = coordinates[previousIndex]
            val current = coordinates[i]
            val next = coordinates[nextIndex]

            val incoming = bearingDegrees(
                previous.first, previous.second,
                current.first, current.second
            )
            val outgoing = bearingDegrees(
                current.first, current.second,
                next.first, next.second
            )

            val turn = ((outgoing - incoming + 540.0) % 360.0) - 180.0
            if (kotlin.math.abs(turn) < minimumTurnAngle) continue

            val distanceSinceInstruction = cumulative[i] - lastInstructionDistance
            if (distanceSinceInstruction < minimumInstructionSpacing) continue

            val direction = when {
                turn >= 120.0 -> "turn sharply right"
                turn >= minimumTurnAngle -> "turn right"
                turn <= -120.0 -> "turn sharply left"
                else -> "turn left"
            }

            val distanceText = formatInstructionDistance(distanceSinceInstruction)

            instructions.add(
                if (distanceSinceInstruction < 15.0) {
                    "At the next junction, $direction."
                } else {
                    "In $distanceText, $direction."
                }
            )

            lastInstructionDistance = cumulative[i]
        }

        val remainingDistance = cumulative.last() - lastInstructionDistance

        instructions.add(
            "Continue for ${formatInstructionDistance(remainingDistance)} to reach your destination."
        )
        instructions.add("Route calculated offline using OpenStreetMap pedestrian data.")

        return instructions
    }

    private fun bearingDegrees(
        startLatitude: Double,
        startLongitude: Double,
        endLatitude: Double,
        endLongitude: Double
    ): Double {
        val lat1 = Math.toRadians(startLatitude)
        val lat2 = Math.toRadians(endLatitude)
        val deltaLon = Math.toRadians(endLongitude - startLongitude)

        val y = kotlin.math.sin(deltaLon) * kotlin.math.cos(lat2)
        val x = kotlin.math.cos(lat1) * kotlin.math.sin(lat2) -
            kotlin.math.sin(lat1) * kotlin.math.cos(lat2) *
            kotlin.math.cos(deltaLon)

        return (Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0
    }

    private fun formatInstructionDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format(java.util.Locale.US, "%.1f km", meters / 1000.0)
        } else {
            "${meters.toInt().coerceAtLeast(1)} m"
        }
    }

    private fun loadGraph(): CachedWalkingGraph {
        if (!graphFile.exists()) {
            throw IOException("Download the ${city.name} offline pedestrian network first.")
        }

        val fileLength = graphFile.length()
        val fileModified = graphFile.lastModified()

        cachedGraph?.let { cached ->
            if (cached.fileLength == fileLength &&
                cached.fileModified == fileModified
            ) {
                return cached
            }
        }

        return synchronized(graphLock) {
            val currentLength = graphFile.length()
            val currentModified = graphFile.lastModified()

            cachedGraph?.let { cached ->
                if (cached.fileLength == currentLength &&
                    cached.fileModified == currentModified
                ) {
                    return@synchronized cached
                }
            }

            val root = try {
                JSONObject(graphFile.readText())
            } catch (_: Exception) {
                throw IOException("The offline pedestrian network is damaged. Download it again.")
            }

            if (root.optInt("version") != 1) {
                throw IOException("Unsupported offline pedestrian network version.")
            }
            if (root.optString("city") != city.name ||
                (root.optString("cityId").isNotBlank() && root.optString("cityId") != city.id)
            ) {
                throw IOException("The saved pedestrian network belongs to another city.")
            }

            val nodeArray = root.optJSONArray("nodes")
                ?: throw IOException("Offline pedestrian nodes are missing")
            val wayArray = root.optJSONArray("ways")
                ?: throw IOException("Offline pedestrian paths are missing")

            val nodes = HashMap<Long, GraphNode>(nodeArray.length())

            for (i in 0 until nodeArray.length()) {
                val item = nodeArray.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                val lat = item.optDouble("lat", Double.NaN)
                val lon = item.optDouble("lon", Double.NaN)

                if (id > 0 && lat.isFinite() && lon.isFinite() &&
                    city.bounds.contains(lat, lon)
                ) {
                    nodes[id] = GraphNode(id, lat, lon)
                }
            }

            if (nodes.size < 10) {
                throw IOException("Offline pedestrian network is incomplete")
            }

            val adjacency = HashMap<Long, MutableList<Pair<Long, Double>>>()

            fun addEdge(
                a: Long,
                b: Long,
                forwardAllowed: Boolean,
                backwardAllowed: Boolean
            ) {
                val first = nodes[a] ?: return
                val second = nodes[b] ?: return

                val distance = distanceMeters(
                    first.latitude, first.longitude,
                    second.latitude, second.longitude
                )

                if (distance <= 0.0 || distance > 2000.0) return

                if (forwardAllowed) {
                    adjacency.getOrPut(a) { mutableListOf() }.add(b to distance)
                }
                if (backwardAllowed) {
                    adjacency.getOrPut(b) { mutableListOf() }.add(a to distance)
                }
            }

            for (i in 0 until wayArray.length()) {
                val rawWay = wayArray.opt(i)

                val refs: JSONArray
                val forward: Boolean
                val backward: Boolean

                when (rawWay) {
                    is JSONObject -> {
                        refs = rawWay.optJSONArray("nodes") ?: continue
                        forward = rawWay.optBoolean("forward", true)
                        backward = rawWay.optBoolean("backward", true)
                    }
                    is JSONArray -> {
                        refs = rawWay
                        forward = true
                        backward = true
                    }
                    else -> continue
                }

                for (j in 0 until refs.length() - 1) {
                    addEdge(
                        refs.optLong(j),
                        refs.optLong(j + 1),
                        forward,
                        backward
                    )
                }
            }

            if (adjacency.values.sumOf { it.size } < 10) {
                throw IOException("Offline pedestrian network has insufficient connections.")
            }

            val undirectedConnectivity = HashMap<Long, MutableList<Long>>()
            for ((from, edges) in adjacency) {
                for ((to, _) in edges) {
                    undirectedConnectivity.getOrPut(from) { mutableListOf() }.add(to)
                    undirectedConnectivity.getOrPut(to) { mutableListOf() }.add(from)
                }
            }

            if (largestConnectedComponent(undirectedConnectivity) < 10) {
                throw IOException("Offline pedestrian network is too fragmented. Download it again.")
            }

            if (!OfflineGraphCoverage.hasAdequateCoverage(
                    nodes.mapValues { (_, node) ->
                        node.latitude to node.longitude
                    },
                    undirectedConnectivity,
                    city.bounds
                )) {
                throw IOException(
                    "Offline pedestrian network does not cover enough of ${city.name}. Download or update it again."
                )
            }

            val loaded = CachedWalkingGraph(
                nodes = nodes.toMap(),
                adjacency = adjacency.mapValues { (_, edges) -> edges.toList() },
                fileLength = currentLength,
                fileModified = currentModified
            )

            cachedGraph = loaded
            loaded
        }
    }

    private fun nearestNode(
        nodes: Collection<GraphNode>,
        latitude: Double,
        longitude: Double
    ): Pair<GraphNode, Double> {
        val nearest = nodes.minByOrNull {
            distanceMeters(latitude, longitude, it.latitude, it.longitude)
        } ?: throw IOException("No pedestrian nodes are available")

        return nearest to distanceMeters(
            latitude, longitude, nearest.latitude, nearest.longitude
        )
    }

    private fun distanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Double {
        val earthRadius = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2).pow(2)
        return earthRadius * 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
    }
}

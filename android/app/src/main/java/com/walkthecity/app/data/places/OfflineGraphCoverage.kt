package com.walkthecity.app.data.places

import com.walkthecity.app.data.cities.CityCatalog
import com.walkthecity.app.data.cities.GeoBounds

internal object OfflineGraphCoverage {

    fun largestConnectedComponent(
        adjacency: Map<Long, List<Long>>
    ): Set<Long> {
        val visited = HashSet<Long>()
        var largest = emptySet<Long>()

        for (start in adjacency.keys) {
            if (!visited.add(start)) continue

            val component = LinkedHashSet<Long>()
            val queue = ArrayDeque<Long>()
            queue.addLast(start)

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                component.add(current)

                for (next in adjacency[current].orEmpty()) {
                    if (visited.add(next)) queue.addLast(next)
                }
            }

            if (component.size > largest.size) largest = component
        }

        return largest
    }

    fun hasAdequateCoverage(
        coordinates: Map<Long, Pair<Double, Double>>,
        adjacency: Map<Long, List<Long>>,
        bounds: GeoBounds = CityCatalog.KOZANI.bounds
    ): Boolean {
        val component = largestConnectedComponent(adjacency)
        if (component.size < 10) return false

        val occupiedCells = HashSet<Pair<Int, Int>>()
        val occupiedQuadrants = HashSet<Int>()
        val latitudeMidpoint = (bounds.south + bounds.north) / 2.0
        val longitudeMidpoint = (bounds.west + bounds.east) / 2.0
        val latitudeSpan = bounds.north - bounds.south
        val longitudeSpan = bounds.east - bounds.west

        for (id in component) {
            val (latitude, longitude) = coordinates[id] ?: continue
            if (!latitude.isFinite() || !longitude.isFinite() ||
                !bounds.contains(latitude, longitude)
            ) continue

            val row = (((latitude - bounds.south) / latitudeSpan) * 4)
                .toInt().coerceIn(0, 3)
            val column = (((longitude - bounds.west) / longitudeSpan) * 4)
                .toInt().coerceIn(0, 3)
            occupiedCells.add(row to column)

            val north = latitude >= latitudeMidpoint
            val east = longitude >= longitudeMidpoint
            val quadrant = when {
                north && east -> 0
                north && !east -> 1
                !north && east -> 2
                else -> 3
            }
            occupiedQuadrants.add(quadrant)
        }

        return occupiedCells.size >= 8 && occupiedQuadrants.size >= 3
    }
}

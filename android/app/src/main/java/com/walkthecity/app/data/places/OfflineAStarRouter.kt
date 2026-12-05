package com.walkthecity.app.data.places

import java.io.IOException
import java.util.PriorityQueue
import kotlin.math.*

internal object OfflineAStarRouter {

    data class Node(
        val id: Long,
        val latitude: Double,
        val longitude: Double
    )

    data class Edge(
        val destination: Long,
        val distanceMeters: Double
    )

    private data class SearchState(
        val previous: Long?,
        val current: Long
    )

    private data class QueueEntry(
        val state: SearchState,
        val score: Double
    )

    fun findPath(
        nodes: Map<Long, Node>,
        adjacency: Map<Long, List<Edge>>,
        startId: Long,
        endId: Long
    ): List<Long> {
        if (startId !in nodes || endId !in nodes) {
            throw IOException("The route start or destination is missing from the pedestrian network.")
        }

        if (startId == endId) return listOf(startId)

        val initialState = SearchState(null, startId)
        val frontier = PriorityQueue<QueueEntry>(compareBy { it.score })
        val cameFrom = HashMap<SearchState, SearchState>()
        val costSoFar = HashMap<SearchState, Double>()

        costSoFar[initialState] = 0.0
        frontier.add(QueueEntry(initialState, 0.0))

        var goalState: SearchState? = null

        while (frontier.isNotEmpty()) {
            val currentState = frontier.poll().state
            val current = currentState.current

            if (current == endId) {
                goalState = currentState
                break
            }

            val currentCost = costSoFar[currentState] ?: continue
            val currentNode = nodes[current] ?: continue

            for (edge in adjacency[current].orEmpty()) {
                val next = edge.destination
                val nextNode = nodes[next] ?: continue

                if (!edge.distanceMeters.isFinite() || edge.distanceMeters <= 0.0) {
                    continue
                }

                var turnPenalty = 0.0
                val previousId = currentState.previous

                if (previousId != null) {
                    val previousNode = nodes[previousId]

                    if (previousNode != null) {
                        val incoming = bearingDegrees(
                            previousNode.latitude,
                            previousNode.longitude,
                            currentNode.latitude,
                            currentNode.longitude
                        )

                        val outgoing = bearingDegrees(
                            currentNode.latitude,
                            currentNode.longitude,
                            nextNode.latitude,
                            nextNode.longitude
                        )

                        val turn = ((outgoing - incoming + 540.0) % 360.0) - 180.0
                        val absoluteTurn = abs(turn)

                        turnPenalty = when {
                            absoluteTurn >= 150.0 -> 35.0
                            absoluteTurn >= 100.0 -> 20.0
                            absoluteTurn >= 35.0 -> 10.0
                            else -> 0.0
                        }
                    }
                }

                val nextState = SearchState(current, next)
                val newCost = currentCost + edge.distanceMeters + turnPenalty

                if (newCost < (costSoFar[nextState] ?: Double.POSITIVE_INFINITY)) {
                    costSoFar[nextState] = newCost
                    cameFrom[nextState] = currentState

                    val heuristic = distanceMeters(
                        nextNode.latitude,
                        nextNode.longitude,
                        nodes.getValue(endId).latitude,
                        nodes.getValue(endId).longitude
                    )

                    frontier.add(QueueEntry(nextState, newCost + heuristic))
                }
            }
        }

        val finalState = goalState
            ?: throw IOException("No connected pedestrian route was found in the offline network.")

        val path = mutableListOf<Long>()
        var cursor = finalState
        path.add(cursor.current)

        while (cursor != initialState) {
            cursor = cameFrom[cursor]
                ?: throw IOException("Could not reconstruct the offline route.")
            path.add(cursor.current)
        }

        path.reverse()
        return path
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

        val y = sin(deltaLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) -
            sin(lat1) * cos(lat2) * cos(deltaLon)

        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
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

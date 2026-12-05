package com.walkthecity.app.data.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OfflineAStarRouterTest {

    private fun node(id: Long, x: Double, y: Double): OfflineAStarRouter.Node {
        return OfflineAStarRouter.Node(
            id = id,
            latitude = 40.3 + y / 111_000.0,
            longitude = 21.78 + x / 85_000.0
        )
    }

    private fun edge(destination: Long, distance: Double = 10.0) =
        OfflineAStarRouter.Edge(destination, distance)

    @Test
    fun followsDirectedEdgesAndRejectsReverseTravel() {
        val nodes = mapOf(
            1L to node(1, 0.0, 0.0),
            2L to node(2, 10.0, 0.0)
        )
        val adjacency = mapOf(1L to listOf(edge(2L)))

        assertEquals(
            listOf(1L, 2L),
            OfflineAStarRouter.findPath(nodes, adjacency, 1L, 2L)
        )

        assertThrows(java.io.IOException::class.java) {
            OfflineAStarRouter.findPath(nodes, adjacency, 2L, 1L)
        }
    }

    @Test
    fun rejectsDisconnectedDestination() {
        val nodes = mapOf(
            1L to node(1, 0.0, 0.0),
            2L to node(2, 10.0, 0.0),
            3L to node(3, 100.0, 100.0)
        )
        val adjacency = mapOf(1L to listOf(edge(2L)))

        assertThrows(java.io.IOException::class.java) {
            OfflineAStarRouter.findPath(nodes, adjacency, 1L, 3L)
        }
    }

    @Test
    fun prefersSmootherRouteWhenTurnPenaltiesReduceItsTotalCost() {
        val nodes = mapOf(
            1L to node(1, 0.0, 0.0),
            2L to node(2, 30.0, 30.0),
            3L to node(3, 60.0, 0.0),
            4L to node(4, 100.0, 0.0),
            5L to node(5, 0.0, -5.0),
            6L to node(6, 50.0, -5.0),
            7L to node(7, 100.0, -5.0)
        )

        val adjacency = mapOf(
            1L to listOf(edge(2L, 42.4), edge(5L, 5.0)),
            2L to listOf(edge(3L, 42.4)),
            3L to listOf(edge(4L, 40.0)),
            5L to listOf(edge(6L, 50.0)),
            6L to listOf(edge(7L, 50.0)),
            7L to listOf(edge(4L, 5.0))
        )

        assertEquals(
            listOf(1L, 5L, 6L, 7L, 4L),
            OfflineAStarRouter.findPath(nodes, adjacency, 1L, 4L)
        )
    }
}

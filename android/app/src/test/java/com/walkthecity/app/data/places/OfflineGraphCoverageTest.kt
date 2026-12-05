package com.walkthecity.app.data.places

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineGraphCoverageTest {

    private fun network(
        cells: List<Pair<Int, Int>>
    ): Pair<Map<Long, Pair<Double, Double>>, Map<Long, List<Long>>> {
        val coordinates = cells.mapIndexed { index, (row, column) ->
            val latitude = 40.27 + (row + 0.5) * 0.015
            val longitude = 21.75 + (column + 0.5) * 0.02
            (index + 1L) to (latitude to longitude)
        }.toMap()

        val adjacency = coordinates.keys.associateWith { id ->
            buildList {
                if (id > 1L) add(id - 1L)
                if (id < coordinates.size.toLong()) add(id + 1L)
            }
        }

        return coordinates to adjacency
    }

    @Test
    fun acceptsConnectedNetworkCoveringEnoughCellsAndQuadrants() {
        val (coordinates, adjacency) = network(
            listOf(
                0 to 0, 0 to 1, 0 to 2,
                1 to 2, 2 to 2, 2 to 3,
                3 to 3, 3 to 2, 3 to 1,
                2 to 1, 1 to 1, 1 to 0
            )
        )

        assertTrue(
            OfflineGraphCoverage.hasAdequateCoverage(coordinates, adjacency)
        )
    }

    @Test
    fun rejectsConnectedNetworkConcentratedInOneSmallArea() {
        val cells = List(12) { 0 to 0 }
        val (coordinates, adjacency) = network(cells)

        assertFalse(
            OfflineGraphCoverage.hasAdequateCoverage(coordinates, adjacency)
        )
    }

    @Test
    fun rejectsDisconnectedFragmentsOutsideLargestComponent() {
        val main = List(12) { 0 to 0 }
        val fragments = listOf(3 to 3, 3 to 2, 2 to 3, 2 to 2)
        val cells = main + fragments

        val coordinates = cells.mapIndexed { index, (row, column) ->
            val latitude = 40.27 + (row + 0.5) * 0.015
            val longitude = 21.75 + (column + 0.5) * 0.02
            (index + 1L) to (latitude to longitude)
        }.toMap()

        val adjacency = coordinates.keys.associateWith { id ->
            when {
                id in 1L..12L -> buildList {
                    if (id > 1L) add(id - 1L)
                    if (id < 12L) add(id + 1L)
                }
                else -> emptyList()
            }
        }

        assertFalse(
            OfflineGraphCoverage.hasAdequateCoverage(coordinates, adjacency)
        )
    }
}

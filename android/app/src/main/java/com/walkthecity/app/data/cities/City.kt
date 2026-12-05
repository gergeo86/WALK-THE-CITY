package com.walkthecity.app.data.cities

data class GeoBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    init {
        require(south in -90.0..90.0)
        require(north in -90.0..90.0)
        require(west in -180.0..180.0)
        require(east in -180.0..180.0)
        require(south < north)
        require(west < east)
    }

    fun contains(latitude: Double, longitude: Double): Boolean {
        return latitude in south..north && longitude in west..east
    }
}

data class City(
    val id: String,
    val name: String,
    val localizedName: String,
    val country: String,
    val countryCode: String,
    val region: String,
    val centerLatitude: Double,
    val centerLongitude: Double,
    val bounds: GeoBounds,
    val defaultZoom: Double = 14.0,
    val minimumZoom: Double = 11.0,
    val maximumZoom: Double = 16.0
) {
    init {
        require(id.matches(Regex("^[a-z0-9-]+$")))
        require(name.isNotBlank())
        require(localizedName.isNotBlank())
        require(country.isNotBlank())
        require(countryCode.matches(Regex("^[A-Z]{2}$")))
        require(region.isNotBlank())
        require(centerLatitude in -90.0..90.0)
        require(centerLongitude in -180.0..180.0)
        require(bounds.contains(centerLatitude, centerLongitude))
        require(minimumZoom <= defaultZoom)
        require(defaultZoom <= maximumZoom)
    }

    val offlinePackageId: String
        get() = "walk-the-city-$id-v1"
}

object CityCatalog {
    val KOZANI = City(
        id = "kozani",
        name = "Kozani",
        localizedName = "Κοζάνη",
        country = "Greece",
        countryCode = "GR",
        region = "Western Macedonia",
        centerLatitude = 40.3006,
        centerLongitude = 21.7889,
        bounds = GeoBounds(
            south = 40.27,
            west = 21.75,
            north = 40.33,
            east = 21.83
        ),
        defaultZoom = 14.0,
        minimumZoom = 11.0,
        maximumZoom = 16.0
    )

    val ALL: List<City> = listOf(KOZANI)

    private val byId = ALL.associateBy { it.id }

    fun findById(id: String): City? = byId[id]
}

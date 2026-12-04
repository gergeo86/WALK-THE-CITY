package com.walkthecity.app.data.places

data class Place(
    val id: String,
    val name: String,
    val category: String,
    val latitude: Double,
    val longitude: Double,
    val address: String?,
    val openingHours: String? = null,
    val phone: String? = null,
    val website: String? = null,
    val cuisine: String? = null,
    val wheelchairAccess: String = "Unknown",
    val description: String? = null,
    val email: String? = null,
    val brand: String? = null,
    val imageUrl: String? = null,
    val imageAttribution: String? = null,
    val imageLicense: String? = null
)

enum class PlaceCategory(val label: String, val filter: String) {
    FOOD("Food & cafés", """["amenity"~"^(restaurant|cafe|fast_food|bakery|bar|pub)$"]"""),
    ATTRACTIONS("Attractions", """["tourism"~"^(attraction|museum|artwork|viewpoint)$"]"""),
    HISTORIC("Historic", """["historic"~"^(monument|memorial|castle|ruins)$"]"""),
    TRANSPORT("Transport", """["highway"="bus_stop"]"""),
    SHOPPING("Shopping", """["shop"~"^(supermarket|convenience|mall|department_store)$"]""")
}

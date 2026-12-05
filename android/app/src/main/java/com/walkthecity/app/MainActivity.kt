package com.walkthecity.app

import com.walkthecity.app.data.cities.CityCatalog
import com.walkthecity.app.data.cities.City

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.walkthecity.app.data.places.OverpassPlacesRepository
import com.walkthecity.app.data.places.Place
import com.walkthecity.app.data.places.PlaceCategory
import com.walkthecity.app.data.places.WalkingRoute
import com.walkthecity.app.data.places.WalkingRouteRepository
import com.walkthecity.app.data.places.OfflineWalkingGraphRepository
import com.walkthecity.app.data.places.SavedPlacesStore
import com.walkthecity.app.data.places.NearbyPlacesCache
import kotlinx.coroutines.launch
import android.graphics.Color
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.Polyline
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

private fun hasValidatedInternet(context: Context): Boolean {
    val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false

    val network = connectivityManager.activeNetwork ?: return false
    val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false

    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private const val MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private val DEFAULT_CITY = CityCatalog.KOZANI

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(applicationContext)
        val cityPreferences = getSharedPreferences(
            "walk_the_city_settings",
            Context.MODE_PRIVATE
        )

        setContent {
            var selectedCityId by remember {
                mutableStateOf(
                    cityPreferences.getString("selected_city_id", DEFAULT_CITY.id)
                        ?: DEFAULT_CITY.id
                )
            }

            val selectedCity = CityCatalog.findById(selectedCityId) ?: DEFAULT_CITY

            MaterialTheme {
                CityMapScreen(
                    city = selectedCity,
                    onCitySelected = { city ->
                        selectedCityId = city.id
                        cityPreferences.edit()
                            .putString("selected_city_id", city.id)
                            .apply()
                    }
                )
            }
        }
    }
}

@Composable
fun CityMapScreen(
    city: City,
    onCitySelected: (City) -> Unit
) {
    val context = LocalContext.current
    var cityMenuExpanded by remember { mutableStateOf(false) }

    var isOnline by remember {
        mutableStateOf(hasValidatedInternet(context))
    }

    DisposableEffect(context) {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                isOnline = hasValidatedInternet(context)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                isOnline =
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }

            override fun onLost(network: Network) {
                isOnline = hasValidatedInternet(context)
            }
        }

        try {
            connectivityManager?.registerDefaultNetworkCallback(callback)
            isOnline = hasValidatedInternet(context)
        } catch (_: Exception) {
            isOnline = false
        }

        onDispose {
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
                // Callback may not have been registered.
            }
        }
    }
    val languagePreferences = remember {
        context.getSharedPreferences("walk_the_city_settings", Context.MODE_PRIVATE)
    }
    var language by remember {
        mutableStateOf(languagePreferences.getString("language", "el") ?: "el")
    }
    fun tr(english: String, greek: String): String =
        if (language == "el") greek else english
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repository = remember { OverpassPlacesRepository() }
    val routeRepository = remember { WalkingRouteRepository() }
    val offlineGraphRepository = remember(city.id) {
        OfflineWalkingGraphRepository(context.applicationContext, city)
    }
    var offlineGraphAvailable by remember(city.id) {
        mutableStateOf(offlineGraphRepository.isGraphAvailable())
    }
    var offlineGraphDownloading by remember { mutableStateOf(false) }
    var offlineGraphStatus by remember { mutableStateOf("") }
    val savedStore = remember { SavedPlacesStore(context.applicationContext) }
    val nearbyCache = remember(city.id) {
        NearbyPlacesCache(context.applicationContext, city.id)
    }
    val initialNearbyCache = remember(city.id) {
        nearbyCache.load()
    }

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var latestLocation by remember { mutableStateOf<Location?>(null) }
    var currentMarker by remember { mutableStateOf<Marker?>(null) }
    val placeMarkers = remember { mutableListOf<Marker>() }
    var routeLine by remember { mutableStateOf<Polyline?>(null) }
    var activeRoute by remember(city.id) { mutableStateOf<WalkingRoute?>(null) }
    var routingPlaceId by remember(city.id) { mutableStateOf<String?>(null) }
    var selectedDestination by remember(city.id) { mutableStateOf<Place?>(null) }
    var navigationActive by remember(city.id) { mutableStateOf(false) }
    var remainingDistanceMeters by remember(city.id) { mutableStateOf(0.0) }
    var navigationStatus by remember { mutableStateOf(tr("Route ready", "Η διαδρομή είναι έτοιμη")) }
    var isRerouting by remember { mutableStateOf(false) }
    var routeProgressIndex by remember { mutableIntStateOf(0) }
    var offRouteFixCount by remember { mutableIntStateOf(0) }
    var lastRerouteAt by remember { mutableLongStateOf(0L) }

    var firstFix by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf(tr("Waiting for location permission…", "Αναμονή για άδεια τοποθεσίας…")) }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var selectedCategory by remember(city.id) {
        mutableStateOf(initialNearbyCache?.category ?: PlaceCategory.FOOD)
    }
    var selectedRadiusMeters by remember(city.id) {
        mutableIntStateOf(initialNearbyCache?.radiusMeters ?: 1500)
    }
    var places by remember(city.id) {
        mutableStateOf(initialNearbyCache?.places ?: emptyList())
    }
    var nearbySavedAtMillis by remember(city.id) {
        mutableStateOf<Long?>(initialNearbyCache?.savedAtMillis)
    }
    var savedPlaces by remember { mutableStateOf(savedStore.load()) }
    var showingSaved by remember { mutableStateOf(false) }
    var placeSearchQuery by remember(city.id) { mutableStateOf("") }
    var accessibleOnly by remember(city.id) { mutableStateOf(false) }
    var openNowOnly by remember(city.id) { mutableStateOf(false) }
    var selectedPlace by remember(city.id) { mutableStateOf<Place?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var automaticRefreshAttempted by remember(city.id) { mutableStateOf(false) }
    var searchError by remember(city.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(city.id) {
        placeMarkers.forEach { it.remove() }
        placeMarkers.clear()
        routeLine?.remove()
        routeLine = null
        activeRoute = null
        routingPlaceId = null
        selectedDestination = null
        navigationActive = false
        remainingDistanceMeters = 0.0
        selectedPlace = null
        isSearching = false
        searchError = null
    }

    val offlineManager = remember {
        OfflineManager.getInstance(context.applicationContext)
    }
    var offlineRegions by remember {
        mutableStateOf<List<OfflineRegion>>(emptyList())
    }
    var showOfflineMapsDialog by remember { mutableStateOf(false) }
    var offlineMapStatus by remember { mutableStateOf("") }
    var offlineMapDownloading by remember { mutableStateOf(false) }
    var offlineActiveRegionId by remember { mutableStateOf<Long?>(null) }
    var offlineRegionProgress by remember {
        mutableStateOf<Map<Long, Pair<Long, Long>>>(emptyMap())
    }
    var offlineRegionPendingRemoval by remember {
        mutableStateOf<OfflineRegion?>(null)
    }
    var offlinePendingRemovalIsCancellation by remember {
        mutableStateOf(false)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasPermission =
            results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true

        status = if (hasPermission) {
            tr("Finding your location…", "Εντοπισμός της θέσης σου…")
        } else {
            tr("Location permission denied", "Δεν δόθηκε άδεια τοποθεσίας")
        }
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { loadedMap ->
                loadedMap.uiSettings.isZoomGesturesEnabled = true
                loadedMap.uiSettings.isCompassEnabled = true
                map = loadedMap

                loadedMap.setStyle(Style.Builder().fromUri(MAP_STYLE_URL)) {
                    loadedMap.cameraPosition =
                        org.maplibre.android.camera.CameraPosition.Builder()
                            .target(LatLng(city.centerLatitude, city.centerLongitude))
                            .zoom(city.defaultZoom)
                            .build()
                }
            }
        }
    }

    LaunchedEffect(city.id, map) {
        map?.animateCamera(
            org.maplibre.android.camera.CameraUpdateFactory.newLatLngZoom(
                LatLng(city.centerLatitude, city.centerLongitude),
                city.defaultZoom
            )
        )
    }

    DisposableEffect(mapView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    DisposableEffect(hasPermission, map) {
        if (!hasPermission || map == null) {
            onDispose { }
        } else {
            val manager =
                context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    latestLocation = location
                    val point = LatLng(location.latitude, location.longitude)
                    val currentMap = map ?: return

                    if (currentMarker == null) {
                        currentMarker = currentMap.addMarker(
                            MarkerOptions()
                                .position(point)
                                .title(tr("You are here", "Βρίσκεσαι εδώ"))
                        )
                    } else {
                        currentMarker?.position = point
                    }

                    if (firstFix) {
                        currentMap.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(point, 16.0)
                        )
                        firstFix = false
                    }

                    status =
                        "Location updated • Accuracy: ${location.accuracy.toInt()} m"
                }

                override fun onProviderEnabled(provider: String) {
                    status = tr("Location provider enabled", "Η υπηρεσία τοποθεσίας ενεργοποιήθηκε")
                }

                override fun onProviderDisabled(provider: String) {
                    status = tr("Enable device location services", "Ενεργοποίησε την τοποθεσία στη συσκευή")
                }
            }

            try {
                if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    manager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        3000L,
                        5f,
                        listener
                    )
                }

                if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    manager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        5000L,
                        10f,
                        listener
                    )
                }

                status = tr("Waiting for GPS location…", "Αναμονή για σήμα GPS…")
            } catch (_: SecurityException) {
                status = tr("Location permission required", "Απαιτείται άδεια τοποθεσίας")
            } catch (_: Exception) {
                status = tr("Location services unavailable", "Οι υπηρεσίες τοποθεσίας δεν είναι διαθέσιμες")
            }

            onDispose {
                manager.removeUpdates(listener)
            }
        }
    }

    fun requestWalkingRoute(place: Place) {
        val origin = latestLocation
        if (origin == null) {
            searchError = tr("Waiting for a GPS fix before requesting directions.", "Αναμονή για σήμα GPS πριν από την αναζήτηση διαδρομής.")
            return
        }

        scope.launch {
            routingPlaceId = place.id
            searchError = null

            try {
                val route = if (isOnline) {
                    routeRepository.getWalkingRoute(
                        origin.latitude,
                        origin.longitude,
                        place.latitude,
                        place.longitude
                    )
                } else {
                    offlineGraphRepository.getWalkingRoute(
                        origin.latitude,
                        origin.longitude,
                        place.latitude,
                        place.longitude
                    )
                }

                val points = route.coordinates.map { (lat, lon) ->
                    LatLng(lat, lon)
                }

                if (points.size < 2) {
                    throw IllegalStateException("The calculated route contains insufficient coordinates.")
                }

                val replacementLine = map?.addPolyline(
                    PolylineOptions()
                        .addAll(points)
                        .color(Color.rgb(25, 110, 220))
                        .width(6f)
                )

                routeLine?.let { map?.removePolyline(it) }
                routeLine = replacementLine
                activeRoute = route
                routeProgressIndex = 0
                offRouteFixCount = 0
                selectedDestination = place
                remainingDistanceMeters = route.distanceKm * 1000.0
                navigationActive = false
                navigationStatus = tr("Route ready", "Η διαδρομή είναι έτοιμη")
                map?.animateCamera(
                    CameraUpdateFactory.newLatLngBounds(
                        org.maplibre.android.geometry.LatLngBounds.Builder()
                            .includes(points)
                            .build(),
                        70
                    )
                )
            } catch (error: Exception) {
                searchError = error.message ?: tr("Walking route could not be calculated.", "Δεν ήταν δυνατός ο υπολογισμός πεζής διαδρομής.")
            } finally {
                routingPlaceId = null
            }
        }
    }

    // Rebuild nearby markers whenever the map or displayed search results change.
    LaunchedEffect(map, places) {
        val currentMap = map
        if (currentMap != null) {
            placeMarkers.forEach { marker ->
                currentMap.removeMarker(marker)
            }
            placeMarkers.clear()

            places.forEach { place ->
                val marker = currentMap.addMarker(
                    MarkerOptions()
                        .position(LatLng(place.latitude, place.longitude))
                        .title(place.name)
                        .snippet(place.category)
                )
                placeMarkers.add(marker)
            }
        }
    }

    val displayedPlaces = if (showingSaved) savedPlaces else places

    val nearbyCacheAgeLabel = nearbySavedAtMillis?.let { savedAt ->
        val elapsedMinutes =
            (System.currentTimeMillis() - savedAt).coerceAtLeast(0L) / 60_000L

        val age = when {
            elapsedMinutes < 1 ->
                tr("Updated just now", "Ενημερώθηκε μόλις τώρα")
            elapsedMinutes < 60 ->
                tr(
                    "Updated $elapsedMinutes min ago",
                    "Ενημερώθηκε πριν από $elapsedMinutes λεπτά"
                )
            elapsedMinutes < 1440 -> {
                val hours = elapsedMinutes / 60
                tr(
                    "Updated $hours hr ago",
                    "Ενημερώθηκε πριν από $hours ώρες"
                )
            }
            else -> {
                val days = elapsedMinutes / 1440
                tr(
                    "Updated $days day(s) ago",
                    "Ενημερώθηκε πριν από $days ημέρες"
                )
            }
        }

        age + tr(
            " • cached results may be outdated",
            " • τα αποθηκευμένα αποτελέσματα μπορεί να μην είναι ενημερωμένα"
        )
    }

    val distanceOrigin = latestLocation?.let {
        it.latitude to it.longitude
    } ?: map?.cameraPosition?.target?.let {
        it.latitude to it.longitude
    } ?: (city.centerLatitude to city.centerLongitude)

    val filteredPlaces = displayedPlaces.filter { place ->
        val query = placeSearchQuery.trim()
        val matchesKeyword = query.isBlank() || listOfNotNull(
            place.name,
            place.address,
            place.category,
            place.description,
            place.cuisine,
            place.brand,
            place.phone,
            place.email,
            place.website
        ).any { it.contains(query, ignoreCase = true) }

        val matchesAccessibility =
            !accessibleOnly || place.wheelchairAccess.equals("Yes", ignoreCase = true)

        val matchesOpeningHours =
            !openNowOnly || PlaceOpeningHours.status(place.openingHours) == OpeningStatus.OPEN

        matchesKeyword && matchesAccessibility && matchesOpeningHours
    }.sortedBy { place ->
        distanceMeters(
            distanceOrigin.first,
            distanceOrigin.second,
            place.latitude,
            place.longitude
        )
    }

    fun toggleSaved(place: Place) {
        savedPlaces = if (savedPlaces.any { it.id == place.id }) {
            savedPlaces.filterNot { it.id == place.id }
        } else {
            savedPlaces + place
        }
        savedStore.save(savedPlaces)
    }

    LaunchedEffect(
        latestLocation,
        activeRoute,
        navigationActive,
        selectedDestination
    ) {
        val location = latestLocation
        val route = activeRoute
        val destination = selectedDestination

        if (!navigationActive || location == null || route == null || destination == null) {
            return@LaunchedEffect
        }

        if (route.coordinates.size < 2) {
            navigationStatus = tr("Route data is incomplete", "Τα δεδομένα της διαδρομής είναι ελλιπή")
            return@LaunchedEffect
        }

        val destinationResults = FloatArray(1)
        Location.distanceBetween(
            location.latitude,
            location.longitude,
            destination.latitude,
            destination.longitude,
            destinationResults
        )

        if (destinationResults[0] <= 30f) {
            navigationActive = false
            remainingDistanceMeters = 0.0
            offRouteFixCount = 0
            navigationStatus = "You have arrived at ${destination.name}"
            return@LaunchedEffect
        }

        // Search from just behind the last confirmed progress point.
        // This prevents GPS drift from moving navigation backwards.
        val searchStart = (routeProgressIndex - 2).coerceAtLeast(0)
        var nearestIndex = searchStart
        var nearestDistance = Float.MAX_VALUE

        for (index in searchStart until route.coordinates.size) {
            val coordinate = route.coordinates[index]
            val result = FloatArray(1)

            Location.distanceBetween(
                location.latitude,
                location.longitude,
                coordinate.first,
                coordinate.second,
                result
            )

            if (result[0] < nearestDistance) {
                nearestDistance = result[0]
                nearestIndex = index
            }
        }

        routeProgressIndex = maxOf(routeProgressIndex, nearestIndex)

        var remaining = 0.0
        for (index in routeProgressIndex until route.coordinates.lastIndex) {
            val a = route.coordinates[index]
            val b = route.coordinates[index + 1]
            val result = FloatArray(1)

            Location.distanceBetween(
                a.first, a.second,
                b.first, b.second,
                result
            )
            remaining += result[0]
        }

        remainingDistanceMeters = remaining

        // Ignore inaccurate fixes when deciding whether to reroute.
        val gpsReliable = location.hasAccuracy() && location.accuracy <= 50f
        val offRouteThreshold = if (gpsReliable) {
            maxOf(60f, location.accuracy * 1.5f)
        } else {
            60f
        }

        if (!gpsReliable) {
            offRouteFixCount = 0
            navigationStatus = tr("Waiting for a more accurate GPS fix", "Αναμονή για ακριβέστερο σήμα GPS")
            return@LaunchedEffect
        }

        if (nearestDistance > offRouteThreshold) {
            offRouteFixCount += 1
        } else {
            offRouteFixCount = 0
        }

        val now = System.currentTimeMillis()
        val cooldownElapsed = now - lastRerouteAt >= 30_000L

        if (offRouteFixCount >= 2 && cooldownElapsed && !isRerouting) {
            isRerouting = true
            offRouteFixCount = 0
            lastRerouteAt = now
            navigationStatus = tr("Off route • calculating a new path…", "Εκτός διαδρομής • υπολογισμός νέας πορείας…")

            scope.launch {
                try {
                    val updatedRoute = if (isOnline) {
                        routeRepository.getWalkingRoute(
                            location.latitude,
                            location.longitude,
                            destination.latitude,
                            destination.longitude
                        )
                    } else {
                        offlineGraphRepository.getWalkingRoute(
                            location.latitude,
                            location.longitude,
                            destination.latitude,
                            destination.longitude
                        )
                    }

                    val updatedPoints = updatedRoute.coordinates.map { (lat, lon) ->
                        LatLng(lat, lon)
                    }

                    val updatedLine = map?.addPolyline(
                        PolylineOptions()
                            .addAll(updatedPoints)
                            .color(Color.rgb(25, 110, 220))
                            .width(6f)
                    )

                    routeLine?.let { map?.removePolyline(it) }
                    routeLine = updatedLine
                    activeRoute = updatedRoute
                    routeProgressIndex = 0
                    offRouteFixCount = 0
                    remainingDistanceMeters = updatedRoute.distanceKm * 1000.0
                    navigationStatus = tr("New walking route calculated", "Υπολογίστηκε νέα πεζή διαδρομή")
                } catch (error: Exception) {
                    navigationStatus = tr("Rerouting unavailable • follow a safe path", "Ο επανυπολογισμός δεν είναι διαθέσιμος • ακολούθησε ασφαλή πορεία")
                    searchError = error.message ?: tr("Could not calculate a new route.", "Δεν ήταν δυνατός ο υπολογισμός νέας διαδρομής.")
                } finally {
                    isRerouting = false
                }
            }
        } else if (offRouteFixCount > 0) {
            navigationStatus = tr("Checking GPS position before rerouting…", "Έλεγχος θέσης GPS πριν από τον επανυπολογισμό…")
        } else if (!isRerouting) {
            navigationStatus = tr("Following walking route", "Ακολουθείς την πεζή διαδρομή")
        }
    }

    fun searchNearby(useLatestLocation: Boolean = false) {
        if (isSearching) return

        if (!isOnline) {
            searchError = tr(
                "No internet connection. Your previously cached places are still available.",
                "Δεν υπάρχει σύνδεση στο διαδίκτυο. Τα αποθηκευμένα κοντινά σημεία παραμένουν διαθέσιμα."
            )
            return
        }

        val gpsCenter = latestLocation?.let {
            LatLng(it.latitude, it.longitude)
        }

        val searchCenter = if (useLatestLocation) {
            gpsCenter ?: return
        } else {
            map?.cameraPosition?.target ?: gpsCenter ?: LatLng(city.centerLatitude, city.centerLongitude)
        }

        // Set this before launching so rapid taps cannot start duplicate requests.
        isSearching = true
        searchError = null

        scope.launch {
            try {
                val results = repository.searchNearby(
                    latitude = searchCenter.latitude,
                    longitude = searchCenter.longitude,
                    category = selectedCategory,
                    radiusMeters = selectedRadiusMeters
                )

                // Replace visible results and persist only successful responses.
                places = results
                nearbyCache.save(
                    places = results,
                    category = selectedCategory,
                    radiusMeters = selectedRadiusMeters,
                    latitude = searchCenter.latitude,
                    longitude = searchCenter.longitude
                )
                nearbySavedAtMillis = System.currentTimeMillis()

                if (results.isEmpty()) {
                    searchError = tr(
                        "No named places found in this category nearby.",
                        "Δεν βρέθηκαν ονομασμένα σημεία αυτής της κατηγορίας κοντά σου."
                    )
                }
            } catch (error: Exception) {
                // Keep the last successful places and their map markers.
                searchError = tr(
                    "Nearby search failed. Your previous results are still available. Check your connection and retry.",
                    "Η αναζήτηση κοντινών σημείων απέτυχε. Τα προηγούμενα αποτελέσματα παραμένουν διαθέσιμα. Έλεγξε τη σύνδεσή σου και δοκίμασε ξανά."
                )
            } finally {
                isSearching = false
            }
        }
    }

    fun observeOfflineRegion(region: OfflineRegion) {
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: org.maplibre.android.offline.OfflineRegionStatus) {
                val completed = status.completedResourceCount
                val required = status.requiredResourceCount

                offlineRegionProgress = offlineRegionProgress +
                    (region.id to (completed to required))

                offlineMapDownloading = !status.isComplete
                if (status.isComplete) {
                    if (offlineActiveRegionId == region.id) {
                        offlineActiveRegionId = null
                    }
                    offlineMapStatus = tr(
                        "${city.name} offline map download complete.",
                        "Η λήψη του offline χάρτη ${city.localizedName} ολοκληρώθηκε."
                    )
                } else {
                    offlineActiveRegionId = region.id
                    val progress = if (
                        status.isRequiredResourceCountPrecise && required > 0
                    ) {
                        val percent = (completed * 100L / required).coerceIn(0L, 100L)
                        "$percent%"
                    } else {
                        tr("Calculating…", "Υπολογισμός…")
                    }

                    offlineMapStatus = tr(
                        "Downloading map resources: $completed / $required ($progress).",
                        "Λήψη πόρων χάρτη: $completed / $required ($progress)."
                    )
                }
            }

            override fun onError(error: org.maplibre.android.offline.OfflineRegionError) {
                offlineMapDownloading = false
                offlineActiveRegionId = null
                offlineMapStatus = tr(
                    "Map download error: ${error.message}",
                    "Σφάλμα λήψης χάρτη: ${error.message}"
                )
            }

            override fun mapboxTileCountLimitExceeded(limit: Long) {
                offlineMapDownloading = false
                offlineActiveRegionId = null
                offlineMapStatus = tr(
                    "The map tile limit was reached ($limit).",
                    "Εξαντλήθηκε το όριο πλακιδίων χάρτη ($limit)."
                )
            }
        })
    }

    fun refreshOfflineRegions() {
        offlineManager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regions: Array<OfflineRegion>?) {
                val availableRegions = regions?.toList().orEmpty()
                offlineRegions = availableRegions
                availableRegions.forEach { region ->
                    observeOfflineRegion(region)
                    region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: org.maplibre.android.offline.OfflineRegionStatus?) {
                            if (status != null) {
                                val completed = status.completedResourceCount
                                val required = status.requiredResourceCount
                                offlineRegionProgress = offlineRegionProgress +
                                    (region.id to (completed to required))

                                if (!status.isComplete) {
                                    offlineMapDownloading = true
                                    offlineActiveRegionId = region.id
                                    offlineMapStatus = tr(
                                        "An offline map download is in progress.",
                                        "Πραγματοποιείται λήψη offline χάρτη."
                                    )
                                }
                            }
                        }

                        override fun onError(error: String?) {
                            offlineMapStatus = error ?: tr(
                                "Unknown offline map status error.",
                                "Άγνωστο σφάλμα κατάστασης offline χάρτη."
                            )
                        }
                    })
                }
            }

            override fun onError(error: String) {
                offlineMapStatus = tr(
                    "Could not read offline maps: $error",
                    "Δεν ήταν δυνατή η ανάγνωση των offline χαρτών: $error"
                )
            }
        })
    }

    fun downloadCityOfflineMap() {
        if (!isOnline) {
            offlineMapStatus = tr(
                "Connect to the internet before downloading the map.",
                "Συνδέσου στο διαδίκτυο πριν κατεβάσεις τον χάρτη."
            )
            return
        }

        if (offlineRegions.any {
                String(it.metadata, Charsets.UTF_8) == city.offlinePackageId
            }
        ) {
            offlineMapStatus = tr(
                "The ${city.name} offline map is already saved.",
                "Ο offline χάρτης ${city.localizedName} είναι ήδη αποθηκευμένος."
            )
            return
        }

        offlineMapStatus = tr(
            "Preparing ${city.name} offline map…",
            "Προετοιμασία offline χάρτη ${city.localizedName}…"
        )

        val cityBounds = city.bounds
        val bounds = org.maplibre.android.geometry.LatLngBounds.Builder()
            .include(LatLng(cityBounds.south, cityBounds.west))
            .include(LatLng(cityBounds.north, cityBounds.east))
            .build()

        val definition = OfflineTilePyramidRegionDefinition(
            MAP_STYLE_URL,
            bounds,
            city.minimumZoom,
            city.maximumZoom,
            1f
        )

        offlineManager.createOfflineRegion(
            definition,
            city.offlinePackageId.toByteArray(Charsets.UTF_8),
            object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(region: OfflineRegion) {
                    offlineRegions = offlineRegions + region
                    observeOfflineRegion(region)
                    offlineMapDownloading = true
                    offlineMapStatus = tr(
                        "${city.name} map download started.",
                        "Ξεκίνησε η λήψη του χάρτη ${city.localizedName}."
                    )
                    region.setDownloadState(OfflineRegion.STATE_ACTIVE)
                }

                override fun onError(error: String) {
                    offlineMapDownloading = false
                    offlineMapStatus = tr(
                        "Could not start map download: $error",
                        "Δεν ήταν δυνατή η έναρξη λήψης χάρτη: $error"
                    )
                }
            }
        )
    }

    fun deleteOfflineRegion(region: OfflineRegion) {
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() {
                offlineRegions = offlineRegions.filterNot { it.id == region.id }
                offlineRegionProgress = offlineRegionProgress - region.id
                if (offlineActiveRegionId == region.id) {
                    offlineActiveRegionId = null
                    offlineMapDownloading = false
                }
                offlineMapStatus = tr(
                    "Offline map deleted.",
                    "Ο offline χάρτης διαγράφηκε."
                )
            }

            override fun onError(error: String) {
                offlineMapStatus = tr(
                    "Could not delete offline map: $error",
                    "Δεν ήταν δυνατή η διαγραφή του offline χάρτη: $error"
                )
            }
        })
    }

    fun confirmOfflineRegionRemoval() {
        val region = offlineRegionPendingRemoval ?: return
        if (offlinePendingRemovalIsCancellation) {
            region.setDownloadState(OfflineRegion.STATE_INACTIVE)
            offlineMapStatus = tr(
                "Download cancelled. Removing incomplete map…",
                "Η λήψη ακυρώθηκε. Διαγράφεται ο ημιτελής χάρτης…"
            )
        }
        deleteOfflineRegion(region)
        offlineRegionPendingRemoval = null
        offlinePendingRemovalIsCancellation = false
    }

    LaunchedEffect(Unit) {
        refreshOfflineRegions()
    }

    // Refresh cached nearby results once per session when they are at least 24 hours old.
    // Wait for a GPS fix so the refresh uses the user's actual location.
    LaunchedEffect(hasPermission, latestLocation, nearbySavedAtMillis, isOnline) {
        val savedAt = nearbySavedAtMillis ?: return@LaunchedEffect

        if (!hasPermission || latestLocation == null ||
            automaticRefreshAttempted || !isOnline
        ) {
            return@LaunchedEffect
        }

        val cacheAgeMillis = System.currentTimeMillis() - savedAt
        val refreshThresholdMillis = 24L * 60L * 60L * 1000L

        if (cacheAgeMillis >= refreshThresholdMillis) {
            automaticRefreshAttempted = true
            searchNearby(useLatestLocation = true)
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize()
        )

        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(12.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            shadowElevation = 5.dp
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "WALK THE CITY",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    tr("Discover your city", "Ανακάλυψε την πόλη σου"),
                    style = MaterialTheme.typography.bodyMedium
                )

                Box {
                    OutlinedButton(
                        onClick = { cityMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            tr(
                                "City: ${city.name}, ${city.country}",
                                "Πόλη: ${city.localizedName}, ${if (city.countryCode == "GR") "Ελλάδα" else city.country}"
                            )
                        )
                    }

                    DropdownMenu(
                        expanded = cityMenuExpanded,
                        onDismissRequest = { cityMenuExpanded = false }
                    ) {
                        CityCatalog.ALL.forEach { availableCity ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "${availableCity.localizedName} • ${availableCity.country}"
                                    )
                                },
                                onClick = {
                                    cityMenuExpanded = false
                                    if (availableCity.id != city.id) {
                                        onCitySelected(availableCity)
                                    }
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            language = "el"
                            languagePreferences.edit().putString("language", "el").apply()
                        }
                    ) {
                        Text(
                            "ΕΛ",
                            fontWeight = if (language == "el") androidx.compose.ui.text.font.FontWeight.Bold
                                else androidx.compose.ui.text.font.FontWeight.Normal
                        )
                    }
                    Text(" / ")
                    TextButton(
                        onClick = {
                            language = "en"
                            languagePreferences.edit().putString("language", "en").apply()
                        }
                    ) {
                        Text(
                            "EN",
                            fontWeight = if (language == "en") androidx.compose.ui.text.font.FontWeight.Bold
                                else androidx.compose.ui.text.font.FontWeight.Normal
                        )
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PlaceCategory.entries.forEach { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = {
                                selectedCategory = category
                                places = emptyList()
                                searchError = null
                            },
                            label = { Text(when (category) {
                                PlaceCategory.FOOD -> tr("Food & cafés", "Φαγητό & καφέ")
                                PlaceCategory.ATTRACTIONS -> tr("Attractions", "Αξιοθέατα")
                                PlaceCategory.HISTORIC -> tr("Historic", "Ιστορικά σημεία")
                                PlaceCategory.TRANSPORT -> tr("Transport", "Μεταφορές")
                                PlaceCategory.SHOPPING -> tr("Shopping", "Αγορές")
                            }) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = accessibleOnly,
                        onClick = { accessibleOnly = !accessibleOnly },
                        label = {
                            Text(tr("Wheelchair accessible", "Προσβάσιμα με αμαξίδιο"))
                        }
                    )
                    FilterChip(
                        selected = openNowOnly,
                        onClick = { openNowOnly = !openNowOnly },
                        label = {
                            Text(tr("Open now", "Ανοιχτά τώρα"))
                        }
                    )
                }

                if (accessibleOnly) {
                    Text(
                        tr(
                            "Showing only places explicitly tagged as wheelchair accessible in OpenStreetMap. Untagged places are excluded; actual accessibility may differ.",
                            "Εμφανίζονται μόνο σημεία που έχουν χαρακτηριστεί ρητά ως προσβάσιμα με αμαξίδιο στο OpenStreetMap. Τα σημεία χωρίς σχετική πληροφορία αποκλείονται· η πραγματική προσβασιμότητα μπορεί να διαφέρει."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    tr("Search distance", "Ακτίνα αναζήτησης"),
                    style = MaterialTheme.typography.labelMedium
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(500, 1500, 3000).forEach { radius ->
                        FilterChip(
                            selected = selectedRadiusMeters == radius,
                            onClick = {
                                selectedRadiusMeters = radius
                                places = emptyList()
                                searchError = null
                            },
                            label = {
                                Text(
                                    when (radius) {
                                        500 -> "500 m"
                                        1500 -> "1.5 km"
                                        else -> "3 km"
                                    }
                                )
                            }
                        )
                    }
                }

                Button(
                    onClick = { searchNearby() },
                    enabled = !isSearching,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (isSearching) tr("Searching nearby…", "Αναζήτηση κοντινών σημείων…")
                        else tr("Search this map area", "Αναζήτηση σε αυτή την περιοχή")
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            shadowElevation = 5.dp
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    tr("${city.name}, ${city.country}", "${city.localizedName}, ${if (city.countryCode == "GR") "Ελλάδα" else city.country}"),
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    tr("OpenStreetMap • Pedestrian city discovery", "OpenStreetMap • Ανακάλυψη της πόλης με τα πόδια"),
                    style = MaterialTheme.typography.bodySmall
                )

                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall
                )

                Text(
                    if (isOnline) {
                        tr("● Internet connection available", "● Διαθέσιμη σύνδεση στο διαδίκτυο")
                    } else {
                        tr(
                            "● Offline mode • cached places remain available",
                            "● Λειτουργία εκτός σύνδεσης • διαθέσιμα τα αποθηκευμένα σημεία"
                        )
                    },
                    color = if (isOnline) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    style = MaterialTheme.typography.bodySmall
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (hasPermission) {
                                latestLocation?.let {
                                    map?.animateCamera(
                                        CameraUpdateFactory.newLatLngZoom(
                                            LatLng(it.latitude, it.longitude),
                                            16.0
                                        )
                                    )
                                } ?: run {
                                    status = tr("Waiting for a GPS fix…", "Αναμονή για σήμα GPS…")
                                }
                            } else {
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("Recenter on me", "Εντόπισέ με"))
                    }

                    OutlinedButton(
                        onClick = {
                            showingSaved = !showingSaved
                            searchError = null
                        }
                    ) {
                        Text("Saved (${savedPlaces.size})")
                    }
                }

                OutlinedButton(
                    onClick = {
                        showOfflineMapsDialog = true
                        refreshOfflineRegions()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        tr(
                            "Offline maps (${offlineRegions.size})",
                            "Offline χάρτες (${offlineRegions.size})"
                        )
                    )
                }

                if (showOfflineMapsDialog) {
                    AlertDialog(
                        onDismissRequest = { showOfflineMapsDialog = false },
                        title = {
                            Text(tr("Offline maps", "Offline χάρτες"))
                        },
                        text = {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    tr(
                                        "Download the ${city.name} map for use without internet. The download covers the city area at zoom levels ${city.minimumZoom.toInt()}–${city.maximumZoom.toInt()}. Wi-Fi is recommended; storage use varies.",
                                        "Κατέβασε τον χάρτη ${city.localizedName} για χρήση χωρίς internet. Καλύπτει την περιοχή της πόλης σε επίπεδα zoom ${city.minimumZoom.toInt()}–${city.maximumZoom.toInt()}. Συνιστάται Wi-Fi· ο απαιτούμενος χώρος αποθήκευσης διαφέρει."
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )

                                Divider()

                                Text(
                                    tr(
                                        "Offline pedestrian routing",
                                        "Offline πεζή πλοήγηση"
                                    ),
                                    style = MaterialTheme.typography.titleSmall
                                )

                                Text(
                                    if (offlineGraphAvailable) {
                                        tr(
                                            "${city.name} pedestrian network is saved on this device. Routes can be calculated without internet.",
                                            "Το πεζοπορικό δίκτυο ${city.localizedName} είναι αποθηκευμένο στη συσκευή. Οι διαδρομές υπολογίζονται χωρίς internet."
                                        )
                                    } else {
                                        tr(
                                            "Download the pedestrian network separately from map tiles. It is required for offline route calculation.",
                                            "Κατέβασε το πεζοπορικό δίκτυο ξεχωριστά από τα πλακίδια χάρτη. Είναι απαραίτητο για offline υπολογισμό διαδρομών."
                                        )
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )

                                if (offlineGraphDownloading) {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                if (offlineGraphStatus.isNotBlank()) {
                                    Text(
                                        offlineGraphStatus,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }

                                Button(
                                    onClick = {
                                        if (isOnline && !offlineGraphDownloading) {
                                            offlineGraphDownloading = true
                                            offlineGraphStatus = tr(
                                                "Downloading ${city.name} pedestrian network…",
                                                "Λήψη πεζοπορικού δικτύου ${city.localizedName}…"
                                            )
                                            scope.launch {
                                                try {
                                                    val count = offlineGraphRepository.downloadGraph()
                                                    offlineGraphAvailable =
                                                        offlineGraphRepository.isGraphAvailable()
                                                    offlineGraphStatus = tr(
                                                        "Offline pedestrian network saved: $count map nodes.",
                                                        "Το offline πεζοπορικό δίκτυο αποθηκεύτηκε: $count κόμβοι χάρτη."
                                                    )
                                                } catch (error: Exception) {
                                                    offlineGraphStatus = error.message
                                                        ?: tr(
                                                            "Could not download pedestrian network.",
                                                            "Δεν ήταν δυνατή η λήψη του πεζοπορικού δικτύου."
                                                        )
                                                } finally {
                                                    offlineGraphDownloading = false
                                                }
                                            }
                                        }
                                    },
                                    enabled = isOnline && !offlineGraphDownloading,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (offlineGraphAvailable) {
                                            tr("Update pedestrian network", "Ενημέρωση πεζοπορικού δικτύου")
                                        } else {
                                            tr("Download pedestrian network", "Λήψη πεζοπορικού δικτύου")
                                        }
                                    )
                                }

                                if (offlineMapDownloading) {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                if (offlineMapStatus.isNotBlank()) {
                                    Text(
                                        offlineMapStatus,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }

                                if (offlineRegions.isEmpty()) {
                                    Text(
                                        tr("No downloaded maps yet.", "Δεν υπάρχουν ακόμη κατεβασμένοι χάρτες."),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }

                                offlineRegions.forEach { region ->
                                    val counts = offlineRegionProgress[region.id]
                                    val completed = counts?.first ?: 0L
                                    val required = counts?.second ?: 0L
                                    val percent = if (required > 0L) {
                                        (completed * 100L / required).coerceIn(0L, 100L)
                                    } else {
                                        0L
                                    }
                                    val isActive = offlineActiveRegionId == region.id &&
                                        offlineMapDownloading

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            tr("${city.name} map • ${region.id}", "Χάρτης ${city.localizedName} • ${region.id}"),
                                            style = MaterialTheme.typography.bodyMedium
                                        )

                                        Text(
                                            if (required > 0L) {
                                                tr(
                                                    "$completed / $required resources • $percent%",
                                                    "$completed / $required πόροι • $percent%"
                                                )
                                            } else {
                                                tr(
                                                    "$completed cached resources • total not yet available",
                                                    "$completed αποθηκευμένοι πόροι • το σύνολο δεν είναι ακόμη διαθέσιμο"
                                                )
                                            },
                                            style = MaterialTheme.typography.bodySmall
                                        )

                                        if (isActive) {
                                            LinearProgressIndicator(
                                                progress = {
                                                    if (required > 0L) {
                                                        (completed.toFloat() / required.toFloat())
                                                            .coerceIn(0f, 1f)
                                                    } else {
                                                        0f
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            if (isActive) {
                                                TextButton(
                                                    onClick = {
                                                        offlinePendingRemovalIsCancellation = true
                                                        offlineRegionPendingRemoval = region
                                                    }
                                                ) {
                                                    Text(tr("Cancel download", "Ακύρωση λήψης"))
                                                }
                                            }

                                            TextButton(
                                                onClick = {
                                                    offlinePendingRemovalIsCancellation = false
                                                    offlineRegionPendingRemoval = region
                                                }
                                            ) {
                                                Text(tr("Delete", "Διαγραφή"))
                                            }
                                        }
                                    }
                                }

                                Button(
                                    onClick = { downloadCityOfflineMap() },
                                    enabled = isOnline && !offlineMapDownloading &&
                                        offlineRegions.none {
                                            String(it.metadata, Charsets.UTF_8) == city.offlinePackageId
                                        },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        tr("Download ${city.name} map", "Λήψη χάρτη ${city.localizedName}")
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = { showOfflineMapsDialog = false }
                            ) {
                                Text(tr("Close", "Κλείσιμο"))
                            }
                        }
                    )
                }

                if (offlineRegionPendingRemoval != null) {
                    AlertDialog(
                        onDismissRequest = {
                            offlineRegionPendingRemoval = null
                            offlinePendingRemovalIsCancellation = false
                        },
                        title = {
                            Text(
                                if (offlinePendingRemovalIsCancellation) {
                                    tr("Cancel map download?", "Ακύρωση λήψης χάρτη;")
                                } else {
                                    tr("Delete offline map?", "Διαγραφή offline χάρτη;")
                                }
                            )
                        },
                        text = {
                            Text(
                                if (offlinePendingRemovalIsCancellation) {
                                    tr(
                                        "The unfinished download will be stopped and its partial offline map will be deleted.",
                                        "Η ημιτελής λήψη θα σταματήσει και ο μερικώς αποθηκευμένος χάρτης θα διαγραφεί."
                                    )
                                } else {
                                    tr(
                                        "This map will be permanently removed from this device. You can download it again later.",
                                        "Ο χάρτης θα αφαιρεθεί οριστικά από αυτή τη συσκευή. Μπορείς να τον κατεβάσεις ξανά αργότερα."
                                    )
                                }
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { confirmOfflineRegionRemoval() }) {
                                Text(
                                    if (offlinePendingRemovalIsCancellation) {
                                        tr("Cancel download", "Ακύρωση λήψης")
                                    } else {
                                        tr("Delete map", "Διαγραφή χάρτη")
                                    }
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    offlineRegionPendingRemoval = null
                                    offlinePendingRemovalIsCancellation = false
                                }
                            ) {
                                Text(tr("Keep map", "Διατήρηση χάρτη"))
                            }
                        }
                    )
                }

                if (searchError != null) {
                    Text(
                        searchError!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )

                    if (!isSearching && isOnline) {
                        TextButton(
                            onClick = { searchNearby() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(tr("Retry search", "Επανάληψη αναζήτησης"))
                        }
                    }
                }

                selectedPlace?.let { place ->
                    HorizontalDivider()

                    if (!place.imageUrl.isNullOrBlank()) {
                        coil.compose.AsyncImage(
                            model = place.imageUrl,
                            contentDescription = place.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                        )
                        Text(
                            tr(
                                "Photo: ${place.imageAttribution} • ${place.imageLicense}",
                                "Φωτογραφία: ${place.imageAttribution} • ${place.imageLicense}"
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    Text(
                        place.name,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        place.category,
                        style = MaterialTheme.typography.bodySmall
                    )
                    place.address?.let { address ->
                        Text(
                            address,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    place.description?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                    place.brand?.let {
                        Text(tr("Brand / operator: $it", "Επωνυμία / διαχειριστής: $it"), style = MaterialTheme.typography.bodySmall)
                    }
                    place.openingHours?.let {
                        Text(tr("Opening hours: $it", "Ωράριο: $it"), style = MaterialTheme.typography.bodySmall)
                    }
                    val detailOpeningStatus = PlaceOpeningHours.status(place.openingHours)
                    Text(
                        when (detailOpeningStatus) {
                            OpeningStatus.OPEN -> tr("Open now", "Ανοιχτά τώρα")
                            OpeningStatus.CLOSED -> tr("Closed now", "Κλειστά τώρα")
                            OpeningStatus.UNKNOWN -> tr("Opening status unknown", "Άγνωστο αν είναι ανοιχτά")
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    place.phone?.let {
                        Text(tr("Phone: $it", "Τηλέφωνο: $it"), style = MaterialTheme.typography.bodySmall)
                    }
                    place.website?.let {
                        Text(tr("Website: $it", "Ιστοσελίδα: $it"), style = MaterialTheme.typography.bodySmall)
                    }
                    place.email?.let {
                        Text(tr("Email: $it", "Email: $it"), style = MaterialTheme.typography.bodySmall)
                    }
                    place.cuisine?.let {
                        Text(tr("Cuisine: $it", "Κουζίνα: $it"), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        tr("Wheelchair access: ${place.wheelchairAccess}", "Πρόσβαση με αμαξίδιο: ${place.wheelchairAccess}"),
                        style = MaterialTheme.typography.bodySmall
                    )

                    val detailDistance = distanceMeters(
                        distanceOrigin.first,
                        distanceOrigin.second,
                        place.latitude,
                        place.longitude
                    )
                    Text(
                        tr(
                            "Distance: ${formatDistance(detailDistance)}",
                            "Απόσταση: ${formatDistance(detailDistance)}"
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Coordinates: %.5f, %.5f".format(
                            place.latitude,
                            place.longitude
                        ),
                        style = MaterialTheme.typography.labelSmall
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val shareText = buildString {
                                    append(place.name)
                                    append("\n")
                                    append("https://www.openstreetmap.org/?mlat=${place.latitude}&mlon=${place.longitude}#map=17/${place.latitude}/${place.longitude}")
                                }
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(
                                    Intent.createChooser(sendIntent, tr("Share place", "Κοινοποίηση σημείου"))
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(tr("Share", "Κοινοποίηση"))
                        }

                        if (!place.phone.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val dialIntent = Intent(
                                        Intent.ACTION_DIAL,
                                        Uri.parse("tel:${Uri.encode(place.phone)}")
                                    )
                                    context.startActivity(dialIntent)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(tr("Call", "Κλήση"))
                            }
                        }

                        if (!place.website.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val rawWebsite = place.website.trim()
                                    val url = if (
                                        rawWebsite.startsWith("https://", true) ||
                                        rawWebsite.startsWith("http://", true)
                                    ) rawWebsite else "https://$rawWebsite"

                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(tr("Website", "Ιστοσελίδα"))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { toggleSaved(place) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (savedPlaces.any { it.id == place.id }) {
                                    tr("Remove saved", "Αφαίρεση αποθηκευμένου")
                                } else {
                                    tr("Save place", "Αποθήκευση σημείου")
                                }
                            )
                        }

                        Button(
                            onClick = { requestWalkingRoute(place) },
                            enabled = routingPlaceId == null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (routingPlaceId == place.id) tr("Routing…", "Υπολογισμός διαδρομής…")
                                else tr("Walk here", "Περπάτησε έως εδώ")
                            )
                        }
                    }

                    TextButton(
                        onClick = { selectedPlace = null }
                    ) {
                        Text(tr("Close details", "Κλείσιμο λεπτομερειών"))
                    }
                }

                activeRoute?.let { route ->
                    Text(
                        tr("Walking route • ${"%.2f".format(route.distanceKm)} km • ${route.durationMinutes} min", "Πεζή διαδρομή • ${"%.2f".format(route.distanceKm)} χλμ. • ${route.durationMinutes} λεπτά"),
                        style = MaterialTheme.typography.titleSmall
                    )

                    if (navigationActive) {
                        Text(
                            tr("Remaining: ${remainingDistanceMeters.toInt()} m", "Απομένουν: ${remainingDistanceMeters.toInt()} μ."),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            navigationStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (navigationStatus.startsWith("You may be off")) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                        OutlinedButton(
                            onClick = {
                                navigationActive = false
                                navigationStatus = tr("Navigation ended", "Η πλοήγηση τερματίστηκε")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(tr("End navigation", "Τερματισμός πλοήγησης"))
                        }
                    } else {
                        Button(
                            onClick = {
                                if (latestLocation == null) {
                                    searchError = tr("Waiting for a GPS fix before starting navigation.", "Αναμονή για σήμα GPS πριν από την έναρξη πλοήγησης.")
                                } else {
                                    routeProgressIndex = 0
                            offRouteFixCount = 0
                            navigationActive = true
                                    navigationStatus = tr("Following walking route", "Ακολουθείς την πεζή διαδρομή")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(tr("Start walking", "Έναρξη πεζής πλοήγησης"))
                        }
                    }

                    TextButton(
                        onClick = {
                            navigationActive = false
                            routeLine?.let { map?.removePolyline(it) }
                            routeLine = null
                            activeRoute = null
                            selectedDestination = null
                            navigationStatus = "Route cleared"
                        }
                    ) {
                        Text(tr("Clear route", "Καθαρισμός διαδρομής"))
                    }
                    route.instructions.take(5).forEachIndexed { index, instruction ->
                        Text(
                            "${index + 1}. $instruction",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (displayedPlaces.isNotEmpty()) {
                    OutlinedTextField(
                        value = placeSearchQuery,
                        onValueChange = { placeSearchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(tr("Search places, services, cuisine or contact details", "Αναζήτηση σημείων, υπηρεσιών, κουζίνας ή στοιχείων επικοινωνίας")) },
                        trailingIcon = {
                            if (placeSearchQuery.isNotEmpty()) {
                                TextButton(onClick = { placeSearchQuery = "" }) {
                                    Text(tr("Clear", "Καθαρισμός"))
                                }
                            }
                        }
                    )
                }

                if (displayedPlaces.isNotEmpty()) {
                    Text(
                        if (showingSaved) tr("${filteredPlaces.size} saved places", "${filteredPlaces.size} αποθηκευμένα σημεία")
                        else tr("${filteredPlaces.size} nearby places", "${filteredPlaces.size} κοντινά σημεία"),
                        style = MaterialTheme.typography.titleSmall
                    )

                    LazyColumn(
                        modifier = Modifier.heightIn(max = 190.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredPlaces, key = { it.id }) { place ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        selectedPlace = place
                                        map?.animateCamera(
                                            CameraUpdateFactory.newLatLngZoom(
                                                LatLng(place.latitude, place.longitude),
                                                17.0
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            place.name,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        if (place.address != null) {
                                            Text(
                                                place.address,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        val metersAway = distanceMeters(
                                            distanceOrigin.first,
                                            distanceOrigin.second,
                                            place.latitude,
                                            place.longitude
                                        )
                                        Text(
                                            tr(
                                                "${formatDistance(metersAway)} away",
                                                "Απόσταση ${formatDistance(metersAway)}"
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        val openingStatus = PlaceOpeningHours.status(place.openingHours)
                                        Text(
                                            when (openingStatus) {
                                                OpeningStatus.OPEN -> tr("Open now", "Ανοιχτά τώρα")
                                                OpeningStatus.CLOSED -> tr("Closed", "Κλειστά")
                                                OpeningStatus.UNKNOWN -> tr("Hours unknown", "Άγνωστο ωράριο")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when (openingStatus) {
                                                OpeningStatus.OPEN -> MaterialTheme.colorScheme.primary
                                                OpeningStatus.CLOSED -> MaterialTheme.colorScheme.error
                                                OpeningStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }

                                TextButton(
                                    onClick = { toggleSaved(place) }
                                ) {
                                    Text(
                                        if (savedPlaces.any { it.id == place.id }) tr("Saved", "Αποθηκευμένα")
                                        else tr("Save", "Αποθήκευση")
                                    )
                                }

                                TextButton(
                                    onClick = { requestWalkingRoute(place) },
                                    enabled = routingPlaceId == null
                                ) {
                                    Text(
                                        if (routingPlaceId == place.id) tr("Routing…", "Υπολογισμός διαδρομής…")
                                        else "Walk"
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    "© OpenStreetMap contributors",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

package com.beenthere.android.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExpandedDockedSearchBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beenthere.android.R
import com.beenthere.android.data.Place
import com.beenthere.android.ui.PlaceViewModel
import com.beenthere.android.ui.models.CountryBoundary
import com.beenthere.android.ui.models.PolygonData
import com.beenthere.android.utils.LocationUtils
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.util.Calendar
import java.util.Collections
import java.util.IdentityHashMap

private data class AddPlaceDialogData(
    val point: GeoPoint,
    val cityName: String?,
    val countryBoundary: CountryBoundary?,
)

@Composable
fun MapScreen(viewModel: PlaceViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val reverseGeocodeFailedMessage by rememberUpdatedState(stringResource(R.string.reverse_geocode_failed))
    val places by viewModel.allPlaces.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val countryBoundaries by viewModel.countryBoundaries.collectAsStateWithLifecycle()
    val isReverseGeocoding by viewModel.isReverseGeocoding.collectAsStateWithLifecycle()

    var showAddDialog by remember { mutableStateOf(value = false) }
    var addDialogData by remember { mutableStateOf<AddPlaceDialogData?>(null) }
    var showDeleteDialog by remember { mutableStateOf(value = false) }
    var placeToDelete by remember { mutableStateOf<Place?>(null) }

    val searchBarState = rememberSearchBarState()
    val textFieldState = rememberTextFieldState()
    var mapViewRef by remember { mutableStateOf<MapView?>(null) }

    val scope = rememberCoroutineScope()

    val visitedCountries = remember(places) {
        places.asSequence()
            .map { place -> LocationUtils.countryNameToCode(place.countryName) ?: place.countryName }
            .toSet()
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { query ->
            val center = mapViewRef?.mapCenter
            viewModel.performSearch(query, center?.latitude, center?.longitude)
        }
    }

    // Properly wire osmdroid MapView lifecycle and preserve camera state across tab switches
    DisposableEffect(lifecycleOwner, mapViewRef) {
        val mapView = mapViewRef
        if (mapView == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> mapView.onResume()
                    Lifecycle.Event.ON_PAUSE -> {
                        saveCameraState(mapView, viewModel)
                        mapView.onPause()
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                mapView.onResume()
            }
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                saveCameraState(mapView, viewModel)
                mapView.onPause()
            }
        }
    }

    val collapseSearchBar: () -> Unit = {
        if (searchBarState.currentValue == SearchBarValue.Expanded) {
            scope.launch { searchBarState.animateToCollapsed() }
        }
    }

    // Rebuild map overlays only when actual place/boundary data changes (not on search keystrokes)
    LaunchedEffect(mapViewRef, places, visitedCountries, countryBoundaries) {
        val mapView = mapViewRef ?: return@LaunchedEffect
        updateMap(
            mapView = mapView,
            places = places,
            visitedCountries = visitedCountries,
            onMapClick = collapseSearchBar,
            onDeletePlace = { place ->
                placeToDelete = place
                showDeleteDialog = true
            },
            countryBoundaries = countryBoundaries,
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                // Configure osmdroid before instantiating MapView so tile cache & User-Agent apply immediately
                Configuration.getInstance().apply {
                    load(ctx, ctx.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
                    userAgentValue = ctx.packageName
                    osmdroidTileCache = File(ctx.cacheDir, "osmdroid")
                }

                MapView(ctx).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    controller.setZoom(viewModel.mapZoom)
                    controller.setCenter(viewModel.mapCenter)

                    addEventsOverlay(
                        mapView = this,
                        onMapClick = collapseSearchBar,
                        onMapLongClick = { point ->
                            collapseSearchBar()
                            scope.launch {
                                val result = viewModel.reverseGeocode(point.latitude, point.longitude)
                                val cityName = result?.reverseGeocodedCityName

                                // Read live boundaries from ViewModel to avoid stale factory closure captures
                                val latestBoundaries = viewModel.countryBoundaries.value
                                val matchingCountry = LocationUtils.getCountryAt(point, latestBoundaries)
                                val finalCountryBoundary = matchingCountry ?: result?.properties?.country?.let {
                                    CountryBoundary(it, result.properties.countrycode, emptyList(), null)
                                }

                                if ((!cityName.isNullOrBlank()) && (finalCountryBoundary != null)) {
                                    addDialogData = AddPlaceDialogData(point, cityName, finalCountryBoundary)
                                    showAddDialog = true
                                } else {
                                    viewModel.notifyMessage(reverseGeocodeFailedMessage)
                                }
                            }
                        },
                    )
                    mapViewRef = this
                }
            },
            onRelease = { view ->
                saveCameraState(view, viewModel)
                view.onPause()
                view.onDetach()
                if (mapViewRef === view) {
                    mapViewRef = null
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        val inputField: @Composable () -> Unit = {
            SearchBarDefaults.InputField(
                textFieldState = textFieldState,
                searchBarState = searchBarState,
                onSearch = { scope.launch { searchBarState.animateToCollapsed() } },
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchBarState.currentValue == SearchBarValue.Expanded || textFieldState.text.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                if (textFieldState.text.isNotEmpty()) {
                                    textFieldState.clearText()
                                    viewModel.clearSearch()
                                } else {
                                    scope.launch { searchBarState.animateToCollapsed() }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.clear_search),
                            )
                        }
                    }
                },
            )
        }

        SearchBar(
            state = searchBarState,
            inputField = inputField,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(
                    WindowInsets.statusBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .padding(top = 8.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
        )

        ExpandedDockedSearchBar(
            state = searchBarState,
            inputField = inputField,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                items(
                    items = searchResults,
                    key = { "${it.displayPlaceName}-${it.geometry.longitude}-${it.geometry.latitude}" },
                ) { feature ->
                    ListItem(
                        onClick = {
                            val point = GeoPoint(feature.geometry.latitude, feature.geometry.longitude)
                            mapViewRef?.controller?.animateTo(point, 12.0, 1000L)

                            val matchingCountry = LocationUtils.getCountryAt(point, countryBoundaries)
                            val finalCountryBoundary = matchingCountry ?: feature.properties.country?.let {
                                CountryBoundary(it, feature.properties.countrycode, emptyList(), null)
                            }

                            addDialogData = AddPlaceDialogData(point, feature.displayPlaceName, finalCountryBoundary)
                            showAddDialog = true

                            scope.launch { searchBarState.animateToCollapsed() }
                            textFieldState.clearText()
                            viewModel.clearSearch()
                        },
                    ) {
                        Text(feature.toString())
                    }
                }
            }
        }

        if (isReverseGeocoding) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp),
                shape = MaterialTheme.shapes.extraLarge,
                tonalElevation = 6.dp,
                shadowElevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.loading_location),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        if (showAddDialog) {
            val dialogData = addDialogData
            if (dialogData != null) {
                AddPlaceDialog(
                    cityName = dialogData.cityName,
                    countryName = dialogData.countryBoundary?.name,
                    countryCode = dialogData.countryBoundary?.countryCode,
                    onDismiss = { showAddDialog = false },
                    onConfirm = { year ->
                        val finalCountryCode = dialogData.countryBoundary?.countryCode
                            ?: LocationUtils.countryNameToCode(dialogData.countryBoundary?.name)
                            ?: "Unknown"
                        viewModel.insert(
                            Place(
                                cityName = dialogData.cityName?.takeIf { it.isNotBlank() } ?: "Unknown",
                                countryName = finalCountryCode,
                                year = year,
                                latitude = dialogData.point.latitude,
                                longitude = dialogData.point.longitude,
                            ),
                        )
                        showAddDialog = false
                    },
                )
            }
        }

        if (showDeleteDialog) {
            val targetPlace = placeToDelete
            if (targetPlace != null) {
                AlertDialog(
                    onDismissRequest = { showDeleteDialog = false },
                    title = { Text(stringResource(R.string.delete_place_title)) },
                    text = { Text(stringResource(R.string.delete_place_message, targetPlace.cityName)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.delete(targetPlace)
                                showDeleteDialog = false
                            },
                        ) {
                            Text(stringResource(R.string.delete))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteDialog = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                    },
                )
            }
        }
    }
}

private fun saveCameraState(mapView: MapView, viewModel: PlaceViewModel) {
    val center = mapView.mapCenter
    viewModel.mapCenter = GeoPoint(center.latitude, center.longitude)
    viewModel.mapZoom = mapView.zoomLevelDouble
}

@Composable
private fun AddPlaceDialog(
    cityName: String?,
    countryName: String?,
    countryCode: String?,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val currentYear = remember { Calendar.getInstance()[Calendar.YEAR] }
    var yearText by remember { mutableStateOf(currentYear.toString()) }

    val yearInt = yearText.toIntOrNull()
    val isYearValid = (yearInt != null) && (yearInt in 1900..currentYear)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.add_place_title)) },
        text = {
            Column {
                val flag = (countryCode ?: countryName)?.let { LocationUtils.getFlagEmoji(it) }.orEmpty()
                val normalizedCountry = countryName?.let { LocationUtils.normalizeCountryName(it) }
                val locationText = when {
                    !cityName.isNullOrBlank() && !normalizedCountry.isNullOrBlank() ->
                        "$cityName, $normalizedCountry $flag".trim()
                    !cityName.isNullOrBlank() -> cityName
                    !normalizedCountry.isNullOrBlank() ->
                        stringResource(R.string.selected_location_in, "$normalizedCountry $flag".trim())
                    else -> stringResource(R.string.selected_location)
                }
                Text(
                    text = locationText,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                OutlinedTextField(
                    value = yearText,
                    onValueChange = { input ->
                        if (input.length <= 4 && input.all { it.isDigit() }) {
                            yearText = input
                        }
                    },
                    label = { Text(stringResource(R.string.year_label)) },
                    isError = yearText.isNotEmpty() && !isYearValid,
                    supportingText = {
                        if (yearText.isNotEmpty() && !isYearValid) {
                            Text(
                                text = stringResource(R.string.year_error, currentYear),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { yearInt?.let { onConfirm(it) } },
                enabled = isYearValid,
            ) {
                Text(stringResource(R.string.add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private fun addEventsOverlay(
    mapView: MapView,
    onMapClick: () -> Unit,
    onMapLongClick: (GeoPoint) -> Unit,
) {
    val receiver = object : MapEventsReceiver {
        override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
            onMapClick()
            return false
        }

        override fun longPressHelper(p: GeoPoint?): Boolean {
            p?.let { onMapLongClick(it) }
            return true
        }
    }
    mapView.overlays.add(MapEventsOverlay(receiver))
}

private fun updateMap(
    mapView: MapView,
    places: List<Place>,
    visitedCountries: Set<String>,
    onMapClick: () -> Unit,
    onDeletePlace: (Place) -> Unit,
    countryBoundaries: Map<String, CountryBoundary>?,
) {
    val eventsOverlay = mapView.overlays.find { it is MapEventsOverlay }
    mapView.overlays.clear()

    // Add polygons first, then events overlay, then markers on top (O(N) appends, no list shifting)
    drawCountryBoundaries(mapView, visitedCountries, countryBoundaries)
    eventsOverlay?.let { mapView.overlays.add(it) }

    val pinDrawable = ContextCompat.getDrawable(mapView.context, R.drawable.ic_pin_marker)

    places.forEach { place ->
        val marker = Marker(mapView).apply {
            position = GeoPoint(place.latitude, place.longitude)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = pinDrawable
            title = "${place.cityName}, ${LocationUtils.normalizeCountryName(place.countryName)} (${place.year})"
            setOnMarkerClickListener { _, _ ->
                onMapClick()
                onDeletePlace(place)
                true
            }
        }
        mapView.overlays.add(marker)
    }
    mapView.invalidate()
}

private fun drawCountryBoundaries(
    mapView: MapView,
    visitedCountries: Set<String>,
    countryBoundaries: Map<String, CountryBoundary>?,
) {
    if (visitedCountries.isEmpty() || countryBoundaries == null) return

    val seen = Collections.newSetFromMap(IdentityHashMap<CountryBoundary, Boolean>())

    visitedCountries.forEach { countryNameOrCode ->
        val boundary = countryBoundaries[countryNameOrCode]
            ?: LocationUtils.countryNameToCode(countryNameOrCode)?.let { countryBoundaries[it] }

        if (boundary != null && seen.add(boundary)) {
            boundary.polygons.forEach { polyData ->
                addPolygon(mapView, polyData)
            }
        }
    }
}

private fun addPolygon(mapView: MapView, polyData: PolygonData) {
    val polygon = Polygon(mapView).apply {
        points = polyData.exterior
        if (polyData.holes.isNotEmpty()) {
            holes = polyData.holes
        }
        fillPaint.color = 0x3300FF00
        outlinePaint.color = 0xFF006600.toInt()
        outlinePaint.strokeWidth = 2f
    }
    mapView.overlays.add(polygon)
}

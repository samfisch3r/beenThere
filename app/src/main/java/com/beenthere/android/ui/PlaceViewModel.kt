package com.beenthere.android.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.beenthere.android.R
import com.beenthere.android.data.AppDatabase
import com.beenthere.android.data.Place
import com.beenthere.android.data.PlaceBackupCodec
import com.beenthere.android.data.PlaceRepository
import com.beenthere.android.ui.models.CountryBoundary
import com.beenthere.android.ui.models.PhotonFeature
import com.beenthere.android.ui.models.PhotonResponse
import com.beenthere.android.utils.LocationUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.osmdroid.util.GeoPoint
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

class PlaceViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: PlaceRepository

    val allPlaces: StateFlow<List<Place>>

    private val _searchResults = MutableStateFlow<List<PhotonFeature>>(emptyList())
    val searchResults: StateFlow<List<PhotonFeature>> = _searchResults.asStateFlow()

    private val _countryBoundaries = MutableStateFlow<Map<String, CountryBoundary>?>(null)
    val countryBoundaries: StateFlow<Map<String, CountryBoundary>?> = _countryBoundaries.asStateFlow()

    private val _isReverseGeocoding = MutableStateFlow(false)
    val isReverseGeocoding: StateFlow<Boolean> = _isReverseGeocoding.asStateFlow()

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    // Preserved across tab switches and configuration changes
    var mapCenter: GeoPoint = GeoPoint(48.8583, 2.2945)
    var mapZoom: Double = 5.0

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }
    private var searchJob: Job? = null

    init {
        val placeDao = AppDatabase.getDatabase(application).placeDao()
        repository = PlaceRepository(placeDao)
        allPlaces = repository.allPlaces
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList(),
            )

        loadInitialData()
    }

    private fun loadInitialData() {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            // Stage 1: Fast metadata loading from small file
            val metadata = LocationUtils.loadCountryMetadata(context)
            _countryBoundaries.value = metadata

            // Stage 2: Streaming polygon loading from big file in background
            val boundaries = LocationUtils.loadCountryBoundaries(context, metadata)
            _countryBoundaries.value = boundaries
        }
    }

    fun performSearch(query: String, lat: Double? = null, lon: Double? = null) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.length < 3) {
            searchJob?.cancel()
            _searchResults.value = emptyList()
            return
        }

        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(500.milliseconds)
            val results = withContext(Dispatchers.IO) {
                try {
                    val urlBuilder = PHOTON_SEARCH_URL.toHttpUrl().newBuilder()
                        .addQueryParameter("q", trimmedQuery)
                        .addQueryParameter("limit", "30")
                        .addQueryParameter("osm_tag", "place")
                        .addQueryParameter("osm_tag", "boundary:administrative")

                    preferredPhotonLanguage()?.let { urlBuilder.addQueryParameter("lang", it) }

                    if (lat != null && lon != null) {
                        urlBuilder.addQueryParameter("lat", lat.toString())
                        urlBuilder.addQueryParameter("lon", lon.toString())
                    }

                    val request = Request.Builder()
                        .url(urlBuilder.build())
                        .header("User-Agent", USER_AGENT)
                        .build()

                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            Log.w(TAG, "Search request failed with HTTP ${response.code}")
                            return@withContext emptyList()
                        }
                        val body = response.body.string()
                        val (features) = json.decodeFromString<PhotonResponse>(body)
                        features.filter { it.geometry.hasValidCoordinates && it.toString().isNotBlank() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Search request failed", e)
                    emptyList()
                }
            }

            // Prioritize cities/towns/villages and filter out low-relevance POIs
            val sortedResults = results.sortedWith(
                compareByDescending<PhotonFeature> {
                    it.properties.osm_key == "place"
                }.thenByDescending {
                    it.properties.osm_value == "city" || it.properties.osm_value == "town"
                },
            )

            _searchResults.value = sortedResults.distinctBy {
                "${it.displayPlaceName}-${it.geometry.longitude}-${it.geometry.latitude}"
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _searchResults.value = emptyList()
    }

    suspend fun reverseGeocode(lat: Double, lon: Double): PhotonFeature? {
        _isReverseGeocoding.value = true
        return try {
            withContext(Dispatchers.IO) {
                val urlBuilder = PHOTON_REVERSE_URL.toHttpUrl().newBuilder()
                    .addQueryParameter("lat", lat.toString())
                    .addQueryParameter("lon", lon.toString())

                preferredPhotonLanguage()?.let { urlBuilder.addQueryParameter("lang", it) }

                val request = Request.Builder()
                    .url(urlBuilder.build())
                    .header("User-Agent", USER_AGENT)
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Reverse geocode failed with HTTP ${response.code}")
                        return@withContext null
                    }
                    val body = response.body.string()
                    val (features) = json.decodeFromString<PhotonResponse>(body)

                    // Prioritize features that are actually cities, towns or villages
                    features.find {
                        it.properties.osm_key == "place" &&
                            (
                                it.properties.osm_value == "city" ||
                                    it.properties.osm_value == "town" ||
                                    it.properties.osm_value == "village"
                                )
                    } ?: features.firstOrNull()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Reverse geocode failed", e)
            null
        } finally {
            _isReverseGeocoding.value = false
        }
    }

    fun notifyMessage(message: String) {
        _uiMessages.tryEmit(message)
    }

    fun insert(place: Place) = viewModelScope.launch {
        repository.insert(place)
    }

    fun delete(place: Place) = viewModelScope.launch {
        repository.delete(place)
    }

    fun exportBackup(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        val context = getApplication<Application>()
        try {
            val places = repository.getAllPlacesOnce()
            if (places.isEmpty()) {
                notifyMessage(context.getString(R.string.export_empty))
                return@launch
            }
            val payload = PlaceBackupCodec.encode(places)
            val outputStream = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Unable to open output stream for $uri")
            outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(payload)
            }
            notifyMessage(context.resources.getQuantityString(R.plurals.export_success, places.size, places.size))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export backup", e)
            notifyMessage(context.getString(R.string.export_failed))
        }
    }

    fun importBackup(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        val context = getApplication<Application>()
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Unable to open input stream for $uri")
            val jsonText = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val existingPlaces = repository.getAllPlacesOnce()
            val plan = PlaceBackupCodec.decodeAndPlanImport(jsonText, existingPlaces)

            if (plan.newPlaces.isNotEmpty()) {
                repository.insertAll(plan.newPlaces)
            }

            val added = plan.newPlaces.size
            val skipped = plan.skippedDuplicates
            val message = when {
                added > 0 && skipped > 0 ->
                    context.resources.getQuantityString(R.plurals.import_success_with_skipped, added, added, skipped)
                added > 0 ->
                    context.resources.getQuantityString(R.plurals.import_success, added, added)
                skipped > 0 ->
                    context.getString(R.string.import_all_duplicates)
                else ->
                    context.getString(R.string.import_empty)
            }
            notifyMessage(message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import backup", e)
            notifyMessage(context.getString(R.string.import_failed))
        }
    }

    companion object {
        private const val TAG = "PlaceViewModel"
        private const val USER_AGENT = "BeenThere-Android-App"
        private const val PHOTON_SEARCH_URL = "https://photon.komoot.io/api/"
        private const val PHOTON_REVERSE_URL = "https://photon.komoot.io/reverse"

        // Public photon.komoot.io only indexes these languages; others return HTTP 400.
        private val SUPPORTED_PHOTON_LANGUAGES = setOf("en", "de", "fr")

        internal fun preferredPhotonLanguage(locale: Locale = Locale.getDefault()): String? {
            val lang = locale.language.lowercase(Locale.US)
            return lang.takeIf { it in SUPPORTED_PHOTON_LANGUAGES }
        }
    }
}

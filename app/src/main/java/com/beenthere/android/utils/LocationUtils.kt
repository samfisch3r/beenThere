package com.beenthere.android.utils

import android.content.Context
import android.icu.text.Transliterator
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import com.beenthere.android.ui.models.CountryBoundary
import com.beenthere.android.ui.models.PolygonData
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.text.Normalizer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object LocationUtils {
    private const val TAG = "LocationUtils"
    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val NULL_CODE = "##"

    private val countryCodeMap = ConcurrentHashMap<String, String>()
    private val normalizationCache = ConcurrentHashMap<String, String>()
    private val nameToCodeCache = ConcurrentHashMap<String, String>()
    private val transliterationCache = ConcurrentHashMap<String, String>()

    private val isoPropertyKeys = setOf(
        "ISO_A2", "iso_a2", "ISO_A2_EH", "ISO_A3", "iso_a3",
        "ISO_N3", "iso_n3", "ISO", "code", "iso3166_1_alpha_2", "iso3166_1_alpha_3",
    )

    private val isoKeyPriority = arrayOf(
        "ISO_A2", "iso_a2", "ISO_A2_EH", "ISO_A3", "iso_a3",
        "ISO_N3", "iso_n3", "ISO", "code", "iso3166_1_alpha_2", "iso3166_1_alpha_3",
    )

    private val iso3To2Map: Map<String, String> by lazy {
        Locale.getISOCountries().associateBy {
            try {
                Locale.Builder().setRegion(it).build().isO3Country.uppercase(Locale.US)
            } catch (_: Exception) {
                ""
            }
        }.filterKeys { it.isNotEmpty() }
    }

    private val standardNameToCodeMap: Map<String, String> by lazy {
        val map = mutableMapOf<String, String>()
        val locales = arrayOf(Locale.US, Locale.getDefault())
        for (code in Locale.getISOCountries()) {
            val upperCode = code.uppercase(Locale.US)
            for (locale in locales) {
                try {
                    val name = Locale.Builder().setRegion(upperCode).build()
                        .getDisplayCountry(locale)
                        .lowercase(Locale.US)
                    if (name.isNotEmpty()) map[name] = upperCode
                } catch (_: Exception) {
                }
            }
        }
        map
    }

    private val transliterator: Transliterator? by lazy {
        runCatching {
            Transliterator.getInstance("Any-Latin; Latin-ASCII; Any-Lower")
        }.getOrNull()
    }

    private val combiningMarks = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val nonAlphaNumeric = Regex("[^a-z0-9\\s]")

    /**
     * Loads essential country metadata (names, codes, bboxes) from the small info file
     * using streaming JSON parsing.
     */
    fun loadCountryMetadata(context: Context): Map<String, CountryBoundary> {
        nameToCodeCache.clear()
        normalizationCache.clear()
        countryCodeMap.clear()
        return try {
            context.assets.open("country_info.json").use { inputStream ->
                parseCountryFeaturesStream(inputStream, existingBoundaries = null, includeGeometry = false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load country metadata", e)
            emptyMap()
        }
    }

    /**
     * Streams the full GeoJSON country polygons directly into [CountryBoundary] objects,
     * merging into [existingBoundaries] without allocating an in-memory JSON DOM tree.
     */
    fun loadCountryBoundaries(
        context: Context,
        existingBoundaries: Map<String, CountryBoundary>?,
    ): Map<String, CountryBoundary> {
        return try {
            val merged = context.assets.open("countries.json").use { inputStream ->
                parseCountryFeaturesStream(
                    inputStream = inputStream,
                    existingBoundaries = existingBoundaries,
                    includeGeometry = true,
                )
            }
            clearCaches()
            merged
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load country boundaries", e)
            existingBoundaries ?: emptyMap()
        }
    }

    private fun parseCountryFeaturesStream(
        inputStream: InputStream,
        existingBoundaries: Map<String, CountryBoundary>?,
        includeGeometry: Boolean,
    ): Map<String, CountryBoundary> {
        val resultMap = existingBoundaries?.toMutableMap() ?: mutableMapOf()
        JsonReader(BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), STREAM_BUFFER_SIZE)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "features") {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        readFeature(reader, resultMap, includeGeometry)
                    }
                    reader.endArray()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return resultMap
    }

    private fun readFeature(
        reader: JsonReader,
        resultMap: MutableMap<String, CountryBoundary>,
        includeGeometry: Boolean,
    ) {
        var props: Map<String, String> = emptyMap()
        var bbox: BoundingBox? = null
        var polygons: List<PolygonData> = emptyList()

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "properties" -> {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        props = readRelevantProperties(reader)
                    } else {
                        reader.skipValue()
                    }
                }
                "bbox" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        bbox = readBoundingBox(reader)
                    } else {
                        reader.skipValue()
                    }
                }
                "geometry" -> {
                    if (includeGeometry && reader.peek() == JsonToken.BEGIN_OBJECT) {
                        polygons = readGeometry(reader)
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (props.isEmpty()) return

        registerCountryProperties(props)
        val name = props["NAME"]?.takeIf { it.isNotBlank() }
            ?: props["name"]?.takeIf { it.isNotBlank() }
            ?: props["NAME_EN"]?.takeIf { it.isNotBlank() }
            ?: props["admin"]?.takeIf { it.isNotBlank() }
            ?: return

        val countryCode = resolveIsoCode(props)

        val existingByCode = countryCode?.let { resultMap[it] }
        val existingByName = resultMap[name]
        val existing = existingByCode ?: existingByName

        val mergedPolygons = when {
            !includeGeometry -> existing?.polygons ?: emptyList()
            existing != null && existing.polygons.isNotEmpty() -> existing.polygons + polygons
            else -> polygons
        }

        val mergedBbox = mergeBoundingBoxes(existing?.bbox, bbox)
        val finalCode = countryCode ?: existing?.countryCode
        val canonicalName = existing?.name ?: name
        val boundary = CountryBoundary(canonicalName, finalCode, mergedPolygons, mergedBbox)

        // Ensure all aliases for the merged boundary point to the unified instance
        if (existing != null) {
            resultMap[existing.name] = boundary
            existing.countryCode?.let { resultMap[it] = boundary }
        }
        resultMap[name] = boundary
        finalCode?.let { resultMap[it] = boundary }
    }

    private fun readRelevantProperties(reader: JsonReader): Map<String, String> {
        val props = mutableMapOf<String, String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            if (isRelevantPropertyKey(key) && reader.peek() == JsonToken.STRING) {
                val value = reader.nextString()
                if (value.isNotEmpty() && value != "null") {
                    props[key] = value
                }
            } else {
                reader.skipValue()
            }
        }
        reader.endObject()
        return props
    }

    private fun isRelevantPropertyKey(key: String): Boolean {
        if (key in isoPropertyKeys) return true
        val upper = key.uppercase(Locale.US)
        return upper.contains("NAME") || upper.contains("ABBREV") || upper == "ADMIN"
    }

    private fun readBoundingBox(reader: JsonReader): BoundingBox? {
        val values = DoubleArray(4)
        var count = 0
        reader.beginArray()
        while (reader.hasNext()) {
            if (count < 4) {
                values[count++] = reader.nextDouble()
            } else {
                reader.skipValue()
            }
        }
        reader.endArray()
        return if (count == 4) {
            BoundingBox(
                values[3], // north
                values[2], // east
                values[1], // south
                values[0], // west
            )
        } else {
            null
        }
    }

    private fun readGeometry(reader: JsonReader): List<PolygonData> {
        var type: String? = null
        var polygons: List<PolygonData> = emptyList()

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "type" -> {
                    type = if (reader.peek() == JsonToken.STRING) reader.nextString() else {
                        reader.skipValue()
                        null
                    }
                }
                "coordinates" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        polygons = when (type) {
                            "Polygon" -> listOfNotNull(readSinglePolygon(reader))
                            "MultiPolygon" -> readMultiPolygon(reader)
                            else -> readPolygonsAutoDetect(reader)
                        }
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return polygons
    }

    private fun readSinglePolygon(reader: JsonReader): PolygonData? {
        var exterior: List<GeoPoint>? = null
        var holes: MutableList<List<GeoPoint>>? = null

        reader.beginArray()
        while (reader.hasNext()) {
            val ring = readRing(reader)
            if (exterior == null) {
                exterior = ring
            } else {
                if (holes == null) holes = mutableListOf()
                holes.add(ring)
            }
        }
        reader.endArray()

        return exterior?.let { PolygonData(it, holes ?: emptyList()) }
    }

    private fun readMultiPolygon(reader: JsonReader): List<PolygonData> {
        val polygons = mutableListOf<PolygonData>()
        reader.beginArray()
        while (reader.hasNext()) {
            readSinglePolygon(reader)?.let { polygons.add(it) }
        }
        reader.endArray()
        return polygons
    }

    /** Fallback if "coordinates" appears before "type" in a GeoJSON geometry object. */
    private fun readPolygonsAutoDetect(reader: JsonReader): List<PolygonData> {
        val polygons = mutableListOf<PolygonData>()
        reader.beginArray()
        if (reader.hasNext() && reader.peek() == JsonToken.BEGIN_ARRAY) {
            reader.beginArray()
            if (reader.hasNext() && reader.peek() == JsonToken.BEGIN_ARRAY) {
                reader.beginArray()
                val isMultiPolygon = reader.hasNext() && reader.peek() == JsonToken.BEGIN_ARRAY
                if (isMultiPolygon) {
                    // MultiPolygon: we are inside the first polygon -> first ring
                    val firstExterior = readRemainingRing(reader)
                    val firstHoles = mutableListOf<List<GeoPoint>>()
                    while (reader.hasNext()) firstHoles.add(readRing(reader))
                    reader.endArray()
                    polygons.add(PolygonData(firstExterior, firstHoles))
                    while (reader.hasNext()) {
                        readSinglePolygon(reader)?.let { polygons.add(it) }
                    }
                    reader.endArray()
                } else {
                    // Polygon: we are inside first ring -> first point
                    val firstPoint = readRemainingPoint(reader)
                    val exterior = mutableListOf<GeoPoint>()
                    if (firstPoint != null) exterior.add(firstPoint)
                    while (reader.hasNext()) {
                        readPoint(reader)?.let { exterior.add(it) }
                    }
                    reader.endArray()
                    val holes = mutableListOf<List<GeoPoint>>()
                    while (reader.hasNext()) holes.add(readRing(reader))
                    reader.endArray()
                    polygons.add(PolygonData(exterior, holes))
                }
            } else {
                while (reader.hasNext()) reader.skipValue()
                reader.endArray()
                while (reader.hasNext()) reader.skipValue()
                reader.endArray()
            }
        } else {
            while (reader.hasNext()) reader.skipValue()
            reader.endArray()
        }
        return polygons
    }

    private fun readRing(reader: JsonReader): List<GeoPoint> {
        val points = ArrayList<GeoPoint>()
        reader.beginArray()
        while (reader.hasNext()) {
            readPoint(reader)?.let { points.add(it) }
        }
        reader.endArray()
        return points
    }

    private fun readRemainingRing(reader: JsonReader): List<GeoPoint> {
        val points = ArrayList<GeoPoint>()
        while (reader.hasNext()) {
            readPoint(reader)?.let { points.add(it) }
        }
        reader.endArray()
        return points
    }

    private fun readPoint(reader: JsonReader): GeoPoint? {
        reader.beginArray()
        return readRemainingPoint(reader)
    }

    private fun readRemainingPoint(reader: JsonReader): GeoPoint? {
        val lon = if (reader.hasNext()) reader.nextDouble() else null
        val lat = if (reader.hasNext()) reader.nextDouble() else null
        while (reader.hasNext()) {
            reader.skipValue()
        }
        reader.endArray()
        return if (lat != null && lon != null) GeoPoint(lat, lon) else null
    }

    internal fun mergeBoundingBoxes(a: BoundingBox?, b: BoundingBox?): BoundingBox? {
        if (a == null) return b
        if (b == null) return a
        return BoundingBox(
            maxOf(a.latNorth, b.latNorth),
            maxOf(a.lonEast, b.lonEast),
            minOf(a.latSouth, b.latSouth),
            minOf(a.lonWest, b.lonWest),
        )
    }

    /**
     * Registers all name variations for a country from its GeoJSON properties.
     */
    fun registerCountryProperties(props: Map<String, String>) {
        val code = resolveIsoCode(props) ?: return
        val upperCode = code.uppercase(Locale.US)

        for ((key, value) in props) {
            if (value.isBlank() || value == "null") continue
            val upperKey = key.uppercase(Locale.US)
            val isNameKey = upperKey.contains("NAME") ||
                upperKey.contains("ABBREV") ||
                upperKey == "ADMIN" ||
                upperKey == "ISO_A3"
            if (!isNameKey) continue

            val lowerName = value.lowercase(Locale.US).trim()
            if (lowerName.isEmpty()) continue

            countryCodeMap[lowerName] = upperCode
            if (lowerName.any { it.code > 127 || !it.isLetterOrDigit() }) {
                val flattened = lowerName.normalizeForMatching()
                if (flattened != lowerName && flattened.isNotEmpty()) {
                    countryCodeMap[flattened] = upperCode
                }
            }
        }
    }

    /**
     * Resolves the ISO code from properties, handling -99 and special territories.
     * Supports both 2-letter and 3-letter codes, converting the latter to 2-letter.
     */
    fun resolveIsoCode(props: Map<String, String>): String? {
        var rawCode: String? = null
        for (key in isoKeyPriority) {
            val value = props[key]
            if (!value.isNullOrBlank() && value != "-99" && value != "null") {
                rawCode = value
                break
            }
        }

        val name = (
            props["NAME_EN"]?.takeIf { it.isNotBlank() }
                ?: props["NAME"]?.takeIf { it.isNotBlank() }
                ?: props["name"].orEmpty()
            ).lowercase(Locale.US).trim()

        // Name-based overrides handle -99 cases like France, Norway, Kosovo, etc.
        val nameResolvedCode = when {
            name.contains("somaliland") -> "SO"
            name.contains("kosovo") -> "XK"
            name.contains("taiwan") -> "TW"
            else -> standardNameToCodeMap[name]
        }

        if (nameResolvedCode != null) return nameResolvedCode
        if (rawCode == null) return null

        val upperCode = rawCode.uppercase(Locale.US).trim()

        if (upperCode.contains("TW")) return "TW"
        if (upperCode.contains("XK")) return "XK"

        if (upperCode.contains("-")) {
            val parts = upperCode.split("-")
            val candidate = parts.find { it.length == 2 && it !in arrayOf("CN", "US", "FR") }
                ?: parts.firstOrNull { it.length == 2 }
            if (candidate != null) return candidate
        }

        return when (upperCode.length) {
            2 -> upperCode
            3 -> iso3To2Map[upperCode] ?: upperCode
            else -> null
        }
    }

    fun getCountryAt(point: GeoPoint, countryBoundaries: Map<String, CountryBoundary>?): CountryBoundary? {
        if (countryBoundaries == null) return null

        var bestMatch: CountryBoundary? = null
        var minArea = Double.MAX_VALUE

        val seen = Collections.newSetFromMap(IdentityHashMap<CountryBoundary, Boolean>())

        for (boundary in countryBoundaries.values) {
            if (!seen.add(boundary)) continue

            val bbox = boundary.bbox ?: continue

            if (bbox.contains(point)) {
                val area = boundingBoxArea(bbox)

                // Only perform expensive polygon check if this country is smaller than our current best match
                if (area < minArea) {
                    val matches = boundary.polygons.isEmpty() ||
                        boundary.polygons.any { (exterior, holes) ->
                            isPointInPolygon(point, exterior) &&
                                holes.none { isPointInPolygon(point, it) }
                        }

                    if (matches) {
                        bestMatch = boundary
                        minArea = area
                    }
                }
            }
        }
        return bestMatch
    }

    internal fun boundingBoxArea(bbox: BoundingBox): Double {
        val latSpan = abs(bbox.latNorth - bbox.latSouth)
        val rawLonSpan = bbox.lonEast - bbox.lonWest
        val lonSpan = if (rawLonSpan < 0.0) rawLonSpan + 360.0 else rawLonSpan
        return latSpan * lonSpan
    }

    internal fun isPointInPolygon(point: GeoPoint, polygon: List<GeoPoint>): Boolean {
        val size = polygon.size
        if (size < 3) return false

        var intersectCount = 0
        val lat = point.latitude
        val lng = point.longitude

        val lastPoint = polygon[size - 1]
        var p1Lat = lastPoint.latitude
        var p1Lng = lastPoint.longitude

        for (i in 0 until size) {
            val p2 = polygon[i]
            val p2Lat = p2.latitude
            val p2Lng = p2.longitude

            if ((p1Lat > lat) != (p2Lat > lat)) {
                val minLng = if (p1Lng < p2Lng) p1Lng else p2Lng
                if (lng < minLng) {
                    intersectCount++
                } else {
                    val maxLng = if (p1Lng > p2Lng) p1Lng else p2Lng
                    if (lng < maxLng) {
                        val intersectLng = (p2Lng - p1Lng) * (lat - p1Lat) / (p2Lat - p1Lat) + p1Lng
                        if (lng < intersectLng) {
                            intersectCount++
                        }
                    }
                }
            }
            p1Lat = p2Lat
            p1Lng = p2Lng
        }
        return intersectCount % 2 != 0
    }

    /**
     * Converts a country name or code into its corresponding flag emoji.
     * Returns a white flag 🏳️ if the country cannot be identified.
     */
    fun getFlagEmoji(input: String?): String {
        val code = countryNameToCode(input) ?: return "🏳️"

        var cleanCode = code.uppercase(Locale.US).trim()

        if (cleanCode.length == 3) {
            cleanCode = iso3To2Map[cleanCode] ?: return "🏳️"
        }

        if (cleanCode.length != 2 || !cleanCode.all { it in 'A'..'Z' }) return "🏳️"

        val firstLetter = Character.codePointAt(cleanCode, 0) - 0x41 + 0x1F1E6
        val secondLetter = Character.codePointAt(cleanCode, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(firstLetter)) + String(Character.toChars(secondLetter))
    }

    /**
     * Converts a country name or code into its full display name (e.g., "France").
     */
    fun normalizeCountryName(name: String?): String {
        if (name.isNullOrBlank()) return "Unknown"

        val code = countryNameToCode(name) ?: return name

        val cacheKey = "display_${Locale.getDefault().toLanguageTag()}_$code"
        normalizationCache[cacheKey]?.let { return it }

        val result = try {
            Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.getDefault())
        } catch (_: Exception) {
            code
        }

        if (result.isNotEmpty()) {
            normalizationCache[cacheKey] = result
            return result
        }
        return code
    }

    fun countryNameToCode(name: String?): String? {
        if (name.isNullOrBlank()) return null

        val trimmedName = name.trim()
        if (trimmedName.length == 2 && trimmedName.all { it.isLetter() }) {
            return trimmedName.uppercase(Locale.US)
        }

        val cached = nameToCodeCache[trimmedName]
        if (cached != null) {
            return if (cached == NULL_CODE) null else cached
        }

        val normalized = trimmedName.lowercase(Locale.US)

        var code = countryCodeMap[normalized] ?: standardNameToCodeMap[normalized]

        if (code == null && normalized.length >= 4) {
            code = countryCodeMap.entries.find { (key, _) ->
                key.length >= 4 && (normalized.contains(key) || key.contains(normalized))
            }?.value
        }

        if (code == null) {
            val flattened = normalized.normalizeForMatching()
            if (flattened != normalized && flattened.isNotEmpty()) {
                code = countryCodeMap[flattened] ?: if (flattened.length >= 4) {
                    countryCodeMap.entries.find { (key, _) ->
                        key.length >= 4 && (flattened.contains(key) || key.contains(flattened))
                    }?.value
                } else {
                    null
                }
            }
        }

        nameToCodeCache[trimmedName] = code ?: NULL_CODE
        return code
    }

    private fun String.normalizeForMatching(): String {
        if (this.isEmpty()) return this

        transliterationCache[this]?.let { return it }

        val flattened = transliterator?.transliterate(this)
            ?: Normalizer.normalize(this, Normalizer.Form.NFD)
                .replace(combiningMarks, "")
                .lowercase(Locale.US)
        val result = flattened.replace(nonAlphaNumeric, "").trim()

        transliterationCache[this] = result
        return result
    }

    fun clearCaches() {
        nameToCodeCache.clear()
        normalizationCache.clear()
        transliterationCache.clear()
    }

    internal fun clearAllForTest() {
        countryCodeMap.clear()
        clearCaches()
    }
}

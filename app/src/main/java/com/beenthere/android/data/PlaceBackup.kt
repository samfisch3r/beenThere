package com.beenthere.android.data

import com.beenthere.android.utils.LocationUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class PlaceBackup(
    val version: Int = CURRENT_VERSION,
    val places: List<BackupPlace> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

@Serializable
data class BackupPlace(
    val cityName: String,
    val countryName: String,
    val year: Int,
    val latitude: Double,
    val longitude: Double,
    val type: String = "CITY",
)

data class BackupImportPlan(
    val newPlaces: List<Place>,
    val skippedDuplicates: Int,
)

object PlaceBackupCodec {
    private val exportJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    private val importJson = Json {
        ignoreUnknownKeys = true
    }

    fun encode(places: List<Place>): String {
        val backup = PlaceBackup(
            version = PlaceBackup.CURRENT_VERSION,
            places = places.map { place ->
                BackupPlace(
                    cityName = place.cityName,
                    countryName = place.countryName,
                    year = place.year,
                    latitude = place.latitude,
                    longitude = place.longitude,
                    type = place.type,
                )
            },
        )
        return exportJson.encodeToString(backup)
    }

    fun decodeAndPlanImport(jsonText: String, existingPlaces: List<Place>): BackupImportPlan {
        val backup = importJson.decodeFromString<PlaceBackup>(jsonText)
        val seenKeys = existingPlaces.mapTo(mutableSetOf()) { dedupKey(it.cityName, it.countryName, it.year) }

        val toInsert = mutableListOf<Place>()
        var skippedDuplicates = 0

        for (item in backup.places) {
            val city = item.cityName.trim()
            val country = item.countryName.trim()
            if (
                city.isEmpty() ||
                country.isEmpty() ||
                item.latitude !in -90.0..90.0 ||
                item.longitude !in -180.0..180.0 ||
                item.year !in 1900..2100
            ) {
                continue
            }

            val key = dedupKey(city, country, item.year)
            if (seenKeys.add(key)) {
                toInsert.add(
                    Place(
                        cityName = city,
                        countryName = country,
                        year = item.year,
                        latitude = item.latitude,
                        longitude = item.longitude,
                        type = item.type.ifBlank { "CITY" },
                    ),
                )
            } else {
                skippedDuplicates++
            }
        }

        return BackupImportPlan(newPlaces = toInsert, skippedDuplicates = skippedDuplicates)
    }

    private fun dedupKey(cityName: String, countryName: String, year: Int): String {
        val normalizedCity = cityName.trim().lowercase(Locale.US)
        val normalizedCountry = (LocationUtils.countryNameToCode(countryName) ?: countryName.trim())
            .uppercase(Locale.US)
        return "$normalizedCity|$normalizedCountry|$year"
    }
}

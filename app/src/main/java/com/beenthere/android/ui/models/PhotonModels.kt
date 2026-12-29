package com.beenthere.android.ui.models

import kotlinx.serialization.Serializable

@Serializable
data class PhotonResponse(val features: List<PhotonFeature> = emptyList())

@Serializable
data class PhotonFeature(
    val properties: PhotonProperties,
    val geometry: PhotonGeometry,
) {
    /** Best display name for a place selected from search results. */
    val displayPlaceName: String?
        get() = properties.name?.takeIf { it.isNotBlank() }
            ?: properties.city?.takeIf { it.isNotBlank() }
            ?: properties.town?.takeIf { it.isNotBlank() }
            ?: properties.village?.takeIf { it.isNotBlank() }
            ?: properties.county?.takeIf { it.isNotBlank() }

    /** Best city/locality name for reverse-geocoded coordinates. */
    val reverseGeocodedCityName: String?
        get() = properties.city?.takeIf { it.isNotBlank() }
            ?: properties.town?.takeIf { it.isNotBlank() }
            ?: properties.village?.takeIf { it.isNotBlank() }
            ?: properties.name?.takeIf { it.isNotBlank() }
            ?: properties.county?.takeIf { it.isNotBlank() }

    override fun toString(): String {
        val parts = buildList {
            properties.name?.takeIf { it.isNotBlank() }?.let { add(it) }
            properties.city?.takeIf { it.isNotBlank() && it != properties.name }?.let { add(it) }
            properties.state?.takeIf { it.isNotBlank() && it != properties.name && it != properties.city }?.let { add(it) }
            properties.country?.takeIf { it.isNotBlank() && it != properties.name }?.let { add(it) }
        }
        return parts.joinToString(", ")
    }
}

@Serializable
data class PhotonProperties(
    val name: String? = null,
    val country: String? = null,
    val countrycode: String? = null,
    val city: String? = null,
    val town: String? = null,
    val village: String? = null,
    val county: String? = null,
    val state: String? = null,
    val osm_key: String? = null,
    val osm_value: String? = null,
    val osm_type: String? = null,
)

@Serializable
data class PhotonGeometry(val coordinates: List<Double> = emptyList()) {
    val hasValidCoordinates: Boolean
        get() = coordinates.size >= 2

    val longitude: Double
        get() = coordinates[0]

    val latitude: Double
        get() = coordinates[1]
}

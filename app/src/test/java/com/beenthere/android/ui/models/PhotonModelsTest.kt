package com.beenthere.android.ui.models

import com.beenthere.android.ui.PlaceViewModel
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class PhotonModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun photonResponse_deserializesFeatureWithoutName() {
        val payload = """
            {
              "features": [
                {
                  "properties": {
                    "city": "Lyon",
                    "country": "France",
                    "countrycode": "FR"
                  },
                  "geometry": {
                    "coordinates": [4.8357, 45.7640]
                  }
                }
              ]
            }
        """.trimIndent()

        val response = json.decodeFromString<PhotonResponse>(payload)
        assertEquals(1, response.features.size)
        val feature = response.features.first()
        assertNull(feature.properties.name)
        assertEquals("Lyon", feature.reverseGeocodedCityName)
        assertEquals("Lyon", feature.displayPlaceName)
        assertEquals("Lyon, France", feature.toString())
        assertTrue(feature.geometry.hasValidCoordinates)
        assertEquals(45.7640, feature.geometry.latitude, 0.0001)
        assertEquals(4.8357, feature.geometry.longitude, 0.0001)
    }

    @Test
    fun photonFeature_toStringDeduplicatesNameAndCity() {
        val feature = PhotonFeature(
            properties = PhotonProperties(
                name = "Paris",
                city = "Paris",
                state = "Île-de-France",
                country = "France",
            ),
            geometry = PhotonGeometry(listOf(2.3522, 48.8566)),
        )
        assertEquals("Paris, Île-de-France, France", feature.toString())
    }

    @Test
    fun photonGeometry_invalidCoordinatesDetected() {
        assertFalse(PhotonGeometry(emptyList()).hasValidCoordinates)
        assertFalse(PhotonGeometry(listOf(2.35)).hasValidCoordinates)
        assertTrue(PhotonGeometry(listOf(2.35, 48.85)).hasValidCoordinates)
    }

    @Test
    fun preferredPhotonLanguage_onlyAllowsSupportedLanguages() {
        assertEquals("en", PlaceViewModel.preferredPhotonLanguage(Locale.US))
        assertEquals("de", PlaceViewModel.preferredPhotonLanguage(Locale.GERMANY))
        assertEquals("fr", PlaceViewModel.preferredPhotonLanguage(Locale.FRANCE))
        assertNull(PlaceViewModel.preferredPhotonLanguage(Locale.forLanguageTag("nl-NL")))
        assertNull(PlaceViewModel.preferredPhotonLanguage(Locale.forLanguageTag("es-ES")))
        assertNull(PlaceViewModel.preferredPhotonLanguage(Locale.JAPAN))
    }
}

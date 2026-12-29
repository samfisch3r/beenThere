package com.beenthere.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceBackupCodecTest {

    @Test
    fun encodeAndDecode_roundTripsPlaces() {
        val original = listOf(
            Place(id = 1, cityName = "Paris", countryName = "FR", year = 2023, latitude = 48.8566, longitude = 2.3522),
            Place(id = 2, cityName = "Tokyo", countryName = "JP", year = 2024, latitude = 35.6762, longitude = 139.6503),
        )

        val json = PlaceBackupCodec.encode(original)
        val plan = PlaceBackupCodec.decodeAndPlanImport(json, existingPlaces = emptyList())

        assertEquals(2, plan.newPlaces.size)
        assertEquals(0, plan.skippedDuplicates)
        assertEquals("Paris", plan.newPlaces[0].cityName)
        assertEquals("FR", plan.newPlaces[0].countryName)
        assertEquals(2023, plan.newPlaces[0].year)
        assertEquals(0L, plan.newPlaces[0].id)
        assertEquals("Tokyo", plan.newPlaces[1].cityName)
    }

    @Test
    fun decodeAndPlanImport_skipsExistingAndIntraFileDuplicates() {
        val existing = listOf(
            Place(id = 10, cityName = "Paris", countryName = "FR", year = 2023, latitude = 48.8566, longitude = 2.3522),
        )

        val json = """
            {
              "version": 1,
              "places": [
                { "cityName": "paris ", "countryName": "France", "year": 2023, "latitude": 48.8566, "longitude": 2.3522 },
                { "cityName": "Berlin", "countryName": "DE", "year": 2022, "latitude": 52.52, "longitude": 13.405 },
                { "cityName": "Berlin", "countryName": "DE", "year": 2022, "latitude": 52.52, "longitude": 13.405 }
              ]
            }
        """.trimIndent()

        val plan = PlaceBackupCodec.decodeAndPlanImport(json, existingPlaces = existing)

        assertEquals(1, plan.newPlaces.size)
        assertEquals("Berlin", plan.newPlaces.first().cityName)
        assertEquals(2, plan.skippedDuplicates)
    }

    @Test
    fun decodeAndPlanImport_ignoresInvalidEntries() {
        val json = """
            {
              "version": 1,
              "places": [
                { "cityName": "", "countryName": "FR", "year": 2023, "latitude": 48.8, "longitude": 2.3 },
                { "cityName": "Atlantis", "countryName": "XX", "year": 2023, "latitude": 120.0, "longitude": 2.3 },
                { "cityName": "Rome", "countryName": "IT", "year": 1800, "latitude": 41.9, "longitude": 12.5 }
              ]
            }
        """.trimIndent()

        val plan = PlaceBackupCodec.decodeAndPlanImport(json, existingPlaces = emptyList())

        assertTrue(plan.newPlaces.isEmpty())
        assertEquals(0, plan.skippedDuplicates)
    }
}

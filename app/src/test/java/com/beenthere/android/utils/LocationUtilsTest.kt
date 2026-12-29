package com.beenthere.android.utils

import com.beenthere.android.ui.models.CountryBoundary
import com.beenthere.android.ui.models.PolygonData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint

class LocationUtilsTest {

    @Before
    fun setUp() {
        LocationUtils.clearAllForTest()
    }

    @Test
    fun resolveIsoCode_handlesStandardAndSpecialCases() {
        assertEquals("FR", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "FR", "NAME" to "France")))
        assertEquals("FR", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "-99", "NAME_EN" to "France")))
        assertEquals("NO", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "-99", "NAME" to "Norway")))
        assertEquals("XK", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "-99", "NAME" to "Kosovo")))
        assertEquals("TW", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "CN-TW", "NAME" to "Taiwan")))
        assertEquals("SO", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "-99", "NAME" to "Somaliland")))
        assertEquals("DE", LocationUtils.resolveIsoCode(mapOf("ISO_A3" to "DEU")))
        assertEquals("RE", LocationUtils.resolveIsoCode(mapOf("ISO_A2" to "FR-RE", "NAME" to "Reunion")))
        assertNull(LocationUtils.resolveIsoCode(emptyMap()))
    }

    @Test
    fun registerCountryProperties_registersTranslatedAndAccentedNames() {
        LocationUtils.registerCountryProperties(
            mapOf(
                "ISO_A2" to "ID",
                "NAME" to "Indonesia",
                "NAME_EN" to "Indonesia",
                "NAME_FR" to "Indonésie",
                "NAME_DE" to "Indonesien",
                "ABBREV" to "Indo.",
            ),
        )

        assertEquals("ID", LocationUtils.countryNameToCode("Indonesia"))
        assertEquals("ID", LocationUtils.countryNameToCode("Indonésie"))
        assertEquals("ID", LocationUtils.countryNameToCode("indonesie"))
        assertEquals("ID", LocationUtils.countryNameToCode("Indonesien"))
        assertEquals("ID", LocationUtils.countryNameToCode("ID"))
        assertNull(LocationUtils.countryNameToCode("   "))
    }

    @Test
    fun getFlagEmoji_returnsExpectedFlagOrWhiteFlag() {
        assertEquals("🇫🇷", LocationUtils.getFlagEmoji("FR"))
        assertEquals("🇺🇸", LocationUtils.getFlagEmoji("US"))
        assertEquals("🏳️", LocationUtils.getFlagEmoji(null))
        assertEquals("🏳️", LocationUtils.getFlagEmoji(""))
        assertEquals("🏳️", LocationUtils.getFlagEmoji("12"))
    }

    @Test
    fun normalizeCountryName_handlesBlankAndValidCode() {
        assertEquals("Unknown", LocationUtils.normalizeCountryName(null))
        assertEquals("Unknown", LocationUtils.normalizeCountryName("  "))
        val normalized = LocationUtils.normalizeCountryName("FR")
        assertTrue(normalized.isNotBlank() && normalized != "FR")
    }

    @Test
    fun isPointInPolygon_detectsInsideAndOutside() {
        val square = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.0, 10.0),
            GeoPoint(10.0, 10.0),
            GeoPoint(10.0, 0.0),
        )
        assertTrue(LocationUtils.isPointInPolygon(GeoPoint(5.0, 5.0), square))
        assertFalse(LocationUtils.isPointInPolygon(GeoPoint(15.0, 5.0), square))
        assertFalse(LocationUtils.isPointInPolygon(GeoPoint(-1.0, 5.0), square))
    }

    @Test
    fun getCountryAt_respectsHolesAndEnclaves() {
        val outerRing = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.0, 10.0),
            GeoPoint(10.0, 10.0),
            GeoPoint(10.0, 0.0),
        )
        val enclaveRing = listOf(
            GeoPoint(4.0, 4.0),
            GeoPoint(4.0, 6.0),
            GeoPoint(6.0, 6.0),
            GeoPoint(6.0, 4.0),
        )

        val outerCountry = CountryBoundary(
            name = "Outerland",
            countryCode = "OL",
            polygons = listOf(PolygonData(exterior = outerRing, holes = listOf(enclaveRing))),
            bbox = BoundingBox(10.0, 10.0, 0.0, 0.0),
        )
        val enclaveCountry = CountryBoundary(
            name = "Enclavistan",
            countryCode = "EN",
            polygons = listOf(PolygonData(exterior = enclaveRing)),
            bbox = BoundingBox(6.0, 6.0, 4.0, 4.0),
        )

        val boundaries = mapOf(
            "Outerland" to outerCountry,
            "OL" to outerCountry,
            "Enclavistan" to enclaveCountry,
            "EN" to enclaveCountry,
        )

        assertEquals("Outerland", LocationUtils.getCountryAt(GeoPoint(1.0, 1.0), boundaries)?.name)
        assertEquals("Enclavistan", LocationUtils.getCountryAt(GeoPoint(5.0, 5.0), boundaries)?.name)
        assertNull(LocationUtils.getCountryAt(GeoPoint(20.0, 20.0), boundaries))
    }

    @Test
    fun boundingBoxArea_handlesAntimeridianWraparound() {
        val crossingBox = BoundingBox(10.0, -170.0, -10.0, 170.0)
        val area = LocationUtils.boundingBoxArea(crossingBox)
        assertEquals(400.0, area, 0.0001)
    }

    @Test
    fun mergeBoundingBoxes_computesUnion() {
        val a = BoundingBox(10.0, 20.0, 0.0, 5.0)
        val b = BoundingBox(15.0, 12.0, -5.0, 10.0)
        val merged = LocationUtils.mergeBoundingBoxes(a, b)!!
        assertEquals(15.0, merged.latNorth, 0.0001)
        assertEquals(20.0, merged.lonEast, 0.0001)
        assertEquals(-5.0, merged.latSouth, 0.0001)
        assertEquals(5.0, merged.lonWest, 0.0001)
    }
}

package com.beenthere.android.data

import kotlinx.coroutines.flow.Flow

class PlaceRepository(private val placeDao: PlaceDao) {
    val allPlaces: Flow<List<Place>> = placeDao.getAllPlaces()

    suspend fun getAllPlacesOnce(): List<Place> = placeDao.getAllPlacesOnce()

    suspend fun insert(place: Place) {
        placeDao.insert(place)
    }

    suspend fun insertAll(places: List<Place>) {
        placeDao.insertAll(places)
    }

    suspend fun delete(place: Place) {
        placeDao.delete(place)
    }
}

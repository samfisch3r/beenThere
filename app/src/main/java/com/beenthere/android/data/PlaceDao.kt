package com.beenthere.android.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places ORDER BY year DESC")
    fun getAllPlaces(): Flow<List<Place>>

    @Query("SELECT * FROM places ORDER BY year DESC")
    suspend fun getAllPlacesOnce(): List<Place>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(place: Place)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(places: List<Place>)

    @Delete
    suspend fun delete(place: Place)
}

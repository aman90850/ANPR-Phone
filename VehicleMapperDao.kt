package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleLogDao {
    @Query("SELECT * FROM vehicle_logs ORDER BY srNo DESC")
    fun observeAllLogs(): Flow<List<VehicleLogEntity>>

    @Query("SELECT * FROM vehicle_logs ORDER BY srNo ASC")
    suspend fun getAllLogsAscending(): List<VehicleLogEntity>

    @Query("SELECT COALESCE(MAX(srNo), 0) FROM vehicle_logs")
    suspend fun getMaxSrNo(): Int

    @Query("SELECT COUNT(*) FROM vehicle_logs")
    suspend fun getLogCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(entry: VehicleLogEntity): Long

    @Update
    suspend fun updateLog(entry: VehicleLogEntity)

    @Query("DELETE FROM vehicle_logs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT thumbnailPath FROM vehicle_logs WHERE id = :id")
    suspend fun getThumbnailPath(id: Long): String?

    @Query("SELECT vehicleImagePath FROM vehicle_logs WHERE id = :id")
    suspend fun getVehicleImagePath(id: Long): String?

    @Query("SELECT thumbnailPath FROM vehicle_logs WHERE thumbnailPath IS NOT NULL")
    suspend fun getAllThumbnailPaths(): List<String>

    @Query("SELECT vehicleImagePath FROM vehicle_logs WHERE vehicleImagePath IS NOT NULL")
    suspend fun getAllVehicleImagePaths(): List<String>

    @Query("DELETE FROM vehicle_logs")
    suspend fun clearAllLogs()
}

@Dao
interface VehicleClassDao {
    @Query("SELECT * FROM vehicle_classes ORDER BY sortOrder ASC, code ASC")
    fun observeAllClasses(): Flow<List<CustomClassEntity>>

    @Query("SELECT COUNT(*) FROM vehicle_classes")
    suspend fun getClassCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClass(entity: CustomClassEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(entities: List<CustomClassEntity>)

    @Query("DELETE FROM vehicle_classes WHERE code = :code AND isCustom = 1")
    suspend fun deleteCustomClass(code: String)
}

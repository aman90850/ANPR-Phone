package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [VehicleLogEntity::class, CustomClassEntity::class],
    version = 1,
    exportSchema = false
)
abstract class VehicleMapperDatabase : RoomDatabase() {
    abstract fun vehicleLogDao(): VehicleLogDao
    abstract fun vehicleClassDao(): VehicleClassDao

    companion object {
        @Volatile
        private var instance: VehicleMapperDatabase? = null

        fun getInstance(context: Context): VehicleMapperDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VehicleMapperDatabase::class.java,
                    "vehicle_mapper_anpr.db"
                ).build().also { instance = it }
            }
        }
    }
}

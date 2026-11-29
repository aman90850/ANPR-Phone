package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [VehicleLogEntity::class, CustomClassEntity::class],
    version = 2,
    exportSchema = false
)
abstract class VehicleMapperDatabase : RoomDatabase() {
    abstract fun vehicleLogDao(): VehicleLogDao
    abstract fun vehicleClassDao(): VehicleClassDao

    companion object {
        /** v1 -> v2: adds the cropped vehicle image path (keeps every existing log). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicle_logs ADD COLUMN vehicleImagePath TEXT")
            }
        }

        @Volatile
        private var instance: VehicleMapperDatabase? = null

        fun getInstance(context: Context): VehicleMapperDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VehicleMapperDatabase::class.java,
                    "vehicle_mapper_anpr.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build().also { instance = it }
            }
        }
    }
}

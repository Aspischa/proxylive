package com.genzo.vpn.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProfileEntity::class,
        SourceEntity::class,
        SourceSnapshotEntity::class,
        RoutingListEntity::class,
        RoutingRuleEntity::class,
        AppPermissionEntity::class,
        AppSettingsEntity::class,
        LatencyResultEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class GenzoDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun sourceDao(): SourceDao
    abstract fun snapshotDao(): SnapshotDao
    abstract fun routingListDao(): RoutingListDao
    abstract fun routingRuleDao(): RoutingRuleDao
    abstract fun appPermissionDao(): AppPermissionDao
    abstract fun settingsDao(): SettingsDao
    abstract fun latencyResultDao(): LatencyResultDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE app_settings ADD COLUMN backgroundImageUri TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        @Volatile
        private var instance: GenzoDatabase? = null

        fun get(context: Context): GenzoDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                GenzoDatabase::class.java,
                "genzo.db",
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}

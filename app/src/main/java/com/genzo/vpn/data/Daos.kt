package com.genzo.vpn.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun byId(id: String): ProfileEntity?

    @Query("SELECT * FROM profiles WHERE sourceId = :sourceId")
    suspend fun bySource(sourceId: String): List<ProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(items: List<ProfileEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: ProfileEntity)

    @Query("DELETE FROM profiles WHERE sourceId = :sourceId")
    suspend fun deleteBySource(sourceId: String)

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM profiles")
    suspend fun clear()

    @Query("UPDATE profiles SET latencyMs = :latencyMs, latencyStatus = :status, lastTestedAt = :testedAt WHERE id = :id")
    suspend fun updateLatency(id: String, latencyMs: Int?, status: String, testedAt: Long)
}

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY createdAt")
    fun observe(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun byId(id: String): SourceEntity?

    @Query("SELECT * FROM sources WHERE enabled = 1")
    suspend fun enabled(): List<SourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SourceEntity)

    @Update
    suspend fun update(item: SourceEntity)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM sources")
    suspend fun clear()
}

@Dao
interface SnapshotDao {
    @Query("SELECT * FROM source_snapshots WHERE sourceId = :sourceId")
    suspend fun bySource(sourceId: String): SourceSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SourceSnapshotEntity)

    @Query("DELETE FROM source_snapshots WHERE sourceId = :sourceId")
    suspend fun deleteBySource(sourceId: String)

    @Query("DELETE FROM source_snapshots")
    suspend fun clear()
}

@Dao
interface RoutingListDao {
    @Query("SELECT * FROM routing_lists ORDER BY priority, name")
    fun observe(): Flow<List<RoutingListEntity>>

    @Query("SELECT * FROM routing_lists WHERE id = :id")
    suspend fun byId(id: String): RoutingListEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: RoutingListEntity)

    @Update
    suspend fun update(item: RoutingListEntity)

    @Query("DELETE FROM routing_lists WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM routing_lists")
    suspend fun clear()
}

@Dao
interface RoutingRuleDao {
    @Query("SELECT * FROM routing_rules WHERE listId = :listId ORDER BY value")
    suspend fun byList(listId: String): List<RoutingRuleEntity>

    @Query("SELECT * FROM routing_rules WHERE listId = :listId")
    fun observeByList(listId: String): Flow<List<RoutingRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(items: List<RoutingRuleEntity>)

    @Query("DELETE FROM routing_rules WHERE listId = :listId")
    suspend fun deleteByList(listId: String)

    @Query("DELETE FROM routing_rules")
    suspend fun clear()
}

@Dao
interface AppPermissionDao {
    @Query("SELECT * FROM app_permissions ORDER BY label COLLATE NOCASE")
    fun observe(): Flow<List<AppPermissionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(items: List<AppPermissionEntity>)

    @Update
    suspend fun update(item: AppPermissionEntity)

    @Query("DELETE FROM app_permissions")
    suspend fun clear()
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1")
    fun observe(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1")
    suspend fun get(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: AppSettingsEntity)

    @Update
    suspend fun update(item: AppSettingsEntity)

    @Query("DELETE FROM app_settings")
    suspend fun clear()
}

@Dao
interface LatencyResultDao {
    @Query("SELECT * FROM latency_results ORDER BY testedAt DESC")
    fun observe(): Flow<List<LatencyResultEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: LatencyResultEntity)

    @Query("DELETE FROM latency_results")
    suspend fun clear()
}

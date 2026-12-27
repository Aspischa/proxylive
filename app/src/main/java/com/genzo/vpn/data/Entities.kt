package com.genzo.vpn.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "profiles", indices = [Index("sourceId")])
data class ProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val encryptedPayload: String,
    val sourceId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val latencyMs: Int? = null,
    val latencyStatus: String = "IDLE",
    val lastTestedAt: Long? = null,
)

@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String,
    val url: String = "",
    val encryptedText: String = "",
    val scheduleMinutes: Int = 60,
    val enabled: Boolean = true,
    val lastAttemptAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
    val warning: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "source_snapshots")
data class SourceSnapshotEntity(
    @PrimaryKey val sourceId: String,
    val encryptedText: String,
    val profileCount: Int,
    val updatedAt: Long,
)

@Entity(tableName = "routing_lists")
data class RoutingListEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val action: String = "PROXY",
    val sourceUrl: String = "",
    val priority: Int = 100,
    val enabled: Boolean = true,
    val entryCount: Int = 0,
    val lastAttemptAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
    val lastWarning: String? = null,
)

@Entity(
    tableName = "routing_rules",
    indices = [Index(value = ["listId", "value"], unique = true)],
)
data class RoutingRuleEntity(
    @PrimaryKey val id: String,
    val listId: String,
    val value: String,
)

@Entity(tableName = "app_permissions")
data class AppPermissionEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val selected: Boolean = false,
)

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val darkMode: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val splitTunnel: Boolean = true,
    val killSwitch: Boolean = false,
    val appFilterMode: String = "NONE",
    val dnsMode: String = "SYSTEM",
    val customDnsUrl: String = "",
    val dnsThroughProxy: Boolean = false,
    val defaultOutbound: String = "proxy",
    val latencyUrl: String = "https://www.gstatic.com/generate_204",
    val latencyTimeoutMs: Int = 10_000,
    val backgroundImageUri: String = "",
)

@Entity(tableName = "latency_results")
data class LatencyResultEntity(
    @PrimaryKey val profileId: String,
    val latencyMs: Int?,
    val status: String,
    val testedAt: Long,
    val error: String? = null,
)

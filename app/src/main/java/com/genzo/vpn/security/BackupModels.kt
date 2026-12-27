package com.genzo.vpn.security

import kotlinx.serialization.Serializable

@Serializable
data class BackupDocument(
    val format: Int = 1,
    val profiles: List<BackupProfile> = emptyList(),
    val sources: List<BackupSource> = emptyList(),
    val routingLists: List<BackupRoutingList> = emptyList(),
    val apps: List<BackupApp> = emptyList(),
    val settings: BackupSettings? = null,
)

@Serializable
data class BackupProfile(
    val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val rawInput: String,
    val sourceId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val latencyMs: Int? = null,
    val latencyStatus: String = "IDLE",
    val lastTestedAt: Long? = null,
)

@Serializable
data class BackupSource(
    val id: String,
    val name: String,
    val type: String,
    val url: String = "",
    val text: String = "",
    val snapshotText: String? = null,
    val scheduleMinutes: Int = 60,
    val enabled: Boolean = true,
    val lastAttemptAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val warning: String? = null,
    val createdAt: Long,
)

@Serializable
data class BackupRoutingList(
    val id: String,
    val name: String,
    val kind: String,
    val action: String = "PROXY",
    val sourceUrl: String = "",
    val priority: Int = 100,
    val enabled: Boolean = true,
    val lastSuccessAt: Long? = null,
    val warning: String? = null,
    val values: List<String> = emptyList(),
)

@Serializable
data class BackupApp(
    val packageName: String,
    val label: String,
    val selected: Boolean,
)

@Serializable
data class BackupSettings(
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

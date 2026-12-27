package com.genzo.vpn.data

import androidx.room.withTransaction
import com.genzo.vpn.config.ProfileParser
import com.genzo.vpn.routing.RoutingKind
import com.genzo.vpn.routing.RoutingParser
import com.genzo.vpn.security.BackupApp
import com.genzo.vpn.security.BackupDocument
import com.genzo.vpn.security.BackupProfile
import com.genzo.vpn.security.BackupRoutingList
import com.genzo.vpn.security.BackupSettings
import com.genzo.vpn.security.BackupSource
import com.genzo.vpn.security.SecureBackup
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import java.util.UUID

private val backupJson = Json { encodeDefaults = true }

suspend fun GenzoRepository.exportBackup(password: String): String {
    val profileItems = database.profileDao().observe().first().map { entity ->
        BackupProfile(
            id = entity.id,
            name = entity.name,
            protocol = entity.protocol,
            host = entity.host,
            port = entity.port,
            rawInput = secureStore.decrypt(entity.encryptedPayload),
            sourceId = entity.sourceId,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            latencyMs = entity.latencyMs,
            latencyStatus = entity.latencyStatus,
            lastTestedAt = entity.lastTestedAt,
        )
    }
    val sourceItems = mutableListOf<BackupSource>()
    database.sourceDao().observe().first().forEach { entity ->
        val snapshot = database.snapshotDao().bySource(entity.id)
        sourceItems += BackupSource(
            id = entity.id,
            name = entity.name,
            type = entity.type,
            url = entity.url,
            text = if (entity.encryptedText.isBlank()) "" else secureStore.decrypt(entity.encryptedText),
            snapshotText = snapshot?.let { secureStore.decrypt(it.encryptedText) },
            scheduleMinutes = entity.scheduleMinutes,
            enabled = entity.enabled,
            lastAttemptAt = entity.lastAttemptAt,
            lastSuccessAt = entity.lastSuccessAt,
            warning = entity.warning,
            createdAt = entity.createdAt,
        )
    }
    val routingItems = mutableListOf<BackupRoutingList>()
    database.routingListDao().observe().first().forEach { entity ->
        routingItems += BackupRoutingList(
            id = entity.id,
            name = entity.name,
            kind = entity.kind,
            action = entity.action,
            sourceUrl = entity.sourceUrl,
            priority = entity.priority,
            enabled = entity.enabled,
            lastSuccessAt = entity.lastSuccessAt,
            warning = entity.lastWarning,
            values = database.routingRuleDao().byList(entity.id).map { it.value },
        )
    }
    val document = BackupDocument(
        profiles = profileItems,
        sources = sourceItems,
        routingLists = routingItems,
        apps = database.appPermissionDao().observe().first().map {
            BackupApp(it.packageName, it.label, it.selected)
        },
        settings = settings().let {
            BackupSettings(
                darkMode = it.darkMode,
                ipv6Enabled = it.ipv6Enabled,
                splitTunnel = it.splitTunnel,
                killSwitch = it.killSwitch,
                appFilterMode = it.appFilterMode,
                dnsMode = it.dnsMode,
                customDnsUrl = it.customDnsUrl,
                dnsThroughProxy = it.dnsThroughProxy,
                defaultOutbound = it.defaultOutbound,
                latencyUrl = it.latencyUrl,
                latencyTimeoutMs = it.latencyTimeoutMs,
                backgroundImageUri = it.backgroundImageUri,
            )
        },
    )
    return SecureBackup.encrypt(backupJson.encodeToString(BackupDocument.serializer(), document), password)
}

suspend fun GenzoRepository.importBackup(encoded: String, password: String): ImportResult {
    val document = backupJson.decodeFromString(
        BackupDocument.serializer(),
        SecureBackup.decrypt(encoded, password),
    )
    require(document.format == 1) { "Неподдерживаемая версия копии" }
    // Validate everything before opening the write transaction.
    document.profiles.forEach { profile -> ProfileParser.parseRequired(profile.rawInput) }
    document.routingLists.forEach { list ->
        require(list.kind in RoutingKind.entries.map { it.name }) { "Некорректный тип правила в копии" }
        list.values.forEach { value ->
            require(RoutingParser.parseLine(value, RoutingKind.valueOf(list.kind)) != null) {
                "Некорректное правило в копии"
            }
        }
    }
    val now = System.currentTimeMillis()
    database.withTransaction {
        database.profileDao().clear()
        database.sourceDao().clear()
        database.snapshotDao().clear()
        database.routingRuleDao().clear()
        database.routingListDao().clear()
        database.appPermissionDao().clear()
        database.settingsDao().clear()
        database.latencyResultDao().clear()

        document.profiles.forEach { profile ->
            database.profileDao().insert(
                ProfileEntity(
                    id = profile.id,
                    name = profile.name,
                    protocol = profile.protocol,
                    host = profile.host,
                    port = profile.port,
                    encryptedPayload = secureStore.encrypt(profile.rawInput),
                    sourceId = profile.sourceId,
                    createdAt = profile.createdAt,
                    updatedAt = profile.updatedAt,
                    latencyMs = profile.latencyMs,
                    latencyStatus = profile.latencyStatus,
                    lastTestedAt = profile.lastTestedAt,
                ),
            )
            if (profile.lastTestedAt != null || profile.latencyStatus != "IDLE") {
                database.latencyResultDao().insert(
                    LatencyResultEntity(
                        profileId = profile.id,
                        latencyMs = profile.latencyMs,
                        status = profile.latencyStatus,
                        testedAt = profile.lastTestedAt ?: profile.updatedAt,
                    ),
                )
            }
        }
        document.sources.forEach { source ->
            database.sourceDao().insert(
                SourceEntity(
                    id = source.id,
                    name = source.name,
                    type = source.type,
                    url = source.url,
                    encryptedText = secureStore.encrypt(source.text),
                    scheduleMinutes = source.scheduleMinutes,
                    enabled = source.enabled,
                    lastAttemptAt = source.lastAttemptAt,
                    lastSuccessAt = source.lastSuccessAt,
                    lastError = null,
                    warning = source.warning,
                    createdAt = source.createdAt,
                ),
            )
            source.snapshotText?.let { snapshot ->
                database.snapshotDao().insert(
                    SourceSnapshotEntity(
                        sourceId = source.id,
                        encryptedText = secureStore.encrypt(snapshot),
                        profileCount = document.profiles.count { it.sourceId == source.id },
                        updatedAt = source.lastSuccessAt ?: now,
                    ),
                )
            }
        }
        document.routingLists.forEach { list ->
            database.routingListDao().insert(
                RoutingListEntity(
                    id = list.id,
                    name = list.name,
                    kind = list.kind,
                    action = list.action,
                    sourceUrl = list.sourceUrl,
                    priority = list.priority,
                    enabled = list.enabled,
                    entryCount = list.values.size,
                    lastSuccessAt = list.lastSuccessAt,
                    lastWarning = list.warning,
                ),
            )
            database.routingRuleDao().insert(
                list.values.distinct().map { value ->
                    RoutingRuleEntity(
                        id = UUID.nameUUIDFromBytes((list.id + ":" + value).toByteArray()).toString(),
                        listId = list.id,
                        value = value,
                    )
                },
            )
        }
        if (document.apps.isNotEmpty()) {
            database.appPermissionDao().insert(
                document.apps.map { AppPermissionEntity(it.packageName, it.label, it.selected) },
            )
        }
        document.settings?.let { settings ->
            database.settingsDao().insert(
                AppSettingsEntity(
                    darkMode = settings.darkMode,
                    ipv6Enabled = settings.ipv6Enabled,
                    splitTunnel = settings.splitTunnel,
                    killSwitch = settings.killSwitch,
                    appFilterMode = settings.appFilterMode,
                    dnsMode = settings.dnsMode,
                    customDnsUrl = settings.customDnsUrl,
                    dnsThroughProxy = settings.dnsThroughProxy,
                    defaultOutbound = settings.defaultOutbound,
                    latencyUrl = settings.latencyUrl,
                    latencyTimeoutMs = settings.latencyTimeoutMs,
                    backgroundImageUri = settings.backgroundImageUri,
                ),
            )
        }
    }
    return ImportResult(document.profiles.size)
}

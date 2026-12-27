package com.genzo.vpn.data

import android.content.Context
import androidx.room.withTransaction
import com.genzo.vpn.config.CoreSettings
import com.genzo.vpn.config.ParsedImport
import com.genzo.vpn.config.ParsedProfile
import com.genzo.vpn.config.ProfileFormatException
import com.genzo.vpn.config.ProfileParser
import com.genzo.vpn.config.RoutingRuleGroup
import com.genzo.vpn.routing.ParsedRoutingRule
import com.genzo.vpn.routing.RoutingAction
import com.genzo.vpn.routing.RoutingKind
import com.genzo.vpn.routing.RoutingParser
import com.genzo.vpn.security.SecureStore
import com.genzo.vpn.sources.FetchedDocument
import com.genzo.vpn.sources.GithubUrl
import com.genzo.vpn.sources.HttpSourceFetcher
import com.genzo.vpn.sources.SourceFetchException
import com.genzo.vpn.sources.sourceWarning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.util.UUID

class GenzoRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    internal val database: GenzoDatabase = GenzoDatabase.get(context)
    internal val secureStore: SecureStore = SecureStore(context)
    private val fetcher = HttpSourceFetcher()
    private val sourceUpdateMutex = Mutex()
    private val settingsMutex = Mutex()

    val profiles: Flow<List<ProfileEntity>> get() = database.profileDao().observe()
    val sources: Flow<List<SourceEntity>> get() = database.sourceDao().observe()
    val routingLists: Flow<List<RoutingListEntity>> get() = database.routingListDao().observe()
    val apps: Flow<List<AppPermissionEntity>> get() = database.appPermissionDao().observe()
    val latencyResults: Flow<List<LatencyResultEntity>> get() = database.latencyResultDao().observe()
    val settingsFlow: Flow<AppSettingsEntity?> get() = database.settingsDao().observe()

    suspend fun settings(): AppSettingsEntity =
        database.settingsDao().get() ?: AppSettingsEntity().also { database.settingsDao().insert(it) }

    suspend fun updateSettings(transform: (AppSettingsEntity) -> AppSettingsEntity) = settingsMutex.withLock {
        val current = settings()
        database.settingsDao().update(transform(current).copy(id = 1))
    }

    suspend fun addManual(text: String): ImportResult {
        val parsed = ProfileParser.parse(text)
        if (parsed.profiles.isEmpty()) throw ProfileFormatException(parsed.errors.firstOrNull() ?: "Не найдено профилей")
        val now = System.currentTimeMillis()
        parsed.profiles.forEach { profile ->
            database.profileDao().insert(
                ProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = profile.name,
                    protocol = profile.protocol,
                    host = profile.host,
                    port = profile.port,
                    encryptedPayload = secureStore.encrypt(profile.rawInput),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        return ImportResult(parsed.profiles.size, parsed.errors)
    }

    suspend fun importText(name: String, text: String): ImportResult {
        val parsed = ProfileParser.parse(text)
        if (parsed.profiles.isEmpty()) throw ProfileFormatException(parsed.errors.firstOrNull() ?: "Не найдено профилей")
        val source = SourceEntity(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "Текстовый импорт" },
            type = SourceTypes.TEXT,
            encryptedText = secureStore.encrypt(text),
            warning = sourceWarning("", null),
        )
        commitSource(source, text, parsed)
        return ImportResult(parsed.profiles.size, parsed.errors)
    }

    suspend fun addSource(name: String, type: String, url: String, scheduleMinutes: Int): String =
        sourceUpdateMutex.withLock {
            addSourceLocked(name, type, url, scheduleMinutes)
        }

    private suspend fun addSourceLocked(name: String, type: String, url: String, scheduleMinutes: Int): String {
        SourceTypes.validate(type)
        require(name.isNotBlank()) { "Название источника не может быть пустым" }
        require(scheduleMinutes in 15..7 * 24 * 60) { "Интервал должен быть от 15 минут до 7 дней" }
        validateRemoteUrl(url)
        val source = SourceEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            type = type,
            url = url.trim(),
            scheduleMinutes = scheduleMinutes,
            warning = sourceWarning(url.trim(), null),
        )
        database.sourceDao().insert(source)
        return source.id
    }

    suspend fun downloadGithub(url: String): SourceUpdateResult {
        val target = GithubUrl.parse(url)
        val existing = database.sourceDao().observe().first().firstOrNull {
            it.type == SourceTypes.GITHUB_REPO && it.url == target.url
        }
        val sourceId = existing?.id ?: addSource(
            name = target.displayName,
            type = SourceTypes.GITHUB_REPO,
            url = target.url,
            scheduleMinutes = 60,
        )
        return updateSource(sourceId)
    }

    /**
     * Adds the user-supplied example once. The preference prevents a deleted
     * source from being recreated on every application start.
     */
    suspend fun ensureExampleGithubSource(): SourceUpdateResult? {
        val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val existing = database.sourceDao().observe().first().firstOrNull {
            it.type == SourceTypes.GITHUB_REPO && it.url == EXAMPLE_GITHUB_URL
        }
        if (existing != null) {
            preferences.edit().putBoolean(EXAMPLE_SOURCE_ADDED, true).apply()
            // A previous process may have been interrupted before the first
            // successful import. Retry it instead of leaving an empty source.
            return if (existing.lastSuccessAt == null || existing.lastError != null) {
                updateSource(existing.id)
            } else {
                null
            }
        }
        if (preferences.getBoolean(EXAMPLE_SOURCE_ADDED, false)) return null

        val sourceId = addSource(
            name = "GitHub: igareck/vpn-configs-for-russia",
            type = SourceTypes.GITHUB_REPO,
            url = EXAMPLE_GITHUB_URL,
            scheduleMinutes = 60,
        )
        preferences.edit().putBoolean(EXAMPLE_SOURCE_ADDED, true).apply()
        return updateSource(sourceId)
    }

    /**
     * Adds public subscription URLs published by the oweng project once. Raw
     * URLs avoid repository-wide parsing of non-subscription documents.
     */
    suspend fun ensureOwengSources(): List<SourceUpdateResult> = sourceUpdateMutex.withLock {
        val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        if (preferences.getBoolean(OWENG_SOURCES_ADDED, false)) return@withLock emptyList()
        val results = OWENG_SUBSCRIPTION_URLS.map { url ->
            val existing = database.sourceDao().observe().first().firstOrNull {
                it.url == url
            }
            val sourceId = existing?.id ?: addSourceLocked(
                name = url.substringAfterLast('/').ifBlank { "oweng subscription" },
                type = SourceTypes.GITHUB_REPO,
                url = url,
                scheduleMinutes = 60,
            )
            updateSourceLocked(sourceId)
        }
        preferences.edit().putBoolean(OWENG_SOURCES_ADDED, true).apply()
        return results
    }

    suspend fun updateSource(sourceId: String): SourceUpdateResult = withContext(Dispatchers.IO) {
        sourceUpdateMutex.withLock { updateSourceLocked(sourceId) }
    }

    private suspend fun updateSourceLocked(sourceId: String): SourceUpdateResult {
        val source = database.sourceDao().byId(sourceId)
            ?: return SourceUpdateResult(sourceId, "Источник", false, error = "Источник не найден")
        if (source.type == SourceTypes.MANUAL) {
            return SourceUpdateResult(sourceId, source.name, false, error = "Ручной профиль не требует обновления")
        }
        return try {
            val text: String
            val parsed: ParsedImport
            if (source.type == SourceTypes.TEXT) {
                text = secureStore.decrypt(source.encryptedText)
                parsed = ProfileParser.parse(text)
            } else {
                val documents = withContext(Dispatchers.IO) {
                    fetcher.fetchDocuments(HttpSourceFetcher.SourceDescriptor(source.url))
                }
                text = documents.joinToString("\n") { it.text }
                parsed = parseDocuments(documents)
            }
            if (parsed.profiles.isEmpty()) {
                throw SourceFetchException(parsed.errors.firstOrNull() ?: "Источник не содержит поддерживаемых профилей")
            }
            val count = commitSource(source, text, parsed)
            SourceUpdateResult(sourceId, source.name, true, profileCount = count)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            recordSourceFailure(source, error)
            SourceUpdateResult(sourceId, source.name, false, error = sanitizeError(error))
        }
    }

    suspend fun updateAllSources(): List<SourceUpdateResult> = withContext(Dispatchers.IO) {
        sourceUpdateMutex.withLock {
            database.sourceDao().enabled().filter { it.type != SourceTypes.MANUAL }
                .map { updateSourceLocked(it.id) }
        }
    }

    suspend fun deleteSource(sourceId: String) = sourceUpdateMutex.withLock {
        database.withTransaction {
            database.profileDao().deleteBySource(sourceId)
            database.snapshotDao().deleteBySource(sourceId)
            database.sourceDao().deleteById(sourceId)
        }
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) = sourceUpdateMutex.withLock {
        database.sourceDao().byId(sourceId)?.let { source ->
            database.sourceDao().update(source.copy(enabled = enabled))
        }
    }

    suspend fun updateSourceSchedule(sourceId: String, scheduleMinutes: Int) = sourceUpdateMutex.withLock {
        require(scheduleMinutes in 15..7 * 24 * 60) { "Некорректный интервал обновления" }
        database.sourceDao().byId(sourceId)?.let { source ->
            database.sourceDao().update(source.copy(scheduleMinutes = scheduleMinutes))
        }
    }

    suspend fun profileById(id: String): ProfileEntity? = database.profileDao().byId(id)

    suspend fun deleteProfile(id: String) = database.profileDao().deleteById(id)

    suspend fun routingRuleText(listId: String): String =
        database.routingRuleDao().byList(listId).joinToString("\n") { it.value }

    suspend fun parsedProfile(entity: ProfileEntity): ParsedProfile {
        val raw = secureStore.decrypt(entity.encryptedPayload)
        val parsed = ProfileParser.parseRequired(raw)
        return parsed.firstOrNull { it.rawInput == raw } ?: parsed.first()
    }

    suspend fun coreSettings(): CoreSettings {
        val settings = settings()
        val selectedApps = database.appPermissionDao().observe().first().filter { it.selected }.map { it.packageName }
        val ownPackage = appContext.packageName
        return CoreSettings(
            ipv6Enabled = settings.ipv6Enabled,
            splitTunnel = settings.splitTunnel,
            killSwitch = settings.killSwitch,
            dnsMode = settings.dnsMode,
            customDnsUrl = settings.customDnsUrl,
            dnsThroughProxy = settings.dnsThroughProxy,
            defaultOutbound = settings.defaultOutbound,
            appFilterMode = settings.appFilterMode,
            includePackages = if (settings.appFilterMode == "WHITE") (selectedApps + ownPackage).distinct() else emptyList(),
            excludePackages = if (settings.appFilterMode == "BLACK") selectedApps - ownPackage else emptyList(),
        )
    }

    suspend fun routingGroups(): List<RoutingRuleGroup> {
        val lists = database.routingListDao().observe().first().filter { it.enabled }
        return lists.mapNotNull { list ->
            val values = database.routingRuleDao().byList(list.id).mapNotNull { rule ->
                normalizeStoredRule(list.kind, rule.value)
            }.distinct()
            if (values.isEmpty()) null else RoutingRuleGroup(
                kind = list.kind,
                values = values,
                priority = list.priority,
                action = list.action,
            )
        }
    }

    suspend fun saveLatencyResult(
        profileId: String,
        latencyMs: Int?,
        status: String,
        error: String? = null,
    ) {
        require(status in setOf("IDLE", "TESTING", "SUCCESS", "FAILED", "CANCELLED"))
        val now = System.currentTimeMillis()
        database.profileDao().updateLatency(profileId, latencyMs, status, now)
        database.latencyResultDao().insert(
            LatencyResultEntity(
                profileId = profileId,
                latencyMs = latencyMs,
                status = status,
                testedAt = now,
                error = error?.let(::sanitizeErrorMessage),
            ),
        )
    }

    suspend fun addRoutingList(
        name: String,
        kind: String,
        action: String,
        sourceUrl: String,
        priority: Int,
    ): String {
        require(name.isNotBlank()) { "Название списка не может быть пустым" }
        require(kind in RoutingKind.entries.map { it.name }) { "Неизвестный тип правила" }
        require(action in RoutingAction.entries.map { it.name }) { "Неизвестное действие правила" }
        if (sourceUrl.isNotBlank()) validateRemoteUrl(sourceUrl)
        val list = RoutingListEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            kind = kind,
            action = action,
            sourceUrl = sourceUrl.trim(),
            priority = priority,
            lastWarning = sourceWarning(sourceUrl.trim(), null),
        )
        database.routingListDao().insert(list)
        return list.id
    }

    suspend fun updateRoutingList(list: RoutingListEntity) {
        require(list.kind in RoutingKind.entries.map { it.name })
        require(list.action in RoutingAction.entries.map { it.name })
        database.routingListDao().update(list)
    }

    suspend fun deleteRoutingList(listId: String) = database.withTransaction {
        database.routingRuleDao().deleteByList(listId)
        database.routingListDao().deleteById(listId)
    }

    suspend fun replaceRoutingRules(listId: String, text: String): RoutingUpdateResult {
        val list = database.routingListDao().byId(listId) ?: throw IllegalArgumentException("Список не найден")
        return commitRoutingRules(list, text, fromUrl = false)
    }

    suspend fun updateRoutingListFromUrl(listId: String): RoutingUpdateResult {
        val list = database.routingListDao().byId(listId) ?: throw IllegalArgumentException("Список не найден")
        if (list.sourceUrl.isBlank()) throw IllegalArgumentException("У списка не указан URL")
        return try {
            val text = withContext(Dispatchers.IO) {
                fetcher.fetch(HttpSourceFetcher.SourceDescriptor(list.sourceUrl)).text
            }
            commitRoutingRules(list, text, fromUrl = true)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            database.routingListDao().update(
                list.copy(lastAttemptAt = System.currentTimeMillis(), lastError = sanitizeError(error)),
            )
            throw SourceFetchException(sanitizeError(error))
        }
    }

    suspend fun saveInstalledApps(items: List<AppPermissionEntity>) {
        if (items.isNotEmpty()) database.appPermissionDao().insert(items)
    }

    suspend fun setAppSelected(packageName: String, selected: Boolean) {
        database.appPermissionDao().observe().first().firstOrNull { it.packageName == packageName }?.let { app ->
            database.appPermissionDao().update(app.copy(selected = selected))
        }
    }

    private fun parseDocuments(documents: List<FetchedDocument>): ParsedImport {
        val profiles = mutableListOf<ParsedProfile>()
        val errors = mutableListOf<String>()
        documents.forEach { document ->
            if (document.text.isBlank()) {
                errors += "${document.path}: пустой файл"
                return@forEach
            }
            val parsed = ProfileParser.parse(document.text)
            profiles += parsed.profiles
            parsed.errors.forEach { errors += "${document.path}: $it" }
            if (parsed.profiles.isEmpty() && parsed.errors.isEmpty()) {
                errors += "${document.path}: не содержит поддерживаемых профилей"
            }
        }
        return ParsedImport(profiles, errors)
    }

    private suspend fun commitSource(source: SourceEntity, text: String, parsed: ParsedImport): Int {
        val now = System.currentTimeMillis()
        val warningParts = mutableListOf<String>()
        sourceWarning(source.url, now)?.let(warningParts::add)
        if (parsed.errors.isNotEmpty()) warningParts += "Пропущено строк: ${parsed.errors.size}"
        val entities = parsed.profiles.map { profile ->
            ProfileEntity(
                id = UUID.nameUUIDFromBytes((source.id + ":" + profile.rawInput).toByteArray()).toString(),
                name = profile.name,
                protocol = profile.protocol,
                host = profile.host,
                port = profile.port,
                encryptedPayload = secureStore.encrypt(profile.rawInput),
                sourceId = source.id,
                createdAt = now,
                updatedAt = now,
            )
        }
        database.withTransaction {
            database.profileDao().deleteBySource(source.id)
            database.profileDao().insert(entities)
            database.snapshotDao().insert(
                SourceSnapshotEntity(
                    sourceId = source.id,
                    encryptedText = secureStore.encrypt(text),
                    profileCount = entities.size,
                    updatedAt = now,
                ),
            )
            database.sourceDao().insert(
                source.copy(
                    encryptedText = if (source.type == SourceTypes.TEXT) secureStore.encrypt(text) else source.encryptedText,
                    lastAttemptAt = now,
                    lastSuccessAt = now,
                    lastError = null,
                    warning = warningParts.takeIf { it.isNotEmpty() }?.joinToString("; "),
                ),
            )
        }
        return entities.size
    }

    private suspend fun recordSourceFailure(source: SourceEntity, error: Exception) {
        database.sourceDao().update(
            source.copy(
                lastAttemptAt = System.currentTimeMillis(),
                lastError = sanitizeError(error),
                warning = sourceWarning(source.url, source.lastSuccessAt),
            ),
        )
    }

    private suspend fun commitRoutingRules(
        list: RoutingListEntity,
        text: String,
        fromUrl: Boolean,
    ): RoutingUpdateResult {
        val parsed = RoutingParser.parse(text, RoutingKind.valueOf(list.kind))
        val mapped = parsed.rules.mapNotNull { rule -> normalizeParsedRule(list.kind, rule) }
        val invalid = parsed.invalid + (parsed.rules.size - mapped.size)
        if (fromUrl && mapped.isEmpty()) throw SourceFetchException("URL не содержит корректных правил")
        val newValues = mapped.distinct()
        val oldValues = database.routingRuleDao().byList(list.id).map { it.value }.toSet()
        val newSet = newValues.toSet()
        val result = RoutingUpdateResult(
            added = newSet.count { it !in oldValues },
            removed = oldValues.count { it !in newSet },
            unchanged = oldValues.count { it in newSet },
            invalid = invalid,
        )
        val now = System.currentTimeMillis()
        database.withTransaction {
            database.routingRuleDao().deleteByList(list.id)
            database.routingRuleDao().insert(
                newValues.map { value ->
                    RoutingRuleEntity(
                        id = UUID.nameUUIDFromBytes((list.id + ":" + value).toByteArray()).toString(),
                        listId = list.id,
                        value = value,
                    )
                },
            )
            database.routingListDao().update(
                list.copy(
                    entryCount = newValues.size,
                    lastAttemptAt = now,
                    lastSuccessAt = now,
                    lastError = null,
                    lastWarning = if (invalid > 0) "Пропущено некорректных строк: $invalid" else null,
                ),
            )
        }
        return result
    }

    private fun normalizeParsedRule(kind: String, rule: ParsedRoutingRule): String? = when (kind) {
        RoutingKind.DOMAIN.name -> rule.value.takeIf { rule.kind == RoutingKind.DOMAIN }
        RoutingKind.IP.name -> rule.value.takeIf { rule.kind == RoutingKind.IP }
        RoutingKind.CIDR.name -> when (rule.kind) {
            RoutingKind.CIDR -> rule.value
            RoutingKind.IP -> if (rule.value.contains(':')) rule.value + "/128" else rule.value + "/32"
            else -> null
        }
        else -> null
    }

    private fun normalizeStoredRule(kind: String, value: String): String? = when (kind) {
        RoutingKind.CIDR.name -> if (value.contains('/')) value else if (value.contains(':')) value + "/128" else value + "/32"
        else -> value
    }

    private fun validateRemoteUrl(url: String) {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
            ?: throw IllegalArgumentException("Укажите корректный HTTP(S) URL")
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) {
            "Укажите корректный HTTP(S) URL"
        }
        require(uri.userInfo == null) { "URL с встроенными учётными данными не поддерживается" }
    }

    private fun sanitizeError(error: Throwable): String =
        sanitizeErrorMessage(error.message ?: error.javaClass.simpleName)

    private fun sanitizeErrorMessage(message: String): String = message
        .replace(Regex("(?i)(password|uuid|token|secret|key)\\s*[:=]\\s*[^\\s,}&]+"), "$1=[skryto]")
        .replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s]+"), "[URL skryto]")
        .take(240)

    companion object {
        const val EXAMPLE_GITHUB_URL = "https://github.com/igareck/vpn-configs-for-russia"
        private const val PREFERENCES_NAME = "genzo_internal"
        private const val EXAMPLE_SOURCE_ADDED = "example_github_source_added"
        private const val OWENG_SOURCES_ADDED = "oweng_sources_added"
        private val OWENG_SUBSCRIPTION_URLS = listOf(
            // The repository source above already loads the other igareck
            // subscription files. These two are filtered out by its name-based
            // repository document selection, so load them explicitly.
            "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/WHITE-CIDR-RU-all.txt",
            "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/BLACK_SS+All_RUS.txt",
            "https://raw.githubusercontent.com/zieng2/wl/main/vless_universal.txt",
            "https://raw.githubusercontent.com/RKPchannel/RKP_bypass_configs/main/whitelist.txt",
            "https://raw.githubusercontent.com/RKPchannel/RKP_bypass_configs/main/blacklist.txt",
        ) + (1..9).map {
            "https://raw.githubusercontent.com/whoahaow/rjsxrd/refs/heads/main/githubmirror/bypass/bypass-$it.txt"
        }

        @Volatile
        private var instance: GenzoRepository? = null

        fun get(context: Context): GenzoRepository = instance ?: synchronized(this) {
            instance ?: GenzoRepository(context).also { instance = it }
        }
    }
}

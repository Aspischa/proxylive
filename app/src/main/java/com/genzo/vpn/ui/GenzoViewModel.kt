package com.genzo.vpn.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.genzo.vpn.core.CoreServiceClient
import com.genzo.vpn.core.CoreStateHolder
import com.genzo.vpn.data.AppPermissionEntity
import com.genzo.vpn.data.AppSettingsEntity
import com.genzo.vpn.data.GenzoRepository
import com.genzo.vpn.data.RoutingListEntity
import com.genzo.vpn.data.SourceTypes
import com.genzo.vpn.data.exportBackup
import com.genzo.vpn.diagnostics.ExitDiagnostics
import com.genzo.vpn.diagnostics.ExitReport
import com.genzo.vpn.data.importBackup
import com.genzo.vpn.latency.LatencyChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

class GenzoViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = GenzoRepository.get(application)
    val coreClient = CoreServiceClient(application)
    val coreState = CoreStateHolder.state
    val latencyChecker = LatencyChecker(application, repository, coreClient, viewModelScope)
    val latencyProgress = latencyChecker.progress

    val profiles = repository.profiles.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val sources = repository.sources.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val routingLists = repository.routingLists.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val apps = repository.apps.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val settings = repository.settingsFlow.map { it ?: AppSettingsEntity() }
        .stateIn(viewModelScope, SharingStarted.Lazily, AppSettingsEntity())

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _diagnostic = MutableStateFlow<ExitReport?>(null)
    /** Report about the last abnormal exit (crash, native crash, ANR), shown once until dismissed. */
    val diagnostic = _diagnostic.asStateFlow()
    private val activeSourceUpdates = AtomicInteger(0)
    private val _sourceUpdateRunning = MutableStateFlow(false)
    val sourceUpdateRunning = _sourceUpdateRunning.asStateFlow()
    private val _vpnPermissionIntent = MutableStateFlow<Intent?>(null)
    val vpnPermissionIntent = _vpnPermissionIntent.asStateFlow()
    private var selectedProfileId: String? = null

    fun clearMessage() { _message.value = null }

    fun dismissDiagnostic() {
        val report = _diagnostic.value ?: return
        _diagnostic.value = null
        val timestamp = report.timestamp
        if (timestamp != null) {
            ExitDiagnostics.markSeen(getApplication<Application>(), timestamp)
        } else {
            runCatching { java.io.File(getApplication<Application>().filesDir, com.genzo.vpn.GenzoApplication.CRASH_FILE).delete() }
        }
    }

    private fun lastJvmCrashReport(): ExitReport? {
        val file = java.io.File(getApplication<Application>().filesDir, com.genzo.vpn.GenzoApplication.CRASH_FILE)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrDefault("")
        return ExitReport(timestamp = null, text = "Необработанное исключение Java:\n$text")
    }
    fun consumeVpnPermissionIntent() { _vpnPermissionIntent.value = null }

    fun addManual(text: String) = launchAction {
        val result = repository.addManual(text)
        _message.value = "Добавлено профилей: ${result.count}" +
            if (result.errors.isEmpty()) "" else "; пропущено: ${result.errors.size}"
    }

    fun importText(name: String, text: String) = launchAction {
        val result = repository.importText(name, text)
        _message.value = "Импортировано из текста: ${result.count}" +
            if (result.errors.isEmpty()) "" else "; пропущено строк: ${result.errors.size}"
    }

    fun deleteProfile(id: String) = launchAction {
        if (coreState.value.profileId == id) coreClient.disconnect()
        repository.deleteProfile(id)
        _message.value = "Профиль удалён"
    }

    fun addSource(name: String, type: String, url: String, scheduleMinutes: Int) = launchAction {
        val id = repository.addSource(name, type, url, scheduleMinutes)
        _message.value = "Источник добавлен: $id"
    }

    fun updateSource(id: String) = launchSourceUpdate {
        val result = repository.updateSource(id)
        _message.value = if (result.success) "Обновлено профилей: ${result.profileCount}" else result.error
    }

    fun updateAllSources() = launchSourceUpdate {
        val results = repository.updateAllSources()
        val failed = results.count { !it.success }
        _message.value = "Обновлено источников: ${results.size - failed}; ошибок: $failed. Рабочие snapshots сохранены."
    }

    fun downloadGithub(url: String) = launchSourceUpdate {
        val result = repository.downloadGithub(url)
        _message.value = if (result.success) {
            "GitHub: импортировано профилей: ${result.profileCount}"
        } else {
            "GitHub: ${result.error ?: "обновление не выполнено"}; предыдущие конфигурации не удалены"
        }
    }

    fun updateGithubSources() = launchSourceUpdate {
        val results = sources.value.filter { it.type == SourceTypes.GITHUB_REPO }
            .map { repository.updateSource(it.id) }
        val failed = results.count { !it.success }
        _message.value = "GitHub: обновлено ${results.size - failed}; ошибок: $failed."
    }

    fun deleteSource(id: String) = launchAction {
        repository.deleteSource(id)
        _message.value = "Источник и его профили удалены"
    }

    fun setSourceEnabled(id: String, enabled: Boolean) = launchAction {
        repository.setSourceEnabled(id, enabled)
    }

    fun updateSourceSchedule(id: String, minutes: Int) = launchAction {
        repository.updateSourceSchedule(id, minutes)
    }

    fun pingAllServers() = launchAction {
        latencyChecker.start(repository.profiles.first())
    }

    fun startLatencyTest(profileId: String) = launchAction {
        val profiles = repository.profiles.first().filter { it.id == profileId }
        latencyChecker.start(profiles)
    }

    fun cancelLatencyTest() = latencyChecker.cancel()

    fun connect(profileId: String) {
        selectedProfileId = profileId
        val intent = coreClient.connect(profileId)
        if (intent != null) _vpnPermissionIntent.value = intent
    }

    fun connectFastest() {
        val fastest = profiles.value
            .filter { it.latencyStatus == "SUCCESS" && it.latencyMs != null }
            .minByOrNull { it.latencyMs ?: Int.MAX_VALUE }
        if (fastest == null) _message.value = "Сначала выполните проверку задержки" else connect(fastest.id)
    }

    fun onVpnPermissionResult(granted: Boolean) {
        _vpnPermissionIntent.value = null
        val id = selectedProfileId
        if (granted && id != null) {
            coreClient.connect(id)
        } else {
            _message.value = "Разрешение VPN не предоставлено; Tunnel не запущен"
        }
    }

    fun disconnect() = coreClient.disconnect()

    fun updateSettings(transform: (AppSettingsEntity) -> AppSettingsEntity) = launchAction {
        repository.updateSettings(transform)
        _message.value = "Настройки сохранены"
    }

    fun setBackgroundImage(uri: String?) = launchAction {
        repository.updateSettings { it.copy(backgroundImageUri = uri.orEmpty()) }
        _message.value = if (uri.isNullOrBlank()) "Стандартный фон восстановлен" else "Фон сохранён"
    }

    fun refreshApps() = launchAction {
        val selectedPackages = repository.apps.first().filter { it.selected }.map { it.packageName }.toSet()
        val installed = withContext(Dispatchers.IO) {
            val manager = getApplication<Application>().packageManager
            manager.getInstalledApplications(PackageManager.GET_META_DATA).map { info ->
                AppPermissionEntity(
                    packageName = info.packageName,
                    label = info.loadLabel(manager).toString(),
                    selected = info.packageName in selectedPackages,
                )
            }
        }
        repository.saveInstalledApps(installed)
        _message.value = "Найдено приложений: ${installed.size}"
    }

    fun setAppSelected(packageName: String, selected: Boolean) = launchAction {
        repository.setAppSelected(packageName, selected)
    }

    fun addRoutingList(name: String, kind: String, action: String, sourceUrl: String, priority: Int) = launchAction {
        repository.addRoutingList(name, kind, action, sourceUrl, priority)
        _message.value = "Список маршрутизации добавлен"
    }

    fun updateRoutingList(list: RoutingListEntity) = launchAction {
        repository.updateRoutingList(list)
        _message.value = "Правила сохранены"
    }

    fun deleteRoutingList(id: String) = launchAction {
        repository.deleteRoutingList(id)
        _message.value = "Список удалён"
    }

    suspend fun routingRuleText(id: String): String = repository.routingRuleText(id)

    fun replaceRoutingRules(id: String, text: String) = launchAction {
        val result = repository.replaceRoutingRules(id, text)
        _message.value = "Правил: +${result.added}/−${result.removed}; без изменений: ${result.unchanged}; ошибочных строк: ${result.invalid}"
    }

    fun updateRoutingFromUrl(id: String) = launchAction {
        val result = repository.updateRoutingListFromUrl(id)
        _message.value = "URL обновлён: +${result.added}/−${result.removed}; без изменений: ${result.unchanged}; ошибочных строк: ${result.invalid}"
    }

    fun exportRoutingRulesToUri(uri: android.net.Uri, listId: String) = launchAction {
        val text = repository.routingRuleText(listId)
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use {
            it.write(text.toByteArray(Charsets.UTF_8))
        } ?: error("Не удалось открыть файл для экспорта")
        _message.value = "Правила экспортированы"
    }

    fun importRoutingRulesFromUri(uri: android.net.Uri, listId: String) = launchAction {
        val text = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
            it.bufferedReader().readText()
        } ?: error("Не удалось прочитать файл правил")
        val result = repository.replaceRoutingRules(listId, text)
        _message.value = "Правил: +${result.added}/−${result.removed}; без изменений: ${result.unchanged}; ошибочных строк: ${result.invalid}"
    }

    fun exportBackupToUri(uri: android.net.Uri, password: String) = launchAction {
        val encoded = repository.exportBackup(password)
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use {
            it.write(encoded.toByteArray(Charsets.UTF_8))
        } ?: error("Не удалось открыть файл для экспорта")
        _message.value = "Зашифрованная копия экспортирована"
    }

    fun importBackupFromUri(uri: android.net.Uri, password: String) = launchAction {
        val text = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
            it.bufferedReader().readText()
        } ?: error("Не удалось прочитать копию")
        val result = repository.importBackup(text, password)
        _message.value = "Копия импортирована; профилей: ${result.count}"
    }

    init {
        launchAction {
            _diagnostic.value = ExitDiagnostics.newestUnseenAbnormalExit(application) ?: lastJvmCrashReport()
        }
        launchSourceUpdate {
            val result = repository.ensureExampleGithubSource()
            if (result != null) {
                _message.value = if (result.success) {
                    "GitHub: добавлен источник; импортировано профилей: ${result.profileCount}"
                } else {
                    "GitHub: источник добавлен, но импорт не выполнен: ${result.error}"
                }
            }
        }
        launchSourceUpdate {
            val owengResults = repository.ensureOwengSources()
            if (owengResults.isNotEmpty()) {
                val imported = owengResults.sumOf { it.profileCount }
                val failed = owengResults.count { !it.success }
                _message.value = "oweng: источники добавлены; профилей: $imported; ошибок источников: $failed"
            }
        }
    }

    private fun launchSourceUpdate(block: suspend () -> Unit) = launchAction {
        activeSourceUpdates.incrementAndGet()
        _sourceUpdateRunning.value = true
        try {
            block()
        } finally {
            if (activeSourceUpdates.decrementAndGet() == 0) _sourceUpdateRunning.value = false
        }
    }

    private fun launchAction(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            _message.value = safeMessage(error)
        }
    }

    private fun safeMessage(error: Throwable): String = (error.message ?: error.javaClass.simpleName)
        .replace(Regex("(?i)(password|uuid|token|secret|key)\\s*[:=]\\s*[^\\s,}&]+"), "$1=[skryto]")
        .replace(Regex("(?i)\\\"(password|uuid|token|secret|key)\\\"\\s*:\\s*\\\"[^\\\"]*\\\""), "\"$1\":\"[skryto]\"")
        .replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s]+"), "[URL skryto]")
        .take(240)
}

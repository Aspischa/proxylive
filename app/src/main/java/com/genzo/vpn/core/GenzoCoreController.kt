package com.genzo.vpn.core

import android.content.Context
import com.genzo.vpn.BuildConfig
import com.genzo.vpn.config.CoreConfigValidator
import com.genzo.vpn.config.CoreSettings
import com.genzo.vpn.config.ParsedProfile
import com.genzo.vpn.config.SingBoxConfigBuilder
import com.genzo.vpn.data.GenzoRepository
import com.genzo.vpn.data.ProfileEntity
import com.genzo.vpn.diagnostics.Breadcrumbs
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class GenzoCoreController(
    context: Context,
    private val repository: GenzoRepository,
    private val platform: GenzoPlatformInterface,
) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var setupDone = false
    private var server: CommandServer? = null
    private var client: CommandClient? = null
    private var clientGeneration = 0
    private var proxyPort = 0
    private var currentTun = false
    private var stopping = false
    var onServiceStop: (() -> Unit)? = null

    private val serverHandler = object : CommandServerHandler {
        override fun serviceStop() {
            if (!stopping) onServiceStop?.invoke()
        }

        override fun serviceReload() = Unit
        override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
            setAvailable(false)
            setEnabled(false)
        }

        override fun setSystemProxyEnabled(enabled: Boolean) = Unit
        override fun triggerNativeCrash() = Unit
        override fun writeDebugMessage(message: String) = Unit
        override fun connectSSHAgent(): Int = -1
    }

    suspend fun start(entity: ProfileEntity, profile: ParsedProfile, tun: Boolean) = mutex.withLock {
        val settings = try {
            repository.coreSettings().also { CoreConfigValidator.validate(it) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            publish(
                CoreState(
                    status = CoreStatus.ERROR,
                    mode = if (tun) CoreMode.VPN else CoreMode.PROXY,
                    profileId = entity.id,
                    profileName = entity.name,
                    error = sanitizeCoreError(error),
                ),
            )
            return@withLock
        }
        platform.vpnService?.killSwitchEnabled = settings.killSwitch
        if (currentTun != tun) closeCore()
        stopping = false
        Breadcrumbs.log("core: start tun=$tun")
        publish(
            CoreState(
                status = CoreStatus.STARTING,
                mode = if (tun) CoreMode.VPN else CoreMode.PROXY,
                profileId = entity.id,
                profileName = entity.name,
                localProxyPort = proxyPort,
            ),
        )
        try {
            Breadcrumbs.log("core: ensureSetup")
            ensureSetup()
            if (proxyPort == 0) {
                proxyPort = Libbox.availablePort(20_000)
                require(proxyPort > 0) { "Не удалось выбрать локальный порт прокси" }
            }
            val config = SingBoxConfigBuilder.build(
                selected = profile,
                proxyPort = proxyPort,
                tun = tun,
                settings = settings,
                routingGroups = repository.routingGroups(),
            )
            Breadcrumbs.log("core: checkConfig")
            Libbox.checkConfig(config)
            if (server == null) {
                Breadcrumbs.log("core: newCommandServer")
                server = Libbox.newCommandServer(serverHandler, platform).also { it.start() }
            }
            currentTun = tun
            Breadcrumbs.log("core: startOrReloadService")
            server?.startOrReloadService(config, overrideOptions(settings))
            if (client == null) {
                val generation = ++clientGeneration
                Breadcrumbs.log("core: newCommandClient")
                client = Libbox.newCommandClient(commandClientHandler(generation), commandClientOptions()).also {
                    it.connect()
                }
            }
            publish(
                CoreStateHolder.state.value.copy(
                    status = if (tun) CoreStatus.CONNECTED else CoreStatus.PROXY_READY,
                    mode = if (tun) CoreMode.VPN else CoreMode.PROXY,
                    profileId = entity.id,
                    profileName = entity.name,
                    localProxyPort = proxyPort,
                    error = null,
                    tunActive = tun && platform.vpnService?.tunActive == true,
                ),
            )
        } catch (cancellation: CancellationException) {
            closeCore()
            publish(CoreState())
            throw cancellation
        } catch (error: Throwable) {
            closeCore()
            publish(
                CoreStateHolder.state.value.copy(
                    status = CoreStatus.ERROR,
                    mode = if (tun) CoreMode.VPN else CoreMode.PROXY,
                    profileId = entity.id,
                    profileName = entity.name,
                    localProxyPort = 0,
                    error = sanitizeCoreError(error),
                    tunActive = false,
                ),
            )
        }
    }

    suspend fun stop() = mutex.withLock {
        Breadcrumbs.log("core: stop")
        stopping = true
        closeCore()
        publish(CoreState())
        stopping = false
    }

    private fun ensureSetup() {
        if (setupDone) return
        val working = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        val options = SetupOptions().apply {
            setBasePath(appContext.filesDir.absolutePath)
            setWorkingPath(working.absolutePath)
            setTempPath(appContext.cacheDir.absolutePath)
            setFixAndroidStack(true)
            setCommandServerListenPort(0)
            setCommandServerSecret(UUID.randomUUID().toString())
            setLogMaxLines(100)
            setDebug(false)
            setCrashReportSource("Genzo")
            setAppVersion(BuildConfig.VERSION_CODE.toString())
            setAppMarketingVersion(BuildConfig.VERSION_NAME)
            setOomKillerEnabled(false)
            setOomKillerDisabled(true)
            setOomMemoryLimit(0)
            setPowerReportEnabled(false)
            setPlatformMetadata("{}")
        }
        Libbox.setup(options)
        setupDone = true
    }

    private fun overrideOptions(settings: CoreSettings): OverrideOptions = OverrideOptions().apply {
        setAutoRedirect(false)
        setIncludePackage(ListStringIterator(settings.includePackages))
        setExcludePackage(ListStringIterator(settings.excludePackages))
    }

    private fun commandClientOptions(): CommandClientOptions = CommandClientOptions().apply {
        statusInterval = 1_000
        addCommand(Libbox.CommandStatus)
        addCommand(Libbox.CommandConnections)
    }

    private fun commandClientHandler(generation: Int): CommandClientHandler = object : CommandClientHandler {
        override fun connected() = Unit
        override fun disconnected(message: String) {
            if (generation != clientGeneration || stopping) return
            publish(
                CoreStateHolder.state.value.copy(
                    status = CoreStatus.ERROR,
                    error = sanitizeCoreError(Exception(message)),
                    tunActive = false,
                ),
            )
        }

        override fun setDefaultLogLevel(level: Int) = Unit
        override fun clearLogs() = Unit
        override fun writeLogs(messageList: LogIterator) = Unit
        override fun writeStatus(message: StatusMessage) {
            if (generation != clientGeneration) return
            val stats = CoreStats(
                uplink = message.uplink,
                downlink = message.downlink,
                uplinkTotal = message.uplinkTotal,
                downlinkTotal = message.downlinkTotal,
                connectionsIn = message.connectionsIn,
                connectionsOut = message.connectionsOut,
                trafficAvailable = message.trafficAvailable,
            )
            publish(CoreStateHolder.state.value.copy(stats = stats))
        }

        override fun writeGroups(message: OutboundGroupIterator) = Unit
        override fun writeOutbounds(message: OutboundGroupItemIterator) = Unit
        override fun initializeClashMode(modeList: StringIterator, currentMode: String) = Unit
        override fun updateClashMode(newMode: String) = Unit
        override fun writeConnectionEvents(events: ConnectionEvents) = Unit
    }

    private fun closeCore() {
        val wasTun = currentTun || CoreStateHolder.state.value.tunActive
        val oldClient = client
        client = null
        clientGeneration++
        runCatching { oldClient?.disconnect() }
        val oldServer = server
        server = null
        runCatching { oldServer?.closeService() }
        runCatching { oldServer?.close() }
        if (wasTun) platform.vpnService?.closeTun()
        currentTun = false
    }

    private fun publish(state: CoreState) {
        CoreStateHolder.state.value = state
    }
}

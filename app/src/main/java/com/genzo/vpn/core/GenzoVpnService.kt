package com.genzo.vpn.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.VpnService
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.genzo.vpn.MainActivity
import com.genzo.vpn.R
import com.genzo.vpn.data.GenzoRepository
import com.genzo.vpn.diagnostics.Breadcrumbs
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.TunOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetAddress
import java.net.Socket

class GenzoVpnService : VpnService() {
    companion object {
        const val ACTION_START_PROXY = "com.genzo.vpn.action.START_PROXY"
        const val ACTION_CONNECT = "com.genzo.vpn.action.CONNECT"
        const val ACTION_STOP = "com.genzo.vpn.action.STOP"
        const val EXTRA_PROFILE_ID = "profile_id"
        private const val CHANNEL_ID = "genzo_vpn"
        private const val NOTIFICATION_ID = 41
        private const val TAG = "GenzoVpnService"

        @Volatile
        internal var activeService: GenzoVpnService? = null
    }

    private val repository by lazy { GenzoRepository.get(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var platform: GenzoPlatformInterface
    private lateinit var controller: GenzoCoreController
    private var tunPfd: ParcelFileDescriptor? = null
    private val localBinder = LocalBinder()

    @Volatile
    var tunActive: Boolean = false
        private set

    @Volatile
    var killSwitchEnabled: Boolean = false

    inner class LocalBinder : Binder() {
        fun service(): GenzoVpnService = this@GenzoVpnService
    }

    override fun onCreate() {
        super.onCreate()
        Breadcrumbs.log("service: onCreate")
        activeService = this
        platform = GenzoPlatformInterface(this).apply { vpnService = this@GenzoVpnService }
        controller = GenzoCoreController(this, repository, platform)
        controller.onServiceStop = { stopSelf() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        Breadcrumbs.log("service: onStartCommand ${action?.substringAfterLast('.')}")
        if (action != ACTION_STOP) showNotification("Genzo", "Запуск сетевого ядра…")
        when (action) {
            ACTION_START_PROXY -> scope.launch {
                startCore(intent?.getStringExtra(EXTRA_PROFILE_ID), tun = false)
            }
            ACTION_CONNECT -> scope.launch {
                startCore(intent?.getStringExtra(EXTRA_PROFILE_ID), tun = true)
            }
            ACTION_STOP -> scope.launch {
                controller.stop()
                stopForeground(true)
                stopSelf()
            }
            else -> Unit
        }
        return START_NOT_STICKY
    }

    private suspend fun startCore(profileId: String?, tun: Boolean) {
        Breadcrumbs.log("service: startCore tun=$tun")
        if (profileId.isNullOrBlank()) {
            showNotification("Genzo", "Выберите профиль")
            return
        }
        try {
            val entity = repository.profileById(profileId) ?: run {
                showNotification("Genzo", "Профиль не найден")
                return
            }
            val profile = repository.parsedProfile(entity)
            controller.start(entity, profile, tun)
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            // Any failure here must become an ERROR state for the UI, never an uncaught
            // exception in the service scope (which would terminate the whole process).
            CoreStateHolder.state.value = CoreState(
                status = CoreStatus.ERROR,
                mode = if (tun) CoreMode.VPN else CoreMode.PROXY,
                profileId = profileId,
                error = sanitizeCoreError(error),
            )
        }
        val state = CoreStateHolder.state.value
        if (state.status == CoreStatus.ERROR) {
            showNotification("Genzo: ошибка", state.error ?: "Не удалось запустить ядро")
        } else if (tun && state.status == CoreStatus.CONNECTED) {
            showNotification("Genzo подключён", state.profileName ?: "")
        } else if (!tun && state.status == CoreStatus.PROXY_READY) {
            showNotification("Genzo", "Локальный прокси готов")
        }
    }

    override fun onBind(intent: Intent): IBinder {
        val systemBinder = super.onBind(intent)
        return systemBinder ?: localBinder
    }

    override fun onDestroy() {
        Breadcrumbs.log("service: onDestroy")
        scope.cancel()
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cleanupScope.launch {
            runCatching { controller.stop() }
            closeTun()
            if (activeService === this@GenzoVpnService) activeService = null
            cleanupScope.cancel()
        }
        super.onDestroy()
    }

    override fun onRevoke() {
        scope.launch {
            controller.stop()
            stopSelf()
        }
        super.onRevoke()
    }

    internal fun establishTun(options: TunOptions): Int {
        if (prepare(this) != null) error("Разрешение Android VPN ещё не предоставлено")
        val builder = Builder()
            .setSession("Genzo")
            .setMtu(options.mtu.coerceIn(1280, 65535))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        if (!killSwitchEnabled) builder.allowBypass()

        val inet4 = routePrefixes(options.inet4Address)
        val inet6 = routePrefixes(options.inet6Address)
        inet4.forEach { builder.addAddress(it.address(), it.prefix()) }
        inet6.forEach { builder.addAddress(it.address(), it.prefix()) }

        if (options.autoRoute) {
            if (options.dnsMode?.value != Libbox.DNSModeDisabled) {
                strings(options.dnsServerAddress).forEach { builder.addDnsServer(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val ipv4Routes = routePrefixes(options.inet4RouteAddress)
                val ipv6Routes = routePrefixes(options.inet6RouteAddress)
                if (ipv4Routes.isEmpty() && inet4.isNotEmpty()) {
                    builder.addRoute("0.0.0.0", 0)
                } else {
                    ipv4Routes.forEach { builder.addRoute(it.toIpPrefix()) }
                }
                if (ipv6Routes.isEmpty() && inet6.isNotEmpty()) {
                    builder.addRoute("::", 0)
                } else {
                    ipv6Routes.forEach { builder.addRoute(it.toIpPrefix()) }
                }
                routePrefixes(options.inet4RouteExcludeAddress).forEach { builder.excludeRoute(it.toIpPrefix()) }
                routePrefixes(options.inet6RouteExcludeAddress).forEach { builder.excludeRoute(it.toIpPrefix()) }
            } else {
                val ipv4Ranges = routePrefixes(options.inet4RouteRange).ifEmpty { ipv4RoutesOrEmpty(options) }
                val ipv6Ranges = routePrefixes(options.inet6RouteRange).ifEmpty { ipv6RoutesOrEmpty(options) }
                ipv4Ranges.forEach { builder.addRoute(it.address(), it.prefix()) }
                ipv6Ranges.forEach { builder.addRoute(it.address(), it.prefix()) }
            }
            strings(options.includePackage).forEach { packageName ->
                runCatching { builder.addAllowedApplication(packageName) }
                    .onFailure { Log.w(TAG, "Не удалось добавить allowed application") }
            }
            strings(options.excludePackage).forEach { packageName ->
                runCatching { builder.addDisallowedApplication(packageName) }
                    .onFailure { Log.w(TAG, "Не удалось добавить disallowed application") }
            }
        }

        val descriptor = builder.establish() ?: error("Android не смог создать VPN interface")
        closeTun()
        tunPfd = descriptor
        tunActive = true
        return descriptor.fd
    }

    private fun ipv4RoutesOrEmpty(options: TunOptions) = routePrefixes(options.inet4RouteAddress)
    private fun ipv6RoutesOrEmpty(options: TunOptions) = routePrefixes(options.inet6RouteAddress)

    private fun io.nekohasekai.libbox.RoutePrefix.toIpPrefix(): IpPrefix =
        IpPrefix(InetAddress.getByName(address()), prefix())

    internal fun closeTun() {
        tunActive = false
        runCatching { tunPfd?.close() }
        tunPfd = null
    }

    internal fun protectSocket(socket: Socket): Boolean {
        if (!protect(socket)) throw IOException("Android отклонил protect для локального прокси")
        return true
    }

    private fun showNotification(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.vpn_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_genzo)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pending)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        // FOREGROUND_SERVICE_TYPE_SPECIAL_USE only exists on API 34+. On older Android
        // versions referencing the constant throws NoSuchFieldError and kills the process
        // the moment the foreground service starts (e.g. on the first ping). Fall back to
        // type 0, which the system treats as "no specific type" on those versions.
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            foregroundType,
        )
    }
}

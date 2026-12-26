package com.genzo.vpn.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Process
import android.system.OsConstants
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.Libbox
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.Collections

class GenzoPlatformInterface(
    private val context: Context,
) : PlatformInterface {
    var vpnService: GenzoVpnService? = null

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val packageManager = context.packageManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private fun isConstrained(capabilities: android.net.NetworkCapabilities?): Boolean {
        if (capabilities == null) return false
        return runCatching {
            val capability = android.net.NetworkCapabilities::class.java
                .getField("NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED")
                .getInt(null)
            !capabilities.hasCapability(capability)
        }.getOrDefault(false)
    }

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        val service = vpnService ?: throw IllegalStateException("VPN service is not active")
        if (!service.protect(fd)) {
            throw SecurityException("Android отклонил protect для сокета ядра")
        }
    }

    override fun openTun(options: TunOptions): Int =
        vpnService?.establishTun(options) ?: error("TUN требует активного Genzo VpnService")

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val owner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uid = connectivity.getConnectionOwnerUid(
                ipProtocol,
                InetSocketAddress(sourceAddress, sourcePort),
                InetSocketAddress(destinationAddress, destinationPort),
            )
            if (uid == Process.INVALID_UID) error("Не удалось определить UID соединения")
            ConnectionOwner().apply {
                setUserId(uid)
                setUserName("")
                setProcessPath("")
            }
        } else {
            Libbox.findConnectionOwner(
                ipProtocol,
                sourceAddress,
                sourcePort,
                destinationAddress,
                destinationPort,
            )
        }
        val packages = packageManager.getPackagesForUid(owner.userId)?.toList().orEmpty()
        owner.setUserName(packages.firstOrNull().orEmpty())
        owner.setAndroidPackageNames(ListStringIterator(packages))
        return owner
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        closeDefaultInterfaceMonitor(listener)
        if (connectivity == null || listener == null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val properties = connectivity.getLinkProperties(network) ?: return
                val name = properties.interfaceName ?: return
                val index = runCatching { NetworkInterface.getByName(name)?.index ?: 0 }.getOrDefault(0)
                val capabilities = connectivity.getNetworkCapabilities(network)
                listener.updateDefaultInterface(
                    name,
                    index,
                    capabilities?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
                    isConstrained(capabilities),
                )
                listener.updateNetworkPath(network.toString())
            }
        }
        networkCallback = callback
        connectivity.registerDefaultNetworkCallback(callback)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        networkCallback?.let { callback ->
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces()).map { network ->
            LibboxNetworkInterface().apply {
                setIndex(network.index)
                setMTU(if (network.mtu > 0) network.mtu else 1500)
                setName(network.name)
                setAddresses(
                    ListStringIterator(
                        network.interfaceAddresses.map { "${it.address.hostAddress}/${it.networkPrefixLength}" },
                    ),
                )
                setFlags(
                    (if (network.isUp) OsConstants.IFF_UP or OsConstants.IFF_RUNNING else 0) or
                        (if (network.isLoopback) OsConstants.IFF_LOOPBACK else 0) or
                        (if (network.isPointToPoint) OsConstants.IFF_POINTOPOINT else 0),
                )
                setType(Libbox.InterfaceTypeOther)
                setDNSServer(ListStringIterator(emptyList()))
                setGateway(ListStringIterator(emptyList()))
                setMetered(false)
            }
        }
        return ListNetworkInterfaceIterator(interfaces)
    }

    override fun includeAllNetworks(): Boolean = false
    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun clearDNSCache() = Unit
    override fun localDNSTransport(): LocalDNSTransport? = null
    override fun readWIFIState(): WIFIState = WIFIState("", "")
    override fun sendNotification(notification: Notification) = Unit
    override fun cancelNotification(identifier: String, typeID: Int) = Unit
    override fun startNeighborMonitor(listener: NeighborUpdateListener?) = Unit
    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) = Unit
    override fun registerMyInterface(name: String) = Unit

    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell(): Unit = throw UnsupportedOperationException("Shell недоступен")
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession = throw UnsupportedOperationException("Shell недоступен")
    override fun lookupUser(username: String): PlatformUser =
        throw UnsupportedOperationException("Пользователи недоступны")
    override fun lookupSFTPServer(): String = throw UnsupportedOperationException("SFTP недоступен")
    override fun readSystemSSHHostKey(): String = throw UnsupportedOperationException("SSH недоступен")
    override fun tailscaleHostname(): String = "Genzo-Android"

    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession =
        throw UnsupportedOperationException("Bridge недоступен без root")
}

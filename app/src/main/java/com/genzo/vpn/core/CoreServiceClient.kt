package com.genzo.vpn.core

import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

class CoreServiceClient(context: Context) {
    private val appContext = context.applicationContext
    val state get() = CoreStateHolder.state

    fun startProxy(profileId: String) = startAction(GenzoVpnService.ACTION_START_PROXY, profileId)

    /** Returns a VPN consent intent when Android requires user approval. */
    fun connect(profileId: String): Intent? {
        val permission = VpnService.prepare(appContext)
        if (permission != null) return permission
        startAction(GenzoVpnService.ACTION_CONNECT, profileId)
        return null
    }

    fun disconnect() {
        if (state.value.status == CoreStatus.STOPPED) return
        appContext.startService(Intent(appContext, GenzoVpnService::class.java).setAction(GenzoVpnService.ACTION_STOP))
    }

    suspend fun awaitReady(profileId: String, timeoutMs: Long = 20_000): Int = withTimeout(timeoutMs) {
        state.first { current ->
            if (current.profileId == profileId && current.status == CoreStatus.ERROR) {
                throw IOException(current.error ?: "Ошибка сетевого ядра")
            }
            current.profileId == profileId && current.localProxyPort > 0 &&
                (current.status == CoreStatus.PROXY_READY || current.status == CoreStatus.CONNECTED)
        }.localProxyPort
    }

    /** Waits until the previous service instance has fully shut down and released the native core. */
    suspend fun awaitServiceStopped(timeoutMs: Long = 10_000): Boolean = withTimeoutOrNull(timeoutMs) {
        while (GenzoVpnService.activeService != null) delay(50)
        true
    } ?: false

    private fun startAction(action: String, profileId: String) {
        val intent = Intent(appContext, GenzoVpnService::class.java)
            .setAction(action)
            .putExtra(GenzoVpnService.EXTRA_PROFILE_ID, profileId)
        ContextCompat.startForegroundService(appContext, intent)
    }
}

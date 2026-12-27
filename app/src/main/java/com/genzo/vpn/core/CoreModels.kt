package com.genzo.vpn.core

import kotlinx.coroutines.flow.MutableStateFlow

enum class CoreStatus { STOPPED, STARTING, PROXY_READY, CONNECTED, ERROR }
enum class CoreMode { NONE, PROXY, VPN }

data class CoreStats(
    val uplink: Long = 0,
    val downlink: Long = 0,
    val uplinkTotal: Long = 0,
    val downlinkTotal: Long = 0,
    val connectionsIn: Int = 0,
    val connectionsOut: Int = 0,
    val trafficAvailable: Boolean = false,
)

data class CoreState(
    val status: CoreStatus = CoreStatus.STOPPED,
    val mode: CoreMode = CoreMode.NONE,
    val profileId: String? = null,
    val profileName: String? = null,
    val localProxyPort: Int = 0,
    val stats: CoreStats = CoreStats(),
    val error: String? = null,
    val tunActive: Boolean = false,
)

object CoreStateHolder {
    val state = MutableStateFlow(CoreState())
}

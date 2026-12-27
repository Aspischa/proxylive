package com.genzo.vpn.config

data class CoreSettings(
    val ipv6Enabled: Boolean = true,
    val splitTunnel: Boolean = true,
    val killSwitch: Boolean = false,
    val dnsMode: String = "SYSTEM",
    val customDnsUrl: String = "",
    val dnsThroughProxy: Boolean = false,
    val defaultOutbound: String = "proxy",
    val appFilterMode: String = "NONE",
    val includePackages: List<String> = emptyList(),
    val excludePackages: List<String> = emptyList(),
)

data class RoutingRuleGroup(
    val kind: String,
    val values: List<String>,
    val priority: Int,
    val action: String,
)

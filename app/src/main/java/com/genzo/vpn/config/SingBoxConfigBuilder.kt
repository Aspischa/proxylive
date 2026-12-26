package com.genzo.vpn.config

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

object SingBoxConfigBuilder {
    private val privateIpv4Excludes = listOf(
        "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8", "169.254.0.0/16",
    )
    private val privateIpv6Excludes = listOf("::1/128", "fc00::/7", "fe80::/10")

    fun build(
        selected: ParsedProfile,
        proxyPort: Int,
        tun: Boolean,
        settings: CoreSettings,
        routingGroups: List<RoutingRuleGroup> = emptyList(),
    ): String {
        require(proxyPort in 1..65535) { "Invalid local proxy port" }
        val inbounds = buildJsonArray {
            add(
                jsonObjectOf(
                    "type" to "mixed",
                    "tag" to "mixed-in",
                    "listen" to "127.0.0.1",
                    "listen_port" to proxyPort,
                ),
            )
            if (tun) {
                add(
                    jsonObjectOf(
                        "type" to "tun",
                        "tag" to "tun-in",
                        "inet4_address" to "172.19.0.1/30",
                        "inet6_address" to if (settings.ipv6Enabled) "fdfe:dcba:9876::1/126" else null,
                        "mtu" to 9000,
                        "auto_route" to true,
                        "dns_mode" to "hijack",
                        "stack" to "mixed",
                        "inet4_route_exclude_address" to if (settings.splitTunnel) privateIpv4Excludes else null,
                        "inet6_route_exclude_address" to if (settings.splitTunnel && settings.ipv6Enabled) privateIpv6Excludes else null,
                        "include_package" to if (settings.appFilterMode == "WHITE") settings.includePackages else null,
                        "exclude_package" to if (settings.appFilterMode == "BLACK") settings.excludePackages else null,
                    ),
                )
            }
        }

        val outbound = buildJsonObject {
            selected.outbound.forEach { (key, value) ->
                if (key != "tag") put(key, value)
            }
            put("tag", "proxy")
            if (selected.outbound["domain_resolver"] == null && selected.outbound["detour"] == null) {
                put("domain_resolver", "local")
            }
        }
        val outbounds = buildJsonArray {
            add(jsonObjectOf("type" to "direct", "tag" to "direct"))
            add(jsonObjectOf("type" to "block", "tag" to "block"))
            add(jsonObjectOf("type" to "dns", "tag" to "dns"))
            add(outbound)
        }

        val customDns = settings.dnsMode == "CUSTOM" && settings.customDnsUrl.startsWith("https://")
        val dnsFinal = if (customDns && settings.dnsThroughProxy) "remote" else "local"
        val dnsServers = buildJsonArray {
            add(
                jsonObjectOf(
                    "type" to "local",
                    "tag" to "local",
                    "detour" to "direct",
                ),
            )
            if (customDns) {
                add(
                    jsonObjectOf(
                        "type" to "https",
                        "tag" to "remote",
                        "address" to settings.customDnsUrl,
                        "detour" to if (settings.dnsThroughProxy) "proxy" else "direct",
                    ),
                )
            }
        }

        val rules = buildJsonArray {
            // DNS is handled by sing-box, never by a hard-coded third-party DNS server.
            add(jsonObjectOf("protocol" to "dns", "action" to "hijack-dns"))
            // TUN supplies IP destinations; sniffing restores domain information for rules.
            add(jsonObjectOf("action" to "sniff", "timeout" to "300ms"))
            add(serverBypassRule(selected))
            routingGroups
                .filter { it.values.isNotEmpty() }
                .sortedBy { it.priority }
                .forEach groups@{ group ->
                    val key = when (group.kind.uppercase()) {
                        "DOMAIN" -> "domain"
                        "IP", "CIDR" -> "ip_cidr"
                        else -> return@groups
                    }
                    val outboundTag = when (group.action.uppercase()) {
                        "DIRECT" -> "direct"
                        "BLOCK" -> "block"
                        else -> "proxy"
                    }
                    add(jsonObjectOf(key to group.values.distinct(), "outbound" to outboundTag))
                }
        }

        val route = jsonObjectOf(
            "auto_detect_interface" to true,
            "find_process" to true,
            "default_domain_resolver" to dnsFinal,
            "rules" to rules,
            "final" to if (settings.defaultOutbound == "direct") "direct" else "proxy",
        )
        val config = buildJsonObject {
            put("log", jsonObjectOf("disabled" to true, "level" to "error"))
            put("dns", jsonObjectOf("servers" to dnsServers, "final" to dnsFinal))
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put("route", route)
        }
        return config.toString()
    }

    private fun serverBypassRule(selected: ParsedProfile): JsonObject {
        val isIp = selected.host.contains(':') || selected.host.matches(Regex("^[0-9.]+$"))
        return if (isIp) {
            val suffix = if (selected.host.contains(':')) "/128" else "/32"
            jsonObjectOf("ip_cidr" to listOf(selected.host + suffix), "outbound" to "direct")
        } else {
            jsonObjectOf("domain" to listOf(selected.host), "outbound" to "direct")
        }
    }
}

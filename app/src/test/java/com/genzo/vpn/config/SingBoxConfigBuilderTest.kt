package com.genzo.vpn.config

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test

class SingBoxConfigBuilderTest {
    @Test
    fun buildsRealTunAndOrderedRouting() {
        val profile = ProfileParser.parseRequired("socks://user:pass@proxy.example.com:1080").single()
        val config = SingBoxConfigBuilder.build(
            selected = profile,
            proxyPort = 19081,
            tun = true,
            settings = CoreSettings(),
            routingGroups = listOf(
                RoutingRuleGroup("DOMAIN", listOf("b.example.com"), 200, "DIRECT"),
                RoutingRuleGroup("CIDR", listOf("10.0.0.0/8"), 100, "PROXY"),
            ),
        )
        assertTrue(config.contains("\"type\":\"tun\""))
        assertTrue(config.contains("\"type\":\"mixed\""))
        assertTrue(config.contains("\"type\":\"local\""))
        assertTrue(config.contains("\"address\":["))
        assertTrue(config.contains("\"route_exclude_address\":["))
        assertTrue(!config.contains("inet4_address"))
        assertTrue(config.indexOf("10.0.0.0/8") < config.indexOf("b.example.com"))
        assertTrue(!config.contains("dns.google"))
    }

    @Test
    fun doesNotEmitDeprecatedDnsOutbound() {
        val profile = ProfileParser.parseRequired("socks://user:pass@proxy.example.com:1080").single()
        val config = SingBoxConfigBuilder.build(
            selected = profile,
            proxyPort = 19081,
            tun = false,
            settings = CoreSettings(),
        )
        val outbounds = configJson.parseToJsonElement(config).jsonObject.getValue("outbounds").jsonArray
        assertTrue(outbounds.none { it.jsonObject["type"]?.jsonPrimitive?.content == "dns" })
        assertTrue(outbounds.any { it.jsonObject["tag"]?.jsonPrimitive?.content == "proxy" })
    }

    @Test
    fun blockRulesUseRejectActionWithoutLegacyBlockOutbound() {
        val profile = ProfileParser.parseRequired("socks://user:pass@proxy.example.com:1080").single()
        val config = SingBoxConfigBuilder.build(
            selected = profile,
            proxyPort = 19081,
            tun = false,
            settings = CoreSettings(),
            routingGroups = listOf(
                RoutingRuleGroup("DOMAIN", listOf("blocked.example.com"), 100, "BLOCK"),
            ),
        )
        val root = configJson.parseToJsonElement(config).jsonObject
        val outbounds = root.getValue("outbounds").jsonArray
        assertTrue(outbounds.none { it.jsonObject["type"]?.jsonPrimitive?.content == "block" })
        assertTrue(config.contains("\"action\":\"reject\""))
    }

    @Test
    fun customDnsIsUsedEvenWithoutProxyDetour() {
        val profile = ProfileParser.parseRequired("socks://user:pass@proxy.example.com:1080").single()
        val config = SingBoxConfigBuilder.build(
            selected = profile,
            proxyPort = 19081,
            tun = false,
            settings = CoreSettings(
                dnsMode = "CUSTOM",
                customDnsUrl = "https://dns.example.com/dns-query",
                dnsThroughProxy = false,
            ),
        )
        assertTrue(config.contains("\"final\":\"remote\""))
        assertTrue(config.contains("\"detour\":\"direct\""))
        assertTrue(config.contains("\"server\":\"dns.example.com\""))
        assertTrue(config.contains("\"path\":\"/dns-query\""))
        assertTrue(!config.contains("\"address\":\"https://dns.example.com/dns-query\""))
    }
}

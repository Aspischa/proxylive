package com.genzo.vpn.config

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
        assertTrue(config.indexOf("10.0.0.0/8") < config.indexOf("b.example.com"))
        assertTrue(!config.contains("dns.google"))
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
        assertTrue(config.contains("https://dns.example.com/dns-query"))
    }
}

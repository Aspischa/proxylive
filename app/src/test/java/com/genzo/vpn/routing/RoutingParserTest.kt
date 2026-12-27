package com.genzo.vpn.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutingParserTest {
    @Test
    fun validatesAndDeduplicatesRules() {
        val result = RoutingParser.parse(
            "example.com\n+.example.com\n192.168.1.1\n10.0.0.0/8\nnot a domain\nexample.com",
        )
        assertEquals(1, result.rules.count { it.kind == RoutingKind.DOMAIN && it.value == "example.com" })
        assertEquals(1, result.rules.count { it.kind == RoutingKind.IP && it.value == "192.168.1.1" })
        assertEquals(1, result.rules.count { it.kind == RoutingKind.CIDR && it.value == "10.0.0.0/8" })
        assertEquals(1, result.invalid)
    }

    @Test
    fun supportsIpv6Cidr() {
        val result = RoutingParser.parseLine("2001:db8::/32")
        assertEquals(RoutingKind.CIDR, result?.kind)
        assertEquals("2001:db8::/32", result?.value)
    }
}

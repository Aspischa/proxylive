package com.genzo.vpn.config

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ProfileParserTest {
    @Test
    fun parsesVlessWithTlsAndWebSocket() {
        val result = ProfileParser.parseRequired(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls&sni=example.com&type=ws&host=cdn.example.com&path=%2Fsocket#Test",
        ).single()
        assertEquals("VLESS", result.protocol)
        assertEquals("vless", result.outbound["type"]?.toString()?.removeSurrounding("\""))
        assertEquals("example.com", result.host)
        assertTrue(result.outbound.toString().contains("websocket").not())
        assertTrue(result.outbound.toString().contains("\"type\":\"ws\""))
    }

    @Test
    fun realityVlessGetsUtlsEvenWithoutFingerprintParameter() {
        val profile = ProfileParser.parseRequired(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&sni=example.com&pbk=AAAA&sid=ab&type=tcp#R",
        ).single()
        val text = profile.outbound.toString()
        assertTrue(text.contains("\"utls\":{\"enabled\":true,\"fingerprint\":\"chrome\"}"))
        assertTrue(text.contains("\"reality\":{\"enabled\":true"))
    }

    @Test
    fun parsesVmessBase64Json() {
        val json = """{"v":"2","ps":"VM","add":"vmess.example.com","port":"443","id":"11111111-1111-1111-1111-111111111111","aid":"0","scy":"auto","net":"ws","host":"cdn.example.com","path":"/ws","tls":"tls"}"""
        val encoded = Base64.getEncoder().encodeToString(json.toByteArray())
        val profile = ProfileParser.parseRequired("vmess://$encoded").single()
        assertEquals("VMESS", profile.protocol)
        assertTrue(profile.outbound.toString().contains("vmess.example.com"))
    }

    @Test
    fun parsesLegacyAndPluginShadowsocks() {
        val credentials = Base64.getEncoder().encodeToString("aes-256-gcm:secret".toByteArray())
        val legacy = ProfileParser.parseRequired("ss://$credentials@ss.example.com:8388#SS").single()
        assertEquals("SHADOWSOCKS", legacy.protocol)
        assertTrue(legacy.outbound.toString().contains("aes-256-gcm"))

        val legacyWhole = Base64.getEncoder().encodeToString("aes-256-gcm:secret@ss.example.com:8388".toByteArray())
        val whole = ProfileParser.parseRequired("ss://$legacyWhole").single()
        assertEquals("ss.example.com", whole.host)
    }

    @Test
    fun parsesHysteria2AndTuic() {
        val hy2 = ProfileParser.parseRequired("hy2://secret@hy2.example.com:443?insecure=1#Hy2").single()
        assertEquals("HYSTERIA2", hy2.protocol)
        assertTrue(hy2.outbound.toString().contains("hysteria2"))
        val tuic = ProfileParser.parseRequired("tuic://11111111-1111-1111-1111-111111111111:secret@tuic.example.com:443?congestion_control=bbr#Tuic").single()
        assertEquals("TUIC", tuic.protocol)
        assertTrue(tuic.outbound.toString().contains("bbr"))
    }

    @Test
    fun parsesSubscriptionNamesWithUnescapedCharacters() {
        val profile = ProfileParser.parseRequired(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls#My server | test %",
        ).single()
        assertEquals("My server | test %", profile.name)
        assertEquals("example.com", profile.host)
    }

    @Test
    fun parsesUnescapedSpaceInRemarksQuery() {
        val profile = ProfileParser.parseRequired(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls&remarks=My server",
        ).single()
        assertEquals("My server", profile.name)
    }

    @Test
    fun rejectsUnknownProtocolsWithoutSubstitution() {
        val result = ProfileParser.parse("mrtt://secret@example.com:443")
        assertTrue(result.profiles.isEmpty())
        assertTrue(result.errors.single().contains("MRTT"))
        assertTrue(ProfileParser.parse("cqst://secret@example.com:443").profiles.isEmpty())
    }

    @Test
    fun mapsGrpcServiceName() {
        val profile = ProfileParser.parseRequired(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls&type=grpc&serviceName=GunService#Grpc",
        ).single()
        assertTrue(profile.outbound.toString().contains("\"service_name\":\"GunService\""))
    }

    @Test
    fun mapsRawTransportToSingBoxTcp() {
        val profile = ProfileParser.parseRequired(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls&type=raw#Raw",
        ).single()
        assertTrue(!profile.outbound.containsKey("transport"))
        assertEquals("tcp", profile.outbound["network"]?.jsonPrimitive?.content)
    }

    @Test
    fun rejectsXhttpInsteadOfSilentlyUsingTcp() {
        val result = ProfileParser.parse(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls&type=xhttp#Xhttp",
        )
        assertTrue(result.profiles.isEmpty())
        assertTrue(result.errors.single().contains("xhttp"))
    }

    @Test
    fun skipsTruncatedFinalLineWithoutDiscardingValidProfiles() {
        val valid = "vless://11111111-1111-1111-1111-111111111111@example.com:443#Valid"
        val result = ProfileParser.parse("$valid\nvless://22222222-2222-2222-2222-222222222222@")
        assertEquals(1, result.profiles.size)
        assertEquals("Valid", result.profiles.single().name)
        assertTrue(result.errors.single().startsWith("Строка 2:"))
    }

    @Test
    fun supportsExplicitCustomJsonUri() {
        val json = """{"type":"socks","server":"custom.example.com","server_port":1080}"""
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
        val profile = ProfileParser.parseRequired("genzo-json://$encoded").single()
        assertEquals("SOCKS", profile.protocol)
        assertEquals("custom.example.com", profile.host)
    }
}

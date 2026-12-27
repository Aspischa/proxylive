package com.genzo.vpn.config

import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Extension point for application-specific URI schemes. No unknown protocol is guessed. */
fun interface CustomUriParser {
    fun parse(uri: URI, raw: String): ParsedProfile?
}

object CustomProtocolRegistry {
    private val parsers = ConcurrentHashMap<String, CustomUriParser>()

    init {
        register("genzo-json") { uri, raw -> parseEncodedJson(raw) }
        register("sing-box") { uri, raw -> parseEncodedJson(raw) }
    }

    fun register(scheme: String, parser: CustomUriParser) {
        require(scheme.isNotBlank()) { "URI scheme must not be empty" }
        parsers[scheme.lowercase()] = parser
    }

    fun parse(scheme: String, uri: URI, raw: String): ParsedProfile? =
        parsers[scheme.lowercase()]?.parse(uri, raw)

    private fun parseEncodedJson(raw: String): ParsedProfile? {
        val value = raw.substringAfter("://").substringBefore('#').substringBefore('?')
        val decoded = decodeBase64Url(value)
        val result = ProfileParser.parse(decoded)
        return result.profiles.singleOrNull()?.copy(rawInput = raw)
    }
}

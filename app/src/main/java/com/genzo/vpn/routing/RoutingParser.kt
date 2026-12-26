package com.genzo.vpn.routing

import java.net.InetAddress

enum class RoutingKind { DOMAIN, IP, CIDR }
enum class RoutingAction { PROXY, DIRECT, BLOCK }

data class ParsedRoutingRule(
    val kind: RoutingKind,
    val value: String,
)

data class RoutingParseResult(
    val rules: List<ParsedRoutingRule>,
    val invalid: Int,
)

object RoutingParser {
    private val domainRegex = Regex(
        "^(?=.{1,253}$)(?=.*\\.)([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,63}\\.?$",
    )
    private val ipv4Regex = Regex("^[0-9.]+$")
    private val ipv6Regex = Regex("^[0-9a-fA-F:]+$")

    fun parse(text: String, defaultKind: RoutingKind? = null): RoutingParseResult {
        val rules = linkedMapOf<Pair<RoutingKind, String>, ParsedRoutingRule>()
        var invalid = 0
        text.lineSequence().forEach { sourceLine ->
            val line = sourceLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            val parsed = parseLine(line, defaultKind)
            if (parsed == null) invalid++ else rules[parsed.kind to parsed.value] = parsed
        }
        return RoutingParseResult(rules.values.toList(), invalid)
    }

    fun parseLine(line: String, defaultKind: RoutingKind? = null): ParsedRoutingRule? {
        var value = line.trim()
        if (value.isEmpty()) return null
        val kindHint = defaultKind
        if (value.startsWith("+.")) value = value.substring(2)
        if (value.startsWith("*.")) value = "*." + value.substring(2)
        if (value.startsWith("*.")) {
            val domain = value.substring(2).removeSuffix(".")
            return if (isDomain(domain)) ParsedRoutingRule(RoutingKind.DOMAIN, ".$domain") else null
        }
        if (value.contains('/')) {
            val parts = value.split('/', limit = 2)
            val address = parts[0]
            val prefix = parts[1].toIntOrNull() ?: return null
            return when {
                isIpv4(address) && prefix in 0..32 -> ParsedRoutingRule(RoutingKind.CIDR, "$address/$prefix")
                isIpv6(address) && prefix in 0..128 -> ParsedRoutingRule(RoutingKind.CIDR, "$address/$prefix")
                else -> null
            }
        }
        return when {
            isIpv4(value) -> ParsedRoutingRule(if (kindHint == RoutingKind.CIDR) RoutingKind.CIDR else RoutingKind.IP, value)
            isIpv6(value) -> ParsedRoutingRule(if (kindHint == RoutingKind.CIDR) RoutingKind.CIDR else RoutingKind.IP, value)
            value.startsWith(".") && isDomain(value.substring(1)) ->
                ParsedRoutingRule(RoutingKind.DOMAIN, value.lowercase())
            isDomain(value) -> ParsedRoutingRule(RoutingKind.DOMAIN, value.lowercase().removeSuffix("."))
            kindHint == RoutingKind.DOMAIN && isDomain(value) ->
                ParsedRoutingRule(RoutingKind.DOMAIN, value.lowercase())
            else -> null
        }
    }

    fun isIpv4(value: String): Boolean {
        if (!ipv4Regex.matches(value)) return false
        val parts = value.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }

    fun isIpv6(value: String): Boolean {
        if (!ipv6Regex.matches(value) || !value.contains(':')) return false
        return runCatching {
            val address = InetAddress.getByName(value)
            address is java.net.Inet6Address
        }.getOrDefault(false)
    }

    fun isDomain(value: String): Boolean = domainRegex.matches(value.removeSuffix("."))
}

package com.genzo.vpn.config

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.IDN
import java.net.URI
import java.net.URISyntaxException

object ProfileParser {
    private val supportedSchemes = setOf(
        "vless", "vmess", "ss", "trojan", "hy2", "hysteria2", "tuic", "socks", "http", "https",
    )
    private val illegalUriAscii = setOf(32, 34, 60, 62, 92, 94, 96, 123, 124, 125)

    fun parse(text: String): ParsedImport {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ParsedImport(emptyList(), listOf("Пустой импорт"))
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return runCatching { parseJsonImport(trimmed) }
                .getOrElse { error -> ParsedImport(emptyList(), listOf(safeMessage(error))) }
        }
        if (!trimmed.contains("://")) {
            val decoded = runCatching { decodeBase64(trimmed) }.getOrNull()
            if (decoded != null && (decoded.contains("://") || decoded.trim().startsWith("{") || decoded.trim().startsWith("["))) {
                return parse(decoded)
            }
        }
        val profiles = mutableListOf<ParsedProfile>()
        val errors = mutableListOf<String>()
        trimmed.lineSequence().forEachIndexed { index, line ->
            if (line.isBlank()) return@forEachIndexed
            try {
                val parsed = parseLine(line.trim())
                if (parsed != null) profiles += parsed
            } catch (error: Exception) {
                errors += "Строка ${index + 1}: ${safeMessage(error)}"
            }
        }
        return ParsedImport(profiles, errors)
    }

    fun parseRequired(text: String): List<ParsedProfile> {
        val result = parse(text)
        if (result.profiles.isEmpty()) {
            throw ProfileFormatException(result.errors.firstOrNull() ?: "Не найдено поддерживаемых профилей")
        }
        return result.profiles
    }

    fun parseLine(line: String): ParsedProfile? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val result = parseJsonImport(trimmed)
            if (result.profiles.size == 1) return result.profiles.single()
            if (result.profiles.isEmpty()) throw ProfileFormatException(result.errors.firstOrNull() ?: "Некорректный JSON")
            throw ProfileFormatException("Одна строка должна содержать один профиль")
        }
        if (!trimmed.contains("://")) {
            val decoded = runCatching { decodeBase64(trimmed) }.getOrNull()
            if (decoded != null && decoded.contains("://")) return parseLine(decoded)
            throw ProfileFormatException("Ожидается URI или JSON")
        }
        if (trimmed.startsWith("vmess://", ignoreCase = true)) {
            val payload = trimmed.substringAfter("://").substringBefore('#').substringBefore('?')
            if (!payload.contains('@')) return parseVmessBase64(payload)
        }
        return parseUri(normalizeShadowsocksLegacy(trimmed))
    }

    private fun parseVmessBase64(payload: String): ParsedProfile {
        val decoded = runCatching { decodeBase64(payload) }.getOrNull()
            ?: throw ProfileFormatException("Некорректный base64 VMess")
        if (!decoded.trim().startsWith("{")) {
            throw ProfileFormatException("VMess должен содержать JSON с полем add")
        }
        val result = parseJsonImport(decoded)
        if (result.profiles.size == 1) return result.profiles.single()
        if (result.profiles.isEmpty()) {
            throw ProfileFormatException(result.errors.firstOrNull() ?: "Некорректный VMess JSON")
        }
        throw ProfileFormatException("VMess должен содержать один профиль")
    }

    private fun parseJsonImport(text: String): ParsedImport {
        val element = configJson.parseToJsonElement(text)
        val profiles = mutableListOf<ParsedProfile>()
        val errors = mutableListOf<String>()
        fun add(element: JsonElement, index: Int) {
            try {
                val profile = when (element) {
                    is JsonObject -> profileFromJson(element)
                    else -> null
                } ?: throw ProfileFormatException("Ожидается sing-box outbound JSON")
                profiles += profile
            } catch (error: Exception) {
                errors += "JSON ${index + 1}: ${safeMessage(error)}"
            }
        }
        when (element) {
            is JsonArray -> element.forEachIndexed { index, item -> add(item, index) }
            is JsonObject -> {
                val outbounds = element["outbounds"] as? JsonArray
                val nested = element["profiles"] as? JsonArray
                when {
                    outbounds != null -> outbounds.forEachIndexed { index, item ->
                        val type = (item as? JsonObject)?.string("type")?.lowercase()
                        if (type !in setOf("direct", "block", "dns")) add(item, index)
                    }
                    nested != null -> nested.forEachIndexed { index, item -> add(item, index) }
                    element["v"] != null && element["add"] != null -> add(element, 0)
                    else -> add(element, 0)
                }
            }
            else -> errors += "JSON должен быть объектом или массивом"
        }
        return ParsedImport(profiles, errors)
    }

    private fun profileFromJson(obj: JsonObject): ParsedProfile? {
        if (obj["v"] != null && obj["add"] != null) return vmessFromJson(obj)
        val type = obj.string("type")?.lowercase() ?: return null
        if (type in setOf("direct", "block", "dns")) return null
        val server = obj.string("server") ?: obj.string("add") ?: return null
        val port = obj.int("server_port") ?: obj.int("port") ?: return null
        val protocol = protocolName(type)
        val name = obj.string("name") ?: obj.string("ps") ?: obj.string("tag") ?: "$protocol $server"
        return ParsedProfile(
            name = name,
            protocol = protocol,
            host = normalizeHost(server),
            port = requirePort(port),
            outbound = obj,
            rawInput = obj.toString(),
        )
    }

    private fun vmessFromJson(obj: JsonObject): ParsedProfile {
        val server = obj.string("add") ?: throw ProfileFormatException("В VMess не указан сервер")
        val port = obj.int("port") ?: throw ProfileFormatException("В VMess не указан порт")
        val id = obj.string("id") ?: throw ProfileFormatException("В VMess не указан UUID")
        val network = obj.string("net") ?: "tcp"
        val tlsEnabled = obj.string("tls") in setOf("tls", "reality")
        val outbound = jsonObjectOf(
            "type" to "vmess",
            "server" to normalizeHost(server),
            "server_port" to requirePort(port),
            "uuid" to id,
            "security" to (obj.string("scy") ?: obj.string("security") ?: "auto"),
            "alter_id" to (obj.int("aid") ?: 0),
            "network" to if (network == "tcp") "tcp" else "tcp",
            "tls" to tlsConfig(
                enabled = tlsEnabled,
                serverName = obj.string("sni") ?: obj.string("host"),
                insecure = false,
                fingerprint = obj.string("fp"),
            ),
            "transport" to transportFromV2Ray(
                network = network,
                host = obj.string("host"),
                path = obj.string("path"),
                serviceName = obj.string("serviceName") ?: obj.string("service_name"),
            ),
        )
        return ParsedProfile(
            name = obj.string("ps") ?: "$server:${requirePort(port)}",
            protocol = "VMESS",
            host = normalizeHost(server),
            port = requirePort(port),
            outbound = outbound,
            rawInput = obj.toString(),
        )
    }

    /**
     * Subscription providers often leave spaces and punctuation unescaped in
     * remarks. Encode only characters that java.net.URI rejects; existing
     * percent escapes and all URI delimiters remain untouched.
     */
    private fun sanitizeUriForParsing(input: String): String {
        val result = StringBuilder(input.length)
        var index = 0
        var inFragment = false
        while (index < input.length) {
            val char = input[index]
            when {
                char == '#' && !inFragment -> {
                    result.append(char)
                    inFragment = true
                    index++
                }
                char == '%' && index + 2 < input.length &&
                    isHexDigit(input[index + 1]) && isHexDigit(input[index + 2]) -> {
                    result.append(input.substring(index, index + 3))
                    index += 3
                }
                char == '%' || char == '#' && inFragment || char.code in illegalUriAscii ||
                    char.code < 0x20 || char.code == 0x7f ||
                    inFragment && (char == '[' || char == ']') -> {
                    appendPercentEncoded(result, char)
                    index++
                }
                else -> {
                    result.append(char)
                    index++
                }
            }
        }
        return result.toString()
    }

    private fun isHexDigit(char: Char): Boolean =
        char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'

    private fun appendPercentEncoded(result: StringBuilder, char: Char) {
        val hex = "0123456789ABCDEF"
        char.toString().toByteArray(Charsets.UTF_8).forEach { byte ->
            val value = byte.toInt() and 0xff
            result.append('%')
            result.append(hex[value ushr 4])
            result.append(hex[value and 0x0f])
        }
    }

    private fun parseUri(input: String): ParsedProfile {
        val uri = try {
            URI(sanitizeUriForParsing(input))
        } catch (_: URISyntaxException) {
            throw ProfileFormatException("Некорректный URI")
        }
        val scheme = uri.scheme?.lowercase() ?: throw ProfileFormatException("Не указан протокол")
        if (scheme == "mrtt" || scheme == "cqst") {
            throw ProfileFormatException("${scheme.uppercase()} требует фактической спецификации; формат не подменяется")
        }
        if (scheme !in supportedSchemes) {
            val custom = CustomProtocolRegistry.parse(scheme, uri, input)
            return custom ?: throw ProfileFormatException("Неподдерживаемый протокол '$scheme'")
        }
        val authority = uri.rawAuthority ?: throw ProfileFormatException("Не указан сервер")
        val hostPort = authority.substringAfterLast('@')
        val parsedAddress = parseHostPort(hostPort)
        val host = normalizeHost(parsedAddress.first)
        val port = requirePort(if (parsedAddress.second > 0) parsedAddress.second else defaultPort(scheme))
        val userInfo = uri.rawUserInfo?.let(::percentDecode) ?: ""
        val params = queryParameters(uri.rawQuery)
        val name = uri.rawFragment?.let(::percentDecode)?.takeIf { it.isNotBlank() }
            ?: params["remarks"] ?: params["name"] ?: "$host:$port"
        val outbound = when (scheme) {
            "vless" -> vlessOutbound(host, port, userInfo, params)
            "vmess" -> vmessOutbound(host, port, userInfo, params)
            "ss" -> shadowsocksOutbound(host, port, userInfo, params)
            "trojan" -> trojanOutbound(host, port, userInfo, params)
            "hy2", "hysteria2" -> hysteria2Outbound(host, port, userInfo, params)
            "tuic" -> tuicOutbound(host, port, userInfo, params)
            "socks" -> socksOutbound(host, port, userInfo, params)
            "http", "https" -> httpOutbound(host, port, userInfo, params, scheme == "https")
            else -> error("unreachable")
        }
        return ParsedProfile(
            name = name,
            protocol = protocolName(scheme),
            host = host,
            port = port,
            outbound = outbound,
            rawInput = input,
        )
    }

    private fun vlessOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        if (userInfo.isBlank()) throw ProfileFormatException("В VLESS не указан UUID")
        return jsonObjectOf(
            "type" to "vless",
            "server" to host,
            "server_port" to port,
            "uuid" to userInfo,
            "flow" to params["flow"],
            "network" to "tcp",
            "tls" to tlsFromParams(
                params,
                defaultEnabled = params["security"] == "tls" || params["security"] == "reality" ||
                    params["tls"] == "tls" || params["tls"] == "reality",
            ),
            "transport" to transportFromParams(params),
            "domain_resolver" to "local",
        )
    }

    private fun vmessOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        if (userInfo.isBlank()) throw ProfileFormatException("В VMess не указан UUID")
        return jsonObjectOf(
            "type" to "vmess",
            "server" to host,
            "server_port" to port,
            "uuid" to userInfo,
            "security" to (params["scy"] ?: params["security"] ?: "auto"),
            "alter_id" to (params["aid"]?.toIntOrNull() ?: 0),
            "network" to "tcp",
            "tls" to tlsFromParams(
                params,
                defaultEnabled = params["security"] == "tls" || params["security"] == "reality" ||
                    params["tls"] == "tls" || params["tls"] == "reality",
            ),
            "transport" to transportFromParams(params),
            "domain_resolver" to "local",
        )
    }

    private fun shadowsocksOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        var credentials = userInfo.substringBefore('@')
        if (!credentials.contains(':')) {
            credentials = runCatching { decodeBase64(credentials) }.getOrDefault(credentials)
        }
        credentials = credentials.substringBefore('@')
        val separator = credentials.indexOf(':')
        if (separator <= 0) throw ProfileFormatException("В Shadowsocks не specified method/password")
        val method = credentials.substring(0, separator)
        val password = credentials.substring(separator + 1)
        if (password.isEmpty()) throw ProfileFormatException("В Shadowsocks не указан пароль")
        val plugin = params["plugin"]?.let(::percentDecode)
        if (plugin != null && plugin.isNotBlank() && plugin !in setOf("obfs-local", "simple-obfs", "v2ray-plugin")) {
            throw ProfileFormatException("Плагин Shadowsocks '$plugin' не поддерживается sing-box")
        }
        return jsonObjectOf(
            "type" to "shadowsocks",
            "server" to host,
            "server_port" to port,
            "method" to method,
            "password" to password,
            "plugin" to when (plugin) {
                "simple-obfs" -> "obfs-local"
                else -> plugin
            },
            "plugin_opts" to params["plugin_opts"]?.let(::percentDecode),
            "domain_resolver" to "local",
        )
    }

    private fun trojanOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        if (userInfo.isBlank()) throw ProfileFormatException("В Trojan не указан пароль")
        return jsonObjectOf(
            "type" to "trojan",
            "server" to host,
            "server_port" to port,
            "password" to userInfo,
            "network" to "tcp",
            "tls" to tlsFromParams(params, defaultEnabled = true),
            "transport" to transportFromParams(params),
            "domain_resolver" to "local",
        )
    }

    private fun hysteria2Outbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        if (userInfo.isBlank()) throw ProfileFormatException("В Hysteria 2 не указан пароль")
        val obfs = params["obfs"]
        return jsonObjectOf(
            "type" to "hysteria2",
            "server" to host,
            "server_port" to port,
            "password" to userInfo,
            "obfs" to if (!obfs.isNullOrBlank()) jsonObjectOf(
                "type" to obfs,
                "password" to params["obfs-password"],
            ) else null,
            "network" to "tcp",
            "tls" to tlsFromParams(params, defaultEnabled = true, defaultAlpn = listOf("h3")),
            "domain_resolver" to "local",
        )
    }

    private fun tuicOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        val separator = userInfo.indexOf(':')
        val uuid = if (separator >= 0) userInfo.substring(0, separator) else userInfo
        val password = if (separator >= 0) userInfo.substring(separator + 1) else ""
        if (uuid.isBlank()) throw ProfileFormatException("В TUIC не указан UUID")
        return jsonObjectOf(
            "type" to "tuic",
            "server" to host,
            "server_port" to port,
            "uuid" to uuid,
            "password" to password.ifBlank { null },
            "congestion_control" to (params["congestion_control"] ?: "cubic"),
            "udp_relay_mode" to (params["udp_relay_mode"] ?: "native"),
            "network" to "tcp",
            "tls" to tlsFromParams(params, defaultEnabled = true, defaultAlpn = listOf("h3")),
            "domain_resolver" to "local",
        )
    }

    private fun socksOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>): JsonObject {
        val separator = userInfo.indexOf(':')
        return jsonObjectOf(
            "type" to "socks",
            "server" to host,
            "server_port" to port,
            "version" to (params["version"] ?: "5"),
            "username" to if (separator > 0) userInfo.substring(0, separator) else null,
            "password" to if (separator > 0) userInfo.substring(separator + 1) else null,
            "domain_resolver" to "local",
        )
    }

    private fun httpOutbound(host: String, port: Int, userInfo: String, params: Map<String, String>, tlsScheme: Boolean): JsonObject {
        val separator = userInfo.indexOf(':')
        return jsonObjectOf(
            "type" to "http",
            "server" to host,
            "server_port" to port,
            "username" to if (separator > 0) userInfo.substring(0, separator) else null,
            "password" to if (separator > 0) userInfo.substring(separator + 1) else null,
            "tls" to if (tlsScheme || params["tls"] == "1" || params["security"] == "tls") {
                tlsFromParams(params, defaultEnabled = true)
            } else null,
            "domain_resolver" to "local",
        )
    }

    private fun tlsFromParams(params: Map<String, String>, defaultEnabled: Boolean, defaultAlpn: List<String> = emptyList()): JsonObject {
        val security = params["security"] ?: params["tls"]
        val enabled = when (security) {
            "none", "0", "false" -> false
            else -> defaultEnabled || security == "tls" || security == "reality"
        }
        return tlsConfig(
            enabled = enabled,
            serverName = params["sni"] ?: params["peer"] ?: params["host"],
            insecure = params["insecure"] == "1" || params["insecure"]?.lowercase() == "true" || params["allowInsecure"] == "1",
            alpn = params["alpn"]?.split(',')?.filter { it.isNotBlank() } ?: defaultAlpn,
            fingerprint = params["fp"],
            realityPublicKey = params["pbk"],
            realityShortId = params["sid"],
        )
    }

    private fun tlsConfig(
        enabled: Boolean,
        serverName: String?,
        insecure: Boolean,
        alpn: List<String> = emptyList(),
        fingerprint: String? = null,
        realityPublicKey: String? = null,
        realityShortId: String? = null,
    ): JsonObject {
        // sing-box requires uTLS for REALITY clients. Without an explicit fp parameter, use "chrome",
        // the usual default in shared links.
        val realityEnabled = !realityPublicKey.isNullOrBlank()
        val utlsFingerprint = fingerprint?.takeIf { it.isNotBlank() } ?: if (realityEnabled) "chrome" else null
        return jsonObjectOf(
            "enabled" to enabled,
            "server_name" to serverName,
            "insecure" to insecure,
            "alpn" to alpn.takeIf { it.isNotEmpty() },
            "utls" to utlsFingerprint?.let { jsonObjectOf("enabled" to true, "fingerprint" to it) },
            "reality" to if (realityEnabled) {
                jsonObjectOf("enabled" to true, "public_key" to realityPublicKey, "short_id" to (realityShortId ?: ""))
            } else null,
        )
    }

    private fun transportFromParams(params: Map<String, String>): JsonObject? {
        val network = params["type"] ?: params["net"] ?: return null
        return transportFromV2Ray(
            network = network,
            host = params["host"],
            path = params["path"],
            serviceName = params["serviceName"] ?: params["service_name"],
        )
    }

    private fun transportFromV2Ray(
        network: String,
        host: String?,
        path: String?,
        serviceName: String? = null,
    ): JsonObject? = when (network.lowercase()) {
        "tcp", "raw" -> null
        "ws", "websocket" -> jsonObjectOf(
            "type" to "ws",
            "path" to (path ?: "/"),
            "headers" to if (!host.isNullOrBlank()) mapOf("Host" to host) else null,
        )
        "grpc" -> {
            val service = serviceName?.takeIf { it.isNotBlank() }
                ?: path?.removePrefix("/")?.takeIf { it.isNotBlank() }
                ?: throw ProfileFormatException("В gRPC не указан serviceName")
            jsonObjectOf("type" to "grpc", "service_name" to service)
        }
        "http", "h2" -> jsonObjectOf(
            "type" to "http",
            "host" to if (!host.isNullOrBlank()) listOf(host) else null,
            "path" to path,
        )
        "httpupgrade" -> jsonObjectOf(
            "type" to "httpupgrade",
            "host" to host,
            "path" to path,
        )
        "quic" -> jsonObjectOf("type" to "quic")
        "xhttp" -> throw ProfileFormatException("Транспорт xhttp не поддерживается pinned sing-box")
        else -> throw ProfileFormatException("Транспорт '$network' не поддерживается pinned sing-box")
    }

    private fun normalizeShadowsocksLegacy(input: String): String {
        if (!input.startsWith("ss://", ignoreCase = true)) return input
        val suffixIndex = input.indexOfFirst { it == '#' || it == '?' }
        val suffix = if (suffixIndex >= 0) input.substring(suffixIndex) else ""
        val main = if (suffixIndex >= 0) input.substring(5, suffixIndex) else input.substring(5)
        if (main.contains('@')) return input
        val decoded = runCatching { decodeBase64(main) }.getOrNull() ?: return input
        if (!decoded.contains('@')) return input
        return "ss://$decoded$suffix"
    }

    private fun parseHostPort(value: String): Pair<String, Int> {
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end < 0) throw ProfileFormatException("Некорректный IPv6 адрес")
            val host = value.substring(1, end)
            val port = value.substring(end + 1).removePrefix(":").toIntOrNull() ?: -1
            return host to port
        }
        val colon = value.lastIndexOf(':')
        return if (colon > 0 && value.indexOf(':') == colon) {
            value.substring(0, colon) to (value.substring(colon + 1).toIntOrNull() ?: -1)
        } else value to -1
    }

    private fun queryParameters(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        return query.split('&').mapNotNull { part ->
            val key = part.substringBefore('=')
            if (key.isBlank()) return@mapNotNull null
            key to percentDecode(part.substringAfter('=', ""))
        }.toMap()
    }

    private fun defaultPort(scheme: String): Int = when (scheme) {
        "socks" -> 1080
        "http" -> 8080
        "https" -> 443
        "ss" -> 8388
        else -> 443
    }

    private fun requirePort(port: Int): Int {
        if (port !in 1..65535) throw ProfileFormatException("Порт должен быть от 1 до 65535")
        return port
    }

    private fun normalizeHost(host: String): String {
        val value = host.removePrefix("[").removeSuffix("]").trim()
        if (value.isBlank() || value.any { it.isWhitespace() }) throw ProfileFormatException("Некорректный адрес сервера")
        return if (value.contains(':')) value else runCatching { IDN.toASCII(value) }.getOrDefault(value).lowercase()
    }

    private fun protocolName(scheme: String): String = when (scheme.lowercase()) {
        "vless" -> "VLESS"
        "vmess" -> "VMESS"
        "ss", "shadowsocks" -> "SHADOWSOCKS"
        "trojan" -> "TROJAN"
        "hy2", "hysteria2" -> "HYSTERIA2"
        "tuic" -> "TUIC"
        "socks" -> "SOCKS"
        "http", "https" -> "HTTP"
        else -> scheme.uppercase()
    }

    private fun safeMessage(error: Throwable): String {
        val message = error.message ?: error.javaClass.simpleName
        return message
            .replace(Regex("(?i)(password|uuid|token|secret|key)\\s*[:=]\\s*[^\\s,}&]+"), "$1=[skryto]")
            .replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s]+"), "[URI skryto]")
            .take(240)
    }
}

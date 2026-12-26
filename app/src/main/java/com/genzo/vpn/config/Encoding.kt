package com.genzo.vpn.config

import java.net.URLDecoder
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
internal fun decodeBase64(value: String): String {
    val compact = value.filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/')
    val padded = compact.padEnd((compact.length + 3) / 4 * 4, '=')
    return String(Base64.Default.decode(padded), Charsets.UTF_8)
}

@OptIn(ExperimentalEncodingApi::class)
internal fun decodeBase64Url(value: String): String = decodeBase64(value)

@OptIn(ExperimentalEncodingApi::class)
internal fun encodeBase64Url(value: ByteArray): String =
    Base64.UrlSafe.withoutPadding().encode(value)

internal fun percentDecode(value: String): String =
    URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

package com.genzo.vpn.config

import java.net.URI

/** Small validation layer used before native core startup; native checkConfig remains authoritative. */
object CoreConfigValidator {
    fun validate(settings: CoreSettings) {
        if (settings.dnsMode == "CUSTOM") {
            val uri = runCatching { URI(settings.customDnsUrl) }.getOrNull()
                ?: throw IllegalArgumentException("Пользовательский DNS должен использовать HTTPS")
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                "Пользовательский DNS должен быть HTTPS URL без встроенных учётных данных"
            }
        }
        require(settings.defaultOutbound == "proxy" || settings.defaultOutbound == "direct") {
            "Неизвестный outbound по умолчанию"
        }
        require(settings.appFilterMode in setOf("NONE", "WHITE", "BLACK")) {
            "Неизвестный режим фильтрации приложений"
        }
    }
}

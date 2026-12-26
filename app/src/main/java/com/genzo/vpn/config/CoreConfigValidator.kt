package com.genzo.vpn.config

/** Small validation layer used before native core startup; native checkConfig remains authoritative. */
object CoreConfigValidator {
    fun validate(settings: CoreSettings) {
        if (settings.dnsMode == "CUSTOM") {
            require(settings.customDnsUrl.startsWith("https://")) {
                "Пользовательский DNS должен использовать HTTPS"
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

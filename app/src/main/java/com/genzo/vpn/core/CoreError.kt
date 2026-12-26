package com.genzo.vpn.core

internal fun sanitizeCoreError(error: Throwable): String = (error.message ?: error.javaClass.simpleName)
    .replace(Regex("(?i)(password|uuid|token|secret|key)\\s*[:=]\\s*[^\\s,}&]+"), "$1=[skryto]")
    .replace(Regex("(?i)\\\"(password|uuid|token|secret|key)\\\"\\s*:\\s*\\\"[^\\\"]*\\\""), "\"$1\":\"[skryto]\"")
    .replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s]+"), "[URI skryto]")
    .take(240)

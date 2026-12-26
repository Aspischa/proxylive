package com.genzo.vpn.config

import kotlinx.serialization.json.JsonObject

data class ParsedProfile(
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val outbound: JsonObject,
    /** Original import representation. It is encrypted before it reaches Room. */
    val rawInput: String,
)

data class ParsedImport(
    val profiles: List<ParsedProfile>,
    val errors: List<String>,
)

class ProfileFormatException(message: String) : Exception(message)

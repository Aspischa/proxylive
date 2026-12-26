package com.genzo.vpn.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal val configJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = false
}

internal fun jsonObjectOf(vararg values: Pair<String, Any?>): JsonObject = buildJsonObject {
    values.forEach { (key, value) ->
        when (value) {
            null -> Unit
            is JsonElement -> put(key, value)
            is String -> put(key, value)
            is Number -> put(key, value)
            is Boolean -> put(key, value)
            is Iterable<*> -> putJsonArray(key) {
                value.forEach { item ->
                    when (item) {
                        is JsonElement -> add(item)
                        is String -> add(item)
                        is Number -> add(item)
                        is Boolean -> add(item)
                        else -> add(item.toString())
                    }
                }
            }
            is Map<*, *> -> putJsonObject(key) {
                value.forEach { (mapKey, mapValue) -> put(mapKey.toString(), mapValue?.toString()) }
            }
            else -> put(key, value.toString())
        }
    }
}

internal fun JsonObject.string(key: String): String? =
    this[key]?.let { element ->
        when (element) {
            is JsonPrimitive -> element.contentOrNull
            else -> null
        }
    }

internal fun JsonObject.int(key: String): Int? =
    this[key]?.let { element ->
        when (element) {
            is JsonPrimitive -> element.contentOrNull?.toIntOrNull()
            else -> null
        }
    }

internal fun JsonObject.boolean(key: String): Boolean? =
    this[key]?.let { element ->
        when (element) {
            is JsonPrimitive -> element.booleanOrNull
            else -> null
        }
    }

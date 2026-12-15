package com.tideengine.mobile.auth.cap

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal sealed interface CapBridgeResult {
    data object Ready : CapBridgeResult
    data class Solved(val token: String) : CapBridgeResult
    data object Failed : CapBridgeResult
}

/** 桥接消息不携带业务凭据；只接受当前请求的有界、类型明确的结果。 */
internal fun parseCapMessage(raw: String, requestId: String): CapBridgeResult? {
    if (raw.length > 512) return null
    val payload = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    val version = payload["version"] as? JsonPrimitive ?: return null
    if (version.isString || version.intOrNull != 1) return null
    fun stringField(key: String): String? = (payload[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (stringField("id") != requestId) return null
    return when (stringField("type")) {
        "ready" -> CapBridgeResult.Ready
        "solved" -> {
            val token = stringField("token") ?: return CapBridgeResult.Failed
            if (Regex("[a-f0-9]{16}:[a-f0-9]{30}").matches(token)) CapBridgeResult.Solved(token) else CapBridgeResult.Failed
        }
        "error" -> CapBridgeResult.Failed
        else -> null
    }
}

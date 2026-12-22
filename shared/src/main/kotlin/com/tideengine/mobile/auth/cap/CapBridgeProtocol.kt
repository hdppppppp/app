package com.tideengine.mobile.auth.cap

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal data class CapApiRequest(
    val requestId: String,
    val operation: String,
    val input: JsonObject,
)

internal data class CapBridgeContext(
    val action: String,
    val subject: String,
)

internal sealed interface CapBridgeResult {
    data object Ready : CapBridgeResult
    data class Solved(val token: String) : CapBridgeResult
    data class ApiRequest(val request: CapApiRequest) : CapBridgeResult
    data object Failed : CapBridgeResult
}

/** 桥接只允许本次挑战中的证明请求，不传递账号密码或其他业务请求。 */
internal fun parseCapMessage(raw: String, requestId: String, context: CapBridgeContext? = null): CapBridgeResult? {
    if (raw.length > 8192) return null
    val payload = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    val version = payload["version"] as? JsonPrimitive ?: return null
    if (version.isString || version.intOrNull != 1) return null
    fun stringField(key: String): String? = (payload[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    if (stringField("id") != requestId) return null
    return when (stringField("type")) {
        "ready" -> CapBridgeResult.Ready
        "solved" -> {
            val token = stringField("token") ?: return CapBridgeResult.Failed
            if (Regex("[a-f0-9]{16}:[a-f0-9]{30}").matches(token)) CapBridgeResult.Solved(token) else CapBridgeResult.Failed
        }
        "api-request" -> {
            val apiRequestId = stringField("requestId") ?: return null
            if (!Regex("[a-f0-9-]{36}").matches(apiRequestId)) return null
            val operation = stringField("operation") ?: return null
            if (operation != "challenge" && operation != "redeem") return null
            val input = payload["input"] as? JsonObject ?: return null
            if (operation == "challenge" && (context == null || !isBoundChallengeInput(input, context))) return null
            if (operation == "redeem" && !isValidRedeemInput(input)) return null
            CapBridgeResult.ApiRequest(CapApiRequest(apiRequestId, operation, input))
        }
        "error" -> CapBridgeResult.Failed
        else -> null
    }
}

private fun isBoundChallengeInput(input: JsonObject, context: CapBridgeContext): Boolean {
    if (input.keys != setOf("action", "subject", "client")) return false
    val action = (input["action"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return false
    val subject = (input["subject"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return false
    val client = (input["client"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return false
    return action in setOf("login", "register", "email_code") && action == context.action &&
        subject == context.subject && subject.isNotBlank() && subject.length <= 160 && client == "android"
}

private fun isValidRedeemInput(input: JsonObject): Boolean {
    if (input.keys != setOf("token", "solutions")) return false
    val token = (input["token"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return false
    if (!Regex("[a-f0-9]{50}").matches(token)) return false
    val solutions = input["solutions"] as? JsonArray ?: return false
    if (solutions.size != 50 && solutions.size != 100) return false
    return solutions.all { value ->
        val primitive = value as? JsonPrimitive ?: return@all false
        !primitive.isString && primitive.longOrNull?.let { it in 0..9007199254740991L } == true
    }
}

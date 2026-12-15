package com.tideengine.mobile.api.dto

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 用主仓契约的真实字段形状锁定客户端 DTO 解析与请求体，防止后端字段变更悄悄失效。 */
class ApiContractTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
        encodeDefaults = true
    }

    @Test
    fun decodesGameAccountEntitlement() {
        val account = json.decodeFromString<GameAccountDto>(
            """
            {
              "id": "a1", "serverName": "测试服", "serverId": 1, "originalServerId": "1",
              "roleId": "r1", "nickname": "测试号", "headImg": null, "authMethod": "password",
              "isPrimary": true, "verifiedAt": null, "boundAt": "2026-12-15T10:00:00.000Z",
              "createdAt": "2026-12-15T10:00:00.000Z", "updatedAt": "2026-12-15T10:00:00.000Z",
              "entitlement": {"status": "active", "expiresAt": "2027-01-14T10:00:00.000Z"}
            }
            """.trimIndent(),
        )
        assertEquals(GameAccountEntitlementStatus.Active, account.entitlement?.status)
        assertEquals("2027-01-14T10:00:00.000Z", account.entitlement?.expiresAt)
    }

    @Test
    fun decodesRewardGrantWithItemsAndNotification() {
        val reward = json.decodeFromString<RewardGrantDto>(
            """
            {
              "id": "r1", "userId": "u1", "title": "七日奖励", "reason": "活动奖励",
              "deliveryMode": "claimable", "status": "pending", "notifyEmail": true,
              "totalAmountCents": 1000, "expiresAt": "2027-01-01T00:00:00.000Z",
              "issuedAt": "2026-12-15T10:00:00.000Z", "claimedAt": null,
              "createdAt": "2026-12-15T10:00:00.000Z",
              "items": [{"id": "i1", "itemType": "balance", "amountCents": 1000, "displayName": "余额 10 元"}],
              "notification": {
                "id": "n1", "status": "failed", "attempts": 2, "lastError": "smtp unavailable",
                "sentAt": null, "updatedAt": "2026-12-15T10:05:00.000Z"
              }
            }
            """.trimIndent(),
        )
        assertEquals(RewardDeliveryMode.Claimable, reward.deliveryMode)
        assertEquals(RewardGrantStatus.Pending, reward.status)
        assertEquals(1000L, reward.totalAmountCents)
        assertEquals(1000L, reward.items.single().amountCents)
        assertEquals(RewardNotificationStatus.Failed, reward.notification?.status)
        assertEquals(2, reward.notification?.attempts)
        assertEquals("smtp unavailable", reward.notification?.lastError)
    }

    @Test
    fun encodesTaskUpdateWithRequiredIdAndDryRun() {
        val encoded = json.parseToJsonElement(
            json.encodeToString(
                UpdateTaskRequest(
                    id = "t1",
                    handlerType = "seven_day_reward",
                    handlerParams = buildJsonObject { put("dryRun", false) },
                ),
            ),
        ).jsonObject
        assertEquals("t1", encoded["id"]?.jsonPrimitive?.content)
        assertEquals("seven_day_reward", encoded["handlerType"]?.jsonPrimitive?.content)
        val params = assertNotNull(encoded["handlerParams"]?.jsonObject)
        assertEquals(false, params["dryRun"]?.jsonPrimitive?.booleanOrNull)
        assertTrue(encoded.keys.containsAll(listOf("id", "handlerType", "handlerParams")))
    }

    @Test
    fun encodesActivationRequest() {
        val encoded = json.parseToJsonElement(
            json.encodeToString(AccountActivationRequest(gameAccountId = "a1", code = "CODE-1234567890-ABC")),
        ).jsonObject
        assertEquals("a1", encoded["gameAccountId"]?.jsonPrimitive?.content)
        assertEquals("CODE-1234567890-ABC", encoded["code"]?.jsonPrimitive?.content)
    }
}

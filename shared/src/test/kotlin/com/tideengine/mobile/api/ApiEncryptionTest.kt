package com.tideengine.mobile.api

import com.nimbusds.jose.EncryptionMethod
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWEAlgorithm
import com.nimbusds.jose.JWEHeader
import com.nimbusds.jose.JWEObject
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.DirectEncrypter
import com.nimbusds.jose.crypto.RSADecrypter
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.junit.Assume.assumeNotNull

class ApiEncryptionTest {
    private val json = Json

    @Test
    fun compactHeaderLimitMatchesTheWebAndServerValidators() {
        for (length in listOf(508, 512, 514, 516, 1024)) {
            val wire = "A".repeat(length) + "..AAAAAAAAAAAAAAAA.AA.AAAAAAAAAAAAAAAAAAAAAA"
            if (length <= 512) wire.checkJweResponse()
            else assertFailsWith<IllegalStateException> { wire.checkJweResponse() }
        }
    }

    @Test
    fun onlyCanonicalCompactResponsesCanUseTheOneTimeKey() = runBlocking {
        val id = "2b64cee1-2717-4386-b8ae-510646ec994f"
        val key = ByteArray(32) { (it + 1).toByte() }
        val body = EncryptedResponse(1, "app", id, 200, "application/json", body = "e30")
        val jwe = JWEObject(JWEHeader.Builder(JWEAlgorithm.DIR, EncryptionMethod.A256GCM)
            .type(JOSEObjectType("tide-api+jwe")).keyID(id).build(),
            Payload(json.encodeToString(EncryptedResponse.serializer(), body)))
        jwe.encrypt(DirectEncrypter(key))
        val wire = jwe.serialize()
        val parts = wire.split('.')
        fun replace(index: Int, value: String) = parts.toMutableList().also { it[index] = value }.joinToString(".")
        val malformed = listOf(
            wire.substringBeforeLast('.'), "$wire.", replace(0, ""), replace(0, "A".repeat(516)),
            replace(1, "AA"), replace(2, parts[2].dropLast(2)), replace(2, "+" + parts[2].drop(1)),
            replace(3, ""), replace(3, "A"), replace(3, "AAB"), replace(3, "AA=="),
            replace(4, parts[4].dropLast(1)), replace(4, parts[4].dropLast(1) + "B"),
        )
        for (invalid in malformed) {
            val copy = key.copyOf()
            val pending = PendingEncryption(id, copy, "")
            assertFailsWith<IllegalStateException> { pending.open(invalid) }
            assertContentEquals(ByteArray(32), copy)
            assertFailsWith<IllegalStateException> { pending.open(wire) }
        }
        val pending = PendingEncryption(id, key, "")
        assertEquals(body, pending.open(wire))
        assertContentEquals(ByteArray(32), key)
        assertFailsWith<IllegalStateException> { pending.open(wire) }
        Unit
    }

    @Test
    fun cancellationBeforeDispatchReleasesResponseKey() = runBlocking {
        val key = ByteArray(32) { 1 }
        val pending = PendingEncryption("cancelled", key, "")
        launch {
            cancel()
            pending.open("")
        }.join()
        assertContentEquals(ByteArray(32), key)
    }

    @Test
    fun requestAndResponseKeepPerRequestIdentity() = runBlocking {
        val rsa = RSAKeyGenerator(3072).generate()
        val public = com.nimbusds.jose.jwk.RSAKey.Builder(rsa.toPublicJWK())
            .algorithm(JWEAlgorithm.RSA_OAEP_256).keyID(rsa.computeThumbprint().toString()).build()
        val http = HttpClient(MockEngine { error("本测试不访问网络") })
        try {
            val crypto = ApiEncryption(http)
            val config = EncryptionConfig(1, "required", json.parseToJsonElement(public.toJSONString()).jsonObject)
            crypto.prepare(config, "POST", "/api/app/v1/auth/login", null, "{\"identifier\":\"isolated-user\"}").use { pending ->
                assertFalse(pending.wire.contains("isolated-user"))
                val request = JWEObject.parse(pending.wire)
                request.decrypt(RSADecrypter(rsa))
                val data = json.parseToJsonElement(request.payload.toString()).jsonObject
                val id = data.getValue("id").jsonPrimitive.content
                val key = Base64.getUrlDecoder().decode(data.getValue("responseKey").jsonPrimitive.content)
                val response = buildJsonObject {
                    put("v", 1); put("client", "app"); put("id", id); put("status", 401)
                    put("contentType", "application/json"); put("body", "e30")
                }
                val encrypted = JWEObject(JWEHeader.Builder(JWEAlgorithm.DIR, EncryptionMethod.A256GCM)
                    .type(JOSEObjectType("tide-api+jwe")).keyID(id).build(), Payload(response.toString()))
                encrypted.encrypt(DirectEncrypter(key))
                assertEquals(401, pending.open(encrypted.serialize()).status)
                crypto.prepare(config, "GET", "/api/app/v1/auth/me", "isolated-token", null).use { other ->
                    assertFailsWith<IllegalStateException> { other.open(encrypted.serialize()) }
                }
                key.fill(0)
            }
        } finally { http.close() }
    }

    @Test
    fun configRejectsInvalidModesAndMissingOrAmbiguousKeys() = runBlocking {
        val rsa = RSAKeyGenerator(3072).generate()
        val public = com.nimbusds.jose.jwk.RSAKey.Builder(rsa.toPublicJWK())
            .algorithm(JWEAlgorithm.RSA_OAEP_256).keyID(rsa.computeThumbprint().toString()).build()
        val key = json.parseToJsonElement(public.toJSONString()).jsonObject
        val configs = listOf(EncryptionConfig(1, "off", key), EncryptionConfig(1, "optional", key),
            EncryptionConfig(1, "required", buildJsonObject { key.forEach { (k, v) -> put(k, v) }; put("kid", "A".repeat(43)) }),
            EncryptionConfig(1, "required", buildJsonObject { key.forEach { (k, v) -> put(k, v) }; put("use", "sig") }),
            EncryptionConfig(1, "required"), EncryptionConfig(1, "required", key,
                NoiseConfig(1, "Noise_NK_25519_ChaChaPoly_SHA256", "A".repeat(43), "B".repeat(43), 1_800_000)))
        for (config in configs) {
            val http = HttpClient(MockEngine { respond(json.encodeToString(EncryptionConfig.serializer(), config)) })
            try {
                assertFailsWith<IllegalStateException> { ApiEncryption(http).config("https://example.invalid") }
            } finally { http.close() }
        }
        val valid = EncryptionConfig(1, "required", key)
        HttpClient(MockEngine { respond(json.encodeToString(EncryptionConfig.serializer(), valid)) }).use { http ->
            // 即使 JWE 公钥本身有效，固定 Noise 指纹的发布构建也必须拒绝协议切换。
            val pinned = ApiEncryption(http, "A".repeat(43))
            assertFailsWith<IllegalStateException> { pinned.config("https://example.invalid") }
            assertFailsWith<IllegalStateException> { pinned.prepare(valid, "GET", "/api/app/v1/auth/me", null, null) }
        }
        Unit
    }

    @Test
    fun invalidConfigStopsBeforeBusinessRequestEvenWithValidKey() = runBlocking {
        val origin = System.getenv("TIDE_INTEROP_URL")?.takeIf { it.isNotBlank() }
        assumeNotNull(origin)
        checkNotNull(origin)
        val api = ApiClient(origin, "test", { "synthetic-token" }, { error("未认证响应不得清除登录态") })
        try {
            for (mode in listOf("off", "optional")) {
                api.useBaseUrl("$origin/$mode")
                val error = assertFailsWith<ApiException> {
                    api.postJson<String, Unit>("/auth/login", "synthetic-user")
                }
                assertEquals(0, error.status)
            }
            api.useBaseUrl(origin)
            assertEquals(1, api.fetchAvatar("$origin/api/avatars/test.webp")?.size)
        } finally { api.http.close() }
    }

    @Test
    fun nodeJoseInteroperability() = runBlocking {
        val origin = System.getenv("TIDE_INTEROP_URL")?.takeIf { it.isNotBlank() }
        assumeNotNull(origin)
        var unauthorized = false
        val api = ApiClient(origin!!, "test", { "synthetic-interop-token" }, { unauthorized = true })
        try {
            val error = assertFailsWith<ApiException> {
                api.postJson<Map<String, String>, Unit>("/auth/login", mapOf("identifier" to "synthetic-user"))
            }
            assertEquals(401, error.status)
            assertEquals("跨语言互通完成", error.message)
            assertEquals(true, unauthorized)
        } finally { api.http.close() }
    }
}

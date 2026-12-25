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
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.junit.Assume.assumeNotNull

class ApiEncryptionTest {
    private val json = Json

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
    fun invalidConfigStopsBeforeBusinessRequestEvenWithValidKey() = runBlocking {
        val rsa = RSAKeyGenerator(3072).generate()
        val public = com.nimbusds.jose.jwk.RSAKey.Builder(rsa.toPublicJWK())
            .algorithm(JWEAlgorithm.RSA_OAEP_256).keyID(rsa.computeThumbprint().toString()).build()
        val key = json.parseToJsonElement(public.toJSONString()).jsonObject
        val configs = listOf(EncryptionConfig(1, "off", key), EncryptionConfig(1, "optional", key),
            EncryptionConfig(1, "required"), EncryptionConfig(1, "required", key,
                NoiseConfig(1, "Noise_NK_25519_ChaChaPoly_SHA256", "A".repeat(43), "B".repeat(43), 1_800_000)))
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val config = configs.getOrNull(requests.size)
                requests.add(it.requestMethod + " " + it.requestURI.path)
                if (it.requestHeaders.containsKey("Authorization") || it.requestBody.read() != -1) requests.add("unexpected-data")
                val bytes = if (config == null) byteArrayOf(1) else json.encodeToString(EncryptionConfig.serializer(), config).encodeToByteArray()
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        val origin = "http://127.0.0.1:${server.address.port}"
        val api = ApiClient(origin, "test", { "synthetic-token" }, { error("未认证响应不得清除登录态") })
        try {
            for (index in configs.indices) {
                val error = assertFailsWith<ApiException> {
                    api.postJson<String, Unit>("/auth/login", "synthetic-user")
                }
                assertEquals(0, error.status)
                assertEquals(List(index + 1) { "GET /api/app/v1/transport/config" }, requests.toList())
            }
            assertEquals(1, api.fetchAvatar("$origin/api/avatars/test.webp")?.size)
            assertEquals("GET /api/avatars/test.webp", requests.last())
        } finally {
            api.http.close()
            server.stop(0)
        }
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

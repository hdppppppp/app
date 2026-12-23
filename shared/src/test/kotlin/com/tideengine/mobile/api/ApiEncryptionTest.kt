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
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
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
            val crypto = ApiEncryption(http, required = true)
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
    fun requiredBuildRejectsDisabledServer() = runBlocking {
        val http = HttpClient(MockEngine { respond("{\"version\":1,\"mode\":\"off\"}") })
        try {
            assertFailsWith<IllegalStateException> { ApiEncryption(http, required = true).config("https://example.invalid") }
            assertEquals("off", ApiEncryption(http, required = false).config("https://example.invalid").mode)
        } finally { http.close() }
    }

    @Test
    fun nodeJoseInteroperability() = runBlocking {
        val origin = System.getenv("TIDE_INTEROP_URL")?.takeIf { it.isNotBlank() }
        assumeNotNull(origin)
        val http = HttpClient()
        try {
            val crypto = ApiEncryption(http, required = true)
            crypto.prepare(crypto.config(origin!!), "POST", "/api/app/v1/auth/login", "synthetic-interop-token",
                "{\"identifier\":\"synthetic-user\"}").use { pending ->
                val outer = http.post("$origin/api/app/v1/transport") {
                    setBody(TextContent(pending.wire, ContentType.parse("application/jose")))
                }
                assertEquals(200, outer.status.value)
                val result = pending.open(outer.bodyAsText())
                assertEquals(401, result.status)
                assertEquals("{\"message\":\"跨语言互通完成\"}", Base64.getUrlDecoder().decode(result.body).toString(Charsets.UTF_8))
            }
        } finally { http.close() }
    }
}

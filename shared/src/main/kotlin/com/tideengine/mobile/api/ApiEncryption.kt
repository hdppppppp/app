package com.tideengine.mobile.api

import com.nimbusds.jose.EncryptionMethod
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWEAlgorithm
import com.nimbusds.jose.JWEHeader
import com.nimbusds.jose.JWEObject
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.DirectDecrypter
import com.nimbusds.jose.crypto.RSAEncrypter
import com.nimbusds.jose.jwk.RSAKey
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

internal const val ENCRYPTED_MEDIA_TYPE = "application/jose"
internal const val ENCRYPTED_MAX_BYTES = 32 * 1024 * 1024
private const val ENCRYPTED_TYPE = "tide-api+jwe"
private val protocolJson = Json { encodeDefaults = true; explicitNulls = false }

@Serializable
internal data class EncryptionConfig(val version: Int, val mode: String, val key: JsonObject? = null, val noise: NoiseConfig? = null)

@Serializable
internal data class EncryptedRequest(
    val v: Int = 1,
    val client: String = "app",
    val id: String,
    val time: Long,
    val method: String,
    val url: String,
    val authorization: String? = null,
    val contentType: String? = null,
    val body: String? = null,
    val responseKey: String,
)

@Serializable
internal data class EncryptedResponse(
    val v: Int,
    val client: String,
    val id: String,
    val status: Int,
    val contentType: String,
    val retryAfter: String? = null,
    val body: String,
)

/** 使用标准 JWE 库；回包密钥只属于当前请求，禁止日志、持久化和失败后明文重发。 */
internal class ApiEncryption(private val http: HttpClient, private val required: Boolean) {
    private val mutex = Mutex()
    private var cached: Pair<String, EncryptionConfig>? = null
    private val noise = NoiseEncryption(http)

    suspend fun invalidate() = mutex.withLock { cached = null }

    suspend fun config(origin: String): EncryptionConfig = mutex.withLock {
        cached?.takeIf { it.first == origin }?.second ?: run {
            val response = http.get("$origin/api/app/v1/transport/config")
            check(response.status.value == 200)
            val text = response.bodyAsText()
            check(text.length < 4096)
            val config = protocolJson.decodeFromString<EncryptionConfig>(text)
            check(config.version == 1 && config.mode in setOf("off", "optional", "required"))
            check(!required || config.mode != "off")
            if (config.mode != "off" && config.noise == null) publicKey(config)
            check(config.key == null || config.noise == null)
            cached = origin to config
            config
        }
    }

    suspend fun prepare(config: EncryptionConfig, method: String, url: String, token: String?, body: String?, origin: String? = null): PendingApiEncryption =
        withContext(Dispatchers.Default) {
            config.noise?.let { return@withContext noise.prepare(checkNotNull(origin), it, method, url, token, body) }
            val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
            try {
                val id = UUID.randomUUID().toString()
                val payload = EncryptedRequest(id = id, time = System.currentTimeMillis(), method = method, url = url,
                    authorization = token?.let { "Bearer $it" }, contentType = body?.let { "application/json" },
                    body = body?.toByteArray(Charsets.UTF_8)?.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) },
                    responseKey = Base64.getUrlEncoder().withoutPadding().encodeToString(key))
                val public = publicKey(config)
                val jwe = JWEObject(JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A256GCM)
                    .type(JOSEObjectType(ENCRYPTED_TYPE)).keyID(public.keyID).build(), Payload(protocolJson.encodeToString(payload)))
                jwe.encrypt(RSAEncrypter(public))
                PendingEncryption(id, key, jwe.serialize()).also { check(it.wire.length <= ENCRYPTED_MAX_BYTES) }
            } catch (error: Throwable) { key.fill(0); throw error }
        }

    private fun publicKey(config: EncryptionConfig): RSAKey {
        val key = RSAKey.parse(checkNotNull(config.key).toString())
        check(!key.isPrivate && key.size() in 3072..4096 && key.publicExponent.decodeToBigInteger().toInt() == 65537)
        check(key.algorithm == JWEAlgorithm.RSA_OAEP_256 && key.keyID == key.computeThumbprint().toString())
        return key
    }
}

internal interface PendingApiEncryption : AutoCloseable {
    val wire: String
    val endpoint: String
    val mediaType: String
    suspend fun open(text: String): EncryptedResponse
}

internal class PendingEncryption(private val id: String, private val key: ByteArray, override val wire: String) : PendingApiEncryption {
    override val endpoint = "/api/app/v1/transport"
    override val mediaType = ENCRYPTED_MEDIA_TYPE
    override suspend fun open(text: String): EncryptedResponse = withContext(Dispatchers.Default) {
        check(text.length <= ENCRYPTED_MAX_BYTES)
        val jwe = JWEObject.parse(text)
        check(jwe.header.algorithm == JWEAlgorithm.DIR && jwe.header.encryptionMethod == EncryptionMethod.A256GCM &&
            jwe.header.type == JOSEObjectType(ENCRYPTED_TYPE) && jwe.header.keyID == id &&
            jwe.header.compressionAlgorithm == null && jwe.header.criticalParams.isNullOrEmpty())
        jwe.decrypt(DirectDecrypter(key))
        val result = protocolJson.decodeFromString<EncryptedResponse>(jwe.payload.toString())
        check(result.v == 1 && result.client == "app" && result.id == id && result.status in 200..599)
        result
    }

    override fun close() { key.fill(0) }
}

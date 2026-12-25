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
import com.tideengine.mobile.shared.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

internal const val ENCRYPTED_MEDIA_TYPE = "application/jose"
internal const val ENCRYPTED_MAX_BYTES = 32 * 1024 * 1024
private const val ENCRYPTED_TYPE = "tide-api+jwe"
private val protocolJson = Json { encodeDefaults = true; explicitNulls = false }

internal fun ByteArray.encoded(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)

internal fun String.encodeTransportBody(): String {
    val bytes = encodeToByteArray()
    return try { bytes.encoded() } finally { bytes.fill(0) }
}

/** 只接受规范无填充 base64url。末尾未使用的位应为零，避免重新编码大报文来检查。 */
internal fun String.decodeTransportBytes(): ByteArray {
    check('=' !in this)
    when (length % 4) {
        1 -> error("加密内容编码无效")
        2 -> check(last() in "AQgw")
        3 -> check(last() in "AEIMQUYcgkosw048")
    }
    return Base64.getUrlDecoder().decode(this)
}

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
internal class ApiEncryption(
    private val http: HttpClient,
    private val pinnedNoiseKeyId: String = BuildConfig.NOISE_KEY_ID,
) {
    private val mutex = Mutex()
    private var cached: Pair<String, EncryptionConfig>? = null
    private val noise = NoiseEncryption(http)

    suspend fun invalidate() = mutex.withLock {
        cached = null
        noise.invalidate()
    }

    suspend fun config(origin: String): EncryptionConfig = mutex.withLock {
        cached?.takeIf { it.first == origin }?.second ?: run {
            val config = http.prepareGet("$origin/api/app/v1/transport/config").execute { response ->
                check(response.status.value == 200)
                val text = readBounded(response, 4096).decodeToString(throwOnInvalidSequence = true)
                protocolJson.decodeFromString<EncryptionConfig>(text)
            }
            validate(config)
            if (cached?.first != origin) noise.invalidate()
            cached = origin to config
            config
        }
    }

    private fun validate(config: EncryptionConfig): RSAKey? {
        check(config.version == 1 && config.mode == "required")
        check((config.key != null) xor (config.noise != null))
        val options = config.noise
        if (options != null) {
            options.validate(pinnedNoiseKeyId)
            return null
        }

        // 预置指纹的发行包只信任对应的 Noise 部署，不接受退回 JWE。
        check(pinnedNoiseKeyId.isEmpty())
        val raw = checkNotNull(config.key)
        check(raw.keys == setOf("kty", "n", "e", "alg", "kid"))
        val key = RSAKey.parse(raw.toString())
        val encodedModulus = key.modulus.toString()
        check(encodedModulus.length in 512..683)
        val bytes = encodedModulus.decodeTransportBytes()
        check(bytes.first() != 0.toByte())
        val modulus = BigInteger(1, bytes)
        check(!key.isPrivate && modulus.bitLength() in 3072..4096 && modulus.testBit(0))
        check(key.publicExponent.decodeToBigInteger() == BigInteger.valueOf(65537L) && key.publicExponent.toString() == "AQAB")
        check(key.algorithm == JWEAlgorithm.RSA_OAEP_256 && key.keyID == key.computeThumbprint().toString())
        return key
    }

    suspend fun prepare(config: EncryptionConfig, method: String, url: String, token: String?, body: String?, origin: String? = null): PendingApiEncryption {
        val public = validate(config)
        config.noise?.let { return noise.prepare(checkNotNull(origin), it, method, url, token, body) }

        // 调度器切回调用方时仍可收到取消，外层持有密钥才能保证未交付的请求得到清理。
        val key = ByteArray(32)
        try {
            return withContext(Dispatchers.Default) {
                SecureRandom().nextBytes(key)
                val id = UUID.randomUUID().toString()
                val payload = EncryptedRequest(id = id, time = System.currentTimeMillis(), method = method, url = url,
                    authorization = token?.let { "Bearer $it" }, contentType = body?.let { "application/json" },
                    body = body?.encodeTransportBody(), responseKey = key.encoded())
                checkNotNull(public)
                val plain = protocolJson.encodeToString(payload).encodeToByteArray()
                val jwe = try {
                    JWEObject(JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A256GCM)
                        .type(JOSEObjectType(ENCRYPTED_TYPE)).keyID(public.keyID).build(), Payload(plain))
                        .also { it.encrypt(RSAEncrypter(public)) }
                } finally { plain.fill(0) }
                PendingEncryption(id, key, jwe.serialize()).also { check(it.wire.length <= ENCRYPTED_MAX_BYTES) }
            }
        } catch (error: Throwable) {
            key.fill(0)
            throw error
        }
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
    private var closed = false
    override suspend fun open(text: String): EncryptedResponse = withContext(Dispatchers.Default) {
        check(!closed && text.length <= ENCRYPTED_MAX_BYTES)
        val jwe = JWEObject.parse(text)
        check(jwe.header.algorithm == JWEAlgorithm.DIR && jwe.header.encryptionMethod == EncryptionMethod.A256GCM &&
            jwe.header.type == JOSEObjectType(ENCRYPTED_TYPE) && jwe.header.keyID == id &&
            jwe.header.includedParams == setOf("alg", "enc", "typ", "kid"))
        try { jwe.decrypt(DirectDecrypter(key)) } finally { close() }
        val bytes = jwe.payload.toBytes()
        val result = try {
            protocolJson.decodeFromString<EncryptedResponse>(bytes.decodeToString(throwOnInvalidSequence = true))
        } finally { bytes.fill(0) }
        check(result.v == 1 && result.client == "app" && result.id == id && result.status in 200..599)
        result
    }

    override fun close() {
        closed = true
        key.fill(0)
    }
}

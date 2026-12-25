package com.tideengine.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

internal const val NOISE_MEDIA_TYPE = "application/vnd.tide.noise+json"
private val noiseJson = Json { encodeDefaults = true; explicitNulls = false }

@Serializable
internal data class NoiseConfig(val version: Int, val suite: String, val publicKey: String, val keyId: String, val sessionTtlMs: Long) {
    fun validate(pinnedKeyId: String) {
        check(version == 1 && suite == "Noise_NK_25519_ChaChaPoly_SHA256" && sessionTtlMs == 1_800_000L)
        check(publicKey.length == 43 && keyId.length == 43)
        val key = publicKey.decodeTransportBytes()
        check(key.size == 32 && key.any { it != key[0] })
        check(MessageDigest.getInstance("SHA-256").digest(key).encoded() == keyId)
        check(pinnedKeyId.isEmpty() || keyId == pinnedKeyId)
    }
}

@Serializable
private data class NoiseHello(val keyId: String, val hello: String)
@Serializable
private data class NoiseAccepted(val session: String, val reply: String, val expires: Long)
@Serializable
private data class NoiseWire(val session: String, val seq: Int, val packet: String)
@Serializable
private data class NoiseRequest(
    val v: Int = 1,
    val client: String = "app",
    val id: String,
    val time: Long,
    val method: String,
    val url: String,
    val authorization: String? = null,
    val contentType: String? = null,
    val body: String? = null,
)

/** 同源会话只负责传输保护；未知结果不重试，失败会话只在下一次用户操作时重新握手。 */
internal class NoiseEncryption(private val http: HttpClient) {
    private val mutex = Mutex()
    private var current: Session? = null

    suspend fun invalidate() = mutex.withLock {
        current?.retire()
        current = null
    }

    private class Session(val origin: String, val keyId: String, val id: String, val handle: Int, val expires: Long) {
        var next = 0
        private var references = 0
        private var retired = false
        private var freed = false

        @Synchronized fun retain() { check(!retired); references++ }
        @Synchronized fun retire() { retired = true; releaseIfUnused() }
        @Synchronized fun release() { references--; releaseIfUnused() }
        private fun releaseIfUnused() {
            if (retired && references == 0 && !freed) { freed = true; NoiseNative.free(handle) }
        }
        @Synchronized fun usable() = !retired && expires > System.currentTimeMillis() + 5 * 60_000 && next < (1 shl 24)
    }

    suspend fun prepare(origin: String, config: NoiseConfig, method: String, url: String, token: String?, body: String?): PendingApiEncryption {
        val (session, seq) = mutex.withLock {
            var value = current
            if (value == null || value.origin != origin || value.keyId != config.keyId || !value.usable()) {
                value?.retire()
                current = null
                value = connect(origin, config)
                current = value
            }
            value.retain()
            value to value.next++
        }
        try {
            return withContext(Dispatchers.Default) {
                val id = UUID.randomUUID().toString()
                val request = NoiseRequest(id = id, time = System.currentTimeMillis(), method = method, url = url,
                    authorization = token?.let { "Bearer $it" }, contentType = body?.let { "application/json" },
                    body = body?.encodeTransportBody())
                val plaintext = noiseJson.encodeToString(request).toByteArray(Charsets.UTF_8)
                val packet = try { NoiseNative.seal(session.handle, seq, plaintext) } finally { plaintext.fill(0) }
                val wire = noiseJson.encodeToString(NoiseWire(session.id, seq, packet.encoded()))
                check(wire.length <= ENCRYPTED_MAX_BYTES)
                object : PendingApiEncryption {
                    override val wire = wire
                    override val endpoint = "/api/app/v1/transport/noise"
                    override val mediaType = NOISE_MEDIA_TYPE
                    private var complete = false
                    private var closed = false

                    override suspend fun open(text: String): EncryptedResponse = withContext(Dispatchers.Default) {
                        check(!closed && !complete && text.length <= ENCRYPTED_MAX_BYTES)
                        val response = noiseJson.decodeFromString<NoiseWire>(text)
                        check(response.session == session.id && response.seq == seq && response.packet.length >= 67)
                        val bytes = NoiseNative.open(session.handle, seq, response.packet.decodeTransportBytes())
                        val result = try { noiseJson.decodeFromString<EncryptedResponse>(bytes.decodeToString(throwOnInvalidSequence = true)) }
                            finally { bytes.fill(0) }
                        check(result.v == 1 && result.client == "app" && result.id == id && result.status in 200..599)
                        complete = true
                        result
                    }

                    override fun close() {
                        if (closed) return
                        closed = true
                        if (!complete) session.retire()
                        session.release()
                    }
                }
            }
        } catch (error: Throwable) { session.retire(); session.release(); throw error }
    }

    private suspend fun connect(origin: String, config: NoiseConfig): Session {
        // 超时和线程切换均可能在返回结果时取消协程。外层必须始终掌握新句柄的释放权。
        var allocated: Int? = null
        return try {
            withTimeout(10_000) {
                val (handle, hello) = withContext(Dispatchers.Default) {
                    val handle = NoiseNative.clientNew(config.publicKey.decodeTransportBytes())
                    allocated = handle
                    val bytes = NoiseNative.clientHello(handle)
                    check(bytes.size == 48)
                    handle to bytes.encoded()
                }
                val accepted = http.preparePost("$origin/api/app/v1/transport/noise/handshake") {
                    setBody(TextContent(noiseJson.encodeToString(NoiseHello(config.keyId, hello)), ContentType.parse(NOISE_MEDIA_TYPE)))
                }.execute { response ->
                    check(response.status.value == 200)
                    val text = readBounded(response, 2048).decodeToString(throwOnInvalidSequence = true)
                    noiseJson.decodeFromString<NoiseAccepted>(text)
                }
                val session = UUID.fromString(accepted.session)
                check(session.toString() == accepted.session && session.version() == 4 && session.variant() == 2)
                val now = System.currentTimeMillis()
                check(accepted.expires in (now + 60_000)..(now + config.sessionTtlMs + 60_000))
                check(accepted.reply.length == 64)
                val reply = accepted.reply.decodeTransportBytes()
                check(reply.size == 48)
                withContext(Dispatchers.Default) { NoiseNative.clientFinish(handle, reply) }
                Session(origin, config.keyId, accepted.session, handle, minOf(accepted.expires, now + config.sessionTtlMs))
            }
        } catch (error: Throwable) {
            allocated?.let { NoiseNative.free(it) }
            throw error
        }
    }
}

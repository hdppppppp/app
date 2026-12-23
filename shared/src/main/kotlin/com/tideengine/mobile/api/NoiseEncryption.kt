package com.tideengine.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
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
import java.util.Base64
import java.util.UUID

internal const val NOISE_MEDIA_TYPE = "application/vnd.tide.noise+json"
private val noiseJson = Json { encodeDefaults = true; explicitNulls = false }
private fun ByteArray.encoded(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
private fun String.decoded(): ByteArray = Base64.getUrlDecoder().decode(this)

@Serializable
internal data class NoiseConfig(val version: Int, val suite: String, val publicKey: String, val keyId: String, val sessionTtlMs: Long)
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
                value = withTimeout(10_000) { connect(origin, config) }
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
                    body = body?.toByteArray(Charsets.UTF_8)?.encoded())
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
                        check(text.length <= ENCRYPTED_MAX_BYTES)
                        val response = noiseJson.decodeFromString<NoiseWire>(text)
                        check(response.session == session.id && response.seq == seq)
                        val bytes = NoiseNative.open(session.handle, seq, response.packet.decoded())
                        val result = try { noiseJson.decodeFromString<EncryptedResponse>(bytes.toString(Charsets.UTF_8)) }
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
        check(config.version == 1 && config.suite == "Noise_NK_25519_ChaChaPoly_SHA256" && config.sessionTtlMs == 1_800_000L)
        val publicKey = config.publicKey.decoded()
        check(publicKey.size == 32 && publicKey.encoded() == config.publicKey)
        check(MessageDigest.getInstance("SHA-256").digest(publicKey).encoded() == config.keyId)
        val handle = withContext(Dispatchers.Default) { NoiseNative.clientNew(publicKey) }
        try {
            val hello = withContext(Dispatchers.Default) { NoiseNative.clientHello(handle).encoded() }
            val response = http.post("$origin/api/app/v1/transport/noise/handshake") {
                setBody(TextContent(noiseJson.encodeToString(NoiseHello(config.keyId, hello)), ContentType.parse(NOISE_MEDIA_TYPE)))
            }
            check(response.status.value == 200)
            val text = response.bodyAsText()
            check(text.length <= 2048)
            val accepted = noiseJson.decodeFromString<NoiseAccepted>(text)
            check(UUID.fromString(accepted.session).toString() == accepted.session)
            val now = System.currentTimeMillis()
            check(accepted.expires in (now + 60_000)..(now + config.sessionTtlMs + 60_000))
            withContext(Dispatchers.Default) { NoiseNative.clientFinish(handle, accepted.reply.decoded()) }
            return Session(origin, config.keyId, accepted.session, handle, minOf(accepted.expires, now + config.sessionTtlMs))
        } catch (error: Throwable) { NoiseNative.free(handle); throw error }
    }
}

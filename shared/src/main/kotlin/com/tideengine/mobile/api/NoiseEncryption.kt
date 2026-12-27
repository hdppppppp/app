package com.tideengine.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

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

/** 到期、关闭与请求结束可在不同线程发生。退役后拒绝新请求，最后一个在途请求负责归还句柄。 */
internal class NoiseSession(
    val origin: String,
    val keyId: String,
    val id: String,
    val handle: Int,
    private val expires: Long,
    private val deadline: TimeMark,
    private val free: (Int) -> Unit = { NoiseNative.free(it) },
) {
    private var next = 0
    private var references = 0
    private var retired = false
    private var expiry: Job? = null

    @Synchronized
    fun watch(client: Job) {
        check(!retired && expiry == null)

        // 定时任务不能成为单次请求或 HttpClient 的子任务，否则关闭客户端会等待整个会话期限。
        val timer = CoroutineScope(Dispatchers.Default).launch {
            delay(-deadline.elapsedNow())
            retire()
        }
        expiry = timer
        val listener = client.invokeOnCompletion { retire() }
        timer.invokeOnCompletion { listener.dispose() }
    }

    @Synchronized
    fun acquire(): Int? {
        // 首次握手已经检查过服务端时间。复用时提前五分钟更新，系统校时不能延长原生期限。
        val margin = if (next == 0) 0L else 5 * 60_000L
        if (retired || next >= (1 shl 24) || expires <= System.currentTimeMillis() + margin ||
            -deadline.elapsedNow() <= margin.milliseconds) return null
        references++
        return next++
    }

    @Synchronized
    fun retire() {
        if (retired) return
        retired = true
        expiry?.cancel()
        expiry = null
        if (references == 0) free(handle)
    }

    @Synchronized
    fun release() {
        check(references > 0)
        references--
        if (retired && references == 0) free(handle)
    }
}

/** 同源会话只负责传输保护；未知结果不重试，失败会话只在下一次用户操作时重新握手。 */
internal class NoiseEncryption(private val http: HttpClient) {
    private val mutex = Mutex()
    private var current: NoiseSession? = null

    suspend fun invalidate() = mutex.withLock {
        current?.retire()
        current = null
    }

    suspend fun prepare(origin: String, config: NoiseConfig, method: String, url: String, token: String?, body: String?): PendingApiEncryption {
        val (session, seq) = mutex.withLock {
            val previous = current
            if (previous != null && previous.origin == origin && previous.keyId == config.keyId) {
                previous.acquire()?.let { return@withLock previous to it }
            }
            previous?.retire()
            current = null
            val fresh = connect(origin, config)
            try {
                // connect 的超时区间结束后才转交释放权，避免取消与定时任务重复释放同一个句柄。
                fresh.watch(http.coroutineContext.job)
                val first = checkNotNull(fresh.acquire())
                current = fresh
                fresh to first
            } catch (error: Throwable) {
                fresh.retire()
                throw error
            }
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

    private suspend fun connect(origin: String, config: NoiseConfig): NoiseSession {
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
                val expires = minOf(accepted.expires, now + config.sessionTtlMs)
                val deadline = TimeSource.Monotonic.markNow() + (expires - now).milliseconds
                check(accepted.reply.length == 64)
                val reply = accepted.reply.decodeTransportBytes()
                check(reply.size == 48)
                withContext(Dispatchers.Default) { NoiseNative.clientFinish(handle, reply) }
                NoiseSession(origin, config.keyId, accepted.session, handle, expires, deadline)
            }
        } catch (error: Throwable) {
            allocated?.let { NoiseNative.free(it) }
            throw error
        }
    }
}

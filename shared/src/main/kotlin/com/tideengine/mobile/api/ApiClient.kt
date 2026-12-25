package com.tideengine.mobile.api

import com.tideengine.mobile.shared.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.prepareGet
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream

@PublishedApi
internal data class ApiResponse(val status: HttpStatusCode, val bytes: ByteArray)

/**
 * baseUrl 指向服务端根地址，业务资源路径统一拼接为 /api/app/v1 下的独立端点。
 * token 由 TokenStorage 提供，401 时清空并通知外层回到登录页。
 *
 * baseUrl 可在运行时切换（局域网服务发现完成后调用 [useBaseUrl]）：各仓库
 * 持有的是同一个 ApiClient 实例，切根后下一次请求即生效，无需重建依赖图。
 * root 是 @Volatile，请求线程读到的一定是最新值。
 *
 * userAgent 必须带上：服务端登录会话用它解析「登录设备」，缺失会显示成
 * 未知浏览器（服务端 ua-parser 识别 TideEngine-Android/<版本> 前缀）。
 *
 * 请求体先由 kotlinx.serialization 编码为字符串再发送，避免 Ktor 在
 * `setBody(Any)` 时无法从运行时类型推断 serializer。
 */
class ApiClient(
    baseUrl: String,
    private val userAgent: String,
    private val tokenProvider: () -> String?,
    private val onUnauthorized: () -> Unit,
) {
    @Volatile
    private var root: String = baseUrl.trimEnd('/')

    /** 局域网探测 / 手动配置后切换服务端根地址；统一去空白与尾斜杠。 */
    fun useBaseUrl(url: String) {
        root = url.trim().trimEnd('/')
    }

    @PublishedApi
    internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
        encodeDefaults = true
    }

    @PublishedApi
    internal val http = HttpClient {
        expectSuccess = false
        followRedirects = false
        install(ContentNegotiation) {
            json(json)
        }
        install(UserAgent) {
            agent = userAgent
        }
    }

    private val encryption = ApiEncryption(http)

    suspend inline fun <reified T> get(
        path: String,
        query: Map<String, String?> = emptyMap(),
    ): T = send(HttpMethod.Get, path, query, null)

    suspend inline fun <reified T> post(path: String): T =
        send(HttpMethod.Post, path, emptyMap(), null)

    suspend inline fun <reified B : Any, reified T> postJson(path: String, body: B): T =
        send(HttpMethod.Post, path, emptyMap(), json.encodeToString(body))

    suspend inline fun <reified B : Any, reified T> patchJson(path: String, body: B): T =
        send(HttpMethod.Patch, path, emptyMap(), json.encodeToString(body))

    suspend inline fun <reified B : Any, reified T> putJson(path: String, body: B): T =
        send(HttpMethod.Put, path, emptyMap(), json.encodeToString(body))

    suspend inline fun <reified T> delete(path: String): T =
        send(HttpMethod.Delete, path, emptyMap(), null)

    /** 公开头像只允许同源 GET，禁止附带业务令牌、查询参数或请求体。 */
    suspend fun fetchAvatar(url: String): ByteArray? {
        val origin = root
        return http.prepareGet(origin + publicAvatarPath(origin, url)).execute { response ->
            if (response.status.value !in 200..299) null else readBounded(response, 512 * 1024)
        }
    }

    @PublishedApi
    internal suspend inline fun <reified T> send(
        method: HttpMethod,
        path: String,
        query: Map<String, String?>,
        rawJsonBody: String?,
    ): T {
        val response = execute(method, path, query, rawJsonBody)
        try {
            if (response.status.value in 200..299) {
                if (T::class == Unit::class) {
                    @Suppress("UNCHECKED_CAST")
                    return Unit as T
                }
                return json.decodeFromString(response.bytes.decodeToString(throwOnInvalidSequence = true))
            }
            throw errorFrom(response)
        } finally {
            response.bytes.fill(0)
        }
    }

    @PublishedApi
    internal suspend fun execute(
        method: HttpMethod,
        path: String,
        query: Map<String, String?>,
        rawJsonBody: String?,
    ): ApiResponse {
        val origin = root

        // 检查失败时不读取登录令牌，不发送握手或业务报文，同时停止复用原生会话。
        val allowed = transportEnvironmentAllowed(BuildConfig.DEBUG, BuildConfig.API_ANTI_DEBUG_ENABLED) {
            NoiseNative.isDebuggerAttached()
        }
        if (!allowed) {
            encryption.invalidate()
            throw ApiException(status = 0, code = "SECURITY_CHECK_FAILED", message = "当前运行环境无法通过安全检查")
        }
        val requestToken = tokenProvider()
        val url = buildString {
            append(appApiPath(path))
            val pairs = query.filterValues { it != null }
            if (pairs.isNotEmpty()) {
                append('?')
                append(
                    pairs.entries.joinToString("&") { (key, value) ->
                        "${encode(key)}=${encode(value!!)}"
                    },
                )
            }
        }

        val response: ApiResponse = try {
            val config = withTimeout(10_000) { encryption.config(origin) }
            encryption.prepare(config, method.value, url, requestToken, rawJsonBody, origin).use { pending ->
                http.prepareRequest(origin + pending.endpoint) {
                    this.method = HttpMethod.Post
                    setBody(TextContent(pending.wire, ContentType.parse(pending.mediaType)))
                }.execute { outer ->
                    check(outer.status.value == 200 && outer.headers["Content-Type"]?.substringBefore(';') == pending.mediaType)
                    val result = pending.open(readBounded(outer).decodeToString(throwOnInvalidSequence = true))
                    ApiResponse(HttpStatusCode.fromValue(result.status), result.body.decodeTransportBytes())
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            encryption.invalidate()
            throw ApiException(
                status = 0,
                code = "NETWORK_ERROR",
                message = "无法完成安全通信，请检查网络、设备时间和服务地址后重试",
                payload = null,
            )
        }

        if (response.status == HttpStatusCode.Unauthorized && root == origin && tokenProvider() == requestToken) {
            onUnauthorized()
        }
        return response
    }

    @PublishedApi
    internal suspend fun errorFrom(response: ApiResponse): ApiException {
        val text = response.bytes.toString(Charsets.UTF_8)
        return ApiException(
            status = response.status.value,
            code = errorCode(response.status),
            message = errorMessage(text),
            payload = text,
        )
    }

    @PublishedApi
    internal fun errorCode(status: HttpStatusCode): String = when (status.value) {
        400 -> "BAD_REQUEST"
        401 -> "UNAUTHORIZED"
        403 -> "FORBIDDEN"
        404 -> "NOT_FOUND"
        409 -> "CONFLICT"
        429 -> "TOO_MANY_REQUESTS"
        503 -> "SERVICE_UNAVAILABLE"
        else -> "INTERNAL_SERVER_ERROR"
    }

    @PublishedApi
    internal fun errorMessage(text: String): String {
        val fallback = "请求失败，请稍后重试"
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val body = element as? JsonObject ?: return fallback

        when (val message = body["message"]) {
            is JsonPrimitive -> message.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
            is JsonArray -> {
                val joined = message.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .filter { it.isNotBlank() }
                    .joinToString("；")
                if (joined.isNotBlank()) return joined
            }
            else -> Unit
        }

        val issues = runCatching {
            body["data"]?.jsonObject?.get("issues") as? JsonArray
        }.getOrNull()
        if (issues != null) {
            val joined = issues.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .filter { it.isNotBlank() }
                .joinToString("；")
            if (joined.isNotBlank()) return joined
        }

        return fallback
    }

    @PublishedApi
    internal fun encode(value: String): String = buildString {
        value.forEach { char ->
            when {
                char.isLetterOrDigit() || char in "-._~" -> append(char)
                char == ' ' -> append("%20")
                else -> {
                    val bytes = char.toString().encodeToByteArray()
                    bytes.forEach { byte ->
                        val unsigned = byte.toInt() and 0xFF
                        append('%')
                        append(HEX[unsigned shr 4])
                        append(HEX[unsigned and 0x0F])
                    }
                }
            }
        }
    }

    private companion object {
        const val HEX = "0123456789ABCDEF"
    }
}

/** 开发构建不加载 JNI 检查。发布构建的原生模块缺失或签名不匹配时，业务请求也须停止。 */
internal inline fun transportEnvironmentAllowed(debug: Boolean, enabled: Boolean, attached: () -> Boolean): Boolean {
    if (debug || !enabled) return true
    return try {
        !attached()
    } catch (_: LinkageError) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalStateException) {
        false
    }
}

/** 配合 Ktor 流式响应使用，按实际读取字节数限制配置、握手和业务报文的内存开销。 */
internal suspend fun readBounded(response: HttpResponse, limit: Int = ENCRYPTED_MAX_BYTES): ByteArray {
    val channel = response.bodyAsChannel()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    try {
        response.headers["Content-Length"]?.let { check(it.toLong() in 0..limit.toLong()) }
        while (!channel.isClosedForRead) {
            val count = channel.readAvailable(buffer, 0, buffer.size)
            if (count < 0) break
            check(output.size() + count <= limit)
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    } finally {
        buffer.fill(0)
        channel.cancel(null)
    }
}

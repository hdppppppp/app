package com.tideengine.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.request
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
import com.tideengine.mobile.shared.BuildConfig
import java.io.ByteArrayOutputStream
import java.util.Base64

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

    private val encryption = ApiEncryption(http, BuildConfig.API_ENCRYPTION_REQUIRED)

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

    /** 头像等静态资源以二进制下发，不走 JSON 反序列化；失败返回 null 由调用方回退。 */
    suspend fun fetchBytes(path: String): ByteArray? {
        val response = execute(HttpMethod.Get, path, emptyMap(), null)
        if (response.status.value !in 200..299) return null
        return response.bytes
    }

    @PublishedApi
    internal suspend inline fun <reified T> send(
        method: HttpMethod,
        path: String,
        query: Map<String, String?>,
        rawJsonBody: String?,
    ): T {
        val response = execute(method, path, query, rawJsonBody)
        if (response.status.value in 200..299) {
            if (T::class == Unit::class) {
                @Suppress("UNCHECKED_CAST")
                return Unit as T
            }
            return json.decodeFromString(response.bytes.toString(Charsets.UTF_8))
        }
        throw errorFrom(response)
    }

    @PublishedApi
    internal suspend fun execute(
        method: HttpMethod,
        path: String,
        query: Map<String, String?>,
        rawJsonBody: String?,
    ): ApiResponse {
        val origin = root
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
            // 调试器与 ptrace 检查由同仓 JNI 实现提供，只在正式构建执行，开发构建和测试不受阻。
            if (!BuildConfig.DEBUG && BuildConfig.API_ANTI_DEBUG_ENABLED && NoiseNative.isDebuggerAttached()) {
                throw SecurityException("发布版检测到调试器")
            }
            val config = if (url.startsWith("/api/app/v1/")) withTimeout(10_000) { encryption.config(origin) } else null
            if (config == null || config.mode == "off") {
                val plain = http.request(origin + url) {
                    this.method = method
                    // 头像是公开静态资源，不得因排除 JWE 而额外暴露登录令牌。
                    if (config != null) requestToken?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
                    if (rawJsonBody != null) setBody(TextContent(rawJsonBody, ContentType.Application.Json))
                }
                ApiResponse(plain.status, readBounded(plain))
            } else {
                encryption.prepare(config, method.value, url, requestToken, rawJsonBody, origin).use { pending ->
                    val outer = http.request(origin + pending.endpoint) {
                        this.method = HttpMethod.Post
                        setBody(TextContent(pending.wire, ContentType.parse(pending.mediaType)))
                    }
                    check(outer.status.value == 200 && outer.headers["Content-Type"]?.substringBefore(';') == pending.mediaType)
                    val result = pending.open(readBounded(outer).toString(Charsets.UTF_8))
                    ApiResponse(HttpStatusCode.fromValue(result.status), Base64.getUrlDecoder().decode(result.body))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            encryption.invalidate()
            if (error is SecurityException) {
                throw ApiException(
                    status = 0,
                    code = "SECURITY_CHECK_FAILED",
                    message = "当前运行环境无法通过安全检查",
                    payload = null,
                )
            }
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

    /** 按实际接收字节限额，不能只相信 Content-Length。 */
    private suspend fun readBounded(response: HttpResponse): ByteArray {
        val channel = response.bodyAsChannel()
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            while (!channel.isClosedForRead) {
                val count = channel.readAvailable(buffer, 0, buffer.size)
                if (count < 0) break
                check(output.size() + count <= ENCRYPTED_MAX_BYTES)
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        } finally { channel.cancel(null) }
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

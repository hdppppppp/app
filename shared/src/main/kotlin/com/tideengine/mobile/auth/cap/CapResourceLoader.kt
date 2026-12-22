package com.tideengine.mobile.auth.cap

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

internal data class CapResource(val mimeType: String, val encoding: String?, val bytes: ByteArray)

/** 为当前验证页提供有界静态资源，不附加登录凭据、Cookie 或请求体，不跟随重定向。 */
internal class CapResourceLoader(
    private val policy: CapOriginPolicy,
    private val connect: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
) {
    private val requests = AtomicInteger()
    private val totalBytes = AtomicInteger()

    fun load(url: String, isMainFrame: Boolean): CapResource? = runCatching {
        val source = policy.resourceUrl(url, isMainFrame) ?: return null
        check(requests.incrementAndGet() <= 32)
        val connection = connect(source)
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.setRequestProperty("Cookie", "")
            check(connection.responseCode == 200)
            check(connection.contentLengthLong <= RESOURCE_LIMIT)
            val deadline = System.nanoTime() + 10_000_000_000L
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    check(System.nanoTime() <= deadline)
                    check(output.size() + count <= RESOURCE_LIMIT)
                    check(totalBytes.addAndGet(count) <= TOTAL_LIMIT)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val mime = when {
                isMainFrame -> "text/html"
                source.endsWith(".js") -> "application/javascript"
                source.endsWith(".css") -> "text/css"
                else -> "application/wasm"
            }
            CapResource(mime, if (mime == "application/wasm") null else "UTF-8", bytes)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private companion object {
        const val RESOURCE_LIMIT = 4 * 1024 * 1024
        const val TOTAL_LIMIT = 8 * 1024 * 1024
    }
}

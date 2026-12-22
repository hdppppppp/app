package com.tideengine.mobile.auth.cap

import java.net.URI
import java.util.Locale

/** 只信任用户已选定服务端的 HTTPS 源，子域、跨端口及其他协议均不继承信任。 */
internal class CapOriginPolicy(baseUrl: String) {
    private val base = URI(baseUrl)
    private val host = requireNotNull(base.host).lowercase(Locale.ROOT)
    private val port = if (base.port == -1) 443 else base.port

    init {
        require(base.scheme.equals("https", ignoreCase = true))
        require(base.rawUserInfo == null && base.rawQuery == null && base.rawFragment == null)
        require(base.rawPath.isNullOrEmpty() || base.rawPath == "/")
        require(port in 1..65535)
    }

    val pathPrefix: String = base.rawPath?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: ""
    val origin: String = URI("https", null, host, if (port == 443) -1 else port, null, null, null).toASCIIString()
    val pageUrl: String = "$origin$pathPrefix/cap-embed.html"

    fun matchesOrigin(url: String): Boolean = runCatching {
        val candidate = URI(url)
        candidate.scheme.equals("https", ignoreCase = true) && candidate.rawUserInfo == null &&
            candidate.host?.lowercase(Locale.ROOT) == host &&
            (if (candidate.port == -1) 443 else candidate.port) == port
    }.getOrDefault(false)

    /** 验证页只加载同源打包资源；CAP API 由原生层经 App 客户端转发。 */
    fun allowsRequest(url: String, method: String, isMainFrame: Boolean): Boolean = runCatching {
        if (!matchesOrigin(url)) return false
        val candidate = URI(url)
        if (candidate.rawQuery != null) return false
        val path = candidate.rawPath
        when {
            isMainFrame -> method == "GET" && path == "$pathPrefix/cap-embed.html"
            method == "GET" && path.startsWith("$pathPrefix/assets/") -> Regex("/assets/[A-Za-z0-9._-]+\\.(js|css|wasm)").matches(path.removePrefix(pathPrefix))
            else -> false
        }
    }.getOrDefault(false)
}

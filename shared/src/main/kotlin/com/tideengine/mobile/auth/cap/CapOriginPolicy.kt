package com.tideengine.mobile.auth.cap

import java.net.URI
import java.util.Locale
import java.util.UUID

/** HTTP 服务使用单次隔离的安全渲染源，资源只能由原生层映射回已选服务端。 */
internal class CapOriginPolicy(baseUrl: String) {
    private val base = URI(baseUrl)
    private val scheme = base.scheme?.lowercase(Locale.ROOT)
    private val host = requireNotNull(base.host).lowercase(Locale.ROOT)
    private val defaultPort = if (scheme == "https") 443 else 80
    private val port = if (base.port == -1) defaultPort else base.port

    init {
        require(scheme == "https" || scheme == "http")
        require(base.rawUserInfo == null && base.rawQuery == null && base.rawFragment == null)
        require(base.rawPath.isNullOrEmpty() || base.rawPath == "/")
        require(port in 1..65535)
    }

    val usesLocalOrigin: Boolean = scheme == "http"
    val pathPrefix: String = base.rawPath?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: ""
    private val serverOrigin = URI(scheme, null, host, if (port == defaultPort) -1 else port, null, null, null).toASCIIString()

    // 每次验证独占来源，避免不同 HTTP 服务及前后两次尝试共享站点存储或来源权限。
    val origin: String = if (usesLocalOrigin) {
        "https://${UUID.randomUUID().toString().replace("-", "")}.tide-cap.invalid"
    } else serverOrigin
    private val renderOrigin = URI(origin)
    val pageUrl: String = "$origin$pathPrefix/cap-embed.html"

    fun matchesOrigin(url: String): Boolean = runCatching {
        val candidate = URI(url)
        candidate.scheme.equals("https", ignoreCase = true) && candidate.rawUserInfo == null &&
            candidate.host?.lowercase(Locale.ROOT) == renderOrigin.host &&
            (if (candidate.port == -1) 443 else candidate.port) ==
            (if (renderOrigin.port == -1) 443 else renderOrigin.port)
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

    /** 不接受任意代理地址；只将白名单渲染资源映射到所选 HTTP 服务的同一路径。 */
    fun resourceUrl(url: String, isMainFrame: Boolean): String? {
        if (!usesLocalOrigin || !allowsRequest(url, "GET", isMainFrame)) return null
        return "$serverOrigin${URI(url).rawPath}"
    }
}

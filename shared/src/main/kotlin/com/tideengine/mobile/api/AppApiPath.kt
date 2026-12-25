package com.tideengine.mobile.api

/** 仓库只传资源路径，防止误传 Web 或旧共享前缀后绕过分端入口。 */
internal fun appApiPath(resourcePath: String): String {
    require(resourcePath.startsWith('/') && !resourcePath.startsWith("//"))
    require(!resourcePath.contains('\\') && !resourcePath.contains('%') &&
        !resourcePath.contains('?') && !resourcePath.contains('#'))
    require(resourcePath.split('/').none { it == "." || it == ".." })
    require(!resourcePath.startsWith("/api/") && !resourcePath.startsWith("/web/") &&
        !resourcePath.startsWith("/app/"))
    return "/api/app/v1$resourcePath"
}

private val avatarPath = Regex("""/api/avatars/[a-zA-Z0-9_-]+\.(jpg|png|webp)""")

/** 图片缓存以绝对地址索引，切换服务器后不得把旧地址发往其他来源。 */
internal fun publicAvatarPath(origin: String, url: String): String =
    url.removePrefix(origin).also { require(avatarPath.matches(it)) }

package com.tideengine.mobile.api

/** 仓库只传资源路径，防止误传 Web 或旧共享前缀后绕过分端入口。 */
internal fun appApiPath(resourcePath: String): String {
    require(resourcePath.startsWith('/') && !resourcePath.startsWith("//"))
    require(!resourcePath.contains('\\') && !resourcePath.contains('%') &&
        !resourcePath.contains('?') && !resourcePath.contains('#'))
    require(resourcePath.split('/').none { it == "." || it == ".." })
    if (resourcePath.startsWith("/api/avatars/")) return resourcePath
    require(!resourcePath.startsWith("/api/") && !resourcePath.startsWith("/web/") &&
        !resourcePath.startsWith("/app/"))
    return "/api/app/v1$resourcePath"
}

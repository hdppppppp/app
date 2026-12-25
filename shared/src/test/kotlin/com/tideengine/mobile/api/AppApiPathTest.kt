package com.tideengine.mobile.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AppApiPathTest {
    @Test
    fun routesResourcesOnlyToAppApi() {
        assertEquals("/api/app/v1/auth/me", appApiPath("/auth/me"))
        assertEquals("/api/app/v1/tasks/test-id/run", appApiPath("/tasks/test-id/run"))
        assertFailsWith<IllegalArgumentException> { appApiPath("/api/avatars/test.webp") }
    }

    @Test
    fun acceptsOnlySameOriginPublicAvatarFiles() {
        val origin = "https://example.invalid:3100"
        val path = "/api/avatars/0123456789abcdef-12345678.webp"
        assertEquals(path, publicAvatarPath(origin, path))
        assertEquals(path, publicAvatarPath(origin, origin + path))
        for (url in listOf("https://other.invalid$path", "${origin}0$path", "$path?query=value", "$path#fragment",
            "/api/avatars/../auth/me", "/api/avatars/a%2Fb.png", "/api/app/v1/auth/me", "/api/avatars/file.json")) {
            assertFailsWith<IllegalArgumentException> { publicAvatarPath(origin, url) }
        }
    }

    @Test
    fun rejectsWebLegacyAndEscapingPaths() {
        for (path in listOf("/api/auth/me", "/api/web/v1/auth/me", "/api/app/v1/auth/me",
            "/web/v1/auth/me", "/app/v1/auth/me", "https://example.com", "//example.com",
            "/../web/v1/auth/me", "/%2e%2e/web/v1/auth/me", "/auth/me?next=/web", "/auth/me#test")) {
            assertFailsWith<IllegalArgumentException> { appApiPath(path) }
        }
    }
}

package com.tideengine.mobile.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AppApiPathTest {
    @Test
    fun routesResourcesOnlyToAppApiAndKeepsPublicAvatars() {
        assertEquals("/api/app/v1/auth/me", appApiPath("/auth/me"))
        assertEquals("/api/app/v1/tasks/test-id/run", appApiPath("/tasks/test-id/run"))
        assertEquals("/api/avatars/test.webp", appApiPath("/api/avatars/test.webp"))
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

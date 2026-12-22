package com.tideengine.mobile.auth.cap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNull

class CapOriginPolicyTest {
    @Test
    fun acceptsOnlyHttpOrHttpsRootAddresses() {
        assertFailsWith<IllegalArgumentException> { CapOriginPolicy("https://example.com/path") }
        for (url in listOf("ftp://example.com", "file:///cap-embed.html", "https://user:pass@example.com", "http://user:pass@example.com", "http://example.com:0", "https://example.com/path/../x?x=1", "https://example.com?next=1", "https://example.com#test")) {
            assertFailsWith<IllegalArgumentException> { CapOriginPolicy(url) }
        }
        assertEquals("https://example.com", CapOriginPolicy("https://EXAMPLE.com:443/").origin)
        assertEquals("https://example.com:8443/cap-embed.html", CapOriginPolicy("https://example.com:8443").pageUrl)
        assertEquals("", CapOriginPolicy("https://example.com").pathPrefix)
    }

    @Test
    fun isolatesHttpResourcesWithoutOpeningMixedContentOrAnArbitraryProxy() {
        val policy = CapOriginPolicy("http://192.168.31.10:3100/")
        assertTrue(policy.usesLocalOrigin)
        assertTrue(policy.origin.matches(Regex("https://[a-f0-9]{32}\\.tide-cap\\.invalid")))
        assertFalse(policy.origin == CapOriginPolicy("http://192.168.31.10:3100").origin)
        assertTrue(policy.matchesOrigin(policy.origin))
        assertFalse(policy.matchesOrigin("http://192.168.31.10:3100"))
        assertEquals("http://192.168.31.10:3100/cap-embed.html", policy.resourceUrl("${policy.pageUrl}#request", true))
        assertEquals("http://192.168.31.10:3100/assets/cap.js", policy.resourceUrl("${policy.origin}/assets/cap.js", false))
        for (url in listOf("http://192.168.31.10:3100/assets/cap.js", "https://evil.test/assets/cap.js",
            "${policy.origin}/api/app/v1/auth/me", "${policy.origin}/assets/%2e%2e/cap.js",
            "${policy.origin}/assets/cap.js?next=evil")) {
            assertNull(policy.resourceUrl(url, false))
        }
        assertFalse(policy.allowsRequest("${policy.origin}/assets/cap.js", "POST", false))
        assertNull(CapOriginPolicy("https://example.com").resourceUrl("https://example.com/cap-embed.html", true))
    }

    @Test
    fun rejectsOtherOriginsAndWildcardLookalikes() {
        val policy = CapOriginPolicy("https://example.com")
        assertTrue(policy.matchesOrigin("https://example.com:443"))
        for (url in listOf("http://example.com", "https://sub.example.com", "https://example.com.evil.test", "https://example.com:8443", "https://example.com@evil.test", "https://user@example.com", "data:text/html,test", "not a url")) {
            assertFalse(policy.matchesOrigin(url))
        }
    }

    @Test
    fun permitsOnlyTheEmbedDocumentAsMainFrame() {
        val policy = CapOriginPolicy("https://example.com")
        assertTrue(policy.allowsRequest("https://example.com/cap-embed.html#request", "GET", true))
        for (path in listOf("/login", "/assets/cap.js", "/cap-embed.html?next=evil", "/cap-embed.html/../login")) {
            assertFalse(policy.allowsRequest("https://example.com$path", "GET", true))
        }
        assertFalse(policy.allowsRequest("https://evil.test/cap-embed.html", "GET", true))
    }

    @Test
    fun limitsSubresourcesToBundledAssets() {
        val policy = CapOriginPolicy("https://example.com")
        for (path in listOf("/assets/cap.min-123.js", "/assets/cap_123.wasm", "/assets/cap-123.css")) {
            assertTrue(policy.allowsRequest("https://example.com$path", "GET", false))
        }
        for (path in listOf("/api/web/v1/auth/cap/challenge", "/api/app/v1/auth/cap/challenge", "/api/auth/cap/redeem",
            "/api/auth/login", "/api/auth/me", "/api/users", "/assets/../api/auth/me", "/assets/%2e%2e/file.js", "/assets/test.html", "/cap-embed.html")) {
            assertFalse(policy.allowsRequest("https://example.com$path", "POST", false))
            assertFalse(policy.allowsRequest("https://example.com$path", "GET", false))
        }
        assertFalse(policy.allowsRequest("https://evil.test/assets/cap.js", "GET", false))
    }
}

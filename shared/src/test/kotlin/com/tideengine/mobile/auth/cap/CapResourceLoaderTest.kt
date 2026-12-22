package com.tideengine.mobile.auth.cap

import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CapResourceLoaderTest {
    private class Connection(
        private val body: ByteArray = "test".toByteArray(),
        private val status: Int = 200,
        private val declaredLength: Long = body.size.toLong(),
    ) : HttpURLConnection(URL("http://localhost")) {
        var disconnected = false
        var streamClosed = false
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() { disconnected = true }
        override fun getResponseCode() = status
        override fun getContentLengthLong() = declaredLength
        override fun getInputStream() = object : ByteArrayInputStream(body) {
            override fun close() { streamClosed = true; super.close() }
        }
    }

    @Test
    fun fetchesOnlyMappedStaticResourcesAndReleasesTheConnection() {
        val policy = CapOriginPolicy("http://192.168.31.10:3100")
        val connection = Connection()
        val loader = CapResourceLoader(policy) { source ->
            assertEquals("http://192.168.31.10:3100/assets/cap.js", source)
            connection
        }
        val resource = assertNotNull(loader.load("${policy.origin}/assets/cap.js", false))
        assertEquals("application/javascript", resource.mimeType)
        assertContentEquals("test".toByteArray(), resource.bytes)
        assertFalse(connection.instanceFollowRedirects)
        assertFalse(connection.useCaches)
        assertEquals(5000, connection.connectTimeout)
        assertEquals(5000, connection.readTimeout)
        assertEquals("", connection.getRequestProperty("Cookie"))
        assertTrue(connection.streamClosed)
        assertTrue(connection.disconnected)
    }

    @Test
    fun rejectsRedirectsOversizedDeclarationsAndNetworkErrors() {
        val policy = CapOriginPolicy("http://localhost:3100")
        for (connection in listOf(Connection(status = 302), Connection(declaredLength = 4L * 1024 * 1024 + 1))) {
            assertNull(CapResourceLoader(policy) { connection }.load(policy.pageUrl, true))
            assertTrue(connection.disconnected)
        }
        assertNull(CapResourceLoader(policy) { error("unavailable") }.load(policy.pageUrl, true))
        assertNull(CapResourceLoader(policy) { error("must not fetch") }.load("${policy.origin}/api/app/v1/auth/me", false))
    }

    @Test
    fun enforcesActualStreamAndAggregateLimitsWithoutTrustingContentLength() {
        val policy = CapOriginPolicy("http://localhost:3100")
        val oversized = Connection(ByteArray(4 * 1024 * 1024 + 1), declaredLength = -1)
        assertNull(CapResourceLoader(policy) { oversized }.load(policy.pageUrl, true))
        assertTrue(oversized.streamClosed)
        assertTrue(oversized.disconnected)
        val loader = CapResourceLoader(policy) { Connection(ByteArray(4 * 1024 * 1024), declaredLength = -1) }
        repeat(2) { assertNotNull(loader.load(policy.pageUrl, true)) }
        assertNull(loader.load(policy.pageUrl, true))
    }

    @Test
    fun boundsTheNumberOfRequestsInOneVerificationAttempt() {
        val policy = CapOriginPolicy("http://localhost:3100")
        var connections = 0
        val loader = CapResourceLoader(policy) { connections++; Connection() }
        repeat(32) { assertNotNull(loader.load(policy.pageUrl, true)) }
        assertNull(loader.load(policy.pageUrl, true))
        assertEquals(32, connections)
    }
}

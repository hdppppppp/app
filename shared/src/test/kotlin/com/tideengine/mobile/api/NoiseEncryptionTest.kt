package com.tideengine.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoiseEncryptionTest {
    @Test
    fun nativeDebuggerProbeDoesNotThrowInsideUntracedCiProcess() {
        val nativeLibrary = System.getenv("TIDE_NOISE_JNI")
        assumeTrue(!nativeLibrary.isNullOrBlank())
        assertFalse(NoiseNative.isDebuggerAttached())
    }

    @Test
    fun actualJniAndNodeInteroperateWithConcurrentRequestsAndLargePayload() = runBlocking {
        val configured = System.getenv("TIDE_NOISE_INTEROP_URL")
        assumeTrue(!configured.isNullOrBlank())
        val origin = checkNotNull(configured)
        HttpClient { followRedirects = false }.use { http ->
            val encryption = ApiEncryption(http, true)
            val config = encryption.config(origin)
            assertEquals("Noise_NK_25519_ChaChaPoly_SHA256", config.noise?.suite)
            listOf(null, "{}", "\"" + "a".repeat(128 * 1024) + "\"").map { body ->
                async {
                    encryption.prepare(config, "POST", "/api/app/v1/interop", "synthetic-noise-test", body, origin).use { pending ->
                        assertEquals(NOISE_MEDIA_TYPE, pending.mediaType)
                        val outer = http.post(origin + pending.endpoint) {
                            setBody(TextContent(pending.wire, ContentType.parse(pending.mediaType)))
                        }
                        assertEquals(200, outer.status.value)
                        val inner = pending.open(outer.bodyAsText())
                        val result = Base64.getUrlDecoder().decode(inner.body).toString(Charsets.UTF_8)
                        assertEquals("{\"success\":true,\"bytes\":" + (body?.toByteArray()?.size ?: 0) + "}", result)
                        assertTrue(inner.id.isNotBlank())
                    }
                }
            }.awaitAll()
        }
        Unit
    }
}

package com.tideengine.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoiseEncryptionTest {
    private fun configFor(key: ByteArray): NoiseConfig = NoiseConfig(
        1, "Noise_NK_25519_ChaChaPoly_SHA256", key.encoded(),
        MessageDigest.getInstance("SHA-256").digest(key).encoded(), 1_800_000L,
    )

    @Test
    fun pinBindsTheActualKeyAndProtocolBeforeNativeHandshake() {
        val original = configFor(ByteArray(32) { it.toByte() })
        val other = configFor(ByteArray(32) { (it + 1).toByte() })
        original.validate("")
        original.validate(original.keyId)
        for (invalid in listOf(
            other, original.copy(publicKey = other.publicKey), original.copy(keyId = other.keyId),
            original.copy(version = 2), original.copy(suite = "unknown"), original.copy(sessionTtlMs = 1_800_001L),
        )) {
            assertFailsWith<IllegalStateException> { invalid.validate(original.keyId) }
        }
        assertFailsWith<IllegalStateException> { configFor(ByteArray(32) { 7 }).validate("") }
        assertFailsWith<IllegalStateException> { original.copy(publicKey = other.publicKey).validate("") }
    }

    @Test
    fun onlyCanonicalUnpaddedBase64UrlIsAccepted() {
        for (size in 0..64) {
            val bytes = ByteArray(size) { (it * 23).toByte() }
            assertContentEquals(bytes, bytes.encoded().decodeTransportBytes())
        }
        for (bad in listOf("A", "AB", "AAB", "AA==", "AA A", "AA+A", "AA/A")) {
            assertFails { bad.decodeTransportBytes() }
        }
    }

    @Test
    fun actualConfigReadLimitIsEnforcedBeforeBusinessTraffic() = runBlocking {
        HttpClient(MockEngine { respond(" ".repeat(4097)) }).use { http ->
            assertFailsWith<IllegalStateException> { ApiEncryption(http).config("https://example.invalid") }
        }
        Unit
    }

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
            val encryption = ApiEncryption(http)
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

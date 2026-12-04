package com.tideengine.mobile.auth.cap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CapBridgeProtocolTest {
    private val id = "a2e1f87d-b87e-4fad-ad7e-62d7ad3af941"
    private val token = "a".repeat(16) + ":" + "b".repeat(30)

    @Test
    fun acceptsOnlyTheCurrentRequestAndValidToken() {
        val message = """{"version":1,"id":"$id","type":"solved","token":"$token"}"""
        assertEquals(CapBridgeResult.Solved(token), parseCapMessage(message, id))
        assertEquals(CapBridgeResult.Ready, parseCapMessage("""{"version":1,"id":"$id","type":"ready"}""", id))
        assertNull(parseCapMessage(message, "another-request"))
        assertEquals(CapBridgeResult.Failed, parseCapMessage(message.replace(token, "forged"), id))
    }

    @Test
    fun rejectsMalformedOversizedAndUnexpectedMessages() {
        for (message in listOf("not json", "[]", "null", "a".repeat(513),
            """{"version":"1","id":"$id","type":"solved","token":"$token"}""",
            """{"version":2,"id":"$id","type":"solved","token":"$token"}""",
            """{"version":1,"id":"$id","type":"unexpected","token":"$token"}""")) {
            assertNull(parseCapMessage(message, id))
        }
        assertEquals(CapBridgeResult.Failed, parseCapMessage("""{"version":1,"id":"$id","type":"error"}""", id))
        assertEquals(CapBridgeResult.Failed, parseCapMessage("""{"version":1,"id":"$id","type":"solved","token":123}""", id))
    }
}

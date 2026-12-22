package com.tideengine.mobile.auth.cap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CapBridgeProtocolTest {
    private val id = "a2e1f87d-b87e-4fad-ad7e-62d7ad3af941"
    private val token = "a".repeat(16) + ":" + "b".repeat(30)
    private val context = CapBridgeContext("login", "kiwi")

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
    @Test
    fun acceptsOnlyBoundedNativeCapRequests() {
        val challenge = """{"version":1,"id":"$id","type":"api-request","requestId":"$id","operation":"challenge","input":{"action":"login","subject":"kiwi","client":"android"}}"""
        assertEquals("challenge", (parseCapMessage(challenge, id, context) as CapBridgeResult.ApiRequest).request.operation)
        assertNull(parseCapMessage(challenge.replace("\"client\":\"android\"", "\"client\":\"web\""), id, context))
        assertNull(parseCapMessage(challenge.replace("\"action\":\"login\"", "\"action\":\"register\""), id, context))
        assertNull(parseCapMessage(challenge.replace("\"subject\":\"kiwi\"", "\"subject\":\"other\""), id, context))
        assertNull(parseCapMessage(challenge.replace("\"subject\":\"kiwi\"", "\"subject\":\"\""), id, context))
    }

    @Test
    fun acceptsOnlyWellFormedRedeemRequests() {
        val challengeToken = "a".repeat(50)
        val answers = List(50) { it.toString() }.joinToString(",")
        val redeem = """{"version":1,"id":"$id","type":"api-request","requestId":"$id","operation":"redeem","input":{"token":"$challengeToken","solutions":[$answers]}}"""
        assertEquals("redeem", (parseCapMessage(redeem, id) as CapBridgeResult.ApiRequest).request.operation)
        assertNull(parseCapMessage(redeem.replace(challengeToken, "forged"), id))
        assertNull(parseCapMessage(redeem.replace("[$answers]", "[1,\"2\"]"), id))
        assertNull(parseCapMessage(redeem.replace("[$answers]", "[]"), id))
        assertNull(parseCapMessage(redeem.replace("[$answers]", "[" + List(101) { "1" }.joinToString(",") + "]"), id))
    }

}

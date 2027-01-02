package com.cybernhl.voice2issue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProfilePayloadTest {
    @Test
    fun roundTripWithToken() {
        val text = ProfileCodec.encode(
            repo = "cybernhl/event-doorbell", assignee = "333e931",
            token = "ghp_example", nowEpochSeconds = 1_000_000, nonce = "n-1"
        )
        val decoded = ProfileCodec.decode(text, nowEpochSeconds = 1_000_100).getOrThrow()
        assertEquals("cybernhl/event-doorbell", decoded.repo)
        assertEquals("333e931", decoded.assignee)
        assertEquals("ghp_example", decoded.token)
        assertEquals("n-1", decoded.nonce)
    }

    @Test
    fun roundTripWithoutToken() {
        val text = ProfileCodec.encode("a/b", null, null, nowEpochSeconds = 100)
        val decoded = ProfileCodec.decode(text, nowEpochSeconds = 100).getOrThrow()
        assertEquals(null, decoded.token)
        assertEquals(null, decoded.assignee)
    }

    @Test
    fun expiredBeyondSkewRejectedWithinSkewAccepted() {
        val text = ProfileCodec.encode("a/b", null, null, nowEpochSeconds = 0, ttlSeconds = 600)
        // exp=600，偏差容忍 300：900 仍可、901 拒絕
        assertTrue(ProfileCodec.decode(text, nowEpochSeconds = 900).isSuccess)
        assertTrue(ProfileCodec.decode(text, nowEpochSeconds = 901).isFailure)
    }

    @Test
    fun garbageRejected() {
        assertTrue(ProfileCodec.decode("hello", 0).isFailure)
        assertTrue(ProfileCodec.decode(ProfileCodec.PREFIX + "!!!", 0).isFailure)
    }
}

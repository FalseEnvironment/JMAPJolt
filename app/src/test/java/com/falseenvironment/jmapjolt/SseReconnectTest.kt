package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Test

class SseReconnectTest {

    @Test
    fun healthyStreamReconnectsImmediatelyAndResetsTheBudget() {
        val reconnect = sseReconnectAfterClose(
            livedMs = SSE_STABLE_CONNECTION_MS,
            currentBackoffMs = 20_000L,
            maxBackoffMs = 60_000L,
            initialBackoffMs = 5_000L,
        )
        assertEquals(0L, reconnect.delayMs)
        assertEquals(5_000L, reconnect.nextBackoffMs)
    }

    @Test
    fun shortLivedStreamWaitsAndDoublesTheBackoff() {
        val reconnect = sseReconnectAfterClose(
            livedMs = SSE_STABLE_CONNECTION_MS - 1,
            currentBackoffMs = 5_000L,
            maxBackoffMs = 60_000L,
            initialBackoffMs = 5_000L,
        )
        assertEquals(5_000L, reconnect.delayMs)
        assertEquals(10_000L, reconnect.nextBackoffMs)
    }

    @Test
    fun backoffIsCapped() {
        val reconnect = sseReconnectAfterClose(
            livedMs = 100L,
            currentBackoffMs = 40_000L,
            maxBackoffMs = 60_000L,
            initialBackoffMs = 5_000L,
        )
        assertEquals(40_000L, reconnect.delayMs)
        assertEquals(60_000L, reconnect.nextBackoffMs)
    }
}

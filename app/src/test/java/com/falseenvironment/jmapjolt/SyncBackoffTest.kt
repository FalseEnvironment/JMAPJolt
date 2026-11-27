package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncBackoffTest {

    @Test
    fun `transient failures double from ten seconds and cap at two minutes`() {
        val delays = (1..8).map { syncRetryDelayMs(it, ConnectionProblem.TIMEOUT) }
        assertEquals(
            listOf(10_000L, 20_000L, 40_000L, 80_000L, 120_000L, 120_000L, 120_000L, 120_000L),
            delays
        )
    }

    @Test
    fun `rate limiting starts at one minute and caps at five`() {
        val delays = (1..6).map { syncRetryDelayMs(it, ConnectionProblem.RATE_LIMIT) }
        assertEquals(
            listOf(60_000L, 120_000L, 240_000L, 300_000L, 300_000L, 300_000L),
            delays
        )
    }

    @Test
    fun `offline and dns failures use the transient schedule`() {
        listOf(
            ConnectionProblem.OFFLINE,
            ConnectionProblem.NO_INTERNET,
            ConnectionProblem.UNREACHABLE,
            ConnectionProblem.SERVER_ERROR,
            ConnectionProblem.UNKNOWN
        ).forEach { problem ->
            assertEquals("problem=$problem", 10_000L, syncRetryDelayMs(1, problem))
            assertEquals("problem=$problem", 20_000L, syncRetryDelayMs(2, problem))
        }
    }

    @Test
    fun `a zero or negative failure count still waits the base delay`() {
        assertEquals(10_000L, syncRetryDelayMs(0, ConnectionProblem.TIMEOUT))
        assertEquals(10_000L, syncRetryDelayMs(-3, ConnectionProblem.TIMEOUT))
    }
}

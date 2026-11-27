package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Test

class SendFailureTest {

    @Test
    fun `before submission transient failures are retryable`() {
        listOf(null, 408, 429, 500, 502, 503).forEach { status ->
            assertEquals(
                "status=$status",
                SendFailureKind.RETRYABLE,
                classifySendFailure(SendPhase.BEFORE_SUBMIT, status)
            )
        }
    }

    @Test
    fun `before submission clear refusals are permanent`() {
        listOf(400, 404, 413, 422).forEach { status ->
            assertEquals(
                "status=$status",
                SendFailureKind.PERMANENT,
                classifySendFailure(SendPhase.BEFORE_SUBMIT, status)
            )
        }
    }

    @Test
    fun `auth failures always need the user`() {
        listOf(SendPhase.BEFORE_SUBMIT, SendPhase.SUBMITTING).forEach { phase ->
            listOf(401, 403).forEach { status ->
                assertEquals(
                    "$phase status=$status",
                    SendFailureKind.PERMANENT,
                    classifySendFailure(phase, status)
                )
            }
        }
    }

    @Test
    fun `once submitted only a clear refusal is final`() {
        listOf(400, 404, 422).forEach { status ->
            assertEquals(
                "status=$status",
                SendFailureKind.PERMANENT,
                classifySendFailure(SendPhase.SUBMITTING, status)
            )
        }
    }

    @Test
    fun `once submitted timeouts and server errors stay ambiguous`() {
        listOf(null, 408, 429, 500, 503).forEach { status ->
            assertEquals(
                "status=$status",
                SendFailureKind.UNKNOWN,
                classifySendFailure(SendPhase.SUBMITTING, status)
            )
        }
    }
}

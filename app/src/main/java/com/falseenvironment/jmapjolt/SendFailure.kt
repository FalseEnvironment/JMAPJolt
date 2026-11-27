package com.falseenvironment.jmapjolt

/** What a failed send should do next: retry, stay for the user, or stay ambiguous. */
enum class SendFailureKind { NONE, RETRYABLE, PERMANENT, UNKNOWN }

/** How far a send got. Before submission the server has not accepted the message yet. */
internal enum class SendPhase { BEFORE_SUBMIT, SUBMITTING }

/**
 * Maps one failed send to a policy. Kept free of Android so it stays unit-testable.
 *
 * Before submission a retry cannot deliver twice, so timeouts, 5xx and 429 are retryable.
 * Once the submission was sent the server may have accepted it: only a clear 4xx refusal
 * is final, everything else stays [SendFailureKind.UNKNOWN] and is never retried blind.
 * 401/403 always need the user (sign in again), so they are permanent in both phases.
 */
internal fun classifySendFailure(phase: SendPhase, status: Int?): SendFailureKind {
    if (status == 401 || status == 403) return SendFailureKind.PERMANENT
    val refused = status != null && status in 400..499 && status != 408 && status != 429
    return when {
        phase == SendPhase.SUBMITTING ->
            if (refused) SendFailureKind.PERMANENT else SendFailureKind.UNKNOWN
        refused -> SendFailureKind.PERMANENT
        else -> SendFailureKind.RETRYABLE
    }
}

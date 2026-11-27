package com.falseenvironment.jmapjolt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Notification actions for a stuck outgoing message. Retry re-queues the same staged entry;
 * discard drops it. Both run off the main thread because they touch the outbox files.
 */
class OutboxActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val entryId = intent.getStringExtra(EXTRA_ENTRY) ?: return
        val action = intent.action ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dir = OutboxStore.entry(context, entryId) ?: return@launch
                when (action) {
                    ACTION_RETRY -> {
                        // A manual retry starts a fresh budget of automatic attempts.
                        OutboxStore.mark(dir, OutboxState.QUEUED, attempts = 0)
                        EmailSender.enqueue(context, dir)
                    }
                    ACTION_DISCARD -> {
                        OutboxStore.discard(dir)
                        EmailSender.cancelNotification(context, entryId)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Outbox action failed for $entryId", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "OutboxAction"

        const val ACTION_RETRY = "com.falseenvironment.jmapjolt.action.OUTBOX_RETRY"
        const val ACTION_DISCARD = "com.falseenvironment.jmapjolt.action.OUTBOX_DISCARD"
        const val EXTRA_ENTRY = "outbox_entry"
    }
}

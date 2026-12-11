package com.falseenvironment.jmapjolt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** Copies a verification code from a notification action without opening the app. */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_COPY_CODE) return
        val code = intent.getStringExtra(EXTRA_CODE)?.takeIf { it.isNotBlank() } ?: return
        copyToClipboard(context, context.getString(R.string.verification_code_label), code)
        Toast.makeText(context, R.string.verification_code_copied, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val ACTION_COPY_CODE = "com.falseenvironment.jmapjolt.ACTION_COPY_CODE"
        const val EXTRA_CODE = "verification_code"
    }
}

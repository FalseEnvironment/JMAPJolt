package com.falseenvironment.jmapjolt

import android.content.Context

/**
 * Accounts whose credentials were rejected and need a fresh sign-in. Background work
 * skips them instead of probing a dead grant every cycle; [MainActivity] clears the flag
 * for the account that signs in again.
 */
internal object ReauthState {
    private const val PREFS_NAME = "mail_prefs"
    private const val KEY_PREFIX = "reauth_required:"

    fun isRequired(context: Context, accountEmail: String): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PREFIX + accountEmail, false)

    fun mark(context: Context, accountEmail: String) {
        if (accountEmail.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PREFIX + accountEmail, true).apply()
    }

    fun clear(context: Context, accountEmail: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY_PREFIX + accountEmail).apply()
    }
}

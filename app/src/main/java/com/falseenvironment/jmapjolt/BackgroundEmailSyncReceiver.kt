package com.falseenvironment.jmapjolt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.text.Spannable
import android.text.SpannableString
import android.text.style.StyleSpan
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class BackgroundEmailSyncReceiver {

    companion object {
        private const val TAG = "BackgroundEmailSync"
        private const val EMAIL_CHANNEL_ID = "background_email_sync"
        private const val SYNC_CHANNEL_ID = "background_email_sync_status"
        private const val EMAIL_NOTIFICATION_ID = 4001   // group summary
        private const val EMAIL_INDIVIDUAL_BASE = 4010   // 4010, 4011, ... per-email
        const val SYNC_NOTIFICATION_ID = 4003
        private const val EMAIL_GROUP_KEY = "com.falseenvironment.jmapjolt.email_group"
        private const val PREFS_NAME = "mail_prefs"
        private const val KEY_LAST_EMAIL_IDS = "background_last_email_ids"   // legacy, migrated
        private const val KEY_SEEN_EMAIL_IDS = "background_seen_email_ids"
        private const val KEY_LAST_NOTIFIED_AT = "background_last_notified_at"
        // Cap on remembered ids. Stored newest-first, so the oldest fall off. Well above
        // the inbox page size, otherwise an email moved out and back in after a long
        // absence would look new again.
        private const val MAX_SEEN_IDS = 2000

        suspend fun fetchAndNotify(context: Context) {
            val accounts = readAllAccounts(context)
                .filterNot { ReauthState.isRequired(context, it.email) }
            if (accounts.isEmpty()) Log.w(TAG, "fetchAndNotify: no syncable accounts")
            var authFailure: Throwable? = null
            var succeeded = 0
            accounts.forEach { account ->
                try {
                    fetchAndNotify(context, account)
                    succeeded++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // One dead grant must not take the other accounts' fallback down with
                    // it; clear it, keep going, and fail the whole pass only if none worked.
                    if (!AuthError.isAuthFailure(e)) throw e
                    authFailure = e
                    SessionExpiredNotification.show(context)
                    ReauthState.mark(context, account.email)
                    if (account.authType == AuthType.OAUTH) {
                        OAuthTokenStore.clear(context, account.email)
                    }
                }
            }
            if (succeeded == 0 && authFailure != null) throw authFailure!!
        }

        /**
         * Fallback path for pushes that carry no email ids (servers without
         * `urn:ietf:params:jmap:emailpush`): newest mail received after the last check in
         * every mailbox except Sent/Drafts/Trash/Junk. The inbox-only diff this replaces
         * silently missed mail a server-side filter filed into Archive or a custom folder.
         */
        suspend fun fetchAndNotify(context: Context, account: JMapClient.ConnectedAccount) {
            val lastNotifiedAt = readLastNotifiedAt(context, account.email)
            // receivedAt has seconds precision: query one second early and let the seen-id
            // set below remove the overlap, instead of missing mail sharing a timestamp.
            val queryAfter = if (lastNotifiedAt > 0L) {
                (lastNotifiedAt - 1_000L).coerceAtLeast(0L)
            } else {
                0L
            }
            Log.d(TAG, "fetchAndNotify: fetching for ${LogRedact.email(account.email)} (after=$queryAfter)")
            val emails = JMapClient(context).fetchEmailsReceivedAfter(account, queryAfter)
            Log.d(TAG, "fetchAndNotify: got ${emails.size} emails for ${LogRedact.email(account.email)}")
            if (emails.isEmpty()) return

            val seenIds = readSeenIds(context, account.email)
            if (seenIds == null || lastNotifiedAt <= 0L) {
                Log.d(TAG, "fetchAndNotify: first run, saving baseline (${emails.size} ids)")
                writeSeenIds(context, account.email, emails.map { it.id })
                writeLastNotifiedAt(context, account.email, newestReceivedAt(emails))
                return
            }

            // "New" means never observed before — not merely absent from the folder last
            // time. An email moved around keeps its id in the seen set and never re-notifies.
            writeSeenIds(context, account.email, emails.map { it.id } + seenIds)
            writeLastNotifiedAt(context, account.email, newestReceivedAt(emails))

            val newEmails = emails.filter { it.id !in seenIds && !it.seen && !it.isJunk }
            Log.d(TAG, "fetchAndNotify: ${newEmails.size} new emails (seen=${seenIds.size})")
            if (newEmails.isEmpty()) return

            Log.d(TAG, "fetchAndNotify: showing notification for ${newEmails.size} new email(s)")
            showNewEmailNotification(context, newEmails.sortedBy { it.receivedAt })
        }

        /**
         * emailpush path: the push says exactly which ids were delivered. Fetching by id is
         * immune to folder filters and baselines, and works for mail delivered anywhere.
         */
        suspend fun notifyForIds(
            context: Context,
            emailIds: List<String>,
            jmapAccountId: String?
        ) {
            if (emailIds.isEmpty()) return
            val account = readAllAccounts(context)
                .firstOrNull { it.accountId == jmapAccountId }
                ?: readCurrentAccount(context)
                ?: run {
                    Log.w(TAG, "notifyForIds: no account for push")
                    return
                }

            val seenIds = readSeenIds(context, account.email).orEmpty()
            val fresh = emailIds.distinct().filter { it !in seenIds }
            if (fresh.isEmpty()) {
                Log.d(TAG, "notifyForIds: all ${emailIds.size} ids already seen")
                return
            }
            val emails = runCatching {
                JMapClient(context).fetchEmailsById(account, fresh, withBodies = false)
            }.onFailure { Log.w(TAG, "notifyForIds: Email/get failed", it) }
                .getOrDefault(emptyList())
            if (emails.isEmpty()) return

            // Record the ids even when they are not worth a notification (read, junk), so
            // the fallback query cannot surface them later.
            updateBaseline(context, account.email, emails.map { it.id }.toSet())
            writeLastNotifiedAt(context, account.email, newestReceivedAt(emails))

            val notifiable = emails.filter { !it.seen && !it.isJunk }
            Log.d(TAG, "notifyForIds: ${notifiable.size}/${emails.size} notifiable")
            if (notifiable.isEmpty()) return
            showNewEmailNotification(context, notifiable.sortedBy { it.receivedAt })
        }

        /**
         * Records the current inbox as the "already seen" baseline when this account has
         * none yet. Called before a PushSubscription is created: a push can only arrive
         * after that, so the first wake-up no longer experiences a missing baseline and
         * the new email it announced is not mistaken for pre-existing mail.
         */
        suspend fun seedBaselineIfMissing(context: Context, account: JMapClient.ConnectedAccount) {
            if (readSeenIds(context, account.email) != null &&
                readLastNotifiedAt(context, account.email) > 0L
            ) {
                return
            }
            // Best effort: a slow server must not delay/abort the push registration.
            runCatching {
                val emails = JMapClient(context).fetchEmails(account)
                if (emails.isNotEmpty()) {
                    Log.d(TAG, "seedBaseline: recording ${emails.size} existing ids for ${LogRedact.email(account.email)}")
                    writeSeenIds(context, account.email, emails.map { it.id })
                }
                // Even an empty inbox needs a starting point: the next delivered mail must
                // be newer than this launch, not be mistaken for the initial baseline.
                writeLastNotifiedAt(
                    context,
                    account.email,
                    newestReceivedAt(emails).takeIf { it > 0L } ?: System.currentTimeMillis()
                )
            }.onFailure { Log.w(TAG, "seedBaseline failed for ${LogRedact.email(account.email)}", it) }
        }

        private fun newestReceivedAt(emails: List<JMapClient.EmailSummary>): Long =
            emails.maxOfOrNull { it.receivedAt } ?: 0L

        private fun readLastNotifiedAt(context: Context, accountEmail: String): Long =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong("$KEY_LAST_NOTIFIED_AT:$accountEmail", 0L)

        /** Never moves backwards: an older batch must not make the next query look further back. */
        private fun writeLastNotifiedAt(context: Context, accountEmail: String, receivedAt: Long) {
            if (accountEmail.isBlank() || receivedAt <= 0L) return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = "$KEY_LAST_NOTIFIED_AT:$accountEmail"
            if (receivedAt > prefs.getLong(key, 0L)) {
                prefs.edit().putLong(key, receivedAt).apply()
            }
        }

        // Ids already observed for this account, newest first, or null when this account
        // has never synced (the caller then records a baseline and notifies nothing).
        // Reads the legacy unordered background_last_email_ids set once, so an upgrade
        // does not treat the whole inbox as new mail.
        private fun readSeenIds(context: Context, accountEmail: String): LinkedHashSet<String>? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString("$KEY_SEEN_EMAIL_IDS:$accountEmail", null)?.let { stored ->
                return LinkedHashSet(stored.split('\n').filter { it.isNotBlank() })
            }
            val legacy = prefs.getStringSet("$KEY_LAST_EMAIL_IDS:$accountEmail", null) ?: return null
            return LinkedHashSet(legacy)
        }

        // Persist newest-first, de-duplicated and capped at MAX_SEEN_IDS.
        private fun writeSeenIds(context: Context, accountEmail: String, ids: Collection<String>) {
            val capped = LinkedHashSet(ids).take(MAX_SEEN_IDS)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString("$KEY_SEEN_EMAIL_IDS:$accountEmail", capped.joinToString("\n"))
                    .remove("$KEY_LAST_EMAIL_IDS:$accountEmail")
                    .apply()
        }

        fun updateBaseline(context: Context, accountEmail: String, emailIds: Set<String>) {
            if (accountEmail.isBlank() || emailIds.isEmpty()) return
            // Union, never replace: dropping ids here is what made a moved-back email
            // look new again.
            val existing = readSeenIds(context, accountEmail).orEmpty()
            writeSeenIds(context, accountEmail, emailIds + existing)
        }

        fun addToBaseline(context: Context, accountEmail: String, emailIds: Collection<String>) {
            if (accountEmail.isBlank() || emailIds.isEmpty()) return
            val existing = readSeenIds(context, accountEmail) ?: return
            writeSeenIds(context, accountEmail, emailIds + existing)
        }

        fun readAllAccounts(context: Context): List<JMapClient.ConnectedAccount> =
            SecureStorage.connectedAccounts(context)

        internal fun readCurrentAccount(context: Context): JMapClient.ConnectedAccount? =
            SecureStorage.currentAccount(context)

        // Generic local-parts that carry no sender identity — fall back to the
        // domain's main label (noreply@bethesda.net -> Bethesda).
        private val GENERIC_LOCALPARTS = setOf(
            "noreply", "no-reply", "donotreply", "do-not-reply", "info", "mail",
            "mailer", "contact", "hello", "support", "notifications", "notification",
            "news", "newsletter", "team", "account", "accounts", "service", "admin"
        )

        // Best-effort human-friendly sender name: prefer the display name, else
        // derive from the email (local-part, or the domain label if generic).
        private fun senderName(displayName: String, emailAddr: String): String {
            displayName.trim().takeIf { it.isNotBlank() }?.let { return it }
            val at = emailAddr.indexOf('@')
            if (at <= 0) return emailAddr
            val local = emailAddr.substring(0, at).lowercase()
            val domain = emailAddr.substring(at + 1)
            val label = if (local in GENERIC_LOCALPARTS) {
                domain.split('.').let { p -> if (p.size >= 2) p[p.size - 2] else p.firstOrNull() ?: domain }
            } else {
                local
            }
            return label.replace(Regex("[._-]+"), " ")
                .split(' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
                .ifBlank { emailAddr }
        }

        // Strip repeated "Fwd:" / "Re:" / "Fw:" prefixes from a subject.
        private val SUBJECT_PREFIX = Regex("^\\s*(fwd?|re|aw|wg|r|i)\\s*:\\s*", RegexOption.IGNORE_CASE)

        private fun cleanSubject(raw: String): String {
            var s = raw.trim()
            while (SUBJECT_PREFIX.containsMatchIn(s)) {
                s = SUBJECT_PREFIX.replaceFirst(s, "").trim()
            }
            return s.ifBlank { raw.trim() }
        }

        // Expanded notification body: subject line, then the message, slightly
        // separated. Collapsed body just shows the message.
        private fun notificationBody(email: JMapClient.EmailSummary): String {
            val subject = cleanSubject(email.subject)
            val message = PreviewText.clean(email.preview)
            return when {
                subject.isBlank() -> message
                message.isBlank() -> subject
                else -> "$subject\n\n$message"
            }
        }

        private fun showNewEmailNotification(
            context: Context,
            newEmails: List<JMapClient.EmailSummary>
        ) {
            createNotificationChannels(context)
            val nm = NotificationManagerCompat.from(context)
            val appIntent = openAppIntent(context, 0)

            try {
                // Each email gets its own stable notification ID derived from its
                // server ID so re-syncs don't create duplicates.
                newEmails.forEach { email ->
                    val notifId = EMAIL_INDIVIDUAL_BASE + (email.id.hashCode() and 0x7FFFFFFF) % 10_000
                    val code = VerificationCode.find(email.subject, email.preview)
                    val sender = senderName(email.from, email.fromEmail)
                    val subject = cleanSubject(email.subject)
                    val body = notificationBody(email)
                    val builder = NotificationCompat.Builder(context, EMAIL_CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(sender)
                        .setContentText(
                            if (code != null) {
                                context.getString(R.string.verification_code_line, code)
                            } else {
                                subject
                            }
                        )
                        .setStyle(
                            NotificationCompat.BigTextStyle().bigText(
                                if (code != null) {
                                    context.getString(R.string.verification_code_line, code) +
                                        "\n\n" + body
                                } else {
                                    body
                                }
                            )
                        )
                        .setContentIntent(appIntent)
                        .setAutoCancel(true)
                        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                        .setAllowSystemGeneratedContextualActions(false)
                        .setGroup(EMAIL_GROUP_KEY)
                        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                        .setWhen(email.receivedAt.takeIf { it > 0L } ?: System.currentTimeMillis())
                        .setShowWhen(true)
                    if (code != null) {
                        builder.addAction(
                            0,
                            context.getString(R.string.verification_code_copy_action),
                            copyCodeIntent(context, code, notifId)
                        )
                    }
                    nm.notify(notifId, builder.build())
                }

                // Group summary — always required on Android 7+ to bundle the group;
                // carries the sound/vibration.
                val inboxStyle = NotificationCompat.InboxStyle()
                    .setSummaryText(context.getString(
                        R.string.background_sync_notification_group, newEmails.size))
                newEmails.take(6).forEach { email ->
                    val sender = senderName(email.from, email.fromEmail)
                    val code = VerificationCode.find(email.subject, email.preview)
                    val line = SpannableString(
                        if (code != null) "$sender  $code"
                        else "$sender  ${cleanSubject(email.subject)}"
                    )
                    line.setSpan(StyleSpan(Typeface.BOLD), 0, sender.length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    inboxStyle.addLine(line)
                }
                val summary = NotificationCompat.Builder(context, EMAIL_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(
                        R.string.background_sync_notification_group, newEmails.size))
                    .setContentText(newEmails.joinToString(", ") {
                        senderName(it.from, it.fromEmail) })
                    .setStyle(inboxStyle)
                    .setContentIntent(appIntent)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setAllowSystemGeneratedContextualActions(false)
                    .setGroup(EMAIL_GROUP_KEY)
                    .setGroupSummary(true)
                    .build()
                nm.notify(EMAIL_NOTIFICATION_ID, summary)
            } catch (securityError: SecurityException) {
                Log.w(TAG, "Notification permission missing", securityError)
            }
        }

        private fun buildEmailNotification(
            context: Context,
            email: JMapClient.EmailSummary,
            appIntent: android.app.PendingIntent
        ) = NotificationCompat.Builder(context, EMAIL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(senderName(email.from, email.fromEmail))
            .setContentText(cleanSubject(email.subject))
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationBody(email)))
            .setContentIntent(appIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAllowSystemGeneratedContextualActions(false)
            .setWhen(email.receivedAt.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setShowWhen(true)
            .build()

        fun showPushNotification(context: Context, message: String) {
            createNotificationChannels(context)
            val notificationText = message.ifBlank {
                context.getString(R.string.settings_unifiedpush_test_body)
            }
            val notification =
                    NotificationCompat.Builder(context, EMAIL_CHANNEL_ID)
                            .setSmallIcon(R.drawable.ic_notification)
                            .setContentTitle(context.getString(R.string.settings_unifiedpush_test_title))
                            .setContentText(notificationText)
                            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationText))
                            .setContentIntent(openAppIntent(context, 1))
                            .setAutoCancel(true)
                            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                            .build()
            try {
                NotificationManagerCompat.from(context).notify(EMAIL_NOTIFICATION_ID + 1, notification)
            } catch (securityError: SecurityException) {
                Log.w(TAG, "Notification permission missing", securityError)
            }
        }

        fun buildSyncInProgressNotification(context: Context): Notification {
            createNotificationChannels(context)
            return NotificationCompat.Builder(context, SYNC_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.background_sync_updating_title))
                    .setContentText(context.getString(R.string.background_sync_updating_text))
                    .setContentIntent(openAppIntent(context, 2))
                    .setOngoing(true)
                    .setSilent(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build()
        }

        fun showSyncInProgressNotification(context: Context) {
            val notification = buildSyncInProgressNotification(context)
            try {
                NotificationManagerCompat.from(context).notify(SYNC_NOTIFICATION_ID, notification)
            } catch (securityError: SecurityException) {
                Log.w(TAG, "Notification permission missing", securityError)
            }
        }

        private fun openAppIntent(context: Context, requestCode: Int): PendingIntent {
            return PendingIntent.getActivity(
                    context,
                    requestCode,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun copyCodeIntent(context: Context, code: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, NotificationActionReceiver::class.java)
                    .setAction(NotificationActionReceiver.ACTION_COPY_CODE)
                    .putExtra(NotificationActionReceiver.EXTRA_CODE, code),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun createNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java)
            val emailChannel =
                    NotificationChannel(
                            EMAIL_CHANNEL_ID,
                            context.getString(R.string.background_sync_notification_channel),
                            NotificationManager.IMPORTANCE_DEFAULT
                    )
            val syncChannel =
                    NotificationChannel(
                            SYNC_CHANNEL_ID,
                            context.getString(R.string.background_sync_status_channel),
                            NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        setSound(null, null)
                        enableVibration(false)
                    }
            manager.createNotificationChannel(emailChannel)
            manager.createNotificationChannel(syncChannel)
        }
    }
}

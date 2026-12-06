package com.falseenvironment.jmapjolt

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class EmailSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    /**
     * Needed for the expedited flavour enqueued by UnifiedPush: below Android 12
     * WorkManager runs it as a foreground service, which the platform only allows with
     * a notification and a declared type.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = BackgroundEmailSyncReceiver.buildSyncInProgressNotification(applicationContext)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                BackgroundEmailSyncReceiver.SYNC_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(BackgroundEmailSyncReceiver.SYNC_NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        return try {
            val emailIds = inputData.getNullableStringArray(KEY_EMAIL_IDS)
            if (!emailIds.isNullOrEmpty()) {
                // emailpush payload: notify exactly the delivered ids, wherever they landed.
                BackgroundEmailSyncReceiver.notifyForIds(
                    context = applicationContext,
                    emailIds = emailIds.filterNotNull(),
                    jmapAccountId = inputData.getString(KEY_JMAP_ACCOUNT_ID)
                )
                return Result.success()
            }
            val accountEmail = inputData.getString(KEY_ACCOUNT_EMAIL)
            if (accountEmail != null) {
                if (ReauthState.isRequired(applicationContext, accountEmail)) {
                    Log.d(TAG, "Skipping ${LogRedact.email(accountEmail)}: sign-in required")
                    return Result.success()
                }
                val account = BackgroundEmailSyncReceiver.readAllAccounts(applicationContext)
                    .find { it.email == accountEmail }
                if (account != null) {
                    BackgroundEmailSyncReceiver.fetchAndNotify(applicationContext, account)
                } else {
                    Log.w(TAG, "Account ${LogRedact.email(accountEmail)} not found, syncing all")
                    BackgroundEmailSyncReceiver.fetchAndNotify(applicationContext)
                }
            } else {
                val allAccounts = BackgroundEmailSyncReceiver.readAllAccounts(applicationContext)
                if (allAccounts.isNotEmpty() && allAccounts.all {
                        ReauthState.isRequired(applicationContext, it.email)
                    }
                ) {
                    Log.d(TAG, "All accounts need sign-in; cancelling fallback")
                    cancel(applicationContext)
                    return Result.success()
                }
                BackgroundEmailSyncReceiver.fetchAndNotify(applicationContext)
            }
            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (AuthError.isAuthFailure(e)) {
                // A rejected credential never heals with another run: stop the periodic
                // fallback instead of retrying every 15 minutes until the app is opened.
                Log.w(TAG, "Credentials rejected (${e::class.java.simpleName}); no retry")
                inputData.getString(KEY_ACCOUNT_EMAIL)?.let {
                    ReauthState.mark(applicationContext, it)
                }
                SessionExpiredNotification.show(applicationContext)
                clearRejectedOAuthTokens()
                // A per-account push worker must not tear down the fallback that still
                // serves the other accounts; only the all-accounts periodic pass does.
                if (inputData.getString(KEY_ACCOUNT_EMAIL) == null) {
                    cancel(applicationContext)
                }
                return Result.failure()
            }
            Log.e(TAG, "Email sync worker failed", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    /** A dead OAuth grant is cleared so the next sign-in starts from a clean state. */
    private fun clearRejectedOAuthTokens() {
        val email = inputData.getString(KEY_ACCOUNT_EMAIL) ?: return
        val account = runCatching {
            BackgroundEmailSyncReceiver.readAllAccounts(applicationContext)
                .firstOrNull { it.email.equals(email, ignoreCase = true) }
        }.getOrNull() ?: return
        if (account.authType == AuthType.OAUTH) {
            OAuthTokenStore.clear(applicationContext, account.email)
        }
    }

    companion object {
        private const val TAG = "EmailSyncWorker"
        private const val WORK_NAME = "email_sync_periodic"

        /** Android's floor for periodic work, and a sensible mail cadence for a fallback. */
        private const val FALLBACK_INTERVAL_MINUTES = 15L

        const val KEY_ACCOUNT_EMAIL = "account_email"
        /** Email ids carried by an emailpush push (see UnifiedPushService.parseEmailPush). */
        const val KEY_EMAIL_IDS = "email_ids"
        /** JMAP primary account id the push was generated for. */
        const val KEY_JMAP_ACCOUNT_ID = "jmap_account_id"

        /**
         * Background delivery when the eventsource service cannot stay up: Android 15+
         * gives a dataSync foreground service a rolling budget (~6 h per day), so SSE mode
         * would otherwise go silent for the rest of the day. Only scheduled once the
         * service is refused or times out, and cancelled as soon as it runs again.
         */
        fun scheduleFallback(context: Context) {
            val request =
                    PeriodicWorkRequestBuilder<EmailSyncWorker>(
                            FALLBACK_INTERVAL_MINUTES, TimeUnit.MINUTES
                    )
                            .setConstraints(
                                    Constraints.Builder()
                                            .setRequiredNetworkType(NetworkType.CONNECTED)
                                            .build()
                            )
                            .build()
            WorkManager.getInstance(context.applicationContext)
                    .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            Log.d(TAG, "Scheduled periodic email sync fallback")
        }

        /**
         * Stops the fallback: the eventsource connection is live again, or the user switched
         * to UnifiedPush. Also clears periodic jobs left by builds that ran one by default.
         */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            Log.d(TAG, "Cancelled periodic email sync fallback")
        }
    }
}

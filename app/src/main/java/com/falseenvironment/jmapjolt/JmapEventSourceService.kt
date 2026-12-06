package com.falseenvironment.jmapjolt

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class JmapEventSourceService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Tracks emails of accounts that already have a running loop in this instance.
    private val activeLoops = ConcurrentHashMap.newKeySet<String>()
    // Set when the system revokes the dataSync FGS budget: the service must then stay
    // down instead of being restarted by onTaskRemoved, which would only time out again.
    @Volatile
    private var stoppedByTimeout = false

    // startForeground() must run as early as possible: onCreate fires before
    // onStartCommand, and a busy main thread at app launch can otherwise push the
    // call past the system deadline (ForegroundServiceDidNotStartInTimeException).
    // On Android 15+, the dataSync FGS type has a rolling time budget; once it's
    // exhausted the system kills the service and refuses restart, throwing
    // ForegroundServiceStartNotAllowedException here instead of just failing quietly.
    override fun onCreate() {
        super.onCreate()
        if (!tryStartForeground()) stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!tryStartForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        serviceScope.launch { startLoopsForAllAccounts() }
        return START_STICKY
    }

    // Android 14+ gives dataSync foreground services a rolling time budget (~6h per 24h).
    // When it runs out the system calls onTimeout() and expects the service to stop right
    // away; failing to do so crashes the process with
    // ForegroundServiceDidNotStopInTimeException. The SSE loop is unbounded by design, so
    // it always reaches this point eventually: hand over to the periodic WorkManager
    // fallback so mail keeps syncing until the budget resets.
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onTimeout(startId: Int) {
        handleForegroundTimeout()
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout()
    }

    private fun handleForegroundTimeout() {
        if (stoppedByTimeout) return
        stoppedByTimeout = true
        Log.w(TAG, "dataSync FGS budget exhausted — stopping SSE, scheduling periodic fallback")
        EmailSyncWorker.scheduleFallback(this)
        stopSelf()
    }

    private fun tryStartForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, buildNotification())
        // The live connection is back: the periodic fallback would only duplicate it.
        EmailSyncWorker.cancel(this)
        true
    } catch (e: Exception) {
        Log.e(TAG, "startForeground refused (FGS time-limit likely exhausted)", e)
        // Same budget exhaustion as onTimeout(), just observed on the start path. Without
        // the eventsource nothing delivers mail in the background, so lean on the periodic
        // worker until Android restores the budget.
        stoppedByTimeout = true
        EmailSyncWorker.scheduleFallback(this)
        false
    }

    private suspend fun startLoopsForAllAccounts() {
        val accounts = try {
            BackgroundEmailSyncReceiver.readAllAccounts(this@JmapEventSourceService)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read accounts (keystore may be corrupted)", e)
            emptyList()
        }.filterNot { ReauthState.isRequired(this@JmapEventSourceService, it.email) }
        if (accounts.isEmpty()) {
            Log.w(TAG, "No accounts needing sync — stopping SSE service")
            stopSelf()
            return
        }
        accounts.forEach { account ->
            if (activeLoops.add(account.email)) {
                serviceScope.launch { connectLoop(account) }
            }
        }
    }

    private suspend fun connectLoop(account: JMapClient.ConnectedAccount) {
        var backoffMs = BACKOFF_INITIAL_MS
        var consecutiveFailures = 0
        var authFailed = false
        try {
            while (true) {
                try {
                    val sseUrl = JmapSse.resolveEventSourceUrl(this@JmapEventSourceService, account)
                    if (sseUrl == null) {
                        // A session that never yields an eventSourceUrl is just as fatal to push
                        // as a dropped stream, so it counts towards the retry backoff:
                        // otherwise this loop spins forever while new mail waits for nothing.
                        consecutiveFailures++
                        Log.w(TAG, "No eventSourceUrl for ${LogRedact.email(account.email)} — retrying in ${backoffMs}ms")
                        delay(backoffMs)
                        backoffMs = minOf(backoffMs * 2, BACKOFF_MAX_MS)
                        continue
                    }
                    Log.d(TAG, "Connecting SSE for ${LogRedact.email(account.email)} (host=${LogRedact.host(sseUrl)})")
                    val startedAt = SystemClock.elapsedRealtime()
                    JmapSse.connectAndListen(this@JmapEventSourceService, account, sseUrl) { type, data ->
                        handleEvent(type, data, account)
                    }
                    // A normal close must not turn into a hot reconnect loop when the
                    // stream died immediately; a healthy one reconnects right away.
                    val reconnect = sseReconnectAfterClose(
                        livedMs = SystemClock.elapsedRealtime() - startedAt,
                        currentBackoffMs = backoffMs,
                        maxBackoffMs = BACKOFF_MAX_MS,
                        initialBackoffMs = BACKOFF_INITIAL_MS,
                    )
                    backoffMs = reconnect.nextBackoffMs
                    consecutiveFailures = 0
                    if (reconnect.delayMs > 0) delay(reconnect.delayMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OAuthReauthRequired) {
                    authFailed = true
                    handleAuthFailure(account)
                    return
                } catch (e: SseAuthFailure) {
                    authFailed = true
                    handleAuthFailure(account)
                    return
                } catch (e: Throwable) {
                    Log.e(TAG, "SSE error for ${LogRedact.email(account.email)}, reconnecting in ${backoffMs}ms", e)
                    consecutiveFailures++
                    delay(backoffMs)
                    backoffMs = minOf(backoffMs * 2, BACKOFF_MAX_MS)
                }
            }
        } finally {
            activeLoops.remove(account.email)
            // No loop left: the service has nothing to listen to. A failed credential is
            // terminal, so do not leave a foreground notification running for it.
            if (authFailed && activeLoops.isEmpty()) stopSelf()
        }
    }

    /**
     * A dead OAuth grant or a 401/403 will not heal with another retry: drop the tokens
     * so the next start asks for a sign-in, tell the visible activity (if any), and let
     * [connectLoop] stop this account's loop.
     */
    private fun handleAuthFailure(account: JMapClient.ConnectedAccount) {
        Log.w(TAG, "SSE credentials rejected for ${LogRedact.email(account.email)} — stopping this loop")
        if (account.authType == AuthType.OAUTH) OAuthTokenStore.clear(this, account.email)
        ReauthState.mark(this, account.email)
        SessionExpiredNotification.show(this)
        sendBroadcast(
            Intent(ACTION_AUTH_FAILED)
                .setPackage(packageName)
                .putExtra(EXTRA_ACCOUNT_EMAIL, account.email)
        )
    }

    private fun handleEvent(type: String, data: String, account: JMapClient.ConnectedAccount) {
        if (!JmapSse.isRelevantStateChange(data)) return
        Log.d(TAG, "StateChange for ${LogRedact.email(account.email)} — triggering sync")
        WorkManager.getInstance(this).enqueue(
            OneTimeWorkRequestBuilder<EmailSyncWorker>()
                .setInputData(workDataOf(EmailSyncWorker.KEY_ACCOUNT_EMAIL to account.email))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
        )
        sendBroadcast(
            Intent(UnifiedPushService.ACTION_PUSH_MESSAGE_RECEIVED)
                .setPackage(packageName)
        )
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Sync status", NotificationManager.IMPORTANCE_MIN).apply {
                        setShowBadge(false)
                    }
                )
            }
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.sse_notification_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isEnabled(this) && !stoppedByTimeout) {
            val restartIntent = Intent(this, JmapEventSourceService::class.java)
            val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            // getService would restart without foreground allowance and crash with
            // ForegroundServiceDidNotStartInTimeException on O+.
            val restart = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(this, 1, restartIntent, flags)
            } else {
                PendingIntent.getService(this, 1, restartIntent, flags)
            }
            val alarmManager = getSystemService(AlarmManager::class.java)
            val triggerAt = SystemClock.elapsedRealtime() + 5_000L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, restart)
            } else {
                alarmManager.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, restart)
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "JmapEventSourceService"
        private const val NOTIFICATION_ID = 4004
        private const val CHANNEL_ID = "background_email_sync_status"
        private const val BACKOFF_INITIAL_MS = 5_000L
        private const val BACKOFF_MAX_MS = 60_000L
        const val KEY_SSE_ENABLED = "sse_enabled"
        private const val PREFS_NAME = "jmap_service_prefs"

        /** Broadcast when the server rejects an account's credentials on the SSE stream. */
        const val ACTION_AUTH_FAILED = "com.falseenvironment.jmapjolt.ACTION_SSE_AUTH_FAILED"
        const val EXTRA_ACCOUNT_EMAIL = "account_email"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, JmapEventSourceService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, JmapEventSourceService::class.java))
            // The eventsource is going away on purpose (UnifiedPush took over, SSE turned
            // off): the periodic fallback has no reason to keep running behind the user.
            EmailSyncWorker.cancel(context)
        }

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SSE_ENABLED, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SSE_ENABLED, enabled).apply()
        }
    }
}

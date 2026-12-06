package com.falseenvironment.jmapjolt

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.Html
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * One addressable attachment in an outgoing message. [uri] is a picker URI whose bytes
 * are staged to the app's outbox before the background send; [existingBlobId] is reused
 * as-is when a draft being edited already carries the attachment on the server; [file]
 * is a copy already staged by an outbox entry reopened for editing.
 */
internal data class OutgoingAttachment(
    val name: String,
    val mimeType: String,
    val size: Long,
    val uri: android.net.Uri? = null,
    val existingBlobId: String? = null,
    val file: java.io.File? = null
)

/**
 * Hands an email to WorkManager so upload and submission never block the compose UI.
 * The message body and attachment copies live in a durable outbox directory: WorkManager's
 * input Data caps out at 10 KB, while a rich-text body or a video can be much larger.
 */
internal object EmailSender {

    data class Request(
        val accountEmail: String,
        val to: String,
        val cc: String,
        val bcc: String,
        val subject: String,
        val bodyHtml: String,
        val attachments: List<OutgoingAttachment>,
        val oldDraftId: String? = null,
        /** Outbox entry this send supersedes (a failed message reopened for editing). */
        val replacesOutboxId: String? = null
    )

    sealed interface Event {
        data class Sent(val to: String, val subject: String) : Event
        /** [entryId] is the outbox entry the message was kept in, when there is one. */
        data class Failed(
            val message: String,
            val entryId: String? = null,
            val retryable: Boolean = false
        ) : Event
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    fun send(context: Context, request: Request) {
        val app = context.applicationContext
        scope.launch {
            val staged = try {
                stageAttachments(app, request.attachments)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.e(TAG, "Could not stage outgoing attachments", t)
                val message = t.message?.takeIf { it.isNotBlank() } ?: "Could not prepare the email"
                notifyFailed(app, request.to, null, message, canRetry = false)
                _events.tryEmit(Event.Failed(message))
                return@launch
            }
            val dir = staged.directory
            try {
                val requestJson = JSONObject()
                    .put("accountEmail", request.accountEmail)
                    .put("to", request.to)
                    .put("cc", request.cc)
                    .put("bcc", request.bcc)
                    .put("subject", request.subject)
                    .put("body", request.bodyHtml)
                    .put("oldDraftId", request.oldDraftId ?: "")
                    .put("stagingDir", dir.absolutePath)

                val attachmentsJson = JSONArray()
                staged.attachments.forEach { attachment ->
                    val item = JSONObject()
                        .put("name", attachment.name)
                        .put("mimeType", attachment.mimeType)
                        .put("size", attachment.size)
                    attachment.existingBlobId?.let { item.put("existingBlobId", it) }
                    attachment.file?.let { item.put("path", it.absolutePath) }
                    attachmentsJson.put(item)
                }
                requestJson.put("attachments", attachmentsJson)
                File(dir, REQUEST_FILE).writeText(requestJson.toString())

                // The entry is on disk with a complete request: from here it survives the
                // process and is retried by the worker.
                OutboxStore.mark(dir, OutboxState.QUEUED)
                enqueue(app, dir)
                request.replacesOutboxId
                    ?.let { OutboxStore.entry(app, it) }
                    ?.let { OutboxStore.discard(it) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.e(TAG, "Could not queue outgoing email", t)
                val message = t.message?.takeIf { it.isNotBlank() } ?: "Could not prepare the email"
                // Keep the staged message: the user can retry or edit it from the outbox.
                OutboxStore.mark(dir, OutboxState.FAILED, message)
                notifyFailed(app, request.to, dir, message, canRetry = true)
                _events.tryEmit(Event.Failed(message, dir.name))
            }
        }
    }

    /** (Re)queues the worker for [dir]. Safe to call again for an entry that failed. */
    internal fun enqueue(context: Context, dir: java.io.File) {
        val work = OneTimeWorkRequestBuilder<EmailSendWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(
                Data.Builder()
                    .putString(EmailSendWorker.KEY_STAGING_DIR, dir.absolutePath)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            WORK_PREFIX + dir.name,
            ExistingWorkPolicy.KEEP,
            work
        )
    }

    internal fun publish(event: Event) {
        _events.tryEmit(event)
    }

    internal fun notifySending(context: Context, to: String, dir: java.io.File?) {
        val text = context.getString(R.string.send_sending_text, to.ifBlank { "…" })
        post(context, dir?.name, R.string.send_sending_title, text, ongoing = true)
    }

    internal fun notifySent(context: Context, to: String, dir: java.io.File?) {
        post(
            context,
            dir?.name,
            R.string.send_sent_title,
            context.getString(R.string.send_sent_text, to),
            ongoing = false
        )
    }

    internal fun notifyRetrying(context: Context, to: String, dir: java.io.File) {
        val text = context.getString(R.string.send_retrying_text, to.ifBlank { "…" })
        post(
            context,
            dir.name,
            R.string.send_retrying_title,
            text,
            ongoing = false,
            actions = listOf(
                outboxAction(context, dir.name, OutboxActionReceiver.ACTION_DISCARD,
                    R.string.send_action_discard, R.drawable.ic_lucide_trash, 2)
            )
        )
    }

    internal fun notifyFailed(
        context: Context,
        to: String,
        dir: java.io.File?,
        detail: String?,
        canRetry: Boolean
    ) {
        val text = detail?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.send_failed_generic)
        val id = dir?.name
        val actions = if (id == null) emptyList() else buildList {
            if (canRetry) add(outboxAction(context, id, OutboxActionReceiver.ACTION_RETRY,
                R.string.send_action_retry, R.drawable.ic_rotate_ccw, 0))
            add(editAction(context, id))
            add(outboxAction(context, id, OutboxActionReceiver.ACTION_DISCARD,
                R.string.send_action_discard, R.drawable.ic_lucide_trash, 2))
        }
        post(context, id, R.string.send_failed_title, text, ongoing = false, actions = actions)
    }

    /** The submission may have reached the server: no retry action, only review. */
    internal fun notifyUnknown(context: Context, to: String, dir: java.io.File) {
        val text = context.getString(R.string.send_unknown_text, to.ifBlank { "…" })
        post(
            context,
            dir.name,
            R.string.send_unknown_title,
            text,
            ongoing = false,
            actions = listOf(
                editAction(context, dir.name),
                outboxAction(context, dir.name, OutboxActionReceiver.ACTION_DISCARD,
                    R.string.send_action_discard, R.drawable.ic_lucide_trash, 2)
            )
        )
    }

    internal fun cancelNotification(context: Context, entryId: String) {
        NotificationManagerCompat.from(context).cancel(notificationId(entryId))
    }

    private fun notificationId(entryId: String?): Int =
        SEND_NOTIFICATION_ID + (entryId?.hashCode()?.and(0x3ff) ?: 0)

    private fun outboxAction(
        context: Context,
        entryId: String,
        action: String,
        titleRes: Int,
        iconRes: Int,
        slot: Int
    ): NotificationCompat.Action {
        val intent = Intent(context, OutboxActionReceiver::class.java)
            .setAction(action)
            .putExtra(OutboxActionReceiver.EXTRA_ENTRY, entryId)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pending = PendingIntent.getBroadcast(context, slot + entryId.hashCode(), intent, flags)
        return NotificationCompat.Action(iconRes, context.getString(titleRes), pending)
    }

    private fun editAction(context: Context, entryId: String): NotificationCompat.Action {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OUTBOX_ENTRY, entryId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pending = PendingIntent.getActivity(context, 1 + entryId.hashCode(), intent, flags)
        return NotificationCompat.Action(
            R.drawable.ic_lucide_pencil,
            context.getString(R.string.send_action_edit),
            pending
        )
    }

    private fun post(
        context: Context,
        entryId: String?,
        titleRes: Int,
        text: String,
        ongoing: Boolean,
        actions: List<NotificationCompat.Action> = emptyList()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_lucide_send)
            .setContentTitle(context.getString(titleRes))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setContentIntent(openApp)
            .setAutoCancel(!ongoing)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(ongoing)
        actions.forEach { builder.addAction(it) }
        NotificationManagerCompat.from(context).notify(notificationId(entryId), builder.build())
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.send_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.send_channel_description)
                }
            )
        }
    }

    private const val TAG = "EmailSender"
    private const val CHANNEL_ID = "send_status"
    private const val SEND_NOTIFICATION_ID = 5001
    internal const val REQUEST_FILE = "request.json"
    /** Tries before a retryable send is left to the user instead of retried again. */
    internal const val MAX_ATTEMPTS = 5
    /** Unique WorkManager name per outbox entry. */
    internal const val WORK_PREFIX = "send-"
}

/** Keeps staged files inside the outbox directory: no separators, no traversal. */
internal fun safeAttachmentFileName(name: String): String {
    val cleaned = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
    return (cleaned.ifBlank { "attachment" }).takeLast(120)
}

internal class StagedAttachments(
    val attachments: List<JMapClient.Attachment>,
    val directory: File
) {
    fun cleanup() {
        directory.deleteRecursively()
    }
}

/**
 * Copies picker URIs and the files of an outbox entry reopened for editing into the
 * durable outbox, outside the main thread. Streaming from the resulting files (instead of
 * reading every byte into a ByteArray) keeps videos out of the heap, and the copies
 * remain readable once the picker's temporary grant or the old entry is gone.
 */
internal fun stageAttachments(
    context: Context,
    attachments: List<OutgoingAttachment>
): StagedAttachments {
    val dir = File(OutboxStore.root(context), UUID.randomUUID().toString())
    if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Could not create the outbox")
    return try {
        val staged = ArrayList<JMapClient.Attachment>(attachments.size)
        attachments.forEachIndexed { index, attachment ->
            val blobId = attachment.existingBlobId
            val uri = attachment.uri
            val source = attachment.file
            if (!blobId.isNullOrBlank()) {
                staged += JMapClient.Attachment(
                    name = attachment.name,
                    mimeType = attachment.mimeType,
                    size = attachment.size,
                    data = ByteArray(0),
                    existingBlobId = blobId
                )
            } else if (source != null) {
                val file = File(dir, "${index}_${safeAttachmentFileName(attachment.name)}")
                source.copyTo(file, overwrite = true)
                staged += JMapClient.Attachment(
                    name = attachment.name,
                    mimeType = attachment.mimeType,
                    size = file.length(),
                    data = ByteArray(0),
                    file = file
                )
            } else if (uri != null) {
                val file = File(dir, "${index}_${safeAttachmentFileName(attachment.name)}")
                val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                    true
                } ?: false
                if (!copied) throw IOException("Could not read ${attachment.name}")
                staged += JMapClient.Attachment(
                    name = attachment.name,
                    mimeType = attachment.mimeType,
                    size = file.length(),
                    data = ByteArray(0),
                    file = file
                )
            } else {
                throw IOException("Could not read ${attachment.name}")
            }
        }
        StagedAttachments(staged, dir)
    } catch (t: Throwable) {
        dir.deleteRecursively()
        throw t
    }
}

class EmailSendWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val dir = inputData.getString(KEY_STAGING_DIR)?.let(::File)
            ?: return Result.failure()
        // Discarded by the user before the worker got here: nothing to report.
        if (!dir.isDirectory) return Result.success()
        val request = OutboxStore.request(dir)
            ?: return discard(dir, "Could not read the outgoing message")
        val account = SecureStorage.connectedAccounts(applicationContext)
            .firstOrNull { it.email.equals(request.accountEmail, ignoreCase = true) }
            ?: return keepFailed(dir, request.to, "Account not found")

        val attachments = try {
            request.attachments.map { attachment ->
                if (attachment.file != null && !attachment.file.isFile) {
                    throw IOException("Could not read ${attachment.name}")
                }
                JMapClient.Attachment(
                    name = attachment.name,
                    mimeType = attachment.mimeType,
                    size = attachment.size,
                    data = ByteArray(0),
                    existingBlobId = attachment.blobId,
                    file = attachment.file
                )
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            return keepFailed(dir, request.to, t.message ?: "Could not read attachments")
        }

        val attempt = OutboxStore.markAttempt(dir, OutboxState.SENDING, null)
        EmailSender.notifySending(applicationContext, request.to, dir)
        val plainBody = Html.fromHtml(request.bodyHtml, Html.FROM_HTML_MODE_LEGACY).toString().trim()
        val outcome = JMapClient(applicationContext)
            .sendEmail(account, request.to, request.subject, request.bodyHtml, "text/html",
                attachments, request.cc, request.bcc, plainBody)
        val message = outcome.error?.takeIf { it.isNotBlank() } ?: "Failed to send email"

        if (outcome.success) {
            request.oldDraftId?.let { draftId ->
                runCatching { JMapClient(applicationContext).destroyEmail(account, draftId) }
            }
            Log.i(TAG, "Outgoing email submitted from outbox ${dir.name}")
            OutboxStore.discard(dir)
            EmailSender.notifySent(applicationContext, request.to, dir)
            EmailSender.publish(EmailSender.Event.Sent(request.to, request.subject))
            return Result.success()
        }

        Log.w(TAG, "Outgoing email failed in outbox ${dir.name}: ${outcome.failureKind}")
        return when (outcome.failureKind) {
            SendFailureKind.UNKNOWN -> {
                // The server may have accepted the submission: never retry it blind.
                OutboxStore.mark(dir, OutboxState.UNKNOWN, message)
                EmailSender.notifyUnknown(applicationContext, request.to, dir)
                EmailSender.publish(EmailSender.Event.Failed(message, dir.name))
                Result.success()
            }
            SendFailureKind.PERMANENT -> {
                OutboxStore.mark(dir, OutboxState.FAILED, message)
                EmailSender.notifyFailed(applicationContext, request.to, dir, message, canRetry = true)
                EmailSender.publish(EmailSender.Event.Failed(message, dir.name))
                Result.success()
            }
            else -> {
                if (attempt >= EmailSender.MAX_ATTEMPTS) {
                    OutboxStore.mark(dir, OutboxState.FAILED, message)
                    EmailSender.notifyFailed(applicationContext, request.to, dir, message, canRetry = true)
                    EmailSender.publish(EmailSender.Event.Failed(message, dir.name))
                    Result.success()
                } else {
                    OutboxStore.mark(dir, OutboxState.QUEUED, message)
                    EmailSender.notifyRetrying(applicationContext, request.to, dir)
                    Result.retry()
                }
            }
        }
    }

    /** Nothing recoverable on disk: drop the entry and report it once. */
    private fun discard(dir: File, message: String): Result {
        Log.e(TAG, "$message (${dir.name})")
        OutboxStore.discard(dir)
        EmailSender.notifyFailed(applicationContext, "", null, message, canRetry = false)
        EmailSender.publish(EmailSender.Event.Failed(message))
        return Result.success()
    }

    /** Keep the message so the user can sign in again / fix an attachment and retry. */
    private fun keepFailed(dir: File, to: String, message: String): Result {
        Log.e(TAG, "Outbox entry ${dir.name} kept: $message")
        OutboxStore.mark(dir, OutboxState.FAILED, message)
        EmailSender.notifyFailed(applicationContext, to, dir, message, canRetry = true)
        EmailSender.publish(EmailSender.Event.Failed(message, dir.name))
        return Result.success()
    }

    companion object {
        private const val TAG = "EmailSendWorker"
        const val KEY_STAGING_DIR = "staging_dir"
    }
}

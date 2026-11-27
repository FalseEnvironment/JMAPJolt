package com.falseenvironment.jmapjolt

import android.content.Context
import java.io.File
import org.json.JSONObject

/** Where one queued message currently is. */
internal enum class OutboxState {
    QUEUED,
    SENDING,
    FAILED,
    UNKNOWN;

    companion object {
        fun of(raw: String?): OutboxState = entries.firstOrNull { it.name == raw } ?: QUEUED
    }
}

/** One staged message plus what the last attempt left behind. */
internal data class OutboxEntry(
    val id: String,
    val dir: File,
    val state: OutboxState,
    val attempts: Int,
    val error: String?,
    val to: String,
    val subject: String,
    val updatedAt: Long
)

/** Everything the composer needs to reopen a failed message. */
internal data class OutboxRequest(
    val accountEmail: String,
    val to: String,
    val cc: String,
    val bcc: String,
    val subject: String,
    val bodyHtml: String,
    val oldDraftId: String?,
    val attachments: List<OutboxAttachment>
)

internal data class OutboxAttachment(
    val name: String,
    val mimeType: String,
    val size: Long,
    /** Staged copy in the entry; null when the blob already lives on the server. */
    val file: File?,
    /** Server blob reused instead of re-uploading (carried over from an edited draft). */
    val blobId: String?
)

/**
 * Durable queue for outgoing mail. Each entry is a directory under files/ (never the cache,
 * which Android may wipe) holding the staged body, the attachment copies and a small
 * `state.json` the worker updates as the attempt progresses.
 */
internal object OutboxStore {

    private const val DIR = "outbox"
    private const val STATE_FILE = "state.json"
    private const val REQUEST_FILE = "request.json"
    private const val TMP_SUFFIX = ".tmp"
    private val ID_PATTERN = Regex("^[A-Za-z0-9-]{6,64}$")

    fun root(context: Context): File = File(context.filesDir, DIR)

    /** The directory for [id], or null when the id is malformed or points outside the queue. */
    fun entry(context: Context, id: String): File? {
        if (!ID_PATTERN.matches(id)) return null
        val root = root(context)
        val dir = File(root, id)
        return dir.takeIf {
            it.isDirectory && runCatching { it.canonicalPath.startsWith(root.canonicalPath + File.separator) }
                .getOrDefault(false)
        }
    }

    fun read(dir: File): OutboxEntry? {
        val request = request(dir) ?: return null
        val state = stateFile(dir)
        return OutboxEntry(
            id = dir.name,
            dir = dir,
            state = OutboxState.of(state?.optString("state")),
            attempts = state?.optInt("attempts") ?: 0,
            error = state?.optString("error")?.takeIf { it.isNotBlank() },
            to = request.to,
            subject = request.subject,
            updatedAt = state?.optLong("updatedAt") ?: dir.lastModified()
        )
    }

    /** All entries, newest first. An unreadable request means the entry is not recoverable. */
    fun list(context: Context): List<OutboxEntry> =
        root(context).listFiles()
            ?.mapNotNull { if (it.isDirectory) read(it) else null }
            ?.sortedByDescending { it.updatedAt }
            .orEmpty()

    fun state(dir: File): OutboxState =
        OutboxState.of(stateFile(dir)?.optString("state"))

    fun request(dir: File): OutboxRequest? {
        val json = runCatching { JSONObject(File(dir, REQUEST_FILE).readText()) }.getOrNull() ?: return null
        val prefix = runCatching { dir.canonicalPath + File.separator }.getOrNull() ?: return null
        val attachments = json.optJSONArray("attachments")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val blobId = item.optString("existingBlobId").takeIf { it.isNotBlank() }
                val file = item.optString("path").takeIf { it.isNotBlank() }?.let(::File)
                    ?.takeIf { runCatching { it.canonicalPath.startsWith(prefix) }.getOrDefault(false) }
                if (blobId == null && file == null) return@mapNotNull null
                OutboxAttachment(
                    name = item.optString("name").ifBlank { "attachment" },
                    mimeType = item.optString("mimeType").ifBlank { "application/octet-stream" },
                    size = item.optLong("size"),
                    file = file,
                    blobId = blobId
                )
            }
        }.orEmpty()
        return OutboxRequest(
            accountEmail = json.optString("accountEmail"),
            to = json.optString("to"),
            cc = json.optString("cc"),
            bcc = json.optString("bcc"),
            subject = json.optString("subject"),
            bodyHtml = json.optString("body"),
            oldDraftId = json.optString("oldDraftId").takeIf { it.isNotBlank() },
            attachments = attachments
        )
    }

    fun mark(dir: File, state: OutboxState, error: String? = null, attempts: Int? = null) {
        if (!dir.isDirectory) return
        val current = stateFile(dir)
        val json = JSONObject()
            .put("state", state.name)
            .put("attempts", attempts ?: current?.optInt("attempts") ?: 0)
            .put("error", error.orEmpty())
            .put("updatedAt", System.currentTimeMillis())
        val target = File(dir, STATE_FILE)
        val tmp = File(dir, STATE_FILE + TMP_SUFFIX)
        runCatching {
            tmp.writeText(json.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(json.toString())
                tmp.delete()
            }
        }
    }

    /** Records one attempt and returns its (1-based) number. */
    fun markAttempt(dir: File, state: OutboxState, error: String?): Int {
        val attempts = (stateFile(dir)?.optInt("attempts") ?: 0) + 1
        mark(dir, state, error, attempts)
        return attempts
    }

    fun discard(dir: File) {
        dir.deleteRecursively()
    }

    /**
     * Moves entries staged by builds that kept the outbox in the cache. They are marked
     * FAILED instead of QUEUED: the old worker deleted a directory only after handling it,
     * so a leftover could be a message that had in fact been sent.
     */
    fun migrateLegacy(context: Context) {
        val legacy = File(context.cacheDir, DIR)
        val legacyDirs = legacy.listFiles()?.filter { it.isDirectory } ?: return
        val root = root(context).apply { mkdirs() }
        legacyDirs.forEach { dir ->
            if (!File(dir, REQUEST_FILE).isFile) {
                dir.deleteRecursively()
                return@forEach
            }
            val target = File(root, dir.name)
            if (target.exists()) {
                dir.deleteRecursively()
                return@forEach
            }
            if (dir.renameTo(target)) {
                mark(target, OutboxState.FAILED, "Interrupted before an app update")
            } else {
                dir.deleteRecursively()
            }
        }
        if (legacy.listFiles()?.isEmpty() != false) legacy.delete()
    }

    /** Partial writes and directories whose request never made it to disk. */
    fun sweepOrphans(context: Context) {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        root(context).listFiles()?.forEach { dir ->
            File(dir, STATE_FILE + TMP_SUFFIX).takeIf { it.isFile }?.delete()
            if (!dir.isDirectory) return@forEach
            if (!File(dir, REQUEST_FILE).isFile && dir.lastModified() < cutoff) dir.deleteRecursively()
        }
    }

    private fun stateFile(dir: File): JSONObject? =
        runCatching { JSONObject(File(dir, STATE_FILE).readText()) }.getOrNull()
}

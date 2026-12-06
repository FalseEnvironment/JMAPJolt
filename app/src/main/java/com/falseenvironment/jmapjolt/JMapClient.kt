package com.falseenvironment.jmapjolt

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import rs.ltt.jmap.client.JmapClient
import rs.ltt.jmap.client.http.BasicAuthHttpAuthentication
import rs.ltt.jmap.client.http.BearerAuthHttpAuthentication
import rs.ltt.jmap.common.entity.capability.CoreCapability
import rs.ltt.jmap.common.entity.capability.MailAccountCapability
import rs.ltt.jmap.common.util.Mapper
import java.io.File
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import rs.ltt.jmap.common.entity.Email
import rs.ltt.jmap.common.entity.EmailAddress
import rs.ltt.jmap.common.entity.EmailBodyPart
import rs.ltt.jmap.common.entity.EmailSubmission
import rs.ltt.jmap.common.entity.filter.Filter
import rs.ltt.jmap.common.entity.filter.FilterOperator
import rs.ltt.jmap.common.method.call.email.SetEmailMethodCall
import rs.ltt.jmap.common.method.call.submission.SetEmailSubmissionMethodCall
import rs.ltt.jmap.common.method.call.identity.GetIdentityMethodCall
import rs.ltt.jmap.common.method.response.identity.GetIdentityMethodResponse
import rs.ltt.jmap.common.method.response.email.SetEmailMethodResponse
import rs.ltt.jmap.common.method.response.submission.SetEmailSubmissionMethodResponse

class JMapClient(private val context: Context) {

    data class ConnectedAccount(
        val email: String,
        val password: String,
        val sessionUrl: String,
        val apiUrl: String,
        val accountId: String,
        /** BASIC keeps the stored password/app password; OAUTH uses Bearer + refresh tokens. */
        val authType: AuthType = AuthType.BASIC
    )

    data class EmailSummary(
        val id: String,
        val subject: String,
        val from: String,
        val fromEmail: String,
        val preview: String,
        val seen: Boolean,
        val isStarred: Boolean = false,
        val isJunk: Boolean = false,
        val fullBody: String = "",
        val receivedAt: Long = 0L,
        val toEmail: String = "",
        val ccEmail: String = "",
        val bccEmail: String = "",
        val attachments: List<EmailAttachmentInfo> = emptyList(),
        val keywords: Set<String> = emptySet(),
        val threadId: String = "",
        /** Every mailbox this email is in; used to tag server search results with a folder. */
        val mailboxIds: Set<String> = emptySet()
    )

    /** The parts of a server-side PushSubscription needed to reap this device's leftovers. */
    data class PushSubscriptionInfo(
        val id: String,
        val deviceClientId: String?,
        val expires: java.time.Instant?
    )

    /**
     * draft-ietf-jmap-emailpush config attached to a PushSubscription: the server then
     * pushes an `EmailPush` object carrying the delivered email ids (instead of only a
     * StateChange), so the client notifies exactly what arrived, in any mailbox.
     */
    data class EmailPushConfig(
        val accountId: String,
        val filter: JSONObject,
        val properties: List<String> = listOf("id"),
        val urgency: String = "high"
    ) {
        fun toJson(): JSONObject = JSONObject().put(
            accountId,
            JSONObject()
                .put("filter", filter)
                .put("properties", JSONArray(properties))
                .put("urgency", urgency)
        )
    }

    data class ConnectResult(
        val success: Boolean,
        val resolvedSessionUrl: String? = null,
        val connectedAccount: ConnectedAccount? = null,
        val errorMessage: String? = null,
        val attemptedEndpoints: List<String> = emptyList(),
        /** True when the server rejected the credentials (401/403), not the endpoint. */
        val authFailed: Boolean = false
    )

    suspend fun connect(email: String, password: String, serverInput: String): ConnectResult {
        return withContext(Dispatchers.IO) {
            val normalizedCandidates = buildSessionCandidates(serverInput)
            if (normalizedCandidates.isEmpty()) {
                return@withContext ConnectResult(
                    success = false,
                    errorMessage = "Invalid server URL"
                )
            }

            var lastError: Throwable? = null

            for (sessionUrl in normalizedCandidates) {
                val httpUrl = sessionUrl.toHttpUrlOrNull() ?: continue
                try {
                    JmapClient(email, password, httpUrl).use { client ->
                        // No shared session cache here: its key is (username, session URL)
                        // without the password, so a session cached earlier in the process
                        // would be returned as-is and any password would "authenticate".
                        // The login probe must always make an authenticated request.
                        val session = client.getSession().get(SESSION_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        val apiUrl = session.getApiUrl().toString()
                        val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                            ?: throw IllegalStateException("No mail account found on JMAP session")

                        // The session resource alone does not prove the password: some
                        // servers serve it without authenticating. One cheap API call
                        // makes the endpoint check the credentials for real.
                        client.call(
                            rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                                .accountId(accountId)
                                .ids(emptyArray())
                                .properties(arrayOf("id"))
                                .build()
                        ).get(SESSION_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

                        return@withContext ConnectResult(
                            success = true,
                            resolvedSessionUrl = sessionUrl,
                            connectedAccount = ConnectedAccount(
                                email = email,
                                password = password,
                                sessionUrl = sessionUrl,
                                apiUrl = apiUrl,
                                accountId = accountId
                            ),
                            attemptedEndpoints = normalizedCandidates
                        )
                    }
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    lastError = error
                    // The server answered and refused these credentials: other candidate endpoints
                    // of the same server will refuse them too.
                    if (AuthError.isAuthFailure(error)) break
                }
            }

            ConnectResult(
                success = false,
                errorMessage = lastError?.let { AuthError.describe(context, it) }
                    ?: context.getString(R.string.error_no_session_endpoint),
                attemptedEndpoints = normalizedCandidates,
                authFailed = lastError?.let { AuthError.isAuthFailure(it) } ?: false
            )
        }
    }

    /**
     * Resolves the JMAP session for an account authenticated with a Bearer token
     * obtained through OAuth. Mirrors [connect], including the cheap API call that
     * proves the token is actually accepted rather than merely letting the session
     * resource through.
     */
    suspend fun connectOAuth(
        email: String,
        serverInput: String,
        accessToken: String
    ): ConnectResult {
        return withContext(Dispatchers.IO) {
            val normalizedCandidates = buildSessionCandidates(serverInput)
            if (normalizedCandidates.isEmpty()) {
                return@withContext ConnectResult(
                    success = false,
                    errorMessage = "Invalid server URL"
                )
            }

            var lastError: Throwable? = null
            for (sessionUrl in normalizedCandidates) {
                val httpUrl = sessionUrl.toHttpUrlOrNull() ?: continue
                try {
                    JmapClient(BearerAuthHttpAuthentication(email, accessToken), httpUrl)
                        .use { client ->
                            val session = client.getSession().get(SESSION_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            val apiUrl = session.getApiUrl().toString()
                            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                                ?: throw IllegalStateException("No mail account found on JMAP session")

                            client.call(
                                rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                                    .accountId(accountId)
                                    .ids(emptyArray())
                                    .properties(arrayOf("id"))
                                    .build()
                            ).get(SESSION_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

                            return@withContext ConnectResult(
                                success = true,
                                resolvedSessionUrl = sessionUrl,
                                connectedAccount = ConnectedAccount(
                                    email = email,
                                    password = "",
                                    sessionUrl = sessionUrl,
                                    apiUrl = apiUrl,
                                    accountId = accountId,
                                    authType = AuthType.OAUTH
                                ),
                                attemptedEndpoints = normalizedCandidates
                            )
                        }
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    lastError = error
                    if (AuthError.isAuthFailure(error)) break
                }
            }

            ConnectResult(
                success = false,
                errorMessage = lastError?.let { AuthError.describe(context, it) }
                    ?: context.getString(R.string.error_no_session_endpoint),
                attemptedEndpoints = normalizedCandidates,
                authFailed = lastError?.let { AuthError.isAuthFailure(it) } ?: false
            )
        }
    }

    /**
     * One page of a mailbox: [limit] emails starting at [position] in the folder's
     * receivedAt order. Infinite scroll asks for the next window instead of
     * re-querying from zero with a bigger limit.
     */
    suspend fun fetchEmails(
        connectedAccount: ConnectedAccount,
        mailboxId: String? = null,
        limit: Long = DEFAULT_EMAIL_LIMIT,
        position: Long = 0,
        anchorId: String? = null
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: throw IllegalStateException("No mail account found")

            if (!mailboxId.isNullOrBlank()) {
                return@withContext fetchEmailsForMailbox(jmapClient, accountId, mailboxId, limit, position, anchorId)
            }

            val inboxIds = queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "inbox"))
            if (inboxIds.isEmpty()) {
                throw IllegalStateException("Unable to resolve inbox mailbox id")
            }

            for (candidate in inboxIds) {
                val result = fetchEmailsForMailbox(jmapClient, accountId, candidate, limit, position, anchorId)
                if (result.isNotEmpty()) return@withContext result
            }

            emptyList()
        }
    }

    /**
     * Server-side search: JMAP `Email/query` with a `text` filter, optionally narrowed to
     * one mailbox or one keyword. Newest first, one page.
     */
    suspend fun searchEmails(
        connectedAccount: ConnectedAccount,
        query: String,
        mailboxId: String? = null,
        keyword: String? = null,
        excludeRoles: List<String> = emptyList(),
        labelKeywords: List<String> = emptyList(),
        limit: Long = DEFAULT_EMAIL_LIMIT,
        position: Long = 0,
        anchorId: String? = null
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext emptyList()

            val excludeIds = excludeRoles.flatMap { role ->
                queryMailboxIds(jmapClient, accountId, JSONObject().put("role", role))
            }.distinct().toTypedArray()

            val scopeFilter = rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                .also { if (!mailboxId.isNullOrBlank()) it.inMailbox(mailboxId) }
                .also { if (keyword != null) it.hasKeyword(keyword) }
                .also { if (excludeIds.isNotEmpty()) it.inMailboxOtherThan(excludeIds) }
                .build()
            val hasScope = !mailboxId.isNullOrBlank() || keyword != null || excludeIds.isNotEmpty()

            val textFilter: Filter<Email> =
                rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                    .text(query)
                    .build()
            // A label name is not part of the email text, so also match emails carrying
            // a label whose name contains the query.
            val labelFilters = labelKeywords.map { label ->
                rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                    .hasKeyword(label)
                    .build()
            }
            val searchFilter: Filter<Email> =
                if (labelFilters.isEmpty()) textFilter
                else FilterOperator.or(*(listOf(textFilter) + labelFilters).toTypedArray())
            val filter: Filter<Email> =
                if (hasScope) FilterOperator.and(scopeFilter, searchFilter) else searchFilter

            val queryCall = rs.ltt.jmap.common.method.call.email.QueryEmailMethodCall.builder()
                .accountId(accountId)
                .filter(filter)
                .sort(arrayOf(rs.ltt.jmap.common.entity.Comparator("receivedAt", false)))
                .apply {
                    if (anchorId != null) {
                        anchor(anchorId)
                        anchorOffset(1)
                    } else {
                        position(position)
                    }
                }
                .limit(limit)
                .build()

            val ids = jmapClient.call(queryCall).get()
                .getMain(rs.ltt.jmap.common.method.response.email.QueryEmailMethodResponse::class.java)
                .ids
            if (ids.isNullOrEmpty()) return@withContext emptyList()

            readEmailSummaries(
                jmapClient,
                accountId,
                ids,
                arrayOf(
                    "id", "threadId", "subject", "from", "to", "preview",
                    "keywords", "receivedAt", "attachments", "mailboxIds"
                )
            )
        }
    }

    /** Reads the requested properties for [ids] and maps them to list rows. */
    private fun readEmailSummaries(
        jmapClient: JmapClient,
        accountId: String,
        ids: Array<String>,
        properties: Array<String>
    ): List<EmailSummary> {
        val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
            .accountId(accountId)
            .ids(ids)
            .properties(properties)
            .build()
        val getResponse = jmapClient.call(getCall).get()
            .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)

        return getResponse.list.map { email ->
            val fromEmail = email.from?.firstOrNull()?.email ?: ""
            val fromName = SenderName.clean(email.from?.firstOrNull()?.name)
            val toEmail = email.to?.firstOrNull()?.email ?: ""
            val isSeen = email.keywords?.containsKey("\$seen") == true
            val isStarred = email.keywords?.containsKey("\$flagged") == true

            val atts = email.attachments?.mapNotNull { part ->
                val blobId = part.blobId ?: return@mapNotNull null
                EmailAttachmentInfo(
                    blobId = blobId,
                    name = part.name ?: "attachment",
                    mimeType = part.type ?: "application/octet-stream",
                    size = part.size ?: 0L
                )
            } ?: emptyList()

            EmailSummary(
                id = email.id,
                subject = email.subject ?: "(No Subject)",
                from = if (fromName.isNotBlank()) fromName else fromEmail,
                fromEmail = fromEmail,
                preview = PreviewText.clean(email.preview),
                seen = isSeen,
                isStarred = isStarred,
                receivedAt = email.receivedAt?.toEpochMilli() ?: 0L,
                toEmail = toEmail,
                attachments = atts,
                keywords = customKeywords(email.keywords),
                threadId = email.threadId ?: "",
                mailboxIds = email.mailboxIds?.filterValues { it }?.keys ?: emptySet()
            )
        }
    }

    /**
     * Account-wide Email state string (Email/get with no ids). Changes whenever any
     * email in the account is created, updated or destroyed — a cheap poll primitive:
     * compare with the last seen value and skip the full fetch when unchanged.
     */
    suspend fun fetchEmailState(connectedAccount: ConnectedAccount): String? =
        withContext(Dispatchers.IO) {
            val client = newClient(connectedAccount)
            client.use { jmapClient ->
                val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
                val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                    ?: return@withContext null
                val call = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                    .accountId(accountId)
                    .ids(emptyArray())
                    .properties(arrayOf("id"))
                    .build()
                jmapClient.call(call).get()
                    .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
                    .state
            }
        }

    /**
     * Full summaries for [ids]. [withBodies] pulls the HTML/text body values too —
     * needed when opening an email, wasteful for list rows (the detail view refetches
     * a body when it is blank), so list callers pass false.
     */
    suspend fun fetchEmailsById(
        connectedAccount: ConnectedAccount,
        ids: List<String>,
        withBodies: Boolean = true
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext emptyList()
            val listProperties = arrayOf(
                "id", "threadId", "subject", "from", "to", "cc", "bcc",
                "preview", "keywords", "receivedAt", "attachments"
            )
            val bodyProperties = listProperties + arrayOf("htmlBody", "textBody", "bodyValues")
            val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                .accountId(accountId)
                .ids(ids.toTypedArray())
                .properties(if (withBodies) bodyProperties else listProperties)
                .fetchHTMLBodyValues(withBodies)
                .fetchTextBodyValues(withBodies)
                .build()
            val getResponse = jmapClient.call(getCall).get()
                .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
            getResponse.list.map { email ->
                val fromEmail = email.from?.firstOrNull()?.email ?: ""
                val fromName = SenderName.clean(email.from?.firstOrNull()?.name)
                val isSeen = email.keywords?.containsKey("\$seen") == true
                val isStarred = email.keywords?.containsKey("\$flagged") == true
                val isJunk = email.keywords?.containsKey("\$junk") == true
                // Without body values the preview must NOT stand in for the body:
                // a blank fullBody is what makes the detail view fetch the real one.
                val body = if (!withBodies) "" else email.htmlBody?.firstOrNull()?.let { part ->
                    email.bodyValues?.get(part.partId)?.value
                } ?: email.textBody?.firstOrNull()?.let { part ->
                    email.bodyValues?.get(part.partId)?.value
                } ?: email.preview ?: ""
                // With the body at hand, preview it like Flectar does: from the plain-text
                // part (HTML as fallback), minus quoted history. The server preview stays
                // the fallback, and the only source for list fetches without bodies.
                val bodyPreview = if (!withBodies) "" else PreviewText.fromBody(
                    textBody = email.textBody.orEmpty()
                        .filter { it.type.equals("text/plain", ignoreCase = true) }
                        .mapNotNull { email.bodyValues?.get(it.partId)?.value }
                        .joinToString("\n"),
                    htmlBody = email.htmlBody?.firstOrNull()?.let { email.bodyValues?.get(it.partId)?.value }
                )
                val atts = email.attachments?.mapNotNull { part ->
                    val blobId = part.blobId ?: return@mapNotNull null
                    EmailAttachmentInfo(blobId = blobId, name = part.name ?: "attachment",
                        mimeType = part.type ?: "application/octet-stream", size = part.size ?: 0L)
                } ?: emptyList()
                EmailSummary(id = email.id, subject = email.subject ?: "(No Subject)",
                    from = if (fromName.isNotBlank()) fromName else fromEmail,
                    fromEmail = fromEmail,
                    preview = bodyPreview.ifBlank { PreviewText.clean(email.preview) },
                    seen = isSeen, isStarred = isStarred, isJunk = isJunk, fullBody = body,
                    receivedAt = email.receivedAt?.toEpochMilli() ?: 0L,
                    toEmail = email.to.orEmpty().joinToString(", ") { it.email ?: "" },
                    ccEmail = email.cc.orEmpty().joinToString(", ") { it.email ?: "" },
                    bccEmail = email.bcc.orEmpty().joinToString(", ") { it.email ?: "" },
                    attachments = atts,
                    keywords = customKeywords(email.keywords),
                    threadId = email.threadId ?: "")
            }
        }
    }

    /** Ids created, updated or destroyed since a state string (JMAP `Email/changes`). */
    data class EmailChanges(
        val created: Set<String>,
        val updated: Set<String>,
        val destroyed: Set<String>,
        val hasMoreChanges: Boolean
    ) {
        /** Ids whose list summary must be downloaded again. */
        val changedIds: Set<String> get() = created + updated
    }

    /**
     * Ids of one window of the folder — the cheap half of a folder fetch — in exactly the
     * order [fetchEmails] returns them. A null [mailboxId] means the inbox, resolved the
     * same way [fetchEmails] resolves it.
     */
    suspend fun fetchEmailIds(
        connectedAccount: ConnectedAccount,
        mailboxId: String? = null,
        limit: Long = DEFAULT_EMAIL_LIMIT,
        position: Long = 0
    ): List<String> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext emptyList()

            if (!mailboxId.isNullOrBlank()) {
                return@withContext queryEmailIds(jmapClient, accountId, mailboxId, limit, position)
            }
            val inboxIds = queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "inbox"))
            if (inboxIds.isEmpty()) {
                throw IllegalStateException("Unable to resolve inbox mailbox id")
            }
            for (candidate in inboxIds) {
                val ids = queryEmailIds(jmapClient, accountId, candidate, limit, position)
                if (ids.isNotEmpty()) return@withContext ids
            }
            emptyList()
        }
    }

    private fun queryEmailIds(
        jmapClient: JmapClient,
        accountId: String,
        mailboxId: String,
        limit: Long,
        position: Long
    ): List<String> {
        val queryCall = rs.ltt.jmap.common.method.call.email.QueryEmailMethodCall.builder()
            .accountId(accountId)
            .filter(
                rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                    .inMailbox(mailboxId)
                    .build()
            )
            .sort(arrayOf(rs.ltt.jmap.common.entity.Comparator("receivedAt", false)))
            .position(position)
            .limit(limit)
            .build()
        return jmapClient.call(queryCall).get()
            .getMain(rs.ltt.jmap.common.method.response.email.QueryEmailMethodResponse::class.java)
            .ids?.toList()
            .orEmpty()
    }

    /**
     * Change set since [sinceState], capped at [maxChanges]. Null when the server refuses
     * to calculate it (JMAP allows `cannotCalculateChanges`) or the request fails, which
     * tells the caller to fall back to a full folder fetch.
     */
    suspend fun fetchEmailChanges(
        connectedAccount: ConnectedAccount,
        sinceState: String,
        maxChanges: Long
    ): EmailChanges? = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext null
            try {
                val response = jmapClient.call(
                    rs.ltt.jmap.common.method.call.email.ChangesEmailMethodCall.builder()
                        .accountId(accountId)
                        .sinceState(sinceState)
                        .maxChanges(maxChanges)
                        .build()
                ).get().getMain(
                    rs.ltt.jmap.common.method.response.email.ChangesEmailMethodResponse::class.java
                )
                EmailChanges(
                    created = response.created?.toSet().orEmpty(),
                    updated = response.updated?.toSet().orEmpty(),
                    destroyed = response.destroyed?.toSet().orEmpty(),
                    hasMoreChanges = response.isHasMoreChanges
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Email/changes unavailable; caller falls back to a full fetch", e)
                null
            }
        }
    }

    /**
     * Newest emails received after [afterEpochMillis] in every mailbox except Sent,
     * Drafts, Trash and Junk. This is the notification fallback for servers without
     * `urn:ietf:params:jmap:emailpush`: the old inbox-only diff never saw mail that a
     * server-side filter filed straight into Archive or a custom folder.
     *
     * Deliberately not unread-only: the caller updates the seen baseline with these
     * ids and only notifies the ones that are unread and not junk.
     */
    suspend fun fetchEmailsReceivedAfter(
        connectedAccount: ConnectedAccount,
        afterEpochMillis: Long,
        limit: Long = 50
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext emptyList()

            val excluded = (
                queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "trash")) +
                    queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "junk")) +
                    queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "sent")) +
                    queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "drafts"))
                ).distinct().toTypedArray()

            val filter = rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                .notKeyword("\$junk")
                .also { if (excluded.isNotEmpty()) it.inMailboxOtherThan(excluded) }
                .also {
                    if (afterEpochMillis > 0L) {
                        it.after(java.time.Instant.ofEpochMilli(afterEpochMillis))
                    }
                }
                .build()

            val queryCall = rs.ltt.jmap.common.method.call.email.QueryEmailMethodCall.builder()
                .accountId(accountId)
                .filter(filter)
                .sort(arrayOf(rs.ltt.jmap.common.entity.Comparator("receivedAt", false)))
                .limit(limit)
                .build()

            val ids = jmapClient.call(queryCall).get()
                .getMain(rs.ltt.jmap.common.method.response.email.QueryEmailMethodResponse::class.java)
                .ids
            if (ids.isNullOrEmpty()) return@withContext emptyList()

            val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                .accountId(accountId)
                .ids(ids)
                .properties(
                    arrayOf(
                        "id", "threadId", "subject", "from", "to", "preview",
                        "keywords", "receivedAt", "attachments"
                    )
                )
                .build()
            val list = jmapClient.call(getCall).get()
                .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
                .list

            list.map { email ->
                val fromEmail = email.from?.firstOrNull()?.email ?: ""
                val fromName = SenderName.clean(email.from?.firstOrNull()?.name)
                val attachments = email.attachments?.mapNotNull { part ->
                    val blobId = part.blobId ?: return@mapNotNull null
                    EmailAttachmentInfo(
                        blobId = blobId,
                        name = part.name ?: "attachment",
                        mimeType = part.type ?: "application/octet-stream",
                        size = part.size ?: 0L
                    )
                } ?: emptyList()
                EmailSummary(
                    id = email.id,
                    subject = email.subject ?: "(No Subject)",
                    from = if (fromName.isNotBlank()) fromName else fromEmail,
                    fromEmail = fromEmail,
                    preview = PreviewText.clean(email.preview),
                    seen = email.keywords?.containsKey("\$seen") == true,
                    isStarred = email.keywords?.containsKey("\$flagged") == true,
                    isJunk = email.keywords?.containsKey("\$junk") == true,
                    receivedAt = email.receivedAt?.toEpochMilli() ?: 0L,
                    toEmail = email.to?.firstOrNull()?.email ?: "",
                    attachments = attachments,
                    keywords = customKeywords(email.keywords),
                    threadId = email.threadId ?: ""
                )
            }
        }
    }

    /**
     * Resolves the full member set of the given [threadIds] (across all mailboxes, e.g.
     * a reply living in Sent) and returns summaries for members NOT already in [haveIds].
     * Lets the inbox group a received mail with its replies into one chat-style thread.
     */
    suspend fun fetchThreadMembers(
        connectedAccount: ConnectedAccount,
        threadIds: Collection<String>,
        haveIds: Set<String>
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        if (threadIds.isEmpty()) return@withContext emptyList()
        val client = newClient(connectedAccount)
        val missingIds: List<String> = client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@use emptyList()
            val getThread = rs.ltt.jmap.common.method.call.thread.GetThreadMethodCall.builder()
                .accountId(accountId)
                .ids(threadIds.distinct().toTypedArray())
                .build()
            val resp = jmapClient.call(getThread).get()
                .getMain(rs.ltt.jmap.common.method.response.thread.GetThreadMethodResponse::class.java)
            resp.list.orEmpty()
                .flatMap { it.emailIds.orEmpty().toList() }
                .filter { it !in haveIds }
                .distinct()
        }
        // These rows join the list, so skip the bodies; the detail view fetches one on open.
        if (missingIds.isEmpty()) emptyList() else fetchEmailsById(connectedAccount, missingIds, withBodies = false)
    }

    suspend fun fetchStarredEmails(
        connectedAccount: ConnectedAccount,
        limit: Long = DEFAULT_EMAIL_LIMIT,
        position: Long = 0,
        anchorId: String? = null
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext emptyList()

            val excludeIds = (
                queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "trash")) +
                queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "junk"))
            ).distinct().toTypedArray()

            val filter = rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                .hasKeyword("\$flagged")
                .also { if (excludeIds.isNotEmpty()) it.inMailboxOtherThan(excludeIds) }
                .build()

            val queryCall = rs.ltt.jmap.common.method.call.email.QueryEmailMethodCall.builder()
                .accountId(accountId)
                .filter(filter)
                .sort(arrayOf(rs.ltt.jmap.common.entity.Comparator("receivedAt", false)))
                .apply {
                    if (anchorId != null) {
                        anchor(anchorId)
                        anchorOffset(1)
                    } else {
                        position(position)
                    }
                }
                .limit(limit)
                .build()

            val queryResponse = jmapClient.call(queryCall).get().getMain(rs.ltt.jmap.common.method.response.email.QueryEmailMethodResponse::class.java)
            val ids = queryResponse.ids

            if (ids.isNullOrEmpty()) return@withContext emptyList()

            val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                .accountId(accountId)
                .ids(ids)
                .properties(arrayOf("id", "subject", "from", "to", "preview", "keywords", "receivedAt", "attachments"))
                .build()

            val getResponse = jmapClient.call(getCall).get().getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)

            return@withContext getResponse.list.map { email ->
                val fromEmail = email.from?.firstOrNull()?.email ?: ""
                val fromName = SenderName.clean(email.from?.firstOrNull()?.name)
                val isSeen = email.keywords?.containsKey("\$seen") == true
                val isStarred = email.keywords?.containsKey("\$flagged") == true

                val atts = email.attachments?.mapNotNull { part ->
                    val blobId = part.blobId ?: return@mapNotNull null
                    EmailAttachmentInfo(
                        blobId = blobId,
                        name = part.name ?: "attachment",
                        mimeType = part.type ?: "application/octet-stream",
                        size = part.size ?: 0L
                    )
                } ?: emptyList()

                EmailSummary(
                    id = email.id,
                    subject = email.subject ?: "(No Subject)",
                    from = if (fromName.isNotBlank()) fromName else fromEmail,
                    fromEmail = fromEmail,
                    preview = PreviewText.clean(email.preview),
                    seen = isSeen,
                    isStarred = isStarred,
                    receivedAt = email.receivedAt?.toEpochMilli() ?: 0L,
                    attachments = atts,
                    keywords = customKeywords(email.keywords)
                )
            }
        }
    }

    private fun fetchEmailsForMailbox(
        jmapClient: JmapClient,
        accountId: String,
        mailboxId: String?,
        limit: Long = DEFAULT_EMAIL_LIMIT,
        position: Long = 0,
        anchorId: String? = null
    ): List<EmailSummary> {
        val filter = if (!mailboxId.isNullOrBlank()) {
            rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder().inMailbox(mailboxId).build()
        } else null

        val queryCall = rs.ltt.jmap.common.method.call.email.QueryEmailMethodCall.builder()
            .accountId(accountId)
            .filter(filter)
            .sort(arrayOf(rs.ltt.jmap.common.entity.Comparator("receivedAt", false)))
            .apply {
                // An anchor survives new mail arriving above the window; position does not.
                if (anchorId != null) {
                    anchor(anchorId)
                    anchorOffset(1)
                } else {
                    position(position)
                }
            }
            .limit(limit)
            .build()

        val queryResponse = jmapClient.call(queryCall).get().getMain(rs.ltt.jmap.common.method.response.email.QueryEmailMethodResponse::class.java)
        val ids = queryResponse.ids

        if (ids.isNullOrEmpty()) return emptyList()

        return readEmailSummaries(
            jmapClient,
            accountId,
            ids,
            arrayOf("id", "threadId", "subject", "from", "to", "preview", "keywords", "receivedAt", "attachments")
        )
    }

    /** Non-system keywords ("$seen", "$flagged", ... excluded) = user labels. */
    private fun customKeywords(keywords: Map<String, Boolean>?): Set<String> =
        keywords?.keys?.filter { !it.startsWith("$") }?.toSet() ?: emptySet()

    data class MailboxInfo(
        val id: String,
        val name: String,
        val role: String?,
        val parentId: String? = null,
        val totalEmails: Long = 0,
        val unreadEmails: Long = 0
    )

    data class Attachment(
        val name: String,
        val mimeType: String,
        val size: Long,
        val data: ByteArray,
        // Set when this attachment already lives on the server (e.g. carried over from
        // an existing draft): reuse the blob instead of re-uploading [data].
        val existingBlobId: String? = null,
        // Staged copy on disk. When present it is streamed to the server instead of
        // [data], so a large video never has to be held in memory.
        val file: File? = null
    )

    data class SendOutcome(
        val success: Boolean,
        val error: String? = null,
        val failureKind: SendFailureKind =
            if (success) SendFailureKind.NONE else SendFailureKind.PERMANENT
    )

    suspend fun fetchMailboxes(connectedAccount: ConnectedAccount): List<MailboxInfo> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: throw IllegalStateException("No mail account found on the server")

            val call = rs.ltt.jmap.common.method.call.mailbox.GetMailboxMethodCall.builder()
                .accountId(accountId)
                .build()

            // Failures propagate: an empty list must mean "no mailboxes", never "the call
            // failed". Callers that cache this list keep their previous copy on an error
            // instead of blanking the drawer.
            val response = jmapClient.call(call).get().getMain(rs.ltt.jmap.common.method.response.mailbox.GetMailboxMethodResponse::class.java)
            response.list?.map {
                MailboxInfo(
                    it.id, it.name, it.role?.name, it.parentId,
                    it.totalEmails ?: 0, it.unreadEmails ?: 0
                )
            } ?: emptyList()
        }
    }

    private fun queryMailboxIds(
        jmapClient: JmapClient,
        accountId: String,
        filter: JSONObject?
    ): List<String> {
        val builder = rs.ltt.jmap.common.method.call.mailbox.QueryMailboxMethodCall.builder().accountId(accountId)

        if (filter != null && filter.has("role")) {
            val roleStr = filter.optString("role", "")
            if (roleStr.isNotBlank()) {
                val role = try {
                    rs.ltt.jmap.common.entity.Role.valueOf(roleStr.uppercase())
                } catch (e: IllegalArgumentException) {
                    null
                }
                if (role != null) {
                    builder.filter(rs.ltt.jmap.common.entity.filter.MailboxFilterCondition.builder().role(role).build())
                }
            }
        }

        val response = jmapClient.call(builder.build()).get().getMain(rs.ltt.jmap.common.method.response.mailbox.QueryMailboxMethodResponse::class.java)
        return response.ids?.toList() ?: emptyList()
    }

    suspend fun setSeen(
        connectedAccount: ConnectedAccount,
        emailId: String,
        seen: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val patch: Map<String, Any> = if (seen) {
                mapOf("keywords/\$seen" to true)
            } else {
                val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                    .accountId(accountId)
                    .ids(arrayOf(emailId))
                    .properties(arrayOf("id", "keywords"))
                    .build()
                val getResponse = jmapClient.call(getCall).get()
                    .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
                val current = getResponse.list.firstOrNull()?.keywords ?: emptyMap()
                val newKeywords = current.filterKeys { it != "\$seen" }
                mapOf("keywords" to newKeywords)
            }

            @Suppress("UNCHECKED_CAST")
            val update = mapOf(emailId to patch) as Map<String, Map<String, Any>>
            val setCall = rs.ltt.jmap.common.method.call.email.SetEmailMethodCall.builder()
                .accountId(accountId)
                .update(update)
                .build()

            try {
                jmapClient.call(setCall).get()
                true
            } catch (e: Exception) {
                Log.e(TAG, "setSeen failed", e)
                false
            }
        }
    }

    suspend fun setFavorite(
        connectedAccount: ConnectedAccount,
        emailId: String,
        favorite: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val patch: Map<String, Any> = if (favorite) {
                mapOf("keywords/\$flagged" to true)
            } else {
                val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                    .accountId(accountId)
                    .ids(arrayOf(emailId))
                    .properties(arrayOf("id", "keywords"))
                    .build()
                val getResponse = jmapClient.call(getCall).get()
                    .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
                val current = getResponse.list.firstOrNull()?.keywords ?: emptyMap()
                val newKeywords = current.filterKeys { it != "\$flagged" }
                mapOf("keywords" to newKeywords)
            }

            @Suppress("UNCHECKED_CAST")
            val update = mapOf(emailId to patch) as Map<String, Map<String, Any>>

            val setCall = rs.ltt.jmap.common.method.call.email.SetEmailMethodCall.builder()
                .accountId(accountId)
                .update(update)
                .build()

            try {
                jmapClient.call(setCall).get()
                true
            } catch (e: Exception) {
                Log.e(TAG, "setFavorite failed", e)
                false
            }
        }
    }

    /** Adds or removes an arbitrary (label) keyword on an email. */
    suspend fun setKeyword(
        connectedAccount: ConnectedAccount,
        emailId: String,
        keyword: String,
        value: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val patch: Map<String, Any> = if (value) {
                mapOf("keywords/$keyword" to true)
            } else {
                val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                    .accountId(accountId)
                    .ids(arrayOf(emailId))
                    .properties(arrayOf("id", "keywords"))
                    .build()
                val getResponse = jmapClient.call(getCall).get()
                    .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
                val current = getResponse.list.firstOrNull()?.keywords ?: emptyMap()
                val newKeywords = current.filterKeys { it != keyword }
                mapOf("keywords" to newKeywords)
            }

            @Suppress("UNCHECKED_CAST")
            val update = mapOf(emailId to patch) as Map<String, Map<String, Any>>

            val setCall = rs.ltt.jmap.common.method.call.email.SetEmailMethodCall.builder()
                .accountId(accountId)
                .update(update)
                .build()

            try {
                jmapClient.call(setCall).get()
                true
            } catch (e: Exception) {
                Log.e(TAG, "setKeyword failed", e)
                false
            }
        }
    }

    /** Emails carrying a given (label) keyword, excluding trash and junk. */
    suspend fun fetchEmailsByKeyword(
        connectedAccount: ConnectedAccount,
        keyword: String,
        limit: Long = DEFAULT_EMAIL_LIMIT,
        position: Long = 0,
        anchorId: String? = null
    ): List<EmailSummary> = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext emptyList()

            val excludeIds = (
                queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "trash")) +
                queryMailboxIds(jmapClient, accountId, JSONObject().put("role", "junk"))
            ).distinct().toTypedArray()

            val filter = rs.ltt.jmap.common.entity.filter.EmailFilterCondition.builder()
                .hasKeyword(keyword)
                .also { if (excludeIds.isNotEmpty()) it.inMailboxOtherThan(excludeIds) }
                .build()

            val queryCall = rs.ltt.jmap.common.method.call.email.QueryEmailMethodCall.builder()
                .accountId(accountId)
                .filter(filter)
                .sort(arrayOf(rs.ltt.jmap.common.entity.Comparator("receivedAt", false)))
                .apply {
                    if (anchorId != null) {
                        anchor(anchorId)
                        anchorOffset(1)
                    } else {
                        position(position)
                    }
                }
                .limit(limit)
                .build()

            val queryResponse = jmapClient.call(queryCall).get().getMain(rs.ltt.jmap.common.method.response.email.QueryEmailMethodResponse::class.java)
            val ids = queryResponse.ids
            if (ids.isNullOrEmpty()) return@withContext emptyList()

            val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                .accountId(accountId)
                .ids(ids)
                .properties(arrayOf("id", "subject", "from", "to", "preview", "keywords", "receivedAt", "attachments"))
                .build()

            val getResponse = jmapClient.call(getCall).get().getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)

            return@withContext getResponse.list.map { email ->
                val fromEmail = email.from?.firstOrNull()?.email ?: ""
                val fromName = SenderName.clean(email.from?.firstOrNull()?.name)
                val atts = email.attachments?.mapNotNull { part ->
                    val blobId = part.blobId ?: return@mapNotNull null
                    EmailAttachmentInfo(
                        blobId = blobId,
                        name = part.name ?: "attachment",
                        mimeType = part.type ?: "application/octet-stream",
                        size = part.size ?: 0L
                    )
                } ?: emptyList()
                EmailSummary(
                    id = email.id,
                    subject = email.subject ?: "(No Subject)",
                    from = if (fromName.isNotBlank()) fromName else fromEmail,
                    fromEmail = fromEmail,
                    preview = PreviewText.clean(email.preview),
                    seen = email.keywords?.containsKey("\$seen") == true,
                    isStarred = email.keywords?.containsKey("\$flagged") == true,
                    receivedAt = email.receivedAt?.toEpochMilli() ?: 0L,
                    toEmail = email.to?.firstOrNull()?.email ?: "",
                    attachments = atts,
                    keywords = customKeywords(email.keywords)
                )
            }
        }
    }

    suspend fun setMailbox(
        connectedAccount: ConnectedAccount,
        emailId: String,
        mailboxId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val mailboxIds = mapOf(mailboxId to true)
            val patch = mapOf("mailboxIds" to mailboxIds)
            val update = mapOf(emailId to patch)

            val setCall = rs.ltt.jmap.common.method.call.email.SetEmailMethodCall.builder()
                .accountId(accountId)
                .update(update as Map<String, Map<String, Any>>)
                .build()

            try {
                jmapClient.call(setCall).get()
                true
            } catch (e: Exception) {
                Log.e(TAG, "setMailbox failed", e)
                false
            }
        }
    }

    /**
     * Creates a mailbox with the given name and (optional) role, returning its server id.
     * Used to provision a folder a server doesn't create by default (e.g. Stalwart ships
     * without an Archive folder, but recognises the "archive" special-use role).
     */
    suspend fun createMailbox(
        connectedAccount: ConnectedAccount,
        name: String,
        role: String?
    ): String? = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext null

            val roleEnum = role?.let {
                try { rs.ltt.jmap.common.entity.Role.valueOf(it.uppercase()) }
                catch (_: IllegalArgumentException) { null }
            }
            val mailboxBuilder = rs.ltt.jmap.common.entity.Mailbox.builder().name(name)
            if (roleEnum != null) mailboxBuilder.role(roleEnum)

            val setCall = rs.ltt.jmap.common.method.call.mailbox.SetMailboxMethodCall.builder()
                .accountId(accountId)
                .create(mapOf("c1" to mailboxBuilder.build()))
                .build()

            try {
                val response = jmapClient.call(setCall).get()
                    .getMain(rs.ltt.jmap.common.method.response.mailbox.SetMailboxMethodResponse::class.java)
                val createdId = response.created?.get("c1")?.id
                if (createdId == null) {
                    val err = response.notCreated?.get("c1")
                    Log.e(TAG, "createMailbox '$name' not created: type=${err?.type} desc=${err?.description}")
                }
                createdId
            } catch (e: Exception) {
                Log.e(TAG, "createMailbox '$name' failed", e)
                null
            }
        }
    }

    /** Destroys a mailbox (folder) on the server. */
    suspend fun deleteMailbox(
        connectedAccount: ConnectedAccount,
        mailboxId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val setCall = rs.ltt.jmap.common.method.call.mailbox.SetMailboxMethodCall.builder()
                .accountId(accountId)
                .destroy(arrayOf(mailboxId))
                // Without this the server refuses to destroy a mailbox that still holds emails.
                .onDestroyRemoveEmails(true)
                .build()

            try {
                val response = jmapClient.call(setCall).get()
                    .getMain(rs.ltt.jmap.common.method.response.mailbox.SetMailboxMethodResponse::class.java)
                val notDestroyed = response.notDestroyed?.get(mailboxId)
                if (notDestroyed != null) {
                    Log.e(TAG, "deleteMailbox '$mailboxId' not destroyed: type=${notDestroyed.type} desc=${notDestroyed.description}")
                    false
                } else {
                    true
                }
            } catch (e: Exception) {
                Log.e(TAG, "deleteMailbox '$mailboxId' failed", e)
                false
            }
        }
    }

    /**
     * Sets or clears the IMAP-standard $Junk/$NotJunk keywords JMAP servers (Stalwart,
     * Fastmail, ...) use to train their spam filter. This is the actual "report spam" /
     * "report not spam" protocol signal — moving the email to/from the Junk mailbox alone
     * only relocates it, it doesn't teach the filter anything.
     */
    suspend fun setJunkKeyword(
        connectedAccount: ConnectedAccount,
        emailId: String,
        isJunk: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val getCall = rs.ltt.jmap.common.method.call.email.GetEmailMethodCall.builder()
                .accountId(accountId)
                .ids(arrayOf(emailId))
                .properties(arrayOf("id", "keywords"))
                .build()
            val getResponse = jmapClient.call(getCall).get()
                .getMain(rs.ltt.jmap.common.method.response.email.GetEmailMethodResponse::class.java)
            val current = getResponse.list.firstOrNull()?.keywords ?: emptyMap()
            val newKeywords = current
                .filterKeys { it != "\$Junk" && it != "\$NotJunk" }
                .plus(if (isJunk) mapOf("\$Junk" to true) else mapOf("\$NotJunk" to true))

            val update = mapOf(emailId to mapOf<String, Any>("keywords" to newKeywords))
            val setCall = rs.ltt.jmap.common.method.call.email.SetEmailMethodCall.builder()
                .accountId(accountId)
                .update(update)
                .build()

            try {
                jmapClient.call(setCall).get()
                true
            } catch (e: Exception) {
                Log.e(TAG, "setJunkKeyword failed", e)
                false
            }
        }
    }

    /** Renames a mailbox (folder) on the server. */
    suspend fun renameMailbox(
        connectedAccount: ConnectedAccount,
        mailboxId: String,
        name: String
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext false

            val setCall = rs.ltt.jmap.common.method.call.mailbox.SetMailboxMethodCall.builder()
                .accountId(accountId)
                .update(mapOf(mailboxId to mapOf<String, Any>("name" to name)))
                .build()

            try {
                val response = jmapClient.call(setCall).get()
                    .getMain(rs.ltt.jmap.common.method.response.mailbox.SetMailboxMethodResponse::class.java)
                val notUpdated = response.notUpdated?.get(mailboxId)
                if (notUpdated != null) {
                    Log.e(TAG, "renameMailbox '$mailboxId' not updated: type=${notUpdated.type} desc=${notUpdated.description}")
                    false
                } else {
                    true
                }
            } catch (e: Exception) {
                Log.e(TAG, "renameMailbox '$mailboxId' failed", e)
                false
            }
        }
    }

    suspend fun resolveMailboxIdByRole(
        connectedAccount: ConnectedAccount,
        role: String
    ): String? = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
            val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                ?: return@withContext null
            queryMailboxIds(
                jmapClient = jmapClient,
                accountId = accountId,
                filter = JSONObject().put("role", role.lowercase())
            ).firstOrNull()
        }
    }

    private suspend fun uploadBlob(
        connectedAccount: ConnectedAccount,
        attachment: Attachment,
        uploadUrlTemplate: String,
        http: OkHttpClient
    ): String? {
        return try {
            val uploadUrl = uploadUrlTemplate.replace("{accountId}", connectedAccount.accountId)
            if (!isTrustedServerUrl(uploadUrl, connectedAccount.sessionUrl)) {
                Log.w(TAG, "uploadBlob: refusing upload URL outside session origin")
                return null
            }
            val mediaType = attachment.mimeType.toMediaTypeOrNull()
                ?: "application/octet-stream".toMediaType()
            // Stream staged files straight from disk: a phone video can be far larger
            // than the heap, and buffering it here used to fail silently.
            val body = attachment.file?.asRequestBody(mediaType)
                ?: attachment.data.toRequestBody(mediaType)
            val request = Request.Builder()
                .url(uploadUrl)
                .header("Authorization", connectedAccount.authorizationHeader(context))
                .post(body)
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "uploadBlob '${attachment.name}' failed: HTTP ${response.code}")
                    return null
                }
                val json = org.json.JSONObject(response.body?.string() ?: return null)
                json.optString("blobId").ifBlank { null }
            }
        } catch (e: Exception) {
            Log.e(TAG, "uploadBlob failed for ${attachment.name}", e)
            null
        }
    }

    suspend fun sendEmail(
        connectedAccount: ConnectedAccount,
        toEmailAddress: String,
        subjectText: String,
        bodyText: String,
        bodyContentType: String = "text/plain",
        attachments: List<Attachment> = emptyList(),
        ccEmailAddress: String = "",
        bccEmailAddress: String = "",
        plainTextAlternative: String? = null
    ): SendOutcome = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            // Tracked so a failure during the submission is not mistaken for a safe retry:
            // the server may have accepted the message before the connection broke.
            var phase = SendPhase.BEFORE_SUBMIT
            try {
                val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
                val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                    ?: return@withContext SendOutcome(false, "No mail account found on the server")

                // 1. Get Identity
                val identityCall = GetIdentityMethodCall.builder().accountId(accountId).build()
                val identityResponse = jmapClient.call(identityCall).get().getMain(GetIdentityMethodResponse::class.java)
                val identity = identityResponse.list.firstOrNull()
                    ?: return@withContext SendOutcome(false, "No sender identity available")
                val identityId = identity.id

                // 2. Resolve Sent or Drafts mailbox
                val sentMailboxId = resolveMailboxIdByRole(connectedAccount, "sent")
                val mailboxIds = if (sentMailboxId != null) mapOf(sentMailboxId to true) else emptyMap()

                // 3. Upload attachment blobs. Never continue without one: a message that
                // says "sent" but silently drops its video is worse than a clear failure.
                val uploadUrlTemplate = session.getUploadUrl(accountId)?.toString() ?: ""
                val uploads = attachments.filter { it.existingBlobId == null }
                if (uploads.isNotEmpty()) {
                    if (uploadUrlTemplate.isBlank()) {
                        return@withContext SendOutcome(false, "The server did not provide an upload URL")
                    }
                    val maxUpload = session.getCapability(CoreCapability::class.java)
                        ?.getMaxSizeUpload()?.takeIf { it > 0 }
                    val maxAttachments = session.getAccountCapability(accountId, MailAccountCapability::class.java)
                        ?.getMaxSizeAttachmentsPerEmail()?.takeIf { it > 0 }
                    val totalBytes = uploads.sumOf { attachmentBytes(it) }
                    maxAttachments?.let { limit ->
                        if (totalBytes > limit) {
                            return@withContext SendOutcome(
                                false,
                                "Attachments are too large (${formatBytes(totalBytes)}, server limit ${formatBytes(limit)})"
                            )
                        }
                    }
                    maxUpload?.let { limit ->
                        uploads.firstOrNull { attachmentBytes(it) > limit }?.let { tooBig ->
                            return@withContext SendOutcome(
                                false,
                                "${tooBig.name} is too large (${formatBytes(attachmentBytes(tooBig))}, server limit ${formatBytes(limit)})"
                            )
                        }
                    }
                }
                val uploadHttp = sharedHttp.newBuilder()
                    .callTimeout(10, TimeUnit.MINUTES)
                    .writeTimeout(10, TimeUnit.MINUTES)
                    .readTimeout(2, TimeUnit.MINUTES)
                    .build()
                val attachmentParts = attachments.mapNotNull { att ->
                    val blobId = att.existingBlobId ?: uploadBlob(
                        connectedAccount, att, uploadUrlTemplate, uploadHttp
                    )
                    if (blobId == null) {
                        Log.e(TAG, "sendEmail: could not upload '${att.name}'")
                        return@withContext SendOutcome(
                            false,
                            "Could not upload ${att.name}",
                            SendFailureKind.RETRYABLE
                        )
                    }
                    EmailBodyPart.builder()
                        .blobId(blobId)
                        .type(att.mimeType)
                        .name(att.name)
                        .build()
                }

                // 4. Create Email object
                val toAddresses = toEmailAddress.split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { EmailAddress.builder().email(it).build() }
                if (toAddresses.isEmpty()) return@withContext SendOutcome(false, "No recipient")
                val ccAddresses = ccEmailAddress.split(",")
                    .map { it.trim() }.filter { it.isNotBlank() }
                    .map { EmailAddress.builder().email(it).build() }
                val bccAddresses = bccEmailAddress.split(",")
                    .map { it.trim() }.filter { it.isNotBlank() }
                    .map { EmailAddress.builder().email(it).build() }
                val fromAddress = EmailAddress.builder().email(identity.email).name(identity.name).build()

                val isHtml = bodyContentType.equals("text/html", ignoreCase = true)
                val plainAlternative = plainTextAlternative?.takeIf { isHtml && it.isNotBlank() }
                val bodyPartId = "body1"
                val bodyPart = EmailBodyPart.builder()
                    .partId(bodyPartId)
                    .type(bodyContentType)
                    .build()
                val bodyValues = mutableMapOf(
                    bodyPartId to rs.ltt.jmap.common.entity.EmailBodyValue.builder().value(bodyText).build()
                )

                val emailBuilder = Email.builder()
                    .from(fromAddress)
                    .subject(subjectText)
                    .also { b -> toAddresses.forEach { b.to(it) } }
                    .also { b -> ccAddresses.forEach { b.cc(it) } }
                    .also { b -> bccAddresses.forEach { b.bcc(it) } }
                    .mailboxIds(mailboxIds)
                if (isHtml) {
                    emailBuilder.htmlBody(bodyPart)
                    // Alternate plain-text view: JMAP clients that cannot render HTML
                    // still get a readable body instead of an empty message.
                    if (plainAlternative != null) {
                        val plainPartId = "body2"
                        bodyValues[plainPartId] =
                            rs.ltt.jmap.common.entity.EmailBodyValue.builder().value(plainAlternative).build()
                        emailBuilder.textBody(
                            EmailBodyPart.builder().partId(plainPartId).type("text/plain").build()
                        )
                    }
                } else {
                    emailBuilder.textBody(bodyPart)
                }
                emailBuilder.bodyValues(bodyValues)
                val email = emailBuilder
                    .also { b -> if (attachmentParts.isNotEmpty()) b.attachments(attachmentParts) }
                    .build()

                // 5. Create the Email and submit it
                val creationId = "draft1"
                val setEmailCall = SetEmailMethodCall.builder()
                    .accountId(accountId)
                    .create(mapOf(creationId to email))
                    .build()

                val emailResponse = jmapClient.call(setEmailCall).get().getMain(SetEmailMethodResponse::class.java)
                val createdEmailId = emailResponse.created?.get(creationId)?.id

                if (createdEmailId == null) {
                    val setError = emailResponse.notCreated?.get(creationId)
                    Log.e(TAG, "Failed to create email draft: type=${setError?.type} desc=${setError?.description} mailboxIds=$mailboxIds")
                    return@withContext SendOutcome(
                        false,
                        setError?.description?.takeIf { it.isNotBlank() }
                            ?: "The server rejected the message${setError?.type?.let { " ($it)" } ?: ""}"
                    )
                }

                val submission = EmailSubmission.builder()
                    .emailId(createdEmailId)
                    .identityId(identityId)
                    .build()

                val submitCall = SetEmailSubmissionMethodCall.builder()
                    .accountId(accountId)
                    .create(mapOf("sub1" to submission))
                    .build()

                // Past this line the server may already have accepted the message: a
                // failure from here on is ambiguous, never a safe automatic retry.
                phase = SendPhase.SUBMITTING
                val submitResponse = jmapClient.call(submitCall).get()
                    .getMain(SetEmailSubmissionMethodResponse::class.java)
                if (submitResponse.created?.get("sub1") == null) {
                    val setError = submitResponse.notCreated?.get("sub1")
                    Log.e(TAG, "Failed to submit email: type=${setError?.type} desc=${setError?.description}")
                    return@withContext SendOutcome(
                        false,
                        setError?.description?.takeIf { it.isNotBlank() }
                            ?: "The server rejected the submission${setError?.type?.let { " ($it)" } ?: ""}"
                    )
                }
                SendOutcome(true)
            } catch (e: Exception) {
                Log.e(TAG, "sendEmail failed", e)
                SendOutcome(
                    false,
                    e.message?.takeIf { it.isNotBlank() } ?: "Network error",
                    classifySendFailure(phase, AuthError.statusOf(e))
                )
            }
        }
    }

    private fun attachmentBytes(attachment: Attachment): Long =
        attachment.file?.length()?.takeIf { it > 0 } ?: attachment.data.size.toLong()

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    suspend fun saveDraft(
        connectedAccount: ConnectedAccount,
        toEmailAddress: String,
        subjectText: String,
        bodyText: String,
        bodyContentType: String = "text/html",
        attachments: List<Attachment> = emptyList(),
        ccEmailAddress: String = "",
        bccEmailAddress: String = "",
        plainTextAlternative: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            try {
                val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
                val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                    ?: return@withContext null

                val identityCall = GetIdentityMethodCall.builder().accountId(accountId).build()
                val identityResponse = jmapClient.call(identityCall).get().getMain(GetIdentityMethodResponse::class.java)
                val identity = identityResponse.list.firstOrNull() ?: return@withContext null

                val draftsMailboxId = resolveMailboxIdByRole(connectedAccount, "drafts")
                    ?: return@withContext null
                val mailboxIds = mapOf(draftsMailboxId to true)

                val uploadUrlTemplate = session.getUploadUrl(accountId)?.toString() ?: ""
                val uploadHttp = sharedHttp.newBuilder()
                    .callTimeout(10, TimeUnit.MINUTES)
                    .writeTimeout(10, TimeUnit.MINUTES)
                    .readTimeout(2, TimeUnit.MINUTES)
                    .build()
                val attachmentParts = if (attachments.isNotEmpty()) {
                    attachments.mapNotNull { att ->
                        val blobId = att.existingBlobId ?: run {
                            if (uploadUrlTemplate.isBlank()) return@run null
                            uploadBlob(connectedAccount, att, uploadUrlTemplate, uploadHttp)
                        }
                        if (blobId == null) {
                            Log.e(TAG, "saveDraft: could not upload '${att.name}'")
                            return@withContext null
                        }
                        EmailBodyPart.builder()
                            .blobId(blobId)
                            .type(att.mimeType)
                            .name(att.name)
                            .build()
                    }
                } else emptyList()

                val fromAddress = EmailAddress.builder().email(identity.email).name(identity.name).build()
                val isHtml = bodyContentType.equals("text/html", ignoreCase = true)
                val plainAlternative = plainTextAlternative?.takeIf { isHtml && it.isNotBlank() }
                val bodyPartId = "body1"
                val bodyPart = EmailBodyPart.builder()
                    .partId(bodyPartId)
                    .type(bodyContentType)
                    .build()
                val bodyValues = mutableMapOf(
                    bodyPartId to rs.ltt.jmap.common.entity.EmailBodyValue.builder().value(bodyText).build()
                )

                val emailBuilder = Email.builder()
                    .from(fromAddress)
                    .subject(subjectText)
                    .mailboxIds(mailboxIds)
                    .keyword("\$draft", true)
                    .keyword("\$seen", true)
                    .receivedAt(java.time.Instant.now())
                toEmailAddress.split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { emailBuilder.to(EmailAddress.builder().email(it).build()) }
                ccEmailAddress.split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { emailBuilder.cc(EmailAddress.builder().email(it).build()) }
                bccEmailAddress.split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { emailBuilder.bcc(EmailAddress.builder().email(it).build()) }
                if (isHtml) {
                    emailBuilder.htmlBody(bodyPart)
                    if (plainAlternative != null) {
                        val plainPartId = "body2"
                        bodyValues[plainPartId] =
                            rs.ltt.jmap.common.entity.EmailBodyValue.builder().value(plainAlternative).build()
                        emailBuilder.textBody(
                            EmailBodyPart.builder().partId(plainPartId).type("text/plain").build()
                        )
                    }
                } else {
                    emailBuilder.textBody(bodyPart)
                }
                emailBuilder.bodyValues(bodyValues)
                if (attachmentParts.isNotEmpty()) emailBuilder.attachments(attachmentParts)
                val email = emailBuilder.build()

                val creationId = "draft1"
                val setEmailCall = SetEmailMethodCall.builder()
                    .accountId(accountId)
                    .create(mapOf(creationId to email))
                    .build()

                val emailResponse = jmapClient.call(setEmailCall).get().getMain(SetEmailMethodResponse::class.java)
                val createdEmailId = emailResponse.created?.get(creationId)?.id
                if (createdEmailId == null) {
                    val setError = emailResponse.notCreated?.get(creationId)
                    Log.e(TAG, "Failed to save draft: type=${setError?.type} desc=${setError?.description}")
                    return@withContext null
                }
                createdEmailId
            } catch (e: Exception) {
                Log.e(TAG, "saveDraft failed", e)
                null
            }
        }
    }

    /** Permanently destroys an email (used to replace an edited draft). */
    suspend fun destroyEmail(
        connectedAccount: ConnectedAccount,
        emailId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val client = newClient(connectedAccount)
        client.use { jmapClient ->
            try {
                val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
                val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                    ?: return@withContext false
                val call = SetEmailMethodCall.builder()
                    .accountId(accountId)
                    .destroy(arrayOf(emailId))
                    .build()
                jmapClient.call(call).get()
                true
            } catch (e: Exception) {
                Log.e(TAG, "destroyEmail failed", e)
                false
            }
        }
    }

    /**
     * Lists the PushSubscriptions of the current credentials (RFC 8620 section 7.2.1).
     *
     * Goes through a raw JMAP request because jmap-client 0.9.0's typed
     * GetPushSubscriptionMethodResponse exposes no accessors for its list.
     */
    suspend fun listPushSubscriptions(
        connectedAccount: ConnectedAccount
    ): List<PushSubscriptionInfo> = withContext(Dispatchers.IO) {
        try {
            val apiUrl = newClient(connectedAccount).use { client ->
                client.getSession().get(12, TimeUnit.SECONDS).apiUrl.toString()
            }
            if (!isTrustedServerUrl(apiUrl, connectedAccount.sessionUrl)) {
                Log.w(TAG, "listPushSubscriptions: refusing API URL outside session origin")
                return@withContext emptyList()
            }
            val payload = JSONObject()
                .put("using", JSONArray().put("urn:ietf:params:jmap:core"))
                .put(
                    "methodCalls",
                    JSONArray().put(
                        JSONArray()
                            .put("PushSubscription/get")
                            .put(
                                JSONObject()
                                    .put("ids", JSONObject.NULL)
                                    .put(
                                        "properties",
                                        JSONArray()
                                            .put("id")
                                            .put("deviceClientId")
                                            .put("expires")
                                    )
                            )
                            .put("0")
                    )
                )
            val request = Request.Builder()
                .url(apiUrl)
                .header("Authorization", connectedAccount.authorizationHeader(context))
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            AppHttp.noRedirects.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "listPushSubscriptions: HTTP ${response.code}")
                    return@use emptyList()
                }
                val body = JSONObject(response.body?.string() ?: "{}")
                val list = body.optJSONArray("methodResponses")
                    ?.optJSONArray(0)
                    ?.optJSONObject(1)
                    ?.optJSONArray("list")
                    ?: JSONArray()
                buildList {
                    for (i in 0 until list.length()) {
                        val item = list.optJSONObject(i) ?: continue
                        val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val expires = item.optString("expires")
                            .takeIf { it.isNotBlank() }
                            ?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
                        add(
                            PushSubscriptionInfo(
                                id = id,
                                deviceClientId = item.optString("deviceClientId").takeIf { it.isNotBlank() },
                                expires = expires
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "listPushSubscriptions failed: ${e.message}")
            emptyList()
        }
    }

    /**
     * True when the session (and this account) advertises draft-ietf-jmap-emailpush.
     *
     * jmap-common 0.9.0 has no typed capability for it and drops unknown URIs from the
     * modelled session, so the session resource is read as raw JSON. The account-level
     * capability matters: a server may support it globally but not for this account.
     */
    suspend fun supportsEmailPush(connectedAccount: ConnectedAccount): Boolean =
        withContext(Dispatchers.IO) {
            val cacheKey = connectedAccount.sessionUrl + "|" + connectedAccount.accountId
            emailPushCapabilityCache[cacheKey]?.let { return@withContext it }
            val supported = try {
                val session = authenticatedSessionJson(connectedAccount) ?: return@withContext false
                val server = session.optJSONObject("capabilities")
                    ?.has(PUSH_CAPABILITY_EMAILPUSH) == true
                val account = session.optJSONObject("accounts")
                    ?.optJSONObject(connectedAccount.accountId)
                    ?.optJSONObject("accountCapabilities")
                    ?.has(PUSH_CAPABILITY_EMAILPUSH) == true
                server && account
            } catch (e: Exception) {
                Log.w(TAG, "supportsEmailPush failed: ${e.message}")
                false
            }
            emailPushCapabilityCache[cacheKey] = supported
            Log.d(TAG, "emailpush capability for ${connectedAccount.accountId}: $supported")
            supported
        }

    /**
     * The session resource as raw JSON, necessary because jmap-common 0.9.0 drops the
     * unknown `urn:ietf:params:jmap:emailpush` capability when modelling it.
     *
     * The stored session URL can redirect (Stalwart redirects `/` to `/.well-known/jmap`).
     * The redirect is resolved *without* credentials so nothing can leak to another host,
     * then the final URL is fetched with the account's auth header and redirects disabled.
     */
    private suspend fun authenticatedSessionJson(connectedAccount: ConnectedAccount): JSONObject? {
        val resolvedUrl = try {
            val probe = Request.Builder().url(connectedAccount.sessionUrl).get().build()
            AppHttp.client.newCall(probe).execute().use { it.request.url.toString() }
        } catch (e: Exception) {
            Log.w(TAG, "session resolve failed: ${e.message}")
            return null
        }
        if (!isTrustedServerUrl(resolvedUrl, connectedAccount.sessionUrl)) {
            Log.w(TAG, "session redirect left the server origin")
            return null
        }
        val request = Request.Builder()
            .url(resolvedUrl)
            .header(
                "Authorization",
                connectedAccount.authorizationHeader(context)
            )
            .get()
            .build()
        return AppHttp.noRedirects.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "supportsEmailPush: session HTTP ${response.code}")
                null
            } else {
                JSONObject(response.body?.string() ?: "{}")
            }
        }
    }

    /**
     * Creates the server-side PushSubscription that makes new mail arrive without polling.
     * Returns the server-assigned id, or null on failure.
     *
     * The subscription is not usable until the server's PushVerification post is answered
     * with [verifyPushSubscription] (RFC 8620 section 7.2.2); until then JMAP servers are
     * not allowed to send anything else to the endpoint.
     *
     * [types] is limited to EmailDelivery: without it the server subscribes to every data
     * type and wakes the app for sent mail, flag changes and mailbox edits too.
     * [emailPush], when the server supports it, additionally makes the push carry the
     * delivered email ids. [expires] is the maximum we want - Stalwart clamps it to 7
     * days, so it is refreshed on every launch (see PushSubscriptionManager).
     *
     * Uses a raw JMAP request because jmap-common 0.9.0's PushSubscription entity has no
     * `emailPush` property and would silently drop it on the way out.
     */
    suspend fun registerPushSubscription(
        context: android.content.Context,
        connectedAccount: ConnectedAccount,
        pushEndpointUrl: String,
        deviceClientId: String,
        types: List<String> = listOf(PUSH_TYPE_EMAIL_DELIVERY),
        lifetimeDays: Long = PUSH_SUBSCRIPTION_LIFETIME_DAYS,
        emailPush: EmailPushConfig? = null
    ): String? = withContext(Dispatchers.IO) {
        try {
            val keys = WebPushKeys.getOrCreate(context)
            val base = JSONObject()
                .put("deviceClientId", deviceClientId)
                .put("url", pushEndpointUrl)
                .put("keys", JSONObject().put("p256dh", keys.p256dh).put("auth", keys.auth))
                .put("expires", pushExpiry(lifetimeDays).toString())

            // The requested types keep the push channel to delivered mail. A server that
            // does not know EmailDelivery refuses the whole create, so retry without `types`
            // (= server default) rather than ending up with no push at all. The emailpush
            // attempt degrades the same way for servers that advertise but refuse it.
            val attempts = buildList {
                if (emailPush != null) add(PushAttempt(types.takeIf { it.isNotEmpty() }, emailPush))
                if (types.isNotEmpty()) add(PushAttempt(types, null))
                add(PushAttempt(null, null))
            }.distinct()

            for (attempt in attempts) {
                val create = JSONObject(base.toString())
                if (attempt.types != null) create.put("types", JSONArray(attempt.types))
                if (attempt.emailPush != null) {
                    create.put("emailPush", attempt.emailPush.toJson())
                }
                val using = if (attempt.emailPush != null) {
                    listOf(PUSH_CAPABILITY_CORE, PUSH_CAPABILITY_EMAILPUSH)
                } else {
                    listOf(PUSH_CAPABILITY_CORE)
                }
                val body = rawPushSubscriptionSet(
                    connectedAccount = connectedAccount,
                    using = using,
                    arguments = JSONObject().put(
                        "create",
                        JSONObject().put("ps0", create)
                    )
                ) ?: continue

                val createdId = body.optJSONObject("created")
                    ?.optJSONObject("ps0")
                    ?.optString("id")
                    ?.takeIf { it.isNotBlank() }
                if (createdId != null) {
                    Log.d(
                        TAG,
                        "PushSubscription registered: id=$createdId types=${attempt.types ?: "all"} " +
                            "emailPush=${attempt.emailPush != null}"
                    )
                    return@withContext createdId
                }
                val error = body.optJSONObject("notCreated")?.optJSONObject("ps0")
                Log.w(
                    TAG,
                    "PushSubscription not created (types=${attempt.types ?: "all"}, " +
                        "emailPush=${attempt.emailPush != null}): " +
                        "${error?.optString("type")} ${error?.optString("description") ?: ""}"
                )
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "registerPushSubscription failed: ${e.message}")
            null
        }
    }

    /**
     * Pushes a subscription's expiry forward without touching url/keys (immutable), and
     * keeps its `emailPush` config in sync when the server supports it (a subscription
     * created by an older build would otherwise never start sending email ids).
     * Returns false when the server no longer knows the subscription (expired/revoked),
     * which tells the caller to create a fresh one.
     */
    suspend fun renewPushSubscription(
        connectedAccount: ConnectedAccount,
        subscriptionId: String,
        lifetimeDays: Long = PUSH_SUBSCRIPTION_LIFETIME_DAYS,
        emailPush: EmailPushConfig? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val patch = JSONObject().put("expires", pushExpiry(lifetimeDays).toString())
            if (emailPush != null) patch.put("emailPush", emailPush.toJson())
            val using = if (emailPush != null) {
                listOf(PUSH_CAPABILITY_CORE, PUSH_CAPABILITY_EMAILPUSH)
            } else {
                listOf(PUSH_CAPABILITY_CORE)
            }
            val body = rawPushSubscriptionSet(
                connectedAccount = connectedAccount,
                using = using,
                arguments = JSONObject().put(
                    "update",
                    JSONObject().put(subscriptionId, patch)
                )
            ) ?: return@withContext false

            val updated = body.optJSONObject("updated")?.has(subscriptionId) == true
            if (updated) return@withContext true
            val error = body.optJSONObject("notUpdated")?.optJSONObject(subscriptionId)
            Log.w(
                TAG,
                "PushSubscription renew failed: ${error?.optString("type")} " +
                    "${error?.optString("description") ?: ""}"
            )
            // A server that advertises emailpush but refuses the property on update must
            // not turn into a create-every-launch loop: keep the subscription alive and
            // merely stop refreshing the filter. A missing subscription is still reported.
            if (emailPush != null && error?.optString("type") != "notFound") {
                return@withContext renewPushSubscription(
                    connectedAccount = connectedAccount,
                    subscriptionId = subscriptionId,
                    lifetimeDays = lifetimeDays,
                    emailPush = null
                )
            }
            false
        } catch (e: Exception) {
            Log.w(TAG, "renewPushSubscription failed: ${e.message}")
            false
        }
    }

    /**
     * Answers the PushVerification the server posted to the endpoint, the call that flips
     * the subscription from pending to active (RFC 8620 section 7.2.2).
     */
    suspend fun verifyPushSubscription(
        connectedAccount: ConnectedAccount,
        subscriptionId: String,
        verificationCode: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val client = newClient(connectedAccount)
            client.use { jmapClient ->
                val methodCall = rs.ltt.jmap.common.method.call.core.SetPushSubscriptionMethodCall
                    .builder()
                    .update(mapOf(subscriptionId to mapOf("verificationCode" to verificationCode)))
                    .build()
                val response = jmapClient.call(methodCall).get(30, TimeUnit.SECONDS)
                    .getMain(rs.ltt.jmap.common.method.response.core.SetPushSubscriptionMethodResponse::class.java)
                val ok = response.updated?.containsKey(subscriptionId) == true
                if (ok) {
                    Log.d(TAG, "PushSubscription verified: id=$subscriptionId")
                } else {
                    Log.w(TAG, "PushSubscription verify rejected: ${response.notUpdated?.get(subscriptionId)?.type}")
                }
                ok
            }
        } catch (e: Exception) {
            Log.w(TAG, "verifyPushSubscription failed: ${e.message}")
            false
        }
    }

    suspend fun destroyPushSubscription(
        connectedAccount: ConnectedAccount,
        subscriptionId: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val client = newClient(connectedAccount)
            client.use { jmapClient ->
                val methodCall = rs.ltt.jmap.common.method.call.core.SetPushSubscriptionMethodCall
                    .builder()
                    .destroy(arrayOf(subscriptionId))
                    .build()
                val response = jmapClient.call(methodCall).get(30, TimeUnit.SECONDS)
                    .getMain(rs.ltt.jmap.common.method.response.core.SetPushSubscriptionMethodResponse::class.java)
                val destroyed = response.destroyed?.contains(subscriptionId) == true
                Log.d(TAG, "PushSubscription destroyed=$destroyed id=$subscriptionId")
                destroyed
            }
        } catch (e: Exception) {
            Log.w(TAG, "destroyPushSubscription failed: ${e.message}")
            false
        }
    }

    private data class PushAttempt(val types: List<String>?, val emailPush: EmailPushConfig?)

    /**
     * Raw PushSubscription/set round trip. Returns the method's response arguments (the
     * object with `created`/`updated`/`notCreated`/...), or null on transport or
     * method-level failure. The raw path is needed for the `emailPush` property, which
     * jmap-common 0.9.0 does not model.
     */
    private suspend fun rawPushSubscriptionSet(
        connectedAccount: ConnectedAccount,
        using: List<String>,
        arguments: JSONObject
    ): JSONObject? {
        return try {
            val apiUrl = newClient(connectedAccount).use { client ->
                client.getSession().get(12, TimeUnit.SECONDS).apiUrl.toString()
            }
            if (!isTrustedServerUrl(apiUrl, connectedAccount.sessionUrl)) {
                Log.w(TAG, "PushSubscription/set: refusing API URL outside session origin")
                return null
            }
            val payload = JSONObject()
                .put("using", JSONArray(using))
                .put(
                    "methodCalls",
                    JSONArray().put(
                        JSONArray()
                            .put("PushSubscription/set")
                            .put(arguments)
                            .put("0")
                    )
                )
            val request = Request.Builder()
                .url(apiUrl)
                .header(
                    "Authorization",
                    connectedAccount.authorizationHeader(context)
                )
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            AppHttp.noRedirects.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "PushSubscription/set HTTP ${response.code}")
                    return null
                }
                val body = JSONObject(response.body?.string() ?: "{}")
                val method = body.optJSONArray("methodResponses")?.optJSONArray(0)
                if (method == null) {
                    Log.w(TAG, "PushSubscription/set: missing method response")
                    return null
                }
                if (method.optString(0) == "error") {
                    Log.w(
                        TAG,
                        "PushSubscription/set error: " +
                            (method.optJSONObject(1)?.optString("type") ?: "unknown")
                    )
                    return null
                }
                method.optJSONObject(1)
            }
        } catch (e: Exception) {
            Log.w(TAG, "PushSubscription/set failed: ${e.message}")
            null
        }
    }

    private fun pushExpiry(lifetimeDays: Long): java.time.Instant =
        java.time.Instant.now()
            .plusSeconds(lifetimeDays * 24 * 60 * 60)
            .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)

    suspend fun downloadBlob(
        connectedAccount: ConnectedAccount,
        blobId: String,
        filename: String,
        mimeType: String
    ): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val client = newClient(connectedAccount)
            client.use { jmapClient ->
                val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
                val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                    ?: return@withContext null
                val downloadUrl = session.getDownloadUrl(accountId, blobId, filename, mimeType)
                    ?: return@withContext null
                if (!isTrustedServerUrl(downloadUrl.toString(), connectedAccount.sessionUrl)) {
                    Log.w(TAG, "downloadBlob: refusing download URL outside session origin")
                    return@withContext null
                }
                val http = sharedHttp.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
                val req = Request.Builder()
                    .url(downloadUrl)
                    .header("Authorization", connectedAccount.authorizationHeader(context))
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    resp.body?.bytes() ?: return@withContext null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "downloadBlob failed for $filename", e)
            null
        }
    }

    /**
     * Streams a blob into the app's attachment cache and returns the local file, or
     * null on failure. The in-app video player receives `file://` media that way:
     * MediaPlayer's ranged HTTP streaming of the (authenticated) JMAP download URL
     * fails mid-transfer on several devices/servers, while images already play from
     * an in-memory blob. Completed copies are reused (the blob never changes) and
     * swept with the rest of [AttachmentCache] after 24 h.
     */
    suspend fun downloadBlobToFile(
        connectedAccount: ConnectedAccount,
        blobId: String,
        filename: String,
        mimeType: String
    ): File? = withContext(Dispatchers.IO) {
        try {
            val dir = AttachmentCache.prepare(context)
            val cached = File(dir, "${blobId.take(24)}_${safeAttachmentFileName(filename)}")
            if (cached.isFile && cached.length() > 0) return@withContext cached
            val client = newClient(connectedAccount)
            client.use { jmapClient ->
                val session = jmapClient.getSession().get(12, TimeUnit.SECONDS)
                val accountId = session.getPrimaryAccount(MailAccountCapability::class.java)
                    ?: return@withContext null
                val downloadUrl = session.getDownloadUrl(accountId, blobId, filename, mimeType)
                    ?: return@withContext null
                if (!isTrustedServerUrl(downloadUrl.toString(), connectedAccount.sessionUrl)) {
                    Log.w(TAG, "downloadBlobToFile: refusing download URL outside session origin")
                    return@withContext null
                }
                val http = sharedHttp.newBuilder()
                    .callTimeout(10, TimeUnit.MINUTES)
                    .readTimeout(2, TimeUnit.MINUTES)
                    .build()
                val req = Request.Builder()
                    .url(downloadUrl)
                    .header("Authorization", connectedAccount.authorizationHeader(context))
                    .get()
                    .build()
                // Write to a private temp name, then rename: a crash mid-copy must not leave
                // a half-written file that a later open reuses, and two concurrent requests
                // for the same blob (thumbnail + player) never write the same path.
                val partial = File(dir, "${cached.name}.${java.util.UUID.randomUUID()}.download")
                try {
                    http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "downloadBlobToFile '$filename': HTTP ${resp.code}")
                            return@withContext null
                        }
                        resp.body?.byteStream()?.use { input ->
                            partial.outputStream().use { output -> input.copyTo(output) }
                        } ?: return@withContext null
                    }
                    if (partial.length() == 0L) return@withContext null
                    if (!partial.renameTo(cached)) {
                        // Another download finished first; its copy is as good as ours.
                        return@withContext if (cached.isFile && cached.length() > 0) cached else null
                    }
                    cached
                } finally {
                    if (partial.exists()) partial.delete()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "downloadBlobToFile failed for $filename", e)
            null
        }
    }

    /**
     * Short-lived JmapClient sharing a process-wide session cache: SessionClient.get()
     * consults the cache before hitting the network, so repeated operations skip the
     * per-call session round trip. The library invalidates the cached session itself
     * when a response carries a new sessionState.
     */
    private suspend fun newClient(account: ConnectedAccount): JmapClient {
        val url = account.sessionUrl.toHttpUrlOrNull()
            ?: throw IllegalStateException("Invalid session URL")
        val auth = when (account.authType) {
            AuthType.BASIC -> BasicAuthHttpAuthentication(account.email, account.password)
            AuthType.OAUTH -> BearerAuthHttpAuthentication(
                account.email,
                OAuthClient.accessToken(context, account.email)
            )
        }
        return JmapClient(auth, url).apply { setSessionCache(sessionCache) }
    }

    companion object {
        private const val TAG = "JMapClient"

        /** Default page size for email queries. UI grows this for infinite scroll. */
        const val DEFAULT_EMAIL_LIMIT = 50L

        /**
         * Per-candidate cap while logging in. Four candidates are tried in the worst case,
         * and a black-holed host must not hold the login screen for a minute.
         */
        private const val SESSION_PROBE_TIMEOUT_SECONDS = 8L

        /**
         * The only push data type mail notifications need: it fires when a message is
         * delivered. Subscribing with no `types` means "everything", which wakes the app
         * for sent mail, read flags and mailbox edits too.
         */
        const val PUSH_TYPE_EMAIL_DELIVERY = "EmailDelivery"

        /** JMAP core capability URI, the `using` entry every PushSubscription/set needs. */
        const val PUSH_CAPABILITY_CORE = "urn:ietf:params:jmap:core"

        /**
         * draft-ietf-jmap-emailpush (Stalwart >= 0.16.16): the subscription can carry an
         * `emailPush` filter and the server pushes the delivered email ids.
         */
        const val PUSH_CAPABILITY_EMAILPUSH = "urn:ietf:params:jmap:emailpush"

        /**
         * Lifetime we ask for. Stalwart clamps it to 7 days; other servers may honour it.
         * The subscription is renewed on every app launch, so what matters is that it
         * outlives the gap between launches.
         */
        const val PUSH_SUBSCRIPTION_LIFETIME_DAYS = 90L

        // Shared session cache: avoids a session round-trip on every call without
        // sharing the JmapClient instance itself (which is not thread-safe).
        private val sessionCache = rs.ltt.jmap.client.session.InMemorySessionCache()

        // draft-ietf-jmap-emailpush support is fixed for a server/account: one probe per
        // process is enough (a server upgrade is picked up on the next launch).
        private val emailPushCapabilityCache =
            java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        // Uploads/downloads ride the app-wide stack (see [AppHttp]); the
        // per-call variants below only extend the call timeout.
        private val sharedHttp get() = AppHttp.client

        private val SCHEME_PREFIX = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*)://")

        /**
         * Session endpoints to try, in order, for what the user typed. Pure string work,
         * hence internal: covered by JMapClientUrlTest.
         */
        internal fun buildSessionCandidates(rawInput: String): List<String> {
            val input = rawInput.trim()
            if (input.isBlank()) return emptyList()

            // Credentials travel in an Authorization header: never allow cleartext, so the
            // scheme is dropped here and https re-applied below. Anything that is not
            // http(s) is not a server address the app can use.
            val scheme = SCHEME_PREFIX.find(input)
            val schemeName = scheme?.groupValues?.get(1)?.lowercase()
            if (schemeName != null && schemeName != "http" && schemeName != "https") return emptyList()
            val authority = input.drop(scheme?.value?.length ?: 0).trimEnd('/')
            // A bare scheme ("http://") leaves nothing to connect to.
            if (authority.isBlank()) return emptyList()

            val base = "https://$authority"
                .removeSuffix("/jmap").removeSuffix("/jmap/session").removeSuffix("/")
            // Reject if the URL is structurally invalid after scheme normalisation.
            val parsed = base.toHttpUrlOrNull() ?: return emptyList()
            if (parsed.scheme != "https") return emptyList()
            // Well-known first: it is the discovery endpoint the JMAP spec defines, so a
            // standard server answers on the first attempt. The bare origin goes last: it
            // is only a session on servers that happen to serve the object at "/".
            return listOf(
                "$base/.well-known/jmap",
                "$base/jmap",
                "$base/jmap/session",
                "$base/"
            ).distinct()
        }

        /**
         * Server-provided URLs (upload/download/eventSource templates) receive the account's
         * Authorization header, so they must be HTTPS and on the same host as the session URL.
         */
        internal fun isTrustedServerUrl(url: String, sessionUrl: String): Boolean {
            val u = url.toHttpUrlOrNull() ?: return false
            val s = sessionUrl.toHttpUrlOrNull() ?: return false
            return u.scheme == "https" &&
                u.host.equals(s.host, ignoreCase = true) &&
                u.port == s.port
        }
    }
}

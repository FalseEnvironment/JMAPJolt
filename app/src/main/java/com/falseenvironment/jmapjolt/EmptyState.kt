package com.falseenvironment.jmapjolt

import android.view.View

// Contextual empty state for the message list.
// The title names the place the user is actually looking at; the hint appears only
// when there is a recovery action worth suggesting (search, offline).
internal fun MainActivity.emptyStateTitle(): String = when {
    isSearchActive ->
        getString(R.string.empty_search)
    connectionUi.problem != null -> getString(R.string.empty_offline)
    selectedFolder == R.id.nav_archive   -> getString(R.string.empty_archive)
    selectedFolder == R.id.nav_trash     -> getString(R.string.empty_trash)
    selectedFolder == R.id.nav_spam      -> getString(R.string.empty_spam)
    selectedFolder == R.id.nav_sent      -> getString(R.string.empty_sent)
    selectedFolder == R.id.nav_drafts    -> getString(R.string.empty_drafts)
    selectedFolder == R.id.nav_favourite -> getString(R.string.empty_favourite)
    selectedFolder == R.id.nav_inbox     -> getString(R.string.empty_inbox)
    // Custom JMAP folder: no dedicated copy, so stay generic rather than claim Inbox.
    else -> getString(R.string.empty_folder)
}

internal fun MainActivity.emptyStateHint(): String =
    if (isSearchActive) getString(R.string.empty_search_hint) else ""

internal fun MainActivity.emptyStateIconRes(): Int = when {
    isSearchActive -> R.drawable.ic_lucide_mail
    connectionUi.problem != null -> R.drawable.ic_lucide_wifi_off
    // Known categories reuse the drawer icons; custom folders get a plain folder.
    selectedFolder in listOf(
        R.id.nav_unified_inbox, R.id.nav_inbox, R.id.nav_favourite, R.id.nav_archive,
        R.id.nav_sent, R.id.nav_drafts, R.id.nav_spam, R.id.nav_trash
    ) -> getCategoryIcon(selectedFolder)
    else -> R.drawable.ic_lucide_folder
}

// Show or hide the empty state for the current list, keeping the recycler's
// visibility in sync. Replaces the visibility toggles that were repeated at seven
// call sites, each of which had to remember to flip both views.
internal fun MainActivity.updateEmptyState() {
    val isEmpty = emails.isEmpty()
    if (isEmpty) {
        val title = emptyStateTitle()
        val hint = emptyStateHint()
        emptyStateIconView.setImageResource(emptyStateIconRes())
        emptyStateTitle.text = title
        emptyStateHint.text = hint
        emptyStateHint.visibility = if (hint.isEmpty()) View.GONE else View.VISIBLE
        // Announce it: a screen reader otherwise hears nothing after a search returns
        // no rows, since no list item ever gains focus.
        emptyStateView.announceForAccessibility(
            listOf(title, hint).filter { it.isNotEmpty() }.joinToString(". ")
        )
    }
    emptyStateView.visibility = if (isEmpty) View.VISIBLE else View.GONE
    emailsRecyclerView.visibility = if (isEmpty) View.GONE else View.VISIBLE
}

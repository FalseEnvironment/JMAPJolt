package com.falseenvironment.jmapjolt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.Html
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.text.format.DateUtils
import android.text.style.AlignmentSpan
import android.text.style.BulletSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.Log
import android.util.Patterns
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.Menu
import android.widget.HorizontalScrollView
import android.widget.PopupMenu
import android.graphics.PorterDuff
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import androidx.appcompat.widget.SwitchCompat
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.view.GravityCompat
import androidx.core.widget.CompoundButtonCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.viewpager2.widget.ViewPager2
import coil3.load
import com.google.android.material.navigation.NavigationView
import com.google.android.material.snackbar.Snackbar
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.unifiedpush.android.connector.INSTANCE_DEFAULT
import org.unifiedpush.android.connector.UnifiedPush

internal fun MainActivity.showAddAccountDialog() {
    val activity = this
    val dp = resources.displayMetrics.density
    val dialogBg = getDialogBackgroundColor()
    val accentInt = currentAccentColor.toColorInt()
    val textColor = tokens.textPrimary
    val hintColor = tokens.textMuted
    val secondaryColor = tokens.textSecondary

    val view = layoutInflater.inflate(R.layout.dialog_add_account, null)
    val dialogEmail = view.findViewById<EditText>(R.id.dialogEmailInput)
    val dialogPassword = view.findViewById<EditText>(R.id.dialogPasswordInput)
    val dialogServerUrl = view.findViewById<EditText>(R.id.dialogServerUrlInput)

    val root = view as LinearLayout
    root.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 20 * dp
        setColor(dialogBg)
    }
    // Floating-label outlined fields: styleOutlinedField applies the theme-aware box,
    // stroke and label colours (same treatment as the login screen).
    listOf(
        R.id.dialogEmailInputLayout,
        R.id.dialogPasswordInputLayout,
        R.id.dialogServerUrlInputLayout
    ).forEach {
        styleOutlinedField(view.findViewById(it))
    }

    val btnRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).also { it.topMargin = (4 * dp).toInt() }
        setPadding(0, 0, (8 * dp).toInt(), (6 * dp).toInt())
    }

    val errorText = TextView(this).apply {
        typeRole(TextRole.Body)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12 * dp
            setColor(tokens.surfaceSnackbar)
        }
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).also { it.bottomMargin = (8 * dp).toInt() }
        visibility = View.GONE
    }
    fun showError(message: String) {
        errorText.text = message
        errorText.visibility = View.VISIBLE
        errorText.announceForAccessibility(message)
    }
    root.addView(errorText)
    root.addView(btnRow)

    val dialog = AlertDialog.Builder(this)
        .setView(view)
        .create()

    val cancelBtn = TextView(this).apply {
        text = getString(R.string.action_cancel)
        typeRole(TextRole.Body)
        setTextColor(secondaryColor)
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
        isClickable = true; isFocusable = true
        setOnClickListener { dialog.dismiss() }
    }
    val loginBtn = TextView(this).apply {
        text = getString(R.string.login_button)
        typeRole(TextRole.Body)
        setTextColor(tokens.accentOnGround(accentInt))
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt())
        isClickable = true; isFocusable = true
    }
    // Second account with real 2FA: no password field, the server's own page collects
    // the password and TOTP code.
    val oauthBtn = TextView(this).apply {
        text = getString(R.string.login_oauth_button_short)
        typeRole(TextRole.Body)
        setTextColor(tokens.accentOnGround(accentInt))
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt())
        isClickable = true; isFocusable = true
    }
    btnRow.addView(cancelBtn)
    btnRow.addView(oauthBtn)
    btnRow.addView(loginBtn)

    oauthBtn.setOnClickListener {
        errorText.visibility = View.GONE
        val email = dialogEmail.text.toString().trim()
        val url = dialogServerUrl.text.toString().trim()
        if (email.isBlank() || url.isBlank()) {
            showError("Please fill in all fields")
            return@setOnClickListener
        }
        lifecycleScope.launch {
            val authUrl = runCatching {
                withContext(Dispatchers.IO) {
                    OAuthClient.beginAuthorization(this@showAddAccountDialog, email, url)
                }
            }.getOrNull()
            if (authUrl == null) {
                showError(getString(R.string.oauth_error_start))
                return@launch
            }
            val opened = runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
            }.isSuccess
            if (opened) {
                dialog.dismiss()
            } else {
                showError(getString(R.string.oauth_error_no_browser))
            }
        }
    }

    loginBtn.setOnClickListener {
        errorText.visibility = View.GONE
        val email = dialogEmail.text.toString()
        val password = dialogPassword.text.toString()
        val url = dialogServerUrl.text.toString()

        if (email.isBlank() || password.isBlank() || url.isBlank()) {
            showError("Please fill in all fields")
            return@setOnClickListener
        }

        lifecycleScope.launch(Dispatchers.Main) {
            loginBtn.isEnabled = false
            val result = jmapClient.connect(email, password, url)
            if (result.success && result.connectedAccount != null) {
                val newAccount = result.connectedAccount
                val entry = AccountEntry(
                    email = newAccount.email,
                    password = newAccount.password,
                    serverUrl = url,
                    sessionUrl = newAccount.sessionUrl,
                    apiUrl = newAccount.apiUrl,
                    accountId = newAccount.accountId,
                    authType = newAccount.authType
                )
                val idx = savedAccounts.indexOfFirst { it.email.equals(newAccount.email, ignoreCase = true) }
                if (idx >= 0) savedAccounts[idx] = entry else savedAccounts.add(entry)
                currentAccountEmail = newAccount.email
                loadLabels()
                saveAccounts()
                connectedAccount = newAccount
                refreshInboxNow()
                ensurePushSubscription()
                renderAccountHeader()
                dialog.dismiss()
            } else {
                showError(result.errorMessage ?: "Failed to connect")
                loginBtn.isEnabled = true
            }
        }
    }

    dialog.show()
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
    dialog.window?.attributes?.let { lp ->
        lp.width = (resources.displayMetrics.widthPixels * 0.9f).toInt()
        dialog.window?.attributes = lp
    }
}

internal fun MainActivity.bindDrawerNavigation() {
    navigationView.setNavigationItemSelectedListener { item ->
        val sinceDrag = android.os.SystemClock.uptimeMillis() - drawerDragEndedAt
        // A long-press drag that is released without moving still reaches the row's click
        // listener; it must not navigate away and take the freshly shown pencil with it.
        if (sinceDrag in 0..500) return@setNavigationItemSelectedListener true
        hideDrawerEditPencil()
        // Calendar, Contacts and Settings live in the bottom navigation bar; the drawer
        // only lists mail destinations.
        if (composeContainer.visibility == View.VISIBLE) hideCompose()
        // Remember the folder being left so back returns there instead of the inbox.
        // navigateToRoot shows the mailbox, which already refreshes the list and posts
        // the drawer rebuild.
        navigateToRoot(RootDestination.Folder(item.itemId))
        drawerLayout.closeDrawer(GravityCompat.START)
        true
    }
}

internal fun MainActivity.updateTopBarState() {
    val inMailbox = mailboxContainer.visibility == View.VISIBLE
    val title = when {
        settingsContainer.visibility == View.VISIBLE ->
            when (currentSettingsSection) {
                MainActivity.SettingsSection.GENERAL -> getString(R.string.settings_general)
                MainActivity.SettingsSection.SWIPE -> getString(R.string.settings_swipe_actions)
                MainActivity.SettingsSection.UNIFIED_PUSH -> getString(R.string.settings_unifiedpush)
                MainActivity.SettingsSection.THEME -> getString(R.string.settings_theme)
                MainActivity.SettingsSection.CALENDAR -> getString(R.string.settings_calendar)
                MainActivity.SettingsSection.CONTACTS -> getString(R.string.settings_contacts)
                MainActivity.SettingsSection.ROOT -> getString(R.string.settings_title)
            }
        inMailbox -> getCurrentMailboxTitle()
        else -> getString(R.string.app_name)
    }
    supportActionBar?.title = title
    updateCustomTopBar(title, inMailbox = inMailbox)
}

internal fun MainActivity.bindPullToRefresh() {
    mailSwipeRefresh.setOnChildScrollUpCallback { _, _ ->
        emailsRecyclerView.canScrollVertically(-1)
    }
    // Pull must travel further before triggering refresh: a slightly diagonal
    // swipe-to-delete/archive on the top rows would otherwise start a refresh.
    mailSwipeRefresh.setDistanceToTriggerSync(
        (MainActivity.PULL_TO_REFRESH_TRIGGER_DP * resources.displayMetrics.density).toInt()
    )
    mailSwipeRefresh.setOnRefreshListener {
        connectionUi.manualRefreshPending = true
        status.text = getString(R.string.mailbox_refreshing, debugTs())
        refreshInboxNow { mailSwipeRefresh.isRefreshing = false }
    }
}

/**
 * M3-style pill toast: centered, floats well clear of the bottom edge/nav bar,
 * and follows the app's own theme palette instead of Material's default
 * Snackbar surface (which stayed a stock light/dark gray regardless of the
 * Iris/OLED/Snow theme picked in Settings).
 */
internal fun MainActivity.showThemedSnackbar(
    message: String,
    actionLabel: String? = null,
    actionIcon: Int? = null,
    action: (() -> Unit)? = null
) {
    val root = window.decorView.findViewById<ViewGroup>(android.R.id.content)
    val dp = resources.displayMetrics.density
    val hasAction = actionLabel != null && action != null
    val bg = tokens.surfaceSnackbar
    val fg = tokens.textPrimary
    val accent = currentAccentColor.toColorInt()

    val pill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        elevation = 6 * dp
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999 * dp
            setColor(bg)
        }
        setPadding((20 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
    }
    pill.addView(TextView(this).apply {
        text = message
        setTextColor(fg)
        typeRole(TextRole.Body)
        maxLines = 2
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    if (hasAction) {
        pill.addView(TextView(this).apply {
            text = actionLabel
            setTextColor(tokens.accentOnGround(accent))
            typeRole(TextRole.Body)
            typeface = Typeface.DEFAULT_BOLD
            isClickable = true
            isFocusable = true
            setPadding((14 * dp).toInt(), 0, 0, 0)
            actionIcon?.let { iconRes ->
                val d = ContextCompat.getDrawable(this@showThemedSnackbar, iconRes)?.mutate()
                d?.setTint(accent)
                val size = (18 * dp).toInt()
                d?.setBounds(0, 0, size, size)
                setCompoundDrawables(d, null, null, null)
                compoundDrawablePadding = (6 * dp).toInt()
            }
            setOnClickListener { action?.invoke(); dismissThemedPill(pill) }
        })
    }

    // Sit clear of the bottom navigation bar while it is on screen: the two float at the
    // same edge, and a fixed 56dp left the pill drawn on top of the bar.
    val navBar = findViewById<LinearLayout>(R.id.bottomNavBar)
    val navOffset =
            if (navBar != null && navBar.visibility == View.VISIBLE && navBar.height > 0) {
                navBar.height + (8 * dp).toInt()
            } else 0

    root.addView(pill, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        bottomMargin = (56 * dp).toInt() + navOffset
    })

    // One pill at a time. They all sit at the same spot, so a burst of actions (archive,
    // delete, move) used to leave the previous pill underneath — invisible but with its
    // action still reachable where it stuck out. The newest message replaces it.
    currentThemedPill?.let { previous ->
        previous.animate().cancel()
        (previous.parent as? ViewGroup)?.removeView(previous)
    }
    currentThemedPill = pill

    pill.alpha = 0f
    pill.translationY = 24 * dp
    pill.animate().alpha(1f).translationY(0f).setDuration(pill.scaledDuration(180))
        .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()

    pill.postDelayed({ dismissThemedPill(pill) }, if (hasAction) 3500L else 2200L)
}

private fun MainActivity.dismissThemedPill(pill: LinearLayout) {
    if (pill.parent == null) return
    val dp = resources.displayMetrics.density
    pill.animate().alpha(0f).translationY(24 * dp).setDuration(pill.scaledDuration(160))
        .withEndAction {
            (pill.parent as? ViewGroup)?.removeView(pill)
            if (currentThemedPill === pill) currentThemedPill = null
        }
        .start()
}

internal fun MainActivity.attemptLeaveSettingsSubmenu() {
    if (currentSettingsSection == MainActivity.SettingsSection.ROOT) return
    showSettingsMenuRoot()
}

internal fun MainActivity.refreshInboxNow(onDone: (() -> Unit)? = null) {
    val account = connectedAccount
    if (account == null) {
        Log.w(MainActivity.TAG,"refreshInboxNow: no connected account")
        connectionUi.manualRefreshPending = false
        status.text = getString(R.string.status_sync_not_connected, debugTs())
        onDone?.invoke()
        return
    }
    Log.d(MainActivity.TAG,"refreshInboxNow: starting fetch")
    // The spinner (when pull-to-refresh started it) stays up until the first
    // fetch lands or fails; startPeriodicSync reports that back here.
    startPeriodicSync(onFirstResult = onDone)
}

internal fun MainActivity.registerUnifiedPushAuto(manualDistributor: String) {
    try {
        val distributors = UnifiedPush.getDistributors(this)
        val preferred =
                distributors.firstOrNull {
                    it.contains("ntfy", ignoreCase = true) ||
                            it.contains("sunup", ignoreCase = true)
                }
                        ?: distributors.firstOrNull()

        val selected =
                when {
                    manualDistributor.isNotBlank() && normalizeUnifiedPushLink(manualDistributor) == null ->
                            manualDistributor
                    !preferred.isNullOrBlank() -> preferred
                    else -> null
                }

        if (!selected.isNullOrBlank()) {
            UnifiedPush.saveDistributor(this, selected)
        }

        // Remember when registration started *before* asking the distributor: a NEW_ENDPOINT
        // broadcast may arrive before register() returns, and the test must not treat that
        // fresh endpoint as older than the request.
        getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_UP_REGISTER_REQUESTED_AT, System.currentTimeMillis())
            .apply()
        UnifiedPush.register(this, INSTANCE_DEFAULT, packageName)
        // UnifiedPush-only mode: no periodic fallback; push messages enqueue
        // one-time expedited EmailSyncWorker runs.
        EmailSyncWorker.cancel(this)
        // Create/refresh the JMAP PushSubscription as soon as an endpoint exists.
        ensurePushSubscription()
        status.text = getString(R.string.settings_unifiedpush_registered, debugTs(), selected ?: "auto")
    } catch (_: Throwable) {
        status.text = getString(R.string.settings_unifiedpush_failed, debugTs())
    }
}

internal fun MainActivity.rebuildDrawerMenuPublic() = rebuildDrawerMenu()

private fun MainActivity.drawerEditPencilView(): ImageView =
    drawerEditPencil ?: ImageView(this).apply {
        val dp = resources.displayMetrics.density
        val p = (8 * dp).toInt()
        setImageResource(R.drawable.ic_lucide_pencil)
        imageTintList = ColorStateList.valueOf(tokens.accentOnGround(currentAccentColor.toColorInt()))
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(p, p, p, p)
        isClickable = true
        isFocusable = true
        background = ContextCompat.getDrawable(
            this@drawerEditPencilView,
            android.util.TypedValue().also {
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
            }.resourceId
        )
        setOnClickListener { openDrawerEditDialog() }
    }.also { drawerEditPencil = it }

/** Records which drawer label/folder the pencil edits; the next menu rebuild attaches it. */
internal fun MainActivity.showDrawerEditPencil(navId: Int) {
    if (!labelNavIds.containsKey(navId) && !subfolderNavIds.containsKey(navId)) return
    if (drawerEditPencilNavId != navId) {
        // Moving the pencil to another entry: drop the old MenuItem's reference too, or a
        // later rebind of that row would bring the deleted view back.
        navigationView.menu.findItem(drawerEditPencilNavId)?.actionView = null
        drawerEditPencil?.let { pencil -> (pencil.parent as? ViewGroup)?.removeView(pencil) }
    }
    drawerEditPencilNavId = navId
    drawerEditPencilView().contentDescription =
        if (labelNavIds.containsKey(navId)) "Edit label" else "Edit folder"
}

/** Binds the pencil to the row that just finished a drag without rebuilding the menu. */
internal fun MainActivity.attachDrawerEditPencilNow(
    viewHolder: RecyclerView.ViewHolder,
    recyclerView: RecyclerView
) {
    val navId = drawerEditPencilNavId
    if (navId == 0) return
    val item = navigationView.menu.findItem(navId) ?: return
    val pencil = drawerEditPencilView()
    // Already on this row (e.g. a second drag of the same entry): rebinding it would only
    // repaint the row for nothing.
    if (pencil.parent != null && item.actionView === pencil) return
    (pencil.parent as? ViewGroup)?.removeView(pencil)
    item.actionView = pencil
    val position = viewHolder.bindingAdapterPosition
    if (position != RecyclerView.NO_POSITION) recyclerView.adapter?.notifyItemChanged(position)
}

internal fun MainActivity.hideDrawerEditPencil() {
    val navId = drawerEditPencilNavId
    drawerEditPencilNavId = 0
    // Do not let a recycled row re-attach the view through its old MenuItem.
    navigationView.menu.findItem(navId)?.actionView = null
    drawerEditPencil?.let { pencil -> (pencil.parent as? ViewGroup)?.removeView(pencil) }
}

private fun MainActivity.openDrawerEditDialog() {
    val navId = drawerEditPencilNavId
    hideDrawerEditPencil()
    if (navId == 0) return
    val label = labelNavIds[navId]?.let { keyword -> labels.find { it.keyword == keyword } }
    if (label != null) {
        showEditLabelDialog(label) {}
        return
    }
    val mailboxId = subfolderNavIds[navId] ?: return
    val mbox = mailboxCache?.find { it.id == mailboxId } ?: return
    val meta = folderMetaFor(mailboxId)
        ?: FolderMeta(mailboxId, null, DEFAULT_FOLDER_COLOR_HEX).also { folderMeta.add(it) }
    showEditFolderDialog(mbox, meta) {}
}

/**
 * (unread, total) for one drawer entry, or null when nothing is known yet.
 *
 * Mailbox-backed entries (the role categories and user folders) take the server's own
 * counts from the last Mailbox/get; Favourite, labels and the unified inbox have no
 * mailbox, so their loaded folder snapshot stands in. For the visible folder the live
 * list wins on the unread count, so a read/unread tap shows immediately instead of
 * waiting for the next Mailbox/get.
 */
internal fun MainActivity.drawerItemCount(navId: Int): Pair<Int, Int>? {
    val role = if (navId == R.id.nav_inbox) "inbox" else getFolderRole(navId)
    val mailbox = if (role != null) {
        mailboxCache?.firstOrNull { it.role?.equals(role, ignoreCase = true) == true }
    } else {
        subfolderNavIds[navId]?.let { id -> mailboxCache?.firstOrNull { it.id == id } }
    }

    val local = when {
        navId == selectedFolder -> emails
        else -> folderCache[navId]
    }
    if (mailbox != null) {
        val localUnread = if (navId == selectedFolder) local?.count { !it.seen } else null
        val unread = localUnread ?: mailbox.unreadEmails.toInt()
        return unread to mailbox.totalEmails.toInt()
    }
    if (local.isNullOrEmpty()) return null
    return local.count { !it.seen } to local.size
}

/** Drawer entry title, bolded over the whole name when it is the selected folder. */
internal fun MainActivity.drawerTitle(name: String, navId: Int): CharSequence {
    if (navId != selectedFolder) return name
    return SpannableStringBuilder(name).apply {
        setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/**
 * Right-aligned count for one drawer row (set as the item's action view, so it sits at the
 * end of the button instead of trailing the name). The unread number keeps the bold and the
 * primary theme colour; the total stays in the secondary colour — all theme tokens, so the
 * count follows every app theme.
 */
internal fun MainActivity.drawerCountView(navId: Int): TextView? {
    if (!showCategoryCounts) return null
    val (unread, total) = drawerItemCount(navId) ?: return null
    if (total <= 0) return null

    val t = tokens
    val count = if (unread > 0) "$unread / $total" else "$total"
    val styled = SpannableStringBuilder(count)
    if (unread > 0) {
        val unreadEnd = unread.toString().length
        styled.setSpan(
            StyleSpan(Typeface.BOLD), 0, unreadEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        styled.setSpan(
            ForegroundColorSpan(t.textPrimary), 0, unreadEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        styled.setSpan(
            ForegroundColorSpan(t.textSecondary), unreadEnd, styled.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    } else {
        styled.setSpan(
            ForegroundColorSpan(t.textSecondary), 0, styled.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }
    val dp = resources.displayMetrics.density
    return TextView(this).apply {
        text = styled
        setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_PX,
            resources.getDimension(R.dimen.text_sm)
        )
        gravity = Gravity.CENTER_VERTICAL
        setPadding((10 * dp).toInt(), 0, (4 * dp).toInt(), 0)
        isClickable = false
        isFocusable = false
    }
}

internal fun MainActivity.rebuildDrawerMenu() {
    val menu = navigationView.menu
    // Take the pencil off its current row before rows are rebound so it can't be left
    // behind on a recycled view; the item re-attaches it via its action view below.
    drawerEditPencil?.let { pencil -> (pencil.parent as? ViewGroup)?.removeView(pencil) }
    menu.clear()
    // Per-item icon colors (labels): disable the global tint and tint manually.
    navigationView.itemIconTintList = null
    // Theme-aware icon color: dark on light theme, light on dark themes. A hardcoded light
    // tint here previously turned drawer icons white after a rebuild on the light theme.
    val defaultIconTint = tokens.textSecondary

    var menuIndex = 0
    if (savedAccounts.size > 1) {
        val unifiedTitle: CharSequence = drawerTitle("Unified Inbox", R.id.nav_unified_inbox)
        val unifiedItem = menu.add(0, R.id.nav_unified_inbox, menuIndex++, unifiedTitle)
        unifiedItem.setIcon(R.drawable.ic_lucide_inbox)
        unifiedItem.icon?.mutate()?.setTint(defaultIconTint)
        drawerCountView(R.id.nav_unified_inbox)?.let { unifiedItem.actionView = it }
    }

    categoryOrder.forEachIndexed { index, id ->
        val name = categoryNames[id] ?: getDefaultCategoryTitle(id)
        val item = menu.add(0, id, menuIndex + index, drawerTitle(name, id))
        item.setIcon(getCategoryIcon(id))
        item.icon?.mutate()?.setTint(defaultIconTint)
        item.isCheckable = true
        drawerCountView(id)?.let { item.actionView = it }
    }

    // User labels: colored tag icons, ordered; long-press drag reorders them.
    var orderIdx = menuIndex + categoryOrder.size
    val knownKeywords = labels.map { it.keyword }.toSet()
    labelNavIds.keys.retainAll { labelNavIds[it] in knownKeywords }
    labels.forEach { label ->
        val navId = labelNavIds.entries.find { it.value == label.keyword }?.key
            ?: View.generateViewId().also { labelNavIds[it] = label.keyword }
        val countTitle: CharSequence = drawerTitle(label.name, navId)
        val item = menu.add(0, navId, orderIdx++, countTitle)
        item.setIcon(R.drawable.ic_lucide_tag)
        item.icon?.mutate()?.setTint(label.colorHex.toColorInt())
        item.isCheckable = true
        drawerCountView(navId)?.let { item.actionView = it }
        if (navId == drawerEditPencilNavId) drawerEditPencil?.let { item.actionView = it }
    }

    // User-created folders (mailboxes without a JMAP role, sorted in tree order)
    val userFolders = mailboxCache?.filter { it.role == null } ?: emptyList()
    if (userFolders.isNotEmpty()) {
        val knownMailboxIds = userFolders.map { it.id }.toSet()
        subfolderNavIds.keys.retainAll { subfolderNavIds[it] in knownMailboxIds }
        val ordered = mutableListOf<Pair<JMapClient.MailboxInfo, Int>>()
        fun addTree(items: List<JMapClient.MailboxInfo>, depth: Int) {
            items.sortedBy { it.name }.forEach { mbox ->
                ordered.add(mbox to depth)
                addTree(userFolders.filter { it.parentId == mbox.id }, depth + 1)
            }
        }
        addTree(userFolders.filter { it.parentId == null }, 0)
        // Ensure display order is always populated so drag reorder works immediately.
        if (subfolderDisplayOrder.isEmpty()) {
            subfolderDisplayOrder = ordered.map { it.first.id }.toMutableList()
        } else {
            // Append any new mailboxes that aren't tracked yet.
            val known = subfolderDisplayOrder.toSet()
            ordered.forEach { (mbox, _) -> if (mbox.id !in known) subfolderDisplayOrder.add(mbox.id) }
        }
        val displayOrdered = ordered.sortedBy { (mbox, _) ->
            subfolderDisplayOrder.indexOf(mbox.id).let { if (it < 0) Int.MAX_VALUE else it }
        }
        displayOrdered.forEach { (mbox, depth) ->
            val navId = subfolderNavIds.entries.find { it.value == mbox.id }?.key
                ?: View.generateViewId().also { subfolderNavIds[it] = mbox.id }
            val indent = "    ".repeat(depth)
            val displayName = "$indent${folderDisplayName(mbox)}"
            val item = menu.add(0, navId, orderIdx++, drawerTitle(displayName, navId))
            item.setIcon(R.drawable.ic_lucide_folder)
            item.icon?.mutate()?.setTint(folderIconColor(mbox.id, defaultIconTint))
            item.isCheckable = true
            drawerCountView(navId)?.let { item.actionView = it }
            if (navId == drawerEditPencilNavId) drawerEditPencil?.let { item.actionView = it }
        }
    }
    if (drawerEditPencilNavId != 0 && menu.findItem(drawerEditPencilNavId) == null) {
        drawerEditPencilNavId = 0
    }

    // Outside the mailbox (calendar, contacts, settings) no folder is highlighted: the
    // bottom navigation bar shows where the user is.
    val inMailbox = settingsContainer.visibility != View.VISIBLE &&
        calendarPanelView?.visibility != View.VISIBLE &&
        contactsPanelView?.visibility != View.VISIBLE
    if (inMailbox) menu.findItem(selectedFolder)?.isChecked = true
    attachLabelDrag()

    // setItemBackground() notifies every row (notifyItemChanged), which the item
    // animator turns into a full-list cross-fade; only reapply it when it changed.
    val backgroundKey = "$currentTheme|$currentAccentColor"
    if (drawerItemBackgroundKey != backgroundKey) {
        drawerItemBackgroundKey = backgroundKey
        val dp = resources.displayMetrics.density
        val softAccent = tokens.accentSoft(currentAccentColor.toColorInt())
        val cornerR = 999 * dp
        // M3-style floating pill: rounded on all corners, inset from both edges so it
        // reads as a distinct selected chip rather than a full-bleed tab/arrow bar.
        val sideInset = (12 * dp).toInt()
        fun accentShape(alpha: Int): android.graphics.drawable.Drawable {
            val shape = android.graphics.drawable.GradientDrawable().apply {
                this.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                setColor(softAccent)
                this.alpha = alpha
                cornerRadius = cornerR
            }
            return android.graphics.drawable.InsetDrawable(shape, sideInset, 0, sideInset, 0)
        }
        val stateList = android.graphics.drawable.StateListDrawable().apply {
            // Tinted pill, not a solid accent block: the label turns accent on top of it
            // (see applyTheme's itemTextColor), which keeps it readable on every accent.
            addState(intArrayOf(android.R.attr.state_checked), accentShape(255))
            addState(intArrayOf(android.R.attr.state_activated), accentShape(255))
            addState(intArrayOf(android.R.attr.state_pressed), accentShape(140))
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        navigationView.post { navigationView.itemBackground = stateList }
    }
    navigationView.post { applyDrawerScrollbarStyle() }
}

/** Slim, accent-tinted overlay scrollbar for the drawer's item list (default is thick/grey). */
internal fun MainActivity.applyDrawerScrollbarStyle() {
    val recycler = (0 until navigationView.childCount)
        .map { navigationView.getChildAt(it) }
        .filterIsInstance<androidx.recyclerview.widget.RecyclerView>()
        .firstOrNull() ?: return
    val dp = resources.displayMetrics.density
    recycler.isVerticalScrollBarEnabled = true
    recycler.scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
    recycler.scrollBarSize = (3 * dp).toInt()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val accentInt = currentAccentColor.toColorInt()
        val thumb = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 999 * dp
            setColor(android.graphics.Color.argb(
                160,
                android.graphics.Color.red(accentInt),
                android.graphics.Color.green(accentInt),
                android.graphics.Color.blue(accentInt)
            ))
        }
        recycler.setVerticalScrollbarThumbDrawable(thumb)
    }
}


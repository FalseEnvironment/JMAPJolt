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
import android.text.TextWatcher
import android.text.format.DateUtils
import android.text.style.AlignmentSpan
import android.text.style.BulletSpan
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

internal fun MainActivity.setupAdapters() {
    emailAdapter = EmailAdapter(this)
    val layoutManager = LinearLayoutManager(this)
    emailsRecyclerView.layoutManager = layoutManager
    emailsRecyclerView.adapter = emailAdapter
    attachMailSwipe()
    setupInfiniteScroll(layoutManager)
    setupSelectionBarListeners()
}

internal fun MainActivity.setupInfiniteScroll(layoutManager: LinearLayoutManager) {
    emailsRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            // The last page came back short: the folder holds nothing more.
            if (dy <= 0 || isLoadingMore || (!isSearchActive && reachedFolderEnd)) return

            val lastVisible = layoutManager.findLastVisibleItemPosition()
            if (lastVisible >= emails.size - MainActivity.LOAD_MORE_THRESHOLD) {
                isLoadingMore = true
                loadNextEmailPage()
            }
        }
    })
}

/**
 * One page of [folderId] starting at [position]. Mirrors the per-folder dispatch
 * the periodic sync uses, so both take the same route to the server.
 */
internal suspend fun MainActivity.fetchFolderPage(
    account: JMapClient.ConnectedAccount,
    folderId: Int,
    limit: Long,
    position: Long,
    anchorId: String? = null
): List<JMapClient.EmailSummary> {
    val labelKeyword = labelNavIds[folderId]
    val subfolderMailboxId = subfolderNavIds[folderId]
    val role = getFolderRole(folderId)
    return when {
        labelKeyword != null ->
            jmapClient.fetchEmailsByKeyword(account, labelKeyword, limit, position, anchorId)
        subfolderMailboxId != null ->
            jmapClient.fetchEmails(account, subfolderMailboxId, limit, position, anchorId)
        folderId == R.id.nav_favourite ->
            jmapClient.fetchStarredEmails(account, limit, position, anchorId)
        folderId == R.id.nav_inbox ->
            jmapClient.fetchEmails(account, limit = limit, position = position, anchorId = anchorId)
        role != null -> resolveMailboxIdByRole(account, role)
            ?.let { jmapClient.fetchEmails(account, it, limit, position, anchorId) }
            ?: emptyList()
        else -> jmapClient.fetchEmails(account, null, limit, position, anchorId)
    }
}

/**
 * Appends the next page instead of re-querying the folder from zero with a larger
 * limit: page five used to re-download the four pages already on screen.
 */
internal fun MainActivity.loadNextEmailPage() {
    if (isSearchActive) { loadNextSearchPage(); return }
    if (DemoInbox.isEnabled(this)) { isLoadingMore = false; return }
    val account = connectedAccount ?: run { isLoadingMore = false; return }
    val folderId = selectedFolder
    // The unified inbox interleaves several accounts into one sorted list, so a
    // single server-side position means nothing there: keep the window refetch.
    if (folderId == R.id.nav_unified_inbox) {
        emailLimit += JMapClient.DEFAULT_EMAIL_LIMIT
        refreshInboxNow()
        return
    }
    val position = folderQueryCount.toLong()
    val anchorId = folderPageAnchors[folderSyncKey(folderId)]
    lifecycleScope.launch {
        val page = try {
            fetchNextFolderPage(account, folderId, position, anchorId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(MainActivity.TAG, "Page fetch failed at position $position", e)
            notifySyncFailure(e, userInitiated = true)
            isLoadingMore = false
            return@launch
        }
        // The user switched folders while the page was in flight.
        if (selectedFolder != folderId) {
            isLoadingMore = false
            return@launch
        }
        if (page.size < JMapClient.DEFAULT_EMAIL_LIMIT) reachedFolderEnd = true
        folderQueryCount = (position + page.size).toInt()
        if (page.isEmpty()) {
            isLoadingMore = false
            return@launch
        }
        folderPageAnchors[folderSyncKey(folderId)] = page.last().id
        val appended = page.map { it.toDisplayEmail(account.email) }
        val merged = PendingMutations.apply(
            ((folderCache[folderId] ?: emails.toList()) + appended).distinctBy { it.id },
            folderId
        )
        folderCache[folderId] = merged
        // The periodic sync refetches `emailLimit` rows from zero: grow the window
        // so a later refresh keeps the pages the user scrolled to.
        emailLimit = maxOf(emailLimit, merged.size.toLong())
        updateEmailsList(merged)
        persistOfflineCache(folderId, merged)
    }
}

/** The next page from [anchorId] (preferred) or by [position] when the anchor is stale. */
private suspend fun MainActivity.fetchNextFolderPage(
    account: JMapClient.ConnectedAccount,
    folderId: Int,
    position: Long,
    anchorId: String?
): List<JMapClient.EmailSummary> =
    try {
        fetchFolderPage(account, folderId, JMapClient.DEFAULT_EMAIL_LIMIT, position, anchorId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (anchorId == null || AuthError.isAuthFailure(e)) throw e
        // The anchor was deleted between pages: fall back to the old position window.
        Log.w(MainActivity.TAG, "Anchored page failed; retrying by position", e)
        fetchFolderPage(account, folderId, JMapClient.DEFAULT_EMAIL_LIMIT, position, anchorId = null)
    }

/** List-row projection of a server summary (no body: the detail view fetches it on open). */
internal fun JMapClient.EmailSummary.toDisplayEmail(accountEmail: String) = DisplayEmail(
    id, subject, from, fromEmail, preview, fullBody, seen, isStarred, receivedAt, toEmail,
    ccEmail = ccEmail, bccEmail = bccEmail, attachments = attachments,
    accountEmail = accountEmail, labels = keywords.toList(), threadId = threadId
)

internal fun MainActivity.attachLabelDrag() {
    if (labelDragHelper != null) return
    val rv = navigationView.getChildAt(0) as? RecyclerView ?: return
    // NavigationMenuPresenter notifies the whole item range on every menu rebuild. The
    // default item animator cross-fades every row, which shows up as a one-frame flicker
    // when a drag ends and the drawer is rebuilt; the drag itself uses view animations.
    rv.itemAnimator = null

    fun itemIdOf(vh: RecyclerView.ViewHolder): Int? {
        val itemView = vh.itemView as? androidx.appcompat.view.menu.MenuView.ItemView ?: return null
        return (itemView.itemData as? MenuItem)?.itemId
    }

    fun sameSection(first: Int, second: Int): Boolean =
        (labelNavIds.containsKey(first) && labelNavIds.containsKey(second)) ||
            (subfolderNavIds.containsKey(first) && subfolderNavIds.containsKey(second))

    // The adapter is Menu-backed, so rows keep their layout slots for the whole drag and
    // the order only changes in the data lists. Each row's visual offset is therefore
    // derived from where its item sits in the data order now versus where it sat when the
    // drag started: bounded by the section size and self-correcting, unlike accumulating
    // per-swap translations.
    var draggedView: View? = null
    var sectionRows: List<Pair<View, Int>> = emptyList()
    var startIndices: Map<View, Int> = emptyMap()
    var dragMinDY = -Float.MAX_VALUE
    var dragMaxDY = Float.MAX_VALUE
    var lastDragDY = 0f
    // True when the finger actually drags the row (swap or not): used to tell a real
    // reorder from a long-press that is only meant to reveal the pencil.
    var movedDuringDrag = false
    val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop.toFloat()

    fun dataIndex(id: Int): Int {
        labelNavIds[id]?.let { keyword -> return labels.indexOfFirst { it.keyword == keyword } }
        subfolderNavIds[id]?.let { mailboxId -> return subfolderDisplayOrder.indexOf(mailboxId) }
        return -1
    }

    fun rowCenter(view: View, id: Int): Float {
        val start = startIndices[view] ?: return view.top + view.height / 2f
        val data = dataIndex(id)
        if (data < 0) return view.top + view.height / 2f
        return view.top + (data - start) * view.height + view.height / 2f
    }

    fun reflowSection() {
        val dragged = draggedView ?: return
        sectionRows.forEach { (view, id) ->
            if (view === dragged) return@forEach
            val start = startIndices[view] ?: return@forEach
            val data = dataIndex(id)
            if (data < 0) return@forEach
            view.animate()
                .translationY((data - start) * view.height.toFloat())
                .setDuration(150)
                .start()
        }
    }

    val callback = object : ItemTouchHelper.Callback() {
        override fun isLongPressDragEnabled() = true
        override fun isItemViewSwipeEnabled() = false

        override fun getMovementFlags(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder
        ): Int {
            val id = itemIdOf(viewHolder) ?: return 0
            return if (labelNavIds.containsKey(id) || subfolderNavIds.containsKey(id))
                makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            else 0
        }

        // ItemTouchHelper finds candidates from row *layout* rects, but during a drag the
        // rows only move visually (translations); their layout slots stay put. Widen the
        // search box to the whole list so our chooseDropTarget can work with the visual
        // positions instead of missing the row that is visually next to the finger.
        override fun getBoundingBoxMargin() = rv.height

        // The default half-item threshold drops swap checks in a dead zone around the
        // dragged row's original slot, which is exactly where the finger is when coming
        // back from the other end. onMove's own guard already prevents needless swaps.
        override fun getMoveThreshold(viewHolder: RecyclerView.ViewHolder) = 0f

        override fun canDropOver(
            recyclerView: RecyclerView,
            current: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder
        ): Boolean {
            val fromId = itemIdOf(current) ?: return false
            val toId = itemIdOf(target) ?: return false
            return sameSection(fromId, toId)
        }

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder
        ): Boolean {
            val fromId = itemIdOf(viewHolder) ?: return false
            val toId = itemIdOf(target) ?: return false
            if (!sameSection(fromId, toId)) return false
            val from = dataIndex(fromId)
            val to = dataIndex(toId)
            // Only swap with the direct neighbour in the data order: one swap then moves
            // the row exactly one slot, which is what the visual offset math assumes.
            if (from < 0 || to < 0 || kotlin.math.abs(from - to) != 1) return false
            val selectedItem = viewHolder.itemView
            val selectedCenter = selectedItem.top + selectedItem.translationY +
                selectedItem.height / 2f
            val shouldBeAbove = selectedCenter < rowCenter(target.itemView, toId)
            val alreadyOrdered = if (shouldBeAbove) from < to else from > to
            if (alreadyOrdered) return false
            if (labelNavIds.containsKey(fromId)) {
                labels.add(to, labels.removeAt(from))
            } else {
                subfolderDisplayOrder.add(to, subfolderDisplayOrder.removeAt(from))
            }
            movedDuringDrag = true
            reflowSection()
            return true
        }

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || viewHolder == null) return
            viewHolder.itemView.performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS
            )
            draggedView = viewHolder.itemView
            lastDragDY = 0f
            movedDuringDrag = false
            dragMinDY = -Float.MAX_VALUE
            dragMaxDY = Float.MAX_VALUE

            val id = itemIdOf(viewHolder)
            val rows = mutableListOf<Pair<View, Int>>()
            if (id != null) {
                showDrawerEditPencil(id)
                for (i in 0 until rv.childCount) {
                    val child = rv.getChildAt(i)
                    val childId = itemIdOf(rv.getChildViewHolder(child)) ?: continue
                    if (sameSection(id, childId)) rows += child to childId
                }
            }
            rows.sortBy { it.first.top }
            sectionRows = rows
            startIndices = rows.associate { (view, rowId) -> view to dataIndex(rowId) }
            if (rows.isNotEmpty()) {
                val itemHeight = viewHolder.itemView.height
                val slack = itemHeight / 2f
                dragMinDY = rows.first().first.top - viewHolder.itemView.top - slack
                dragMaxDY = rows.last().first.bottom - itemHeight -
                    viewHolder.itemView.top + slack
                reflowSection()
            }
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            drawerDragEndedAt = android.os.SystemClock.uptimeMillis()
            dragMinDY = -Float.MAX_VALUE
            dragMaxDY = Float.MAX_VALUE
            saveLabels()
            saveSubfolderOrder()

            val id = itemIdOf(viewHolder)
            val start = startIndices[viewHolder.itemView]
            val data = id?.let { dataIndex(it) } ?: -1
            // A drag that ends where it started leaves the menu order untouched: only
            // the pencil has to be (re)attached, avoiding a full-drawer rebuild.
            val orderUnchanged = start != null && data >= 0 && start == data

            // Drop is instantaneous: no post-release animation. Rows keep their layout
            // slots during a drag, so the dragged row is the only thing still offset;
            // snapping it straight into its data-order slot and repainting
            // synchronously leaves no frame where a stale row position can show.
            val rows = sectionRows
            draggedView = null
            sectionRows = emptyList()
            startIndices = emptyMap()
            rows.forEach { (view, _) ->
                view.animate().cancel()
                view.translationY = 0f
            }
            if (orderUnchanged) {
                if (drawerEditPencil?.parent == null && movedDuringDrag) {
                    // The user reordered and came back: no pencil, so releasing does
                    // not relayout the row either.
                    hideDrawerEditPencil()
                } else {
                    attachDrawerEditPencilNow(viewHolder, recyclerView)
                }
            } else {
                // Rebind the menu and clear the drag offsets in the same UI-thread
                // pass. notifyDataSetChanged only marks the rows invalid: until the
                // RecyclerView layout runs, a draw would still paint the old content,
                // i.e. the dragged row flashing in its original slot. Force the rebind
                // through a synchronous measure+layout on the menu list so the next
                // draw already shows the new order.
                rebuildDrawerMenu()
                recyclerView.measure(
                    View.MeasureSpec.makeMeasureSpec(rv.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(rv.height, View.MeasureSpec.EXACTLY)
                )
                recyclerView.layout(rv.left, rv.top, rv.right, rv.bottom)
            }
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

        // No drop "recovery" slide back to the pre-drag slot; clearView snaps straight
        // to the new one.
        override fun getAnimationDuration(
            recyclerView: RecyclerView,
            animationType: Int,
            animateDx: Float,
            animateDy: Float
        ): Long = 0L

        override fun chooseDropTarget(
            selected: RecyclerView.ViewHolder,
            dropTargets: MutableList<RecyclerView.ViewHolder>,
            curX: Int,
            curY: Int
        ): RecyclerView.ViewHolder? {
            val selectedId = itemIdOf(selected) ?: return null
            val selectedData = dataIndex(selectedId)
            if (selectedData < 0) return null
            val selectedItem = selected.itemView
            val selectedCenter = selectedItem.top + selectedItem.translationY +
                selectedItem.height / 2f
            var best: RecyclerView.ViewHolder? = null
            var bestDistance = Float.MAX_VALUE
            for (target in dropTargets) {
                val targetId = itemIdOf(target) ?: continue
                val targetData = dataIndex(targetId)
                if (targetData < 0 || kotlin.math.abs(targetData - selectedData) != 1) continue
                val distance = kotlin.math.abs(selectedCenter - rowCenter(target.itemView, targetId))
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = target
                }
            }
            return best
        }

        // Keep the dragged row inside its own section (labels only travel within labels,
        // folders only within folders) while it follows the finger.
        override fun onChildDraw(
            c: android.graphics.Canvas,
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            dX: Float,
            dY: Float,
            actionState: Int,
            isCurrentlyActive: Boolean
        ) {
            val clampedDY = if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                dY.coerceIn(dragMinDY, dragMaxDY).also {
                    if (isCurrentlyActive) {
                        lastDragDY = it
                        if (kotlin.math.abs(it) > touchSlop) movedDuringDrag = true
                    }
                }
            } else dY
            super.onChildDraw(c, recyclerView, viewHolder, dX, clampedDY, actionState, isCurrentlyActive)
        }
    }
    labelDragHelper = ItemTouchHelper(callback).also { it.attachToRecyclerView(rv) }
}

internal fun MainActivity.saveSubfolderOrder() {
    val email = currentAccountEmail ?: return
    val arr = JSONArray().apply { subfolderDisplayOrder.forEach { put(it) } }
    getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        .edit().putString("subfolder_display_order_$email", arr.toString()).apply()
}

internal fun MainActivity.loadSubfolderOrder() {
    val email = currentAccountEmail ?: return
    val raw = getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        .getString("subfolder_display_order_$email", null) ?: return
    runCatching {
        subfolderDisplayOrder = (0 until JSONArray(raw).length())
            .map { JSONArray(raw).getString(it) }.toMutableList()
    }
}

internal fun MainActivity.attachMailSwipe() {
    val activity = this
    val callback =
            object :
                    ItemTouchHelper.SimpleCallback(
                            0,
                            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
                    ) {
                private val paint = Paint()

                override fun onMove(
                        rv: RecyclerView,
                        vh: RecyclerView.ViewHolder,
                        target: RecyclerView.ViewHolder
                ) = false

                override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float {
                    return 0.35f
                }

                /** Redundant swipe: e.g. Archive in a row that's already archived, Spam in a row that's already spam. */
                private fun isRedundant(action: MainActivity.SwipeAction, item: DisplayEmail): Boolean =
                    when (action) {
                        MainActivity.SwipeAction.ARCHIVE -> isArchivedEmail(item)
                        MainActivity.SwipeAction.MARK_SPAM -> isSpamEmail(item)
                        else -> false
                    }

                override fun getSwipeDirs(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                    val item = emails.getOrNull(vh.adapterPosition) ?: return super.getSwipeDirs(rv, vh)
                    var dirs = ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
                    if (isRedundant(getRightSwipeAction(), item)) dirs = dirs and ItemTouchHelper.RIGHT.inv()
                    if (isRedundant(getLeftSwipeAction(), item)) dirs = dirs and ItemTouchHelper.LEFT.inv()
                    return dirs
                }

                override fun getSwipeEscapeVelocity(defaultValue: Float): Float {
                    return Float.MAX_VALUE  // disabilita swipe da velocità — richiede rilascio dito
                }

                // While a row is being swiped horizontally, the pull-to-refresh
                // spinner must not appear at all.
                override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                    super.onSelectedChanged(viewHolder, actionState)
                    if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
                        mailSwipeRefresh.isEnabled = false
                        // Rows are transparent, so while the finger holds the row the touch
                        // state layer / window background shows through as a dark grey wash
                        // that only clears when the row is rebound on release. Paint the row
                        // opaque in the theme colour for the whole gesture instead.
                        viewHolder?.itemView?.let { row ->
                            row.isPressed = false
                            row.setBackgroundColor(rowBackgroundColor(viewHolder))
                        }
                    }
                }

                override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                    super.clearView(rv, vh)
                    mailSwipeRefresh.isEnabled = true
                    // Back to the bind-time background (transparent, or the selection tint).
                    vh.itemView.setBackgroundColor(
                        if (isRowSelected(vh)) darkenColor(getDialogBackgroundColor(), 0.85f)
                        else Color.TRANSPARENT
                    )
                }

                private fun isRowSelected(vh: RecyclerView.ViewHolder): Boolean {
                    val pos = vh.adapterPosition
                    val id = emails.getOrNull(pos)?.id ?: return false
                    return selectedEmails.contains(id)
                }

                /** Opaque backdrop for the swiped row: theme surface, or the selection tint. */
                private fun rowBackgroundColor(vh: RecyclerView.ViewHolder): Int =
                    if (isRowSelected(vh)) darkenColor(getDialogBackgroundColor(), 0.85f)
                    else getThemeBackgroundColor()

                override fun onChildDraw(
                        c: Canvas,
                        rv: RecyclerView,
                        vh: RecyclerView.ViewHolder,
                        dX: Float,
                        dY: Float,
                        state: Int,
                        active: Boolean
                ) {
                    val view = vh.itemView
                    val width = view.width.toFloat()
                    // Apply spring damping beyond 30% of item width
                    val maxSwipeDistance = width * 0.30f
                    val cappedDX = if (dX > 0) {
                        if (dX <= maxSwipeDistance) dX else maxSwipeDistance + (dX - maxSwipeDistance) * 0.2f
                    } else {
                        if (dX >= -maxSwipeDistance) dX else -maxSwipeDistance + (dX + maxSwipeDistance) * 0.2f
                    }

                    if (cappedDX != 0f) {
                        val action = if (cappedDX > 0) getRightSwipeAction() else getLeftSwipeAction()
                        val (colorRes, iconRes) = when (action) {
                            MainActivity.SwipeAction.DELETE -> Pair(ACTION_DELETE_HEX.toColorInt(), R.drawable.ic_lucide_trash)
                            MainActivity.SwipeAction.ARCHIVE -> Pair(ACTION_ARCHIVE_HEX.toColorInt(), R.drawable.ic_lucide_archive)
                            MainActivity.SwipeAction.MARK_READ -> Pair(currentAccentColor.toColorInt(), R.drawable.ic_lucide_eye)
                            MainActivity.SwipeAction.MARK_SPAM -> Pair(ACTION_SPAM_HEX.toColorInt(), R.drawable.ic_lucide_ban)
                        }
                        paint.color = colorRes

                        val itemHeight = view.bottom - view.top
                        val icon = ContextCompat.getDrawable(activity, iconRes)?.mutate()
                        icon?.setTint(Color.WHITE)
                        val intrinsicWidth = icon?.intrinsicWidth ?: 0
                        val intrinsicHeight = icon?.intrinsicHeight ?: 0

                        // Clip everything to the revealed strip: the icon stays
                        // "behind" the row and is uncovered progressively instead
                        // of popping in/out at a pixel threshold.
                        val iconTop = view.top + (itemHeight - intrinsicHeight) / 2
                        val iconBottom = iconTop + intrinsicHeight
                        c.save()
                        if (cappedDX > 0) {
                            c.clipRect(
                                    view.left.toFloat(),
                                    view.top.toFloat(),
                                    view.left + cappedDX,
                                    view.bottom.toFloat()
                            )
                            c.drawColor(colorRes)
                            val iconLeft = view.left + 48
                            icon?.setBounds(iconLeft, iconTop, iconLeft + intrinsicWidth, iconBottom)
                        } else {
                            c.clipRect(
                                    view.right + cappedDX,
                                    view.top.toFloat(),
                                    view.right.toFloat(),
                                    view.bottom.toFloat()
                            )
                            c.drawColor(colorRes)
                            val iconRight = view.right - 48
                            icon?.setBounds(iconRight - intrinsicWidth, iconTop, iconRight, iconBottom)
                        }
                        icon?.draw(c)
                        c.restore()
                    }
                    super.onChildDraw(c, rv, vh, cappedDX, dY, state, active)
                    // ItemTouchHelper lifts the dragged row (elevation = maxChildElevation + 1)
                    // while the finger is down. Rows have a transparent background, so that
                    // shadow shows *through* the row as a dark grey wash that only clears on
                    // release — most visible on the OLED/Iris themes. Flatten it every frame;
                    // the reveal strip is the swipe affordance, no shadow needed.
                    vh.itemView.elevation = 0f
                }

                override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                    val position = vh.adapterPosition
                    if (position !in emails.indices) return
                    val item = emails[position]
                    val action =
                            if (direction == ItemTouchHelper.RIGHT) getRightSwipeAction()
                            else getLeftSwipeAction()

                    val account = resolveAccountFor(item) ?: connectedAccount ?: return

                    // Drafts cannot be marked read or archived; cancel the swipe.
                    if (selectedFolder == R.id.nav_drafts &&
                        (action == MainActivity.SwipeAction.MARK_READ || action == MainActivity.SwipeAction.ARCHIVE)) {
                        emailAdapter.notifyItemChanged(position)
                        showThemedSnackbar("Not available for drafts")
                        return
                    }

                    // Deleting from Trash is permanent: confirm first, restoring the row meanwhile.
                    if (isTrashedEmail(item) && action == MainActivity.SwipeAction.DELETE) {
                        emailAdapter.notifyItemChanged(position)
                        confirmPermanentDelete(account, listOf(item.id))
                        return
                    }

                    // Archiving from the Favourites view keeps the email flagged, so it
                    // stays visible there (an email can be both favourited and archived).
                    // Snap the row back instead of removing it.
                    if (selectedFolder == R.id.nav_favourite && action == MainActivity.SwipeAction.ARCHIVE) {
                        emailAdapter.notifyItemChanged(position)
                        showThemedSnackbar("Moved to Archive")
                        lifecycleScope.launch {
                            try {
                                val archiveId = jmapClient.resolveMailboxIdByRole(account, "archive")
                                if (archiveId != null) jmapClient.setMailbox(account, item.id, archiveId)
                            } catch (e: Exception) {
                                Log.e(MainActivity.TAG,"Archive from favourites failed", e)
                            }
                        }
                        return
                    }

                    // 1. Optimistic local UI update
                    // Where the row goes, so the undo below knows what to reverse.
                    var undoTarget = 0
                    var undoMessage = ""
                    when (action) {
                        MainActivity.SwipeAction.DELETE, MainActivity.SwipeAction.ARCHIVE, MainActivity.SwipeAction.MARK_SPAM -> {
                            emails.removeAt(position)
                            emailAdapter.notifyItemRemoved(position)
                            updateEmptyState()
                            val targetNavId = when (action) {
                                MainActivity.SwipeAction.DELETE -> R.id.nav_trash
                                MainActivity.SwipeAction.ARCHIVE -> R.id.nav_archive
                                else -> -1 // MARK_SPAM: removals only
                            }
                            undoTarget = when (action) {
                                MainActivity.SwipeAction.DELETE -> R.id.nav_trash
                                MainActivity.SwipeAction.ARCHIVE -> R.id.nav_archive
                                else -> R.id.nav_spam
                            }
                            undoMessage = when (action) {
                                MainActivity.SwipeAction.DELETE -> "Moved to Trash"
                                MainActivity.SwipeAction.ARCHIVE -> "Moved to Archive"
                                else -> "Moved to Spam"
                            }
                            updateFolderCachesForMove(item, targetNavId)
                            saveEmailCache()
                        }
                        MainActivity.SwipeAction.MARK_READ -> {
                            item.seen = !item.seen
                            PendingMutations.markSeen(item.id, item.seen)
                            emailAdapter.notifyItemChanged(position)
                            saveEmailCache()
                        }
                    }

                    // 2. Asynchronous JMAP server update
                    val moveJob = lifecycleScope.launch {
                        try {
                            when (action) {
                                MainActivity.SwipeAction.DELETE -> {
                                    val trashId = jmapClient.resolveMailboxIdByRole(account, "trash")
                                    if (trashId != null) {
                                        jmapClient.setMailbox(account, item.id, trashId)
                                    }
                                }
                                MainActivity.SwipeAction.ARCHIVE -> {
                                    val archiveId = jmapClient.resolveMailboxIdByRole(account, "archive")
                                    if (archiveId != null) {
                                        jmapClient.setMailbox(account, item.id, archiveId)
                                    }
                                }
                                MainActivity.SwipeAction.MARK_READ -> {
                                    jmapClient.setSeen(account, item.id, item.seen)
                                }
                                MainActivity.SwipeAction.MARK_SPAM -> {
                                    jmapClient.setJunkKeyword(account, item.id, true)
                                    val spamId = jmapClient.resolveMailboxIdByRole(account, "junk")
                                    if (spamId != null) {
                                        jmapClient.setMailbox(account, item.id, spamId)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            // The server never applied it: drop the local override so the
                            // next sync puts the email back where it really is.
                            PendingMutations.forget(item.id)
                            Log.e(MainActivity.TAG,"Failed to perform optimistic swipe action $action on server", e)
                        }
                    }

                    // 3. Recovery path for the destructive actions: a mis-swipe otherwise
                    // relocates mail on the account with nothing to reverse it.
                    if (undoTarget != 0) {
                        emailsRecyclerView.hapticConfirm()
                        showUndoSnackbar(
                            message = undoMessage,
                            email = item,
                            row = position,
                            movedTo = undoTarget,
                            sourceNavId = sourceNavIdForUndo(),
                            wasSpam = action == MainActivity.SwipeAction.MARK_SPAM,
                            pendingMove = moveJob
                        )
                    }
                }
            }
    ItemTouchHelper(callback).attachToRecyclerView(emailsRecyclerView)
}

internal fun MainActivity.moveCategory(from: Int, to: Int) {
    if (to !in categoryOrder.indices) return
    val item = categoryOrder.removeAt(from)
    categoryOrder.add(to, item)
}

internal fun MainActivity.loadCategoryPreferences() {
    val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
    val savedOrder = prefs.getString(MainActivity.KEY_CATEGORY_ORDER, null)
    if (!savedOrder.isNullOrBlank()) {
        val parsed = savedOrder.split(",").mapNotNull { it.toIntOrNull() }
        if (parsed.size == categoryOrder.size && parsed.containsAll(categoryOrder)) {
            categoryOrder.clear()
            categoryOrder.addAll(parsed)
        }
    }
    categoryOrder.forEach { id ->
        val key = "category_name_$id"
        val saved = prefs.getString(key, null)
        if (!saved.isNullOrBlank()) {
            categoryNames[id] = saved
        } else {
            categoryNames[id] = getDefaultCategoryTitle(id)
        }
    }
}

internal fun MainActivity.saveCategoryPreferences() {
    val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
    val editor = prefs.edit()
    editor.putString(MainActivity.KEY_CATEGORY_ORDER, categoryOrder.joinToString(","))
    categoryOrder.forEach { id -> editor.putString("category_name_$id", categoryNames[id]) }
    editor.putString(MainActivity.KEY_SWIPE_RIGHT_ACTION, getRightSwipeAction().name)
    editor.putString(MainActivity.KEY_SWIPE_LEFT_ACTION, getLeftSwipeAction().name)
    editor.apply()
}

/**
 * Wholesale replacement of the visible rows. The adapter uses stable ids, so two rows
 * sharing an email id — or a swap landing while the previous item animations are still
 * running — makes RecyclerView try to re-attach a live child and crash with
 * "Called attach on a child which is not detached". Ending the animations and
 * deduplicating here keeps every caller safe.
 */
internal fun MainActivity.setVisibleEmails(rows: List<DisplayEmail>) {
    emailsRecyclerView.itemAnimator?.endAnimations()
    emails.clear()
    emails.addAll(rows.distinctBy { it.id })
    emailAdapter.notifyDataSetChanged()
}

internal fun MainActivity.updateEmailsList(rawList: List<DisplayEmail>) {
    // Paging fetches finish inside scroll callbacks, so this can land mid layout/scroll
    // pass; mutating the adapter's list there corrupts RecyclerView child state
    // ("Called attach on a child which is not detached"). Defer past the pass.
    if (emailsRecyclerView.isComputingLayout ||
        emailsRecyclerView.scrollState != RecyclerView.SCROLL_STATE_IDLE) {
        emailsRecyclerView.post { updateEmailsList(rawList) }
        return
    }
    // A fetch landed: allow the next scroll-triggered page load.
    isLoadingMore = false
    // While the demo inbox is on, real mail arriving from a push or a late fetch is ignored.
    if (DemoInbox.isEnabled(this) && rawList.any { !DemoInbox.isDemoId(it.id) }) return
    // Stable adapter ids derive from email ids: a duplicate id in the list
    // (e.g. multi-account label sync merging overlapping results) crashes
    // RecyclerView with "Called attach on a child which is not detached".
    val newList = rawList.distinctBy { it.id }
    val folderChanged = prevUpdateFolder != selectedFolder
    prevUpdateFolder = selectedFolder

    // Threaded view is what the adapter renders; baseEmails keeps the full flat
    // list for search. The diff compares old vs new *threaded* lists so it stays
    // consistent with the adapter's backing data.
    val display = buildThreadedView(newList)

    val diffResult = if (!folderChanged) {
        androidx.recyclerview.widget.DiffUtil.calculateDiff(
                object : androidx.recyclerview.widget.DiffUtil.Callback() {
                    override fun getOldListSize(): Int = emails.size
                    override fun getNewListSize(): Int = display.size
                    override fun areItemsTheSame(
                            oldItemPosition: Int,
                            newItemPosition: Int
                    ): Boolean {
                        return emails[oldItemPosition].id == display[newItemPosition].id
                    }
                    override fun areContentsTheSame(
                            oldItemPosition: Int,
                            newItemPosition: Int
                    ): Boolean {
                        val a = emails[oldItemPosition]
                        val b = display[newItemPosition]
                        return a.seen == b.seen &&
                                a.isFavorite == b.isFavorite &&
                                a.labels == b.labels &&
                                a.preview == b.preview &&
                                a.subject == b.subject &&
                                a.from == b.from &&
                                a.isThreadHeadRow == b.isThreadHeadRow &&
                                a.isThreadChildRow == b.isThreadChildRow &&
                                a.isThreadMoreRow == b.isThreadMoreRow &&
                                a.threadHiddenCount == b.threadHiddenCount &&
                                a.threadCount == b.threadCount
                    }
                }
        )
    } else null

    val firstChanged = emails.firstOrNull()?.id != display.firstOrNull()?.id
    baseEmails.clear()
    baseEmails.addAll(newList)

    // A background periodic sync landing while the user is searching must not blow
    // away their search results/scroll position. baseEmails/folderCache (source data
    // for search) are still refreshed above/by the caller — just re-run the active
    // filter instead of replacing `emails` with the plain folder view.
    if (isSearchActive) {
        if (!serverSearchShown) applySearchFilter(searchInput.text?.toString() ?: "")
        saveEmailCache()
        return
    }

    if (diffResult != null) {
        emails.clear()
        emails.addAll(display)
        diffResult.dispatchUpdatesTo(emailAdapter)
    } else {
        setVisibleEmails(display)
    }

    if (firstChanged) {
        emailsRecyclerView.post { emailsRecyclerView.scrollToPosition(0) }
    }

    saveEmailCache()

    updateEmptyState()

    if (pendingMailboxShow) {
        pendingMailboxShow = false
        showMailboxScreen(skipRefresh = true)
        loadingOverlay.animate()
            .alpha(0f)
            .setDuration(350)
            .withEndAction {
                loadingOverlay.visibility = View.GONE
                loadingOverlay.alpha = 1f
            }
            .start()
    }

    tryOpenPendingWidgetEmail()
}

internal fun MainActivity.applyFolderFilterAndRefresh() {
    // New folder starts at the first page again.
    emailLimit = JMapClient.DEFAULT_EMAIL_LIMIT
    isLoadingMore = false
    reachedFolderEnd = false
    folderQueryCount = 0
    val folderTitle = getCurrentMailboxTitle()
    supportActionBar?.title = folderTitle
    updateCustomTopBar(folderTitle, inMailbox = true)

    if (DemoInbox.isEnabled(this)) {
        startPeriodicSync() // cancels the running sync and stays idle in demo mode
        updateEmailsList(DemoInbox.emails(
            selectedFolder,
            currentAccountEmail.orEmpty(),
            labelsForAccount(currentAccountEmail.orEmpty()),
        ))
        return
    }

    val cached = folderCache[selectedFolder]
    if (cached != null) {
        updateEmailsList(cached)
    } else {
        emails.clear()
        emailAdapter.notifyDataSetChanged()
        emptyStateView.visibility = View.GONE
        emailsRecyclerView.visibility = View.GONE
        // Show the persisted offline snapshot immediately (works with no network);
        // the periodic sync below refreshes it once the network responds.
        loadOfflineCache(selectedFolder)
    }

    // A folder already confirmed this session is shown as-is: the poll below catches
    // changes, so switching back and forth no longer forces a round trip each time.
    startPeriodicSync(skipInitialRefresh = cached != null && isFolderSynced(selectedFolder))
}

internal fun MainActivity.cacheBucket(folderId: Int): String? {
    val scope = if (folderId == R.id.nav_unified_inbox) "unified"
        else connectedAccount?.email ?: return null
    // Subfolders use a stable server mailboxId so the cache survives app restarts
    // (the navId is dynamically generated and changes each session).
    val stableKey = subfolderNavIds[folderId]?.let { "subfolder_$it" }
    return if (stableKey != null) "$scope#$stableKey"
    else com.falseenvironment.jmapjolt.cache.EmailCacheStore.bucket(scope, folderId)
}

internal fun MainActivity.loadOfflineCache(folderId: Int) {
    val activity = this
    val bucket = cacheBucket(folderId) ?: return
    lifecycleScope.launch {
        val cached = runCatching {
            com.falseenvironment.jmapjolt.cache.EmailCacheStore.load(activity, bucket)
        }.getOrDefault(emptyList())
        // Skip if the user already switched folders or the network beat us to it.
        if (cached.isEmpty() || selectedFolder != folderId || emails.isNotEmpty()) return@launch
        folderCache[folderId] = cached
        // Straight off disk — nothing to write back.
        folderCache.markClean(folderId)
        updateEmailsList(cached)
    }
}

internal fun MainActivity.persistOfflineCache(folderId: Int, list: List<DisplayEmail>) {
    val activity = this
    val bucket = cacheBucket(folderId) ?: return
    lifecycleScope.launch {
        runCatching {
            com.falseenvironment.jmapjolt.cache.EmailCacheStore.save(activity, bucket, list)
        }
    }
}

internal fun MainActivity.getFolderRole(navId: Int): String? =
    when (navId) {
        R.id.nav_sent -> "sent"
        R.id.nav_drafts -> "drafts"
        R.id.nav_spam -> "junk"
        R.id.nav_trash -> "trash"
        R.id.nav_archive -> "archive"
        else -> null
    }

internal fun MainActivity.toggleSelection(id: String) {
    val wasEmpty = selectedEmails.isEmpty()
    if (selectedEmails.contains(id)) {
        selectedEmails.remove(id)
    } else {
        selectedEmails.add(id)
    }
    // Entering or leaving selection mode is a mode change; tick so it is felt.
    if (wasEmpty != selectedEmails.isEmpty()) emailsRecyclerView.hapticHeavy()
    updateSelectionBar()
    val pos = emails.indexOfFirst { it.id == id }
    if (pos >= 0) emailAdapter.notifyItemChanged(pos) else emailAdapter.notifyDataSetChanged()
}

internal fun MainActivity.updateSelectionBar() {
    if (selectedEmails.isEmpty()) {
        searchBarContainer.visibility = View.VISIBLE
        selectionBarContainer.visibility = View.GONE
    } else {
        searchBarContainer.visibility = View.GONE
        selectionBarContainer.visibility = View.VISIBLE
        selectionCountText.text = "${selectedEmails.size} selected"
        val allSeen = selectedEmails.all { id -> emails.find { it.id == id }?.seen == true }
        selectionReadBtn.contentDescription = if (allSeen) "Mark Unread" else "Mark Read"
        // In Archive — and for archived/trashed hits in search — the action button
        // restores the email to the Inbox instead of archiving it.
        val anyRestorable = selectedEmails.any { id ->
            emails.find { it.id == id }?.let { isRestorableEmail(it) } == true
        }
        if (anyRestorable) {
            selectionArchiveBtn.setImageResource(R.drawable.ic_lucide_archive_restore)
            selectionArchiveBtn.contentDescription = "Move to Inbox"
        } else {
            selectionArchiveBtn.setImageResource(R.drawable.ic_lucide_archive)
            selectionArchiveBtn.contentDescription = "Archive"
        }
    }
}

internal fun MainActivity.setupSelectionBarListeners() {
    selectionCloseBtn.setOnClickListener { clearSelection() }
    selectionArchiveBtn.setOnClickListener {
        // performAction resolves archive vs. move-to-Inbox per email (mixed search selections).
        performAction("archive")
    }
    selectionDeleteBtn.setOnClickListener { performAction("delete") }
    selectionReadBtn.setOnClickListener { performAction("toggleRead") }
    selectionMoreBtn.setOnClickListener { performAction("more") }

    searchBarMenuIcon.setOnClickListener {
        if (drawerToggle.isDrawerIndicatorEnabled) drawerLayout.openDrawer(GravityCompat.START)
        else handleNavigationClick()
    }

    searchBarTitle.setOnClickListener { activateSearch() }

    searchInput.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            val query = s?.toString() ?: ""
            searchClearBtn.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
            // The search bar is shared with Settings/Calendar/Contacts, where filtering
            // the (hidden) mail list looked like nothing happened. As soon as the user
            // actually types, move to the inbox so the results are on screen.
            if (query.isNotEmpty()) enterMailboxForSearch()
            applySearchFilter(query)
            scheduleServerSearch(query)
        }
        override fun afterTextChanged(s: android.text.Editable?) {}
    })
    searchInput.setOnEditorActionListener { _, actionId, event ->
        val isEnterKey = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER
        if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
            actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE || isEnterKey) {
            hideKeyboard()
            true
        } else false
    }

    searchClearBtn.setOnClickListener { deactivateSearch() }
}

internal fun MainActivity.clearSelection() {
    val positions = selectedEmails.mapNotNull { id ->
        emails.indexOfFirst { it.id == id }.takeIf { it >= 0 }
    }
    selectedEmails.clear()
    updateSelectionBar()
    positions.forEach { emailAdapter.notifyItemChanged(it) }
}

internal fun MainActivity.removeEmailsAnimated(ids: Collection<String>) {
    val idSet = ids.toSet()
    for (i in emails.indices.reversed()) {
        if (emails[i].id in idSet) {
            emails.removeAt(i)
            emailAdapter.notifyItemRemoved(i)
        }
    }
    baseEmails.removeAll { it.id in idSet }
    updateEmptyState()
}

internal fun MainActivity.applyOptimisticFavorite(
    list: List<DisplayEmail>,
    isFavFolder: Boolean
): List<DisplayEmail> {
    if (optimisticFavorite.isEmpty()) return list
    // Drop overrides the server has already caught up with.
    list.forEach { e -> if (optimisticFavorite[e.id] == e.isFavorite) optimisticFavorite.remove(e.id) }
    if (isFavFolder) {
        val idsInList = list.map { it.id }.toSet()
        optimisticFavorite.entries.removeAll { (id, fav) -> !fav && id !in idsInList }
    }
    if (optimisticFavorite.isEmpty()) return list
    var result = list.map { e ->
        val ov = optimisticFavorite[e.id]
        if (ov != null && ov != e.isFavorite) e.copy(isFavorite = ov) else e
    }
    if (isFavFolder) result = result.filter { optimisticFavorite[it.id] != false }
    return result
}


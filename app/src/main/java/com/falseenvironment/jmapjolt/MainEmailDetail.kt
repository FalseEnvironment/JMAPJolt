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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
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

internal fun MainActivity.setupEmailDetailView() {
    val activity = this
    val dp = resources.displayMetrics.density
    val barHeight = (60 * dp).toInt()
    // FrameLayout so the action row is a top overlay over the content: hiding it never
    // reflows the WebView (no flicker) and leaves the email background (no grey gap).
    emailDetailContainer =
            EmailDetailContainer(this).apply {
                id = View.generateViewId()
                visibility = View.GONE
                topZoneHeight = barHeight
                onSwipeDrag = { dx -> onDetailSwipeDrag(dx) }
                onSwipeEnd = { dx, vx -> onDetailSwipeEnd(dx, vx) }
                layoutParams =
                        FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                        )
                // Exposed while a detail swipe drags the body sideways, so it must be the
                // theme surface — a fixed grey flashed under the drag on every theme.
                setBackgroundColor(getThemeBackgroundColor())
            }
    // Content column sits below the overlay bar via a top inset equal to the bar height.
    detailBody =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, barHeight, 0, 0)
            }
    detailBarHeight = barHeight
    // Pinned Gmail-style header: subject + star on top, then sender/date with
    // "to me" expander, reply and an overflow menu for the remaining actions.
    val headerWrap =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(getThemeToolbarColor())
                minimumHeight = barHeight
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setPadding((16 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt())
            }
    detailHeaderRow = headerWrap
    detailFrom =
            TextView(this).apply {
                setTextColor(tokens.textPrimary)
                typeRole(TextRole.Body)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                maxWidth = (resources.displayMetrics.widthPixels * 0.52f).toInt()
            }

    fun detailActionIcon(iconRes: Int, desc: String, onClick: (DisplayEmail) -> Unit): ImageView =
            ImageView(this).apply {
                setImageResource(iconRes)
                contentDescription = desc
                val sz = (48 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                val p = (13 * dp).toInt()
                setPadding(p, p, p, p)
                scaleType = ImageView.ScaleType.FIT_CENTER
                isClickable = true
                isFocusable = true
                background = ContextCompat.getDrawable(
                    activity,
                    android.util.TypedValue().also {
                        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
                    }.resourceId
                )
                setOnClickListener { currentDetailEmail?.let(onClick) }
            }

    detailReplyButton = detailActionIcon(R.drawable.ic_lucide_reply, "Reply") { startReply(it) }
    // Legacy action icons now live in the overflow menu; views kept for the tinting code.
    detailForwardButton = detailActionIcon(R.drawable.ic_lucide_forward, "Forward") { startForward(it) }
    detailArchiveButton = detailActionIcon(R.drawable.ic_lucide_archive, "Archive") { archiveDetailEmail(it) }
    detailTrashButton = detailActionIcon(R.drawable.ic_lucide_trash, "Delete") { trashDetailEmail(it) }
    detailMoveButton = detailActionIcon(R.drawable.ic_lucide_folder_input, "Move to") { moveDetailEmail(it) }
    detailStarButton = detailActionIcon(R.drawable.ic_lucide_star, "Favorite") { toggleDetailFavorite(it) }
    detailMoreButton = detailActionIcon(R.drawable.ic_lucide_more_vertical, "More") { showDetailOverflowMenu() }
    // Row of labels next to the star button
    detailLabelRowView = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        background = ContextCompat.getDrawable(
            activity,
            android.util.TypedValue().also {
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
            }.resourceId
        )
        setOnClickListener { currentDetailEmail?.let { showLabelPicker(listOf(it.id)) } }
        val p = (4 * dp).toInt()
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
            it.marginStart = (4 * dp).toInt()
        }
        repeat(3) {
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_lucide_tag)
                val sz = (20 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).also { it.marginEnd = (2 * dp).toInt() }
                scaleType = ImageView.ScaleType.FIT_CENTER
            })
        }
        addView(TextView(activity).apply {
            text = "+"
            typeRole(TextRole.Body)
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
                it.marginEnd = (2 * dp).toInt()
            }
        })
        visibility = View.GONE
    }

    // Row 1: subject + favorite star.
    detailSubject = TextView(this).apply {
        typeRole(TextRole.Title)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    headerWrap.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        addView(detailSubject)
        addView(detailLabelRowView)
        addView(detailStarButton)
    })

    // Row 2: sender (bold) + relative date in gray, "to me" expander below;
    // reply and overflow pinned at the right.
    detailDate = TextView(this).apply {
        typeRole(TextRole.Xs)
        setTextColor(tokens.textMuted)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).also { it.marginStart = (8 * dp).toInt() }
    }
    detailToText = TextView(this).apply {
        typeRole(TextRole.Xs)
        setTextColor(tokens.textMuted)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setOnClickListener { showDetailAddressDialog() }
    }
    val senderCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(detailFrom)
            addView(detailDate)
        })
        addView(detailToText)
    }
    headerWrap.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).also { it.topMargin = (6 * dp).toInt() }
        addView(senderCol)
        addView(detailReplyButton)
        addView(detailTrashButton)
        addView(detailMoreButton)
    })


    // Weighted spacer: when the body is shorter than the viewport (fillViewport stretches
    // detailBody to viewport height) this absorbs the slack and pushes the attachment
    // footer to the bottom. For tall bodies there is no slack, so attachments follow content.
    detailBody.addView(View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
    })
    detailScroll = androidx.core.widget.NestedScrollView(this).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(detailBody)
    }
    // Scroll-linked collapse: the header follows the page 1:1 — it slides up
    // exactly as much as the page scrolls (fading out on the way) and slides
    // back in the same gradual way on any upward scroll. No snap animation.
    detailScroll.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
        val max = detailBarHeight.toFloat()
        if (max <= 0f) return@setOnScrollChangeListener
        detailBarOffset = (detailBarOffset + (scrollY - oldScrollY)).coerceIn(0f, max)
        if (scrollY <= 0) detailBarOffset = 0f
        detailHeaderRow.translationY = -detailBarOffset
        detailHeaderRow.alpha = 1f - detailBarOffset / max
    }
    emailDetailContainer.addView(detailScroll)
    emailDetailContainer.addView(headerWrap)
    mailboxContainer.addView(emailDetailContainer)
    startDetailWebViewStartup()
}

/**
 * Warms the WebView engine on a background thread. The instance itself is built on the
 * main thread only after the callback, so launch never pays the first-WebView startup.
 */
private fun MainActivity.startDetailWebViewStartup() {
    val worker = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "webview-startup").apply { isDaemon = true }
    }
    val executor = java.util.concurrent.Executor { task ->
        worker.execute {
            try {
                task.run()
            } catch (e: Throwable) {
                // The library submits its startup task unguarded: an uncaught throw
                // here would kill the process on devices with no usable provider.
                runOnUiThread { onDetailWebViewStartupFailed(e) }
            }
        }
    }
    try {
        WebViewCompat.startUpWebView(
            applicationContext,
            WebViewStartUpConfig.Builder(executor).build(),
            object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) {
                    runOnUiThread {
                        detailWebViewStartupDone = true
                        purgeWebViewCacheOnce()
                        val pending = pendingDetailEmail
                        pendingDetailEmail = null
                        if (pending != null) showEmailDetail(pending, pendingDetailFromSwipe)
                    }
                }

                override fun onError(error: WebViewStartupException) {
                    runOnUiThread { onDetailWebViewStartupFailed(error) }
                }
            },
        )
    } catch (e: Throwable) {
        onDetailWebViewStartupFailed(e)
    }
}

private fun MainActivity.onDetailWebViewStartupFailed(error: Throwable) {
    if (detailWebViewStartupFailed) return
    detailWebViewStartupFailed = true
    pendingDetailEmail = null
    Log.w(MainActivity.TAG, "WebView startup failed (${error::class.java.simpleName})")
    if (mailboxContainer.visibility == View.VISIBLE) {
        showThemedSnackbar(getString(R.string.detail_webview_unavailable))
    }
}

/**
 * Creates the body WebView on first use. The engine has been warmed asynchronously, so
 * this is only the per-instance cost.
 */
internal fun MainActivity.ensureDetailWebView(): Boolean {
    if (hasDetailWebView()) return true
    if (!detailWebViewStartupDone) return false
    detailWebView = buildDetailWebView()
    detailBody.addView(detailWebView, 0)
    return true
}

/**
 * Builds the detail body WebView. Kept in one place so a renderer death can replace the
 * dead instance with an identical one instead of reusing it.
 */
internal fun MainActivity.buildDetailWebView(): android.webkit.WebView {
    val act = this
    return android.webkit.WebView(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setBackgroundColor(getThemeBackgroundColor())
        overScrollMode = View.OVER_SCROLL_NEVER
        isNestedScrollingEnabled = false
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        EmailWebView.harden(
            this,
            { EmailWebView.isImageLoadingEnabled(act) },
            act::showLinkConfirmationDialog,
            onPageFinished = {
                detailRetryView?.visibility = View.GONE
                // Late layout changes (fonts, images) can leave a wrap_content measure
                // stale; one more pass after the page is done keeps the body tall enough.
                post { requestLayout() }
            },
            onRendererGone = { act.onDetailRendererGone() },
        )
    }
}

/**
 * The renderer is dead: that instance is unusable, so drop it and put a fresh one in the
 * same slot. The body shows a tap-to-reload row until the user asks for the page again.
 */
private fun MainActivity.onDetailRendererGone() {
    val dead = detailWebView
    (dead.parent as? ViewGroup)?.removeView(dead)
    dead.destroy()
    detailWebView = buildDetailWebView()
    detailBody.addView(detailWebView, 0)
    showDetailRendererRetry()
}

private fun MainActivity.showDetailRendererRetry() {
    val view = detailRetryView ?: run {
        val pad = (24 * resources.displayMetrics.density).toInt()
        TextView(this).apply {
            text = getString(R.string.detail_renderer_gone)
            setTextColor(tokens.accentOnGround(currentAccentColor.toColorInt()))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
            isClickable = true
            isFocusable = true
            background = ContextCompat.getDrawable(
                this@showDetailRendererRetry,
                android.R.attr.selectableItemBackground
            )
            setOnClickListener { retryDetailWebView() }
        }.also {
            detailRetryView = it
            detailBody.addView(it, 1, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
    }
    view.visibility = View.VISIBLE
    view.announceForAccessibility(view.text)
}

private fun MainActivity.retryDetailWebView() {
    detailRetryView?.visibility = View.GONE
    val email = currentDetailEmail ?: return
    detailWebView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    detailWebView.loadEmailHtml(detailHtml(email))
}

/** Same rule for the swipe preview: destroy the dead pair and let the next swipe rebuild it. */
private fun MainActivity.onPreviewRendererGone() {
    detailPreviewWebView?.let { dead ->
        (dead.parent as? ViewGroup)?.removeView(dead)
        dead.destroy()
    }
    detailPreviewWebView = null
    detailPreviewPanel?.let { panel ->
        (panel.parent as? ViewGroup)?.removeView(panel)
    }
    detailPreviewPanel = null
    detailPreviewKey = null
}

internal fun MainActivity.detailSwipeTarget(forward: Boolean): DisplayEmail? {
    val current = currentDetailEmail ?: return null
    val idx = emails.indexOfFirst { it.id == current.id }
    if (idx < 0) return null
    return if (forward) emails.getOrNull(idx + 1) else emails.getOrNull(idx - 1)
}

internal fun MainActivity.ensureDetailPreviewPanel(): LinearLayout {
    detailPreviewPanel?.let { return it }
    val act = this
    val wv = android.webkit.WebView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        overScrollMode = View.OVER_SCROLL_NEVER
        EmailWebView.harden(
            this,
            { EmailWebView.isImageLoadingEnabled(act) },
            onRendererGone = { act.onPreviewRendererGone() },
        )
    }
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(0, detailBarHeight, 0, 0)
        visibility = View.GONE
        // Painted before the first preview load so no default surface flashes.
        setBackgroundColor(getThemeBackgroundColor())
        // The preview is display-only: swallow touches while it briefly overlays.
        setOnTouchListener { _, _ -> true }
        addView(wv)
    }
    // Above detailBody, below the pinned header row.
    emailDetailContainer.addView(panel, 1)
    detailPreviewPanel = panel
    detailPreviewWebView = wv
    return panel
}

/** The document to render for [email], built once and cached: the sanitiser is main-thread work. */
internal fun MainActivity.detailHtml(email: DisplayEmail): String {
    if (email.fullBody.isBlank()) return buildSkeletonHtml()
    val key = "$currentTheme|$currentAccentColor|${email.id}|${email.fullBody.length}"
    detailHtmlCache.get(key)?.let { return it }
    return buildHtmlContent(email.fullBody).also { detailHtmlCache.put(key, it) }
}

/**
 * Builds the documents for the neighbours while the detail is idle, so the first swipe in
 * either direction finds them cached instead of sanitising them on the first touch move.
 */
internal fun MainActivity.warmDetailNeighbours() {
    if (detailSwipeAnimating || !isShowingEmailDetail) return
    val cur = currentDetailEmail ?: return
    val idx = emails.indexOfFirst { it.id == cur.id }
    if (idx < 0) return
    val neighbours =
            listOfNotNull(emails.getOrNull(idx + 1), emails.getOrNull(idx - 1))
                    .filter { it.fullBody.isNotBlank() }
    if (neighbours.isEmpty()) return
    // Create the preview WebView here too: building one on the first touch move is a stall
    // of its own. It stays hidden and loads nothing until a swipe asks for it.
    ensureDetailPreviewPanel()
    // One document at a time: a heavy body must not block the main thread twice in a row.
    detailHtml(neighbours[0])
    if (neighbours.size > 1) {
        detailWebView.post {
            if (!detailSwipeAnimating && isShowingEmailDetail) detailHtml(neighbours[1])
        }
    }
}

internal fun MainActivity.prepareDetailPreview(target: DisplayEmail, forward: Boolean) {
    // The body length is part of the key: a prefetched body landing after the preview was
    // built from the cached (or empty) one must force a reload instead of a stale skeleton.
    val key = "${target.id}:$forward:${target.fullBody.length}"
    if (detailPreviewKey == key) return
    detailPreviewKey = key
    val panel = ensureDetailPreviewPanel()
    val wv = detailPreviewWebView ?: return
    // Same surface as the real detail body: the preview is what the finger drags in,
    // so a fixed grey here reads as the wrong background on Iris/OLED until release.
    panel.setBackgroundColor(getThemeBackgroundColor())
    // Transparent like the real detail WebView (see showEmailDetail): an opaque WebView
    // paints its own dark-mode surface (#121212) over the theme colour while dragging.
    wv.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    wv.settings.blockNetworkImage = !EmailWebView.isImageLoadingEnabled(this)
    wv.loadEmailHtml(detailHtml(target))
}

internal fun MainActivity.onDetailSwipeDrag(dx: Float) {
    if (detailSwipeAnimating) return
    val forward = dx < 0
    val target = detailSwipeTarget(forward)
    val resistance = if (target == null) 0.25f else 1f
    detailBody.translationX = dx * resistance
    val w = detailBody.width.toFloat().takeIf { it > 0 }
        ?: resources.displayMetrics.widthPixels.toFloat()
    if (target != null) {
        prepareDetailPreview(target, forward)
        detailPreviewPanel?.let {
            it.visibility = View.VISIBLE
            it.alpha = 1f
            it.translationX = dx + if (forward) w else -w
        }
    } else {
        detailPreviewPanel?.visibility = View.GONE
        detailPreviewKey = null
    }
}

internal fun MainActivity.onDetailSwipeEnd(dx: Float, velocityX: Float) {
    if (detailSwipeAnimating) return
    val w = detailBody.width.toFloat().takeIf { it > 0 }
        ?: resources.displayMetrics.widthPixels.toFloat()
    val dp = resources.displayMetrics.density
    val forward = dx < 0
    val target = detailSwipeTarget(forward)
    val flung = kotlin.math.abs(velocityX) > 800 * dp &&
        (velocityX < 0) == forward  // fling must match the drag direction
    val shouldComplete = target != null && (kotlin.math.abs(dx) > w * 0.30f || flung)

    if (!shouldComplete) {
        detailBody.animate()
            .translationX(0f)
            .setDuration(240)
            .setInterpolator(android.view.animation.OvershootInterpolator(0.8f))
            .start()
        detailPreviewPanel?.let { p ->
            if (p.visibility == View.VISIBLE) {
                p.animate()
                    .translationX(if (forward) w else -w)
                    .setStartDelay(0)
                    .setDuration(240)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                    .withEndAction { p.visibility = View.GONE; detailPreviewKey = null }
                    .start()
            }
        }
        return
    }

    detailSwipeAnimating = true
    val exitX = if (forward) -w else w
    prepareDetailPreview(target ?: return, forward)
    val panel = ensureDetailPreviewPanel().also {
        it.visibility = View.VISIBLE
        // Pure fling with no drag events yet: start from fully off-screen.
        if (detailBody.translationX == 0f) it.translationX = if (forward) w else -w
    }
    // Continue at roughly the finger's speed: duration from remaining distance.
    val remaining = kotlin.math.abs(exitX - detailBody.translationX)
    val exitDuration = (remaining / w * 220).toLong().coerceIn(90, 220)
    panel.animate()
        .translationX(0f)
        .setStartDelay(0)
        .setDuration(exitDuration)
        .setInterpolator(android.view.animation.LinearInterpolator())
        .start()
    detailBody.animate()
        .translationX(exitX)
        .setStartDelay(0)
        .setDuration(exitDuration)
        .setInterpolator(android.view.animation.LinearInterpolator())
        .withEndAction {
            detailBody.translationX = 0f
            showEmailDetail(target, fromSwipe = true)
            // Keep the preview overlaid while the real WebView paints the same
            // content underneath, then fade it away: no skeleton flash, no gap.
            panel.animate()
                .alpha(0f)
                .setStartDelay(140)
                .setDuration(160)
                .withEndAction {
                    panel.visibility = View.GONE
                    panel.alpha = 1f
                    detailPreviewKey = null
                    detailSwipeAnimating = false
                    detailWebView.postDelayed({ warmDetailNeighbours() }, 250)
                }
                .start()
        }
        .start()
}

internal fun MainActivity.showDetailOverflowMenu() {
    val email = currentDetailEmail ?: return
    val inArchive = selectedFolder == R.id.nav_archive
    val inSpam = isSpamEmail(email)
    val items = mutableListOf(
        if (inArchive) "Unarchive" else getString(R.string.swipe_action_archive),
        "Forward",
        "Move to",
        "Label",
        if (inSpam) "Not spam" else "Spam"
    )
    val icons = mutableListOf(
        if (inArchive) R.drawable.ic_lucide_archive_restore else R.drawable.ic_lucide_archive,
        R.drawable.ic_lucide_forward,
        R.drawable.ic_lucide_folder_input,
        R.drawable.ic_lucide_tag,
        R.drawable.ic_lucide_ban
    )
    // Debug-only: exercise onRenderProcessGone without waiting for the system to kill
    // the renderer under memory pressure.
    val killIndex: Int
    val crashIndex: Int
    if (BuildConfig.DEBUG) {
        killIndex = items.size
        items += "Kill renderer (debug)"
        icons += R.drawable.ic_lucide_ban
        crashIndex = items.size
        items += "Crash renderer (debug)"
        icons += R.drawable.ic_lucide_info
    } else {
        killIndex = -1
        crashIndex = -1
    }
    showSettingsDropdown(detailMoreButton, items, -1, icons = icons) { idx ->
        when (idx) {
            0 -> if (inArchive) unarchiveDetailEmail(email) else archiveDetailEmail(email)
            1 -> startForward(email)
            2 -> moveDetailEmail(email)
            3 -> showLabelPicker(listOf(email.id))
            4 -> if (inSpam) unmarkSpamDetailEmail(email) else markSpamDetailEmail(email)
            else -> if (BuildConfig.DEBUG) {
                when (idx) {
                    killIndex -> if (hasDetailWebView()) detailWebView.loadUrl("chrome://kill")
                    crashIndex -> if (hasDetailWebView()) detailWebView.loadUrl("chrome://crash")
                }
            }
        }
    }
}

internal fun MainActivity.updateDetailLabelIcon() {
    if (!isDetailLabelRowViewInit) return
    val email = currentDetailEmail ?: return
    val rowLabels = labelsOf(email)
    val owned = ownsEmail(email)
    // Not owned: labels are read-only. Show a single gray tag as a disabled
    // affordance (tapping routes through the guarded picker → "switch account").
    val grayTint = tokens.textMuted
    if (rowLabels.isEmpty() && owned) {
        detailLabelRowView.visibility = View.GONE
        return
    }
    detailLabelRowView.visibility = View.VISIBLE
    for (i in 0..2) {
        val iv = detailLabelRowView.getChildAt(i) as ImageView
        val l = rowLabels.getOrNull(i)
        when {
            l != null -> {
                iv.visibility = View.VISIBLE
                iv.imageTintList = ColorStateList.valueOf(
                    if (owned) l.colorHex.toColorInt() else grayTint
                )
            }
            // No labels but not owned → one gray tag at slot 0 as the locked affordance.
            i == 0 && !owned -> {
                iv.visibility = View.VISIBLE
                iv.imageTintList = ColorStateList.valueOf(grayTint)
            }
            else -> iv.visibility = View.GONE
        }
    }
    (detailLabelRowView.getChildAt(3) as TextView).apply {
        visibility = if (rowLabels.size > 3) View.VISIBLE else View.GONE
        setTextColor(tokens.textSecondary)
    }
}

internal fun MainActivity.unarchiveDetailEmail(email: DisplayEmail) {
    val activity = this
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    updateFolderCachesForInbox(email)
    closeEmailDetail()
    removeEmailsAnimated(listOf(email.id))
    saveEmailCache()
    showThemedSnackbar("Moved to Inbox")
    lifecycleScope.launch {
        try {
            val inboxId = resolveMailboxIdByRole(acc, "inbox")
            if (inboxId != null) {
                jmapClient.setMailbox(acc, email.id, inboxId)
                BackgroundEmailSyncReceiver.addToBaseline(activity, acc.email, listOf(email.id))
            }
        } catch (e: Exception) {
            PendingMutations.forget(email.id)
            Log.e(MainActivity.TAG,"detail unarchive failed", e)
        }
    }
}

internal fun MainActivity.syncDetailHeaderHeight() {
    detailHeaderRow.post {
        val h = detailHeaderRow.height
        if (h > 0 && !detailBarHidden) {
            detailBarHeight = h
            detailBody.setPadding(0, h, 0, 0)
            detailPreviewPanel?.setPadding(0, h, 0, 0)
            emailDetailContainer.topZoneHeight = h
        }
    }
}

internal fun MainActivity.showDetailAddressDialog() {
    val email = currentDetailEmail ?: return
    val dp = resources.displayMetrics.density
    val textColor = tokens.textPrimary
    val subColor = tokens.textSecondary

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val ph = (16 * dp).toInt()
        val pv = (12 * dp).toInt()
        setPadding(ph, pv, ph, pv)
        minimumWidth = (220 * dp).toInt()
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14 * dp
            setColor(getDialogBackgroundColor())
        }
        elevation = 8 * dp
    }
    fun row(label: String, value: String) {
        card.addView(TextView(this).apply {
            text = label
            typeRole(TextRole.Xs)
            letterSpacing = 0.08f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(subColor)
        })
        card.addView(TextView(this).apply {
            text = value
            typeRole(TextRole.Sm)
            setTextColor(textColor)
            setTextIsSelectable(true)
            maxWidth = (resources.displayMetrics.widthPixels * 0.75f).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).also { it.bottomMargin = (8 * dp).toInt() }
        })
    }
    row("FROM", listOf(email.from, email.fromEmail).filter { it.isNotBlank() }.distinct().joinToString(" · "))
    row("TO", email.toEmail.ifBlank { email.accountEmail.ifBlank { "me" } })
    if (email.receivedAt > 0) {
        row("DATE", java.text.DateFormat.getDateTimeInstance(
            java.text.DateFormat.LONG, java.text.DateFormat.SHORT, java.util.Locale.ENGLISH
        ).format(java.util.Date(email.receivedAt)))
    }

    val pw = android.widget.PopupWindow(
        card,
        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        true
    ).apply {
        elevation = 10 * dp
        isOutsideTouchable = true
    }
    pw.showAsDropDown(detailToText, 0, (4 * dp).toInt())
    // MD3 menu motion: scale-in from the anchor corner with a fade.
    card.alpha = 0f
    card.scaleX = 0.86f
    card.scaleY = 0.78f
    card.post {
        card.pivotX = card.width * 0.15f
        card.pivotY = 0f
        card.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(200)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2.5f))
            .start()
    }
}

internal fun MainActivity.looksLikeHtml(body: String): Boolean = MainActivity.HTML_MARKUP_REGEX.containsMatchIn(body)

internal fun MainActivity.buildSkeletonHtml(): String {
    val bg = tokens.background.toCssHex()
    val base = tokens.skeletonBase.toCssHex()
    val shine = tokens.skeletonShine.toCssHex()
    return """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><style>
*{margin:0;padding:0;box-sizing:border-box}
body{background:$bg;padding:20px}
.s{background:linear-gradient(90deg,$base 25%,$shine 50%,$base 75%);background-size:300% 100%;animation:sh 1.4s infinite;border-radius:6px;height:13px;margin-bottom:14px}
.w100{width:100%}.w85{width:85%}.w70{width:70%}.w55{width:55%}.w40{width:40%}.w30{width:30%}
.gap{height:24px}
@keyframes sh{0%{background-position:100% 0}100%{background-position:-100% 0}}
</style></head><body>
<div class="s w85"></div>
<div class="s w70"></div>
<div class="s w100"></div>
<div class="gap"></div>
<div class="s w100"></div>
<div class="s w85"></div>
<div class="s w55"></div>
<div class="gap"></div>
<div class="s w100"></div>
<div class="s w70"></div>
<div class="s w100"></div>
<div class="s w40"></div>
<div class="gap"></div>
<div class="s w85"></div>
<div class="s w30"></div>
</body></html>"""
}

/**
 * Shrink-to-fit for fixed-width email layouts.
 *
 * Emails authored around a 600px table overflow a phone viewport. The CSS in
 * [buildHtmlContent] keeps the reading column centred, but CSS alone cannot
 * scale an arbitrary fixed-width layout to the available width. This script
 * measures the natural content width, then scales the whole body wrapper down
 * when needed. The negative margins compensate for the fact that a CSS
 * transform does not change the layout box, so the WebView's `wrap_content`
 * height shrinks with the visible content instead of leaving a blank tail.
 */
private val EMAIL_FIT_SCRIPT = """
(function () {
  var wrap = document.getElementById('jj-fit');
  if (!wrap) return;
  var pending = 0;
  function fit() {
    pending = 0;
    wrap.style.width = '100%';
    wrap.style.transform = 'none';
    wrap.style.marginRight = '0px';
    wrap.style.marginBottom = '0px';
    var body = document.body;
    if (!body) return;
    var cs = window.getComputedStyle(body);
    var avail = body.clientWidth
      - (parseFloat(cs.paddingLeft) || 0)
      - (parseFloat(cs.paddingRight) || 0);
    if (!(avail > 0)) return;
    var content = wrap.scrollWidth;
    if (!(content > avail + 1)) return;
    var scale = avail / content;
    wrap.style.width = content + 'px';
    var height = wrap.getBoundingClientRect().height;
    wrap.style.transformOrigin = 'top left';
    wrap.style.transform = 'scale(' + scale + ')';
    wrap.style.marginRight = (avail - content) + 'px';
    wrap.style.marginBottom = (height * (scale - 1)).toFixed(2) + 'px';
  }
  function schedule() {
    if (pending) return;
    pending = window.requestAnimationFrame(function () {
      pending = window.requestAnimationFrame(fit);
    });
  }
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', schedule);
  } else {
    schedule();
  }
  window.addEventListener('load', schedule);
  window.addEventListener('resize', schedule);
  if (document.fonts && document.fonts.ready && document.fonts.ready.then) {
    document.fonts.ready.then(schedule).catch(schedule);
  }
  Array.prototype.forEach.call(document.images || [], function (img) {
    img.addEventListener('load', schedule);
    img.addEventListener('error', schedule);
  });
})();
""".trimIndent()

/** Put the email body's children in one block so [EMAIL_FIT_SCRIPT] can measure and scale them. */
private fun wrapEmailBody(html: String): String {
    if (html.contains("id=\"jj-fit\"")) return html
    val open = Regex("<body(?=[\\s/>])[^>]*>", RegexOption.IGNORE_CASE).find(html) ?: return html
    val start = open.range.last + 1
    val close = Regex("</body\\s*>", RegexOption.IGNORE_CASE).find(html, start)
    return if (close != null) {
        html.substring(0, start) +
            "<div id=\"jj-fit\">" +
            html.substring(start, close.range.first) +
            "</div>" +
            html.substring(close.range.first)
    } else {
        html.substring(0, start) + "<div id=\"jj-fit\">" + html.substring(start) + "</div>"
    }
}

private fun insertBeforeBodyEnd(html: String, insertion: String): String {
    val close = Regex("</body\\s*>", RegexOption.IGNORE_CASE).find(html)
    return if (close != null) {
        html.substring(0, close.range.first) + insertion + html.substring(close.range.first)
    } else {
        html + insertion
    }
}

internal fun MainActivity.buildHtmlContent(rawBodyIn: String, subject: String = ""): String {
    // Inline cid: images are shown as attachment cards below the body; strip the in-body
    // <img src="cid:..."> tags so a broken-image placeholder is not rendered in the content.
    val rawBody = rawBodyIn.replace(
        Regex("<img\\b[^>]*\\bsrc\\s*=\\s*[\"']cid:[^>]*>", RegexOption.IGNORE_CASE), ""
    )
    val isDark = tokens.isDark
    val bgColor = tokens.background.toCssHex()
    val textColor = tokens.textPrimary.toCssHex()
    val linkColor = currentAccentColor

    // Shared reading column, modelled on Bulwark's email viewer: 14px base type at
    // 100% text scale, centred at 720px on wide screens (tablets/landscape). The
    // fixed-width overflow itself is handled by EMAIL_FIT_SCRIPT; the caps below
    // only stop a single oversized image/table from forcing the whole mail to
    // shrink, which is the same split Bulwark uses.
    val readingCss = """
        html{-webkit-text-size-adjust:100%;text-size-adjust:100%}
        html,body{overflow-x:hidden}
        /* Templates that pin body/#bodyTable to height:100% collapse the
           root scroller to the viewport height when combined with a wrap_content WebView:
           the document measures a few px tall and the body scrolls inside an invisible
           box. Let the root grow with its content instead. */
        html,body{height:auto!important}
        body{margin-left:auto!important;margin-right:auto!important;max-width:720px!important;padding:16px;box-sizing:border-box;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;font-size:14px;line-height:1.6;word-wrap:break-word;overflow-wrap:break-word}
        img:not([style*="max-width"]){max-width:100%!important}
        img[style*="max-width"]{max-width:100%}
        img{height:auto!important}
        table:not([style*="max-width"]){max-width:100%!important}
        table[style*="max-width"]{max-width:100%}
        table{table-layout:auto;overflow-wrap:break-word}
        td,th{overflow-wrap:break-word}
        pre{white-space:pre-wrap;word-wrap:break-word}
    """.trimIndent()

    // Subject is rendered inside the scrollable WebView content so it scrolls away,
    // while the action row above stays pinned. It shares the column's own padding.
    val subjectHeading = if (subject.isNotBlank())
        "<div style=\"font-size:18px;font-weight:700;color:$textColor;padding:14px 0 6px;line-height:1.3\">" +
            android.text.TextUtils.htmlEncode(subject) + "</div>"
    else ""

    val darkCss = if (isDark) """
        <style id="jj-dark">
        html,body{background-color:$bgColor!important;color:$textColor!important}
        *:not(img):not(svg):not(video){background-color:transparent!important;color:$textColor!important;border-color:#444!important}
        a,a *{color:$linkColor!important}
        table{background-color:$bgColor!important}
        td,th,tr{background-color:transparent!important;color:$textColor!important}
        img{filter:brightness(.9) contrast(1.05)}
        </style>
    """.trimIndent() else ""

    // Override quote/blockquote left bar to use the theme accent color (was grey),
    // detached a few px from the edge. Applies at display-time to ALL emails,
    // including ones already received with grey bars baked into their HTML.
    val accentQuoteCss = """
        <style id="jj-accent-quote">
        .quoted-html-island{border-left-color:$currentAccentColor!important;margin-left:4px!important}
        blockquote{border-left:3px solid $currentAccentColor!important;margin-left:4px!important;padding-left:12px!important}
        details.jj-quote-collapse{margin:6px 0}
        details.jj-quote-collapse>summary{display:flex;align-items:center;gap:7px;color:$currentAccentColor;cursor:pointer;font-size:13px;font-weight:600;padding:5px 0;list-style:none;-webkit-user-select:none;user-select:none}
        details.jj-quote-collapse>summary::-webkit-details-marker{display:none}
        details.jj-quote-collapse>summary .jj-fav{width:14px;height:14px;border-radius:50%;background:$currentAccentColor;flex:0 0 auto;opacity:.85}
        details.jj-quote-collapse>summary .jj-chev{display:inline-block;transition:transform .15s ease;flex:0 0 auto}
        details.jj-quote-collapse[open]>summary .jj-chev{transform:rotate(90deg)}
        details.jj-quote-collapse>summary .jj-lbl::after{content:"Show quoted message"}
        details.jj-quote-collapse[open]>summary .jj-lbl::after{content:"Hide quoted message"}
        </style>
    """.trimIndent()

    val isFullDoc = rawBody.contains("<html", ignoreCase = true)
    val isFragment = !isFullDoc && looksLikeHtml(rawBody)
    val document = if (isFullDoc) {
        val body = collapseDeepQuotes(sanitizeEmailHtml(rawBody))
        var html = body
        // The sanitizer strips <meta>, but an email's <style> may still contain the
        // word "viewport"; test for the actual tag so the document always gets one.
        val viewportRegex = Regex(
            "<meta\\b[^>]*\\bname\\s*=\\s*[\"']?viewport[\"']?[^>]*>",
            RegexOption.IGNORE_CASE
        )
        if (!viewportRegex.containsMatchIn(html)) {
            val viewport = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=3.0\">"
            html = insertAfterOpeningTag(html, "head", viewport)
                ?: insertAfterOpeningTag(html, "html", viewport)
                ?: (viewport + html)
        }
        // Insert the subject right after the opening <body> tag (fallback: prepend).
        if (subjectHeading.isNotEmpty()) {
            html = insertAfterOpeningTag(html, "body", subjectHeading) ?: (subjectHeading + html)
        }
        val layoutCss = "<style id=\"jj-reading\">html{background-color:$bgColor}$readingCss</style>"
        if (isDark) html
            .replaceFirst("<html", "<html style=\"background-color:$bgColor\"", ignoreCase = true)
            .replaceFirst("</head>", "<meta name=\"color-scheme\" content=\"dark\">$layoutCss$darkCss$accentQuoteCss</head>", ignoreCase = true)
            .replaceFirst("<body", "<body style=\"background-color:$bgColor;color:$textColor\"", ignoreCase = true)
        else html.let { doc ->
            if (doc.contains("</head>", ignoreCase = true))
                doc.replaceFirst("</head>", "$layoutCss$accentQuoteCss</head>", ignoreCase = true)
            else doc.replaceFirst("<body", "$layoutCss$accentQuoteCss<body", ignoreCase = true)
        }
    } else if (isFragment) {
        // HTML fragment (no <html> root, e.g. JMAP htmlBody parts or this app's replies).
        // Wrap it in a styled document and render as HTML instead of escaping the markup.
        val body = collapseDeepQuotes(sanitizeEmailHtml(rawBody))
        val colorScheme = if (isDark) "dark" else "light"
        "<html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=3.0\"><meta name=\"color-scheme\" content=\"$colorScheme\">$darkCss$accentQuoteCss<style>$readingCss\nbody{color:$textColor;background:$bgColor;font-family:-apple-system,sans-serif}\na{color:$linkColor}</style></head><body>$subjectHeading$body</body></html>"
    } else {
        // Plain text: escape HTML entities, then style quoted lines (lines starting with ">")
        val quoteColor = tokens.textSecondary.toCssHex()
        val escaped = rawBody
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        val lines = escaped.split("\n").joinToString("<br>") { line ->
            if (line.trimStart().startsWith("&gt;"))
                "<span style=\"color:$quoteColor\">$line</span>"
            else
                line
        }
        "<html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=3.0\">$darkCss$accentQuoteCss<style>$readingCss\nbody{color:$textColor;background:$bgColor;font-family:-apple-system,sans-serif}</style></head><body>$subjectHeading$lines</body></html>"
    }

    // JavaScript is enabled in the shared WebView only for the generated fit
    // script. The sanitizer already removes email scripts and handlers; the CSP
    // narrows execution to this document's nonce as a second layer, so even a
    // sanitizer bypass cannot run code that the email smuggled in.
    val nonce = java.util.UUID.randomUUID().toString().replace("-", "")
    val csp = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; " +
        "img-src https: data:; style-src 'unsafe-inline'; script-src 'nonce-$nonce'; " +
        "base-uri 'none'; form-action 'none'\">"
    val withFit = wrapEmailBody(document)
    val secured = insertAfterOpeningTag(withFit, "head", csp)
        ?: insertAfterOpeningTag(withFit, "html", csp)
        ?: (csp + withFit)
    return insertBeforeBodyEnd(secured, "<script nonce=\"$nonce\">$EMAIL_FIT_SCRIPT</script>")
}

/** Thin receiver-bound wrapper over the top-level [collapseDeepQuotes]. */
internal fun MainActivity.collapseDeepQuotes(html: String, threshold: Int = 4): String =
    com.falseenvironment.jmapjolt.collapseDeepQuotes(html, threshold)

internal fun MainActivity.updateDetailStarIcon(isFavorite: Boolean) {
    val color = if (isFavorite) currentAccentColor.toColorInt() else tokens.textSecondary
    detailStarButton.imageTintList = ColorStateList.valueOf(color)
}

internal fun MainActivity.toggleDetailFavorite(email: DisplayEmail) {
    val newFav = !email.isFavorite
    email.isFavorite = newFav
    emails.find { it.id == email.id }?.isFavorite = newFav
    baseEmails.find { it.id == email.id }?.isFavorite = newFav
    optimisticFavorite[email.id] = newFav
    updateFolderCachesForFavorite(email.copy(), newFav)
    updateDetailStarIcon(newFav)
    detailStarButton.animateTap()
    // Only one row changed: a targeted rebind avoids re-running favicon
    // jobs and bind allocations for every visible row.
    val changedPos = emails.indexOfFirst { it.id == email.id }
    if (changedPos >= 0) emailAdapter.notifyItemChanged(changedPos)
    else emailAdapter.notifyDataSetChanged()
    saveEmailCache()
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    lifecycleScope.launch {
        try { jmapClient.setFavorite(acc, email.id, newFav) }
        catch (e: Exception) { Log.e(MainActivity.TAG,"detail star failed", e) }
    }
}

internal fun MainActivity.archiveDetailEmail(email: DisplayEmail) {
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    val row = emails.indexOfFirst { it.id == email.id }.coerceAtLeast(0)
    val source = sourceNavIdForUndo()
    updateFolderCachesForMove(email, R.id.nav_archive)
    closeEmailDetail()
    removeEmailsAnimated(listOf(email.id))
    saveEmailCache()
    val moveJob = lifecycleScope.launch {
        try {
            val archiveId = resolveOrCreateArchive(acc)
            if (archiveId != null) jmapClient.setMailbox(acc, email.id, archiveId)
        } catch (e: Exception) {
            PendingMutations.forget(email.id)
            Log.e(MainActivity.TAG,"detail archive failed", e)
        }
    }
    showUndoSnackbar("Moved to Archive", email, row, R.id.nav_archive, source, pendingMove = moveJob)
}

internal fun MainActivity.markSpamDetailEmail(email: DisplayEmail) {
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    val row = emails.indexOfFirst { it.id == email.id }.coerceAtLeast(0)
    val source = sourceNavIdForUndo()
    updateFolderCachesForMove(email, R.id.nav_spam)
    closeEmailDetail()
    removeEmailsAnimated(listOf(email.id))
    saveEmailCache()
    val moveJob = lifecycleScope.launch {
        try {
            jmapClient.setJunkKeyword(acc, email.id, true)
            val junkId = jmapClient.resolveMailboxIdByRole(acc, "junk")
            if (junkId != null) jmapClient.setMailbox(acc, email.id, junkId)
        } catch (e: Exception) {
            PendingMutations.forget(email.id)
            Log.e(MainActivity.TAG, "detail mark spam failed", e)
        }
    }
    showUndoSnackbar("Moved to Spam", email, row, R.id.nav_spam, source,
        wasSpam = true, pendingMove = moveJob)
}

internal fun MainActivity.unmarkSpamDetailEmail(email: DisplayEmail) {
    val activity = this
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    updateFolderCachesForInbox(email)
    closeEmailDetail()
    removeEmailsAnimated(listOf(email.id))
    saveEmailCache()
    showThemedSnackbar("Moved to Inbox")
    lifecycleScope.launch {
        try {
            jmapClient.setJunkKeyword(acc, email.id, false)
            val inboxId = jmapClient.resolveMailboxIdByRole(acc, "inbox")
            if (inboxId != null) {
                jmapClient.setMailbox(acc, email.id, inboxId)
                BackgroundEmailSyncReceiver.addToBaseline(activity, acc.email, listOf(email.id))
            }
        } catch (e: Exception) {
            PendingMutations.forget(email.id)
            Log.e(MainActivity.TAG, "detail unmark spam failed", e)
        }
    }
}

internal fun MainActivity.trashDetailEmail(email: DisplayEmail) {
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    // Deleting from Trash is permanent.
    if (isTrashedEmail(email)) {
        closeEmailDetail()
        confirmPermanentDelete(acc, listOf(email.id))
        return
    }
    val row = emails.indexOfFirst { it.id == email.id }.coerceAtLeast(0)
    val source = sourceNavIdForUndo()
    updateFolderCachesForMove(email, R.id.nav_trash)
    closeEmailDetail()
    removeEmailsAnimated(listOf(email.id))
    saveEmailCache()
    val moveJob = lifecycleScope.launch {
        try {
            val trashId = jmapClient.resolveMailboxIdByRole(acc, "trash")
            if (trashId != null) jmapClient.setMailbox(acc, email.id, trashId)
        } catch (e: Exception) {
            PendingMutations.forget(email.id)
            Log.e(MainActivity.TAG,"detail trash failed", e)
        }
    }
    showUndoSnackbar("Moved to Trash", email, row, R.id.nav_trash, source, pendingMove = moveJob)
}

internal fun MainActivity.moveDetailEmail(email: DisplayEmail) {
    val acc = resolveAccountFor(email) ?: connectedAccount ?: return
    val ids = listOf(email.id)
    val excludedRoles = buildList {
        add("drafts"); add("trash")
        if (selectedFolder == R.id.nav_inbox || selectedFolder == R.id.nav_unified_inbox) add("inbox")
        // Favorites live in the inbox already: moving there would be a no-op.
        if (selectedFolder == R.id.nav_favourite) add("inbox")
    }
    fun present(mailboxes: List<JMapClient.MailboxInfo>) {
        val filtered = mailboxes.filter { it.role?.lowercase() !in excludedRoles }
        // Stay on the email while picking; leave it only once a folder is chosen.
        if (filtered.isNotEmpty())
            showMoveLabelPicker(filtered, ids, null, setOf("sent"), onPicked = { closeEmailDetail() })
    }
    val cached = mailboxCache
    if (cached != null) {
        present(cached)
        lifecycleScope.launch {
            runCatching { jmapClient.fetchMailboxes(acc) }.getOrNull()?.let { mailboxCache = it }
        }
    } else {
        val activity = this
        lifecycleScope.launch {
            val mailboxes = try {
                jmapClient.fetchMailboxes(acc)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // No cached list to fall back on: say so instead of opening an empty picker.
                activity.showThemedSnackbar(AuthError.describe(activity, e))
                null
            }
            if (mailboxes != null) {
                mailboxCache = mailboxes
                present(mailboxes)
            }
        }
    }
}

internal fun MainActivity.closeEmailDetail() {
    markSeenJob?.cancel()
    // Hard-clear WebView immediately so next open starts blank
    if (hasDetailWebView()) {
        detailWebView.stopLoading()
        detailWebView.loadEmailHtml("")
    }
    currentDetailEmail = null
    emailDetailContainer.animateScreenOutBack()
    mailSwipeRefresh.visibility = View.VISIBLE
    fabCompose.animateFabIn()
    isShowingEmailDetail = false
    refreshBottomNav()
    // Back into search keeps the search bar in "back-arrow" mode: the hamburger would
    // otherwise appear over the active query and hide the way out of search.
    setDrawerIndicator(!isSearchActive)
    supportActionBar?.setDisplayHomeAsUpEnabled(false)
    drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
    drawerToggle.syncState()
    applyNavIconTint(topBarContentColor())
    updateCustomTopBar(getCurrentMailboxTitle(), inMailbox = true)
    if (isSearchActive) searchChipsScroll.visibility = View.VISIBLE
}


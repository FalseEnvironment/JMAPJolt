package com.falseenvironment.jmapjolt

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.text.format.DateUtils
import android.util.Log
import android.util.LruCache
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.toColorInt
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.request.crossfade
import coil3.request.transformations
import coil3.transform.CircleCropTransformation
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Row background: accent tint while selected, over the theme's press ripple.
 * Rebuilt per bind because a background created once in the view holder was wiped by
 * the bind (transparent or flat colour), so rows had no pressed state at all; and the
 * old selection tint was `background * 0.85`, which is black on the OLED theme.
 */
internal fun MainActivity.emailRowBackground(selected: Boolean): Drawable {
    val ripple = ColorStateList.valueOf(tokens.stateLayer())
    if (!selected) {
        return RippleDrawable(ripple, ColorDrawable(Color.TRANSPARENT), null)
    }
    // Rounded selection card inset from its neighbours. The custom drawable
    // reports no padding, so the inset is visual only and never shifts the row.
    val density = resources.displayMetrics.density
    val insetX = (2 * density).toInt()
    val insetY = (2 * density).toInt()
    val radius = 16 * density
    val accent = currentAccentColor.toColorInt()
    return RippleDrawable(
        ripple,
        InsetRoundedDrawable(tokens.accentSoft(accent), insetX, insetY, radius),
        InsetRoundedDrawable(Color.WHITE, insetX, insetY, radius),
    )
}

/** A rounded, inset fill used as a row background; contributes no view padding. */
private class InsetRoundedDrawable(
    color: Int,
    private val insetX: Int,
    private val insetY: Int,
    private val radius: Float,
) : Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        .apply { this.color = color }
    private val card = android.graphics.RectF()

    override fun draw(canvas: android.graphics.Canvas) {
        val bounds = bounds
        card.set(
            (bounds.left + insetX).toFloat(),
            (bounds.top + insetY).toFloat(),
            (bounds.right - insetX).toFloat(),
            (bounds.bottom - insetY).toFloat(),
        )
        canvas.drawRoundRect(card, radius, radius, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    override fun getPadding(padding: android.graphics.Rect): Boolean {
        padding.set(0, 0, 0, 0)
        return false
    }
}

internal class EmailAdapter(private val activity: MainActivity) : RecyclerView.Adapter<EmailAdapter.EmailHolder>() {

    // Code extraction runs regexes over subject + preview; keep the result for the
    // adapter's lifetime instead of repeating it on every scroll rebind.
    private val verificationCodeCache = LruCache<String, String>(128)

    private fun verificationCodeFor(item: DisplayEmail): String? {
        val key = "${item.id}|${item.subject.length}:${item.subject.hashCode()}|" +
            "${item.preview.length}:${item.preview.hashCode()}"
        val cached = verificationCodeCache.get(key)
        if (cached != null) return cached.ifEmpty { null }
        val code = VerificationCode.find(item.subject, item.preview).orEmpty()
        verificationCodeCache.put(key, code)
        return code.ifEmpty { null }
    }

    init {
        // Stable ids let RecyclerView match rows across full rebinds
        // (notifyDataSetChanged), avoiding flicker and needless rebinds.
        setHasStableIds(true)
    }

    // 64-bit FNV-1a over the JMAP id: String.hashCode() is only 32-bit and a
    // collision between two different ids in the same list (e.g. the cross-folder
    // union built for search) crashes RecyclerView when stable IDs are enabled
    // ("Called attach on a child which is not detached").
    override fun getItemId(position: Int): Long {
        var h = -3750763034362895579L
        for (c in activity.emails[position].id) {
            h = (h xor c.code.toLong()) * 1099511628211L
        }
        return h
    }

    companion object {
        /** Partial-rebind marker: only the avatar needs repainting. */
        const val PAYLOAD_AVATAR = "avatar"
    }

    /**
     * Rebinds only the rows whose email id is in [ids]. Row count and positions must be
     * unchanged — callers that add/remove/reorder rows still need a full refresh.
     */
    fun notifyItemsChangedByIds(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val set = if (ids is Set<String>) ids else ids.toSet()
        activity.emails.forEachIndexed { i, e -> if (e.id in set) notifyItemChanged(i) }
    }

    // Cached preference: reading SharedPreferences on every onBindViewHolder
    // costs a map lookup + potential lock per row while scrolling.
    var loadFaviconsEnabled: Boolean = activity
        .getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        .getBoolean("load_favicons", false)

    @android.annotation.SuppressLint("ResourceType")
    inner class EmailHolder(root: ViewGroup) : RecyclerView.ViewHolder(root) {
        val colorStrip: android.view.View = root.findViewById(20)
        val chevron: TextView = root.findViewById(30)
        val threadPill: LinearLayout = root.findViewById(31)
        val contentLayout: LinearLayout = root.findViewById(32)
        val threadPillText: TextView = root.findViewById(33)
        val starButton: ImageView = root.findViewById(7)
        val avatarContainer: FrameLayout = root.findViewById(9)
        val avatar: TextView = root.findViewById(5)
        val avatarImage: ImageView = root.findViewById(8)
        val labelRow: LinearLayout = root.findViewById(21)
        val senderText: TextView = root.findViewById(11)
        val title: TextView = root.findViewById(1)   // subject
        val subtitle: TextView = root.findViewById(2) // preview
        val dateText: TextView = root.findViewById(6)
        val unreadDot: android.view.View = root.findViewById(34)
        val codeChip: TextView = root.findViewById(40)
    }

    @android.annotation.SuppressLint("ResourceType")
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EmailHolder {
        val dp = parent.context.resources.displayMetrics.density
        val root = FrameLayout(activity).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val contentLayout = LinearLayout(activity).apply {
            id = 32
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding((12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
        }

        // Conversation chevron (slim ›) — placed to the right of the favicon;
        // rotates 90° when expanded. Hidden for non-thread rows. Toggles thread.
        val chevron = TextView(activity).apply {
            id = 30
            text = "›"
            textSize = 22f
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                (16 * dp).toInt(), (44 * dp).toInt()
            ).apply { marginStart = (4 * dp).toInt(); topMargin = (1 * dp).toInt() }
            visibility = android.view.View.GONE
        }

        // Account color strip (left edge, 3dp wide, slightly rounded) - positioned overlay start
        val colorStrip = android.view.View(activity).apply {
            id = 20
            layoutParams = FrameLayout.LayoutParams((3 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.START
                topMargin = (12 * dp).toInt()
                bottomMargin = (12 * dp).toInt()
                marginStart = (4 * dp).toInt()
            }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 999 * dp
            }
            visibility = android.view.View.GONE
        }
        root.addView(contentLayout)
        root.addView(colorStrip)

        // Avatar circle — 44dp (meets 44pt touch target)
        val avatarSize = (44 * dp).toInt()
        val avatarContainer = FrameLayout(activity).apply {
            id = 9
            layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize)
                .apply { topMargin = (1 * dp).toInt() }
        }
        val avatar = TextView(activity).apply {
            id = 5
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeRole(TextRole.Title)
            setTypeface(null, Typeface.BOLD)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val avatarImage = ImageView(activity).apply {
            id = 8
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        avatarContainer.addView(avatar)
        avatarContainer.addView(avatarImage)

        // Text column
        val textWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins((12 * dp).toInt(), 0, (4 * dp).toInt(), 0) }
        }
        val senderTv = TextView(activity).apply {
            id = 11
            typeRole(TextRole.Sm)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            letterSpacing = 0.01f
        }
        val subjectTv = TextView(activity).apply {
            id = 1
            typeRole(TextRole.Md)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (2 * dp).toInt() }
            letterSpacing = 0.005f
        }
        val previewTv = TextView(activity).apply {
            id = 2
            typeRole(TextRole.Sm)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (2 * dp).toInt() }
        }
        // One-time code from a sign-in mail: a compact chip that copies it on tap.
        // It renders 28dp tall; the 48dp touch target is added with a TouchDelegate
        // in onBindViewHolder so the row does not grow like a button.
        val copyIcon = androidx.core.content.ContextCompat
            .getDrawable(activity, R.drawable.ic_lucide_copy)?.mutate()
        copyIcon?.setBounds(0, 0, (14 * dp).toInt(), (14 * dp).toInt())
        val codeChip = TextView(activity).apply {
            id = 40
            typeRole(TextRole.Xs)
            setTypeface(null, Typeface.BOLD)
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            minHeight = (28 * dp).toInt()
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            compoundDrawablePadding = (6 * dp).toInt()
            setCompoundDrawablesRelative(null, null, copyIcon, null)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (4 * dp).toInt() }
            isClickable = true
            isFocusable = true
            visibility = android.view.View.GONE
        }
        // Conversation pill (count + chat icon, accent). Placed in the date row so
        // it aligns with the date, just like a normal email's date line.
        val threadPill = LinearLayout(activity).apply {
            id = 31
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (1 * dp).toInt(), (6 * dp).toInt(), (1 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = (6 * dp).toInt() }
            visibility = android.view.View.GONE
            addView(TextView(activity).apply {
                id = 33
                typeRole(TextRole.Xs)
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = (3 * dp).toInt() }
            })
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_lucide_reply)
                val sz = (12 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                scaleType = ImageView.ScaleType.FIT_CENTER
            })
        }
        textWrap.addView(senderTv)
        textWrap.addView(subjectTv)
        textWrap.addView(previewTv)
        textWrap.addView(codeChip)

        // Right column: date and star stacked, both pinned top-right. No weight,
        // so the star keeps the same position under the date on every row.
        val rightWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val dText = TextView(activity).apply {
            id = 6
            typeRole(TextRole.Xs)
            maxLines = 1
            setSingleLine()
            gravity = Gravity.END
            letterSpacing = 0.01f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // Up to 3 label tag icons (plus a "+" overflow marker) left of the time.
        val labelRowView = LinearLayout(activity).apply {
            id = 21
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        repeat(3) {
            labelRowView.addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_lucide_tag)
                val sz = (14 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                    .apply { marginEnd = (4 * dp).toInt() }
                scaleType = ImageView.ScaleType.FIT_CENTER
                visibility = android.view.View.GONE
            })
        }
        labelRowView.addView(TextView(activity).apply {
            text = "+"
            typeRole(TextRole.Xs)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = (4 * dp).toInt() }
            visibility = android.view.View.GONE
        })
        // Child index 4: account-color dot. Shown only in the unified inbox so the
        // user can tell which account a row's labels belong to.
        labelRowView.addView(ImageView(activity).apply {
            val sz = (8 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
                .apply { marginEnd = (4 * dp).toInt() }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.GRAY)
            }
            visibility = android.view.View.GONE
        })
        // Child index 5: origin-folder badge, shown only during search for rows
        // pulled from a subfolder (tints to that folder's assigned color).
        labelRowView.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_lucide_folder)
            val sz = (14 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
                .apply { marginEnd = (4 * dp).toInt() }
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = android.view.View.GONE
        })
        // Child index 6: trash status badge, shown only during search for rows
        // pulled from the Trash folder.
        labelRowView.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_lucide_trash)
            val sz = (14 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
                .apply { marginEnd = (4 * dp).toInt() }
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = ColorStateList.valueOf(
                com.google.android.material.color.MaterialColors.getColor(
                    activity, androidx.appcompat.R.attr.colorError, Color.RED
                )
            )
            visibility = android.view.View.GONE
        })
        val dateRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (4 * dp).toInt() }
            addView(threadPill)
            addView(labelRowView)
            // Unread marker: small accent dot right before the time.
            addView(android.view.View(activity).apply {
                id = 34
                val sz = (UNREAD_DOT_SIZE_DP * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                    .apply { marginEnd = (5 * dp).toInt() }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                }
                visibility = android.view.View.GONE
            })
            addView(dText)
        }
        val starPad = (14 * dp).toInt()
        val starBtn = ImageView(activity).apply {
            id = 7
            setImageResource(R.drawable.ic_lucide_star)
            val starSize = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(starSize, starSize)
            // Keep the 48dp hit target but push the visible glyph to the right edge.
            setPadding((24 * dp).toInt(), starPad, (4 * dp).toInt(), starPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        rightWrap.addView(dateRow)
        rightWrap.addView(starBtn)

        contentLayout.addView(avatarContainer)
        contentLayout.addView(chevron)
        contentLayout.addView(textWrap)
        contentLayout.addView(rightWrap)
        return EmailHolder(root)
    }

    override fun getItemCount(): Int = activity.emails.size


    /**
     * Paints the 44dp avatar circle: selection check, contact photo, favicon or
     * letter. Split out of onBindViewHolder so the contact index landing after the
     * first rows are drawn can repaint just the avatars (see [PAYLOAD_AVATAR]).
     */
    private fun bindAvatar(holder: EmailHolder, item: DisplayEmail) {
        val isSelected = activity.selectedEmails.contains(item.id)
        val bg = android.graphics.drawable.GradientDrawable()
        bg.shape = android.graphics.drawable.GradientDrawable.OVAL
        holder.itemView.background = activity.emailRowBackground(isSelected)

        if (isSelected) {
            bg.setColor(activity.currentAccentColor.toColorInt())
            holder.avatar.text = ""
            holder.avatarImage.tag = null
            val selPad = (7 * holder.itemView.resources.displayMetrics.density).toInt()
            holder.avatarImage.setPadding(selPad, selPad, selPad, selPad)
            holder.avatarImage.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            // load() via Coil cancels any in-flight favicon request on this view
            holder.avatarImage.load(R.drawable.ic_lucide_check) { crossfade(false) }
            holder.avatarImage.imageTintList = ColorStateList.valueOf(activity.getOnAccentColor())
            holder.avatarImage.visibility = android.view.View.VISIBLE
        } else {
            holder.avatarImage.imageTintList = null
            holder.avatarImage.setPadding(0, 0, 0, 0)
            val letter =
                    if (item.from.isNotBlank()) item.from.first().uppercaseChar().toString()
                    else "?"

            val domain =
                    item.fromEmail.substringAfter("@", "").ifEmpty {
                        EMAIL_IN_TEXT_REGEX
                                .find(item.from)
                                ?.value
                                ?.substringAfter("@")
                                ?: ""
                    }
            val normalizedDomain = if (domain.isNotEmpty()) FaviconRepository.getRootDomain(domain.lowercase()) else ""

            val hashKey = if (normalizedDomain.isNotEmpty()) normalizedDomain else item.from
            val hash = hashKey.hashCode()
            val hue = kotlin.math.abs(hash % 360).toFloat()
            val hashColor = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.75f))

            val loadFavicons = loadFaviconsEnabled
            // A contact with a photo wins over the domain favicon: the sender is a person we know.
            val contactPhoto = ContactAvatars.photoFor(item.fromEmail)

            if (contactPhoto != null) {
                (holder.avatarImage.getTag(R.id.tag_favicon_job) as? kotlinx.coroutines.Job)?.cancel()
                holder.avatarImage.tag = null
                holder.avatarImage.setPadding(0, 0, 0, 0)
                holder.avatarImage.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                holder.avatarImage.visibility = android.view.View.VISIBLE
                holder.avatarImage.load(contactPhoto) {
                    crossfade(false)
                    transformations(CircleCropTransformation())
                }
                holder.avatar.text = ""
                bg.setColor(hashColor)
            } else if (loadFavicons && normalizedDomain.isNotEmpty()) {
                // Offset from the theme background so dark favicons stay visible on dark themes
                // (and light favicons on the light theme).
                val neutralBg = activity.tokens.surfaceCard
                bg.setColor(neutralBg)
                // Full-bleed: the favicon fills the whole circle, no inset ring.
                holder.avatarImage.setPadding(0, 0, 0, 0)
                holder.avatarImage.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                holder.avatar.text = letter
                holder.avatarImage.visibility = android.view.View.VISIBLE
                holder.avatarImage.setImageDrawable(null)
                holder.avatarImage.tag = normalizedDomain
                // Cancel any in-flight job so stale crossfades don't flicker on rebind.
                (holder.avatarImage.getTag(R.id.tag_favicon_job) as? kotlinx.coroutines.Job)?.cancel()
                val faviconJob = activity.lifecycleScope.launch {
                    val bitmap = FaviconRepository.fetchFavicon(normalizedDomain)
                    if (holder.avatarImage.tag != normalizedDomain) return@launch
                    if (activity.selectedEmails.contains(item.id)) return@launch
                    if (bitmap != null) {
                        holder.avatarImage.load(bitmap) {
                            crossfade(false)
                            transformations(CircleCropTransformation())
                        }
                        holder.avatar.text = ""
                    } else {
                        (holder.avatar.background as? android.graphics.drawable.GradientDrawable)
                            ?.setColor(hashColor)
                        holder.avatar.text = letter
                        holder.avatarImage.visibility = android.view.View.GONE
                    }
                }
                holder.avatarImage.setTag(R.id.tag_favicon_job, faviconJob)
            } else {
                bg.setColor(hashColor)
                holder.avatar.text = letter
                holder.avatarImage.visibility = android.view.View.GONE
            }
        }
        holder.avatar.background = bg
    }

    /**
     * Partial rebind. [PAYLOAD_AVATAR] repaints only the avatar; anything else falls
     * through to the full bind.
     */
    override fun onBindViewHolder(holder: EmailHolder, position: Int, payloads: MutableList<Any>) {
        val item = activity.emails.getOrNull(position)
        if (item != null && !item.isThreadMoreRow &&
            payloads.isNotEmpty() && payloads.all { it == PAYLOAD_AVATAR }
        ) {
            bindAvatar(holder, item)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: EmailHolder, position: Int) {
        val item = activity.emails[position]
        val dp = holder.itemView.resources.displayMetrics.density

        if (item.isThreadMoreRow) {
            bindMoreRow(holder, item, dp)
            return
        }

        // --- Conversation threading row decoration ---
        val isHead = item.isThreadHeadRow
        val isChild = item.isThreadChildRow
        val accentColor = activity.currentAccentColor.toColorInt()
        if (isHead) {
            val key = item.threadKey
            holder.chevron.visibility = android.view.View.VISIBLE
            holder.chevron.setTextColor(activity.tokens.accentOnGround(accentColor))
            holder.chevron.rotation = if (activity.isThreadExpanded(key)) 90f else 0f
            holder.chevron.setOnClickListener { activity.toggleThread(key) }
            // Conversation pill near the subject: count + chat icon, accent themed.
            holder.threadPill.visibility = android.view.View.VISIBLE
            holder.threadPill.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 999 * dp
                setColor(activity.tokens.accentSoft(accentColor))
            }
            holder.threadPillText.text = item.threadCount.toString()
            holder.threadPillText.setTextColor(activity.tokens.accentOnGround(accentColor))
            (holder.threadPill.getChildAt(1) as? ImageView)
                ?.imageTintList = ColorStateList.valueOf(accentColor)
        } else {
            holder.chevron.visibility = android.view.View.GONE
            holder.chevron.setOnClickListener(null)
            holder.threadPill.visibility = android.view.View.GONE
        }
        // Indent child rows so an expanded conversation reads as a chat thread.
        holder.contentLayout.setPadding(
            (if (isChild) 34 else 12).let { (it * dp).toInt() },
            (12 * dp).toInt(), (4 * dp).toInt(), (12 * dp).toInt())
        val themeTokens = activity.tokens
        val primaryColor = themeTokens.textPrimary
        val secondaryColor = themeTokens.textSecondary
        val mutedColor = themeTokens.textMuted

        // Staggered entrance: only animate for first 12 items on fresh loads
        if (position < 12 && holder.itemView.alpha == 0f) {
            val dp = holder.itemView.resources.displayMetrics.density
            holder.itemView.alpha = 0f
            holder.itemView.translationY = 16 * dp
            holder.itemView.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay((position * 35L).coerceAtMost(280L))
                .setDuration(260)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                .start()
        } else {
            holder.itemView.alpha = 1f
            holder.itemView.translationY = 0f
        }

        val senderName = if (activity.selectedFolder == R.id.nav_drafts) {
            "To: " + item.toEmail.ifBlank { "(no recipient)" }
        } else {
            // Cleaned here too: rows cached before SenderName existed still carry the raw name.
            SenderName.clean(item.from).ifBlank { item.fromEmail }
        }

        // Account color strip: only meaningful with more than one account, shown in the
        // unified inbox and kept visible during search (selectedFolder stays unified, but
        // be explicit so the strip survives any future search-scope changes).
        val multiAccount = activity.savedAccounts.size > 1
        val showAccountStrip = multiAccount && item.accountEmail.isNotBlank() &&
            (activity.selectedFolder == R.id.nav_unified_inbox || activity.isSearchActive)
        if (showAccountStrip) {
            holder.colorStrip.visibility = android.view.View.VISIBLE
            holder.colorStrip.setBackgroundColor(activity.getAccountColor(item.accountEmail))
        } else {
            holder.colorStrip.visibility = android.view.View.GONE
        }
        holder.senderText.text = senderName
        holder.title.text = item.subject
        holder.subtitle.text = item.preview

        val verificationCode = verificationCodeFor(item)
            ?.takeIf { VerificationCode.isFresh(item.receivedAt) }
        holder.itemView.touchDelegate = null
        if (verificationCode != null) {
            holder.codeChip.visibility = android.view.View.VISIBLE
            holder.codeChip.text = verificationCode
            holder.codeChip.contentDescription =
                activity.getString(R.string.verification_code_copy_cd, verificationCode)
            val accent = themeTokens.accentOnGround(accentColor)
            val pill = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 8 * dp
                setColor(themeTokens.surfaceCard)
                setStroke((1 * dp).toInt().coerceAtLeast(1), themeTokens.divider)
            }
            holder.codeChip.background = RippleDrawable(
                ColorStateList.valueOf(themeTokens.stateLayer()), pill, null
            )
            holder.codeChip.setTextColor(accent)
            holder.codeChip.compoundDrawableTintList = ColorStateList.valueOf(accent)
            holder.codeChip.setOnClickListener {
                if (activity.selectedEmails.isNotEmpty()) {
                    activity.toggleSelection(item.id)
                } else {
                    copyToClipboard(
                        activity,
                        activity.getString(R.string.verification_code_label),
                        verificationCode,
                    )
                    activity.showThemedSnackbar(
                        activity.getString(R.string.verification_code_copied)
                    )
                }
            }
            // 48dp touch target around the 28dp pill, without growing the row.
            holder.itemView.post {
                if (holder.codeChip.visibility == android.view.View.VISIBLE &&
                    holder.codeChip.text.toString() == verificationCode
                ) {
                    val hit = android.graphics.Rect()
                    (holder.itemView as android.view.ViewGroup)
                        .offsetDescendantRectToMyCoords(holder.codeChip, hit)
                    val min = (48 * dp).toInt()
                    val dx = ((min - hit.width()) / 2).coerceAtLeast(0)
                    val dy = ((min - hit.height()) / 2).coerceAtLeast(0)
                    hit.inset(-dx, -dy)
                    holder.itemView.touchDelegate =
                        android.view.TouchDelegate(hit, holder.codeChip)
                }
            }
        } else {
            holder.codeChip.visibility = android.view.View.GONE
            holder.codeChip.setOnClickListener(null)
        }

        // Drafts are always shown as read — their seen state is irrelevant. Sent mail
        // keeps its real seen state so unread copies still get the bold subject + dot.
        val alwaysRead = activity.selectedFolder == R.id.nav_drafts
        // Unread: only the subject turns bold. Sender and preview keep their normal
        // weight so the row does not read as one heavy block.
        holder.senderText.setTypeface(null, Typeface.NORMAL)
        holder.subtitle.setTextColor(secondaryColor)
        val isUnread = !item.seen && !alwaysRead
        holder.unreadDot.visibility = if (isUnread) android.view.View.VISIBLE else android.view.View.GONE
        if (isUnread) {
            // The dot carries the accent; the time stays neutral beside it.
            (holder.unreadDot.background as android.graphics.drawable.GradientDrawable)
                .setColor(themeTokens.accentOnGround(activity.currentAccentColor.toColorInt()))
            holder.senderText.setTextColor(primaryColor)
            holder.title.setTypeface(null, Typeface.BOLD)
            holder.title.setTextColor(primaryColor)
            holder.dateText.setTextColor(secondaryColor)
        } else {
            holder.senderText.setTextColor(secondaryColor)
            holder.title.setTypeface(null, Typeface.NORMAL)
            holder.title.setTextColor(primaryColor)
            holder.subtitle.setTextColor(mutedColor)
            holder.dateText.setTextColor(mutedColor)
        }

        holder.dateText.text = if (item.receivedAt > 0) {
            formatRelativeDate(item.receivedAt)
        } else {
            ""
        }

        val rowLabels = activity.labelsOf(item)
        for (i in 0..2) {
            val iv = holder.labelRow.getChildAt(i) as ImageView
            val l = rowLabels.getOrNull(i)
            if (l != null) {
                iv.visibility = android.view.View.VISIBLE
                iv.imageTintList = ColorStateList.valueOf(l.colorHex.toColorInt())
            } else {
                iv.visibility = android.view.View.GONE
            }
        }
        (holder.labelRow.getChildAt(3) as TextView).apply {
            visibility = if (rowLabels.size > 3) android.view.View.VISIBLE else android.view.View.GONE
            setTextColor(secondaryColor)
        }
        // Account-ownership dot: same gating as the account strip, only when the row has labels.
        (holder.labelRow.getChildAt(4) as ImageView).apply {
            if (showAccountStrip && rowLabels.isNotEmpty()) {
                (background as android.graphics.drawable.GradientDrawable)
                    .setColor(activity.getAccountColor(item.accountEmail))
                visibility = android.view.View.VISIBLE
            } else {
                visibility = android.view.View.GONE
            }
        }
        // Origin-folder badge: only while searching, only for rows from a subfolder.
        (holder.labelRow.getChildAt(5) as ImageView).apply {
            val subfolderMailboxId = activity.subfolderNavIds[item.originFolderId]
            if (activity.isSearchActive && subfolderMailboxId != null) {
                imageTintList = ColorStateList.valueOf(
                    activity.folderIconColor(subfolderMailboxId, mutedColor))
                visibility = android.view.View.VISIBLE
            } else {
                visibility = android.view.View.GONE
            }
        }
        // Trash status badge: only while searching, only for rows pulled from Trash.
        (holder.labelRow.getChildAt(6) as ImageView).visibility =
            if (activity.isSearchActive && item.originFolderId == R.id.nav_trash) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }

        holder.starButton.visibility = android.view.View.VISIBLE
        holder.avatarContainer.visibility = android.view.View.VISIBLE
        holder.starButton.imageTintList = ColorStateList.valueOf(
            if (item.isFavorite) activity.currentAccentColor.toColorInt()
            else mutedColor
        )
        holder.starButton.setOnClickListener {
            holder.starButton.animateTap()
            val newFav = !item.isFavorite
            item.isFavorite = newFav
            activity.baseEmails.find { it.id == item.id }?.isFavorite = newFav
            activity.optimisticFavorite[item.id] = newFav
            activity.updateFolderCachesForFavorite(item.copy(), newFav)
            // Update tint immediately — no animation, no rebind
            holder.starButton.imageTintList = ColorStateList.valueOf(
                if (newFav) activity.currentAccentColor.toColorInt()
                else mutedColor
            )
            val pos = holder.adapterPosition
            if (!newFav && activity.selectedFolder == R.id.nav_favourite &&
                pos != RecyclerView.NO_POSITION) {
                activity.emails.removeAt(pos)
                activity.baseEmails.removeAll { it.id == item.id }
                activity.folderCache[R.id.nav_favourite] = activity.emails.toList()
                notifyItemRemoved(pos)
                activity.updateEmptyState()
                activity.emailsRecyclerView.visibility = if (activity.emails.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
            }
            activity.saveEmailCache()
            val acc = activity.resolveAccountFor(item) ?: activity.connectedAccount ?: return@setOnClickListener
            activity.lifecycleScope.launch {
                try { activity.jmapClient.setFavorite(acc, item.id, newFav) }
                catch (e: Exception) { Log.e(MainActivity.TAG, "toggle star failed", e) }
            }
        }

        bindAvatar(holder, item)

        holder.avatarContainer.setOnClickListener { activity.toggleSelection(item.id) }
        holder.itemView.setOnLongClickListener {
            if (activity.selectedEmails.isEmpty()) {
                activity.toggleSelection(item.id)
                true
            } else false
        }
        holder.itemView.setOnClickListener {
            if (activity.selectedEmails.isNotEmpty()) {
                activity.toggleSelection(item.id)
            } else if (activity.selectedFolder == R.id.nav_drafts) {
                activity.openDraftForEdit(item)
            } else {
                activity.showEmailDetail(item)
            }
        }
    }

    /** Renders the synthetic "+N more" row that pages an expanded conversation. */
    private fun bindMoreRow(holder: EmailHolder, item: DisplayEmail, dp: Float) {
        val accent = activity.currentAccentColor.toColorInt()
        holder.itemView.background = activity.emailRowBackground(false)
        holder.chevron.visibility = android.view.View.GONE
        holder.chevron.setOnClickListener(null)
        holder.threadPill.visibility = android.view.View.GONE
        holder.codeChip.visibility = android.view.View.GONE
        holder.codeChip.setOnClickListener(null)
        holder.colorStrip.visibility = android.view.View.GONE
        holder.starButton.visibility = android.view.View.GONE
        holder.avatarContainer.visibility = android.view.View.GONE
        for (i in 0..5) holder.labelRow.getChildAt(i).visibility = android.view.View.GONE
        // Indent to align with child rows so it reads as part of the thread.
        holder.contentLayout.setPadding(
            (34 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
        holder.itemView.alpha = 1f
        holder.itemView.translationY = 0f
        holder.senderText.text = ""
        holder.unreadDot.visibility = android.view.View.GONE
        holder.subtitle.text = ""
        holder.dateText.text = ""
        holder.title.text = activity.getString(R.string.thread_more_messages, item.threadHiddenCount)
        holder.title.setTypeface(null, Typeface.BOLD)
        holder.title.setTextColor(activity.tokens.accentOnGround(accent))
        holder.itemView.setOnLongClickListener(null)
        holder.itemView.setOnClickListener { activity.showMoreThread(item.threadKey) }
    }
}

/**
 * Relative time for email rows:
 *  - under 1 minute -> "now"
 *  - 1-59 minutes   -> "Nm ago"
 *  - 1-23 hours     -> "Nh ago"
 *  - 1-5 days       -> "Nd ago"
 *  - older          -> absolute date ("MMM dd")
 */
// Hoisted from onBindViewHolder: compiling a regex / date formatter per bound row
// is measurable jank while scrolling.
private val EMAIL_IN_TEXT_REGEX = "[a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}".toRegex()
private const val UNREAD_DOT_SIZE_DP = 7
private val MONTH_DAY_FORMAT = SimpleDateFormat("MMM dd", Locale.ENGLISH)

internal fun formatRelativeDate(timestamp: Long): String {
    val diff = System.currentTimeMillis() - timestamp
    if (diff < 0) return MONTH_DAY_FORMAT.format(Date(timestamp))
    val minutes = diff / 60_000
    val hours = diff / 3_600_000
    val days = diff / 86_400_000
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days <= 5 -> "${days}d ago"
        else -> MONTH_DAY_FORMAT.format(Date(timestamp))
    }
}

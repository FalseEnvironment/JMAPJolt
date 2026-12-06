package com.falseenvironment.jmapjolt

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.text.Editable
import android.text.Html
import android.text.Layout
import android.text.Spannable
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.Log
import android.text.style.AlignmentSpan
import android.text.style.BulletSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The compose body editor: formatting toolbar, character and paragraph spans,
 * headings and lists. Sending, drafts and recipient handling stay in ComposeHelper.
 */

/** Reports caret moves so the formatting toolbar reflects the paragraph under it. */
internal class ComposeBodyEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : EditText(context, attrs) {
    var selectionListener: (() -> Unit)? = null

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        selectionListener?.invoke()
    }
}

/** Toolbar icon buttons: 48dp targets, rounded active pill and a themed ripple. */
internal fun MainActivity.buildFormatToolbar() {
    formatToolbar.removeAllViews()
    formatButtons.clear()
    formatButtonBackgrounds.clear()
    formatPainterFormats = null
    formatPainterSticky = false
    val dp = resources.displayMetrics.density
    val iconTint = tokens.textSecondary
    val corner = 12 * dp

    fun shape(fill: Int) = GradientDrawable().apply {
        this.shape = GradientDrawable.RECTANGLE
        cornerRadius = corner
        setColor(fill)
    }

    // One pair per button: a rounded ripple for idle, an accentSoft pill + ripple
    // for active. Built per view so two buttons never animate the same drawable.
    fun backgrounds(): Pair<Drawable, Drawable> {
        val ripple = ColorStateList.valueOf(tokens.stateLayer(0.12f))
        val idle = RippleDrawable(
            ripple, ColorDrawable(Color.TRANSPARENT), shape(Color.WHITE)
        )
        val active = RippleDrawable(
            ripple, shape(tokens.accentSoft(currentAccentColor.toColorInt())), shape(Color.WHITE)
        )
        return idle to active
    }

    fun register(key: String, view: View) {
        val pair = backgrounds()
        view.background = pair.first
        formatButtons[key] = view
        formatButtonBackgrounds[key] = pair
        formatToolbar.addView(view)
    }

    fun imgBtn(key: String, drawableRes: Int) {
        val v = ImageView(this).apply {
            setImageResource(drawableRes)
            imageTintList = ColorStateList.valueOf(iconTint)
            val size = (48 * dp).toInt()
            val pad  = (12 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size)
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true; isFocusable = true
            setOnClickListener { toggleFormat(key) }
        }
        register(key, v)
    }

    fun txtBtn(key: String, label: String) {
        val v = TextView(this).apply {
            text = label; typeRole(TextRole.Xs)
            setTextColor(iconTint)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 0)
            minWidth = (48 * dp).toInt()
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, (48 * dp).toInt())
            isClickable = true; isFocusable = true
            setOnClickListener { toggleFormat(key) }
        }
        register(key, v)
    }

    imgBtn("bold",    R.drawable.ic_format_bold_24dp)
    imgBtn("italic",  R.drawable.ic_format_italic_24dp)
    imgBtn("under",   R.drawable.ic_format_underlined_24dp)
    imgBtn("strike",  R.drawable.ic_strikethrough_s_24dp)
    txtBtn("h1", "H1")
    txtBtn("h2", "H2")
    imgBtn("bullet",  R.drawable.ic_format_list_bulleted_24dp)
    imgBtn("number",  R.drawable.ic_format_list_numbered_24dp)
    imgBtn("link",    R.drawable.ic_link_24dp)
    imgBtn("align_l", R.drawable.ic_format_align_left_24dp)
    imgBtn("align_c", R.drawable.ic_format_align_center_24dp)
    imgBtn("align_r", R.drawable.ic_format_align_right_24dp)
    imgBtn("painter", R.drawable.ic_lucide_paintbrush)
    // Long-press pins the painter on, so it can be applied to several selections.
    formatButtons["painter"]?.setOnLongClickListener {
        armFormatPainterSticky()
        true
    }
}

internal fun MainActivity.updateFormatButtonStates() {
    val activeTint = ColorStateList.valueOf(tokens.accentOnGround(currentAccentColor.toColorInt()))
    val inactiveTint = ColorStateList.valueOf(tokens.textSecondary)
    val paragraphAlign = currentParagraphAlignment()
    for ((key, view) in formatButtons) {
        val on = when (key) {
            "bullet" -> composeListMode == 1
            "number" -> composeListMode == 2
            "painter" -> formatPainterFormats != null
            "align_l" -> paragraphAlign == Layout.Alignment.ALIGN_NORMAL
            "align_c" -> paragraphAlign == Layout.Alignment.ALIGN_CENTER
            "align_r" -> paragraphAlign == Layout.Alignment.ALIGN_OPPOSITE
            else -> key in activeFormats
        }
        formatButtonBackgrounds[key]?.let { (idle, active) ->
            view.background = if (on) active else idle
        }
        when (view) {
            is ImageView -> view.imageTintList = if (on) activeTint else inactiveTint
            is TextView  -> view.setTextColor(if (on) currentAccentColor.toColorInt() else tokens.textSecondary)
        }
    }
}

internal fun MainActivity.toggleFormat(key: String) {
    when (key) {
        "bold", "italic", "under", "strike" -> {
            val sel = getBodySelection()
            if (sel != null) {
                applyCharFormat(key, sel.first, sel.second)
                syncFormatsAtCursor()
                updateFormatButtonStates()
            } else {
                if (key in activeFormats) activeFormats.remove(key) else activeFormats.add(key)
                updateFormatButtonStates()
            }
        }
        "h1"      -> toggleHeading(1)
        "h2"      -> toggleHeading(2)
        "bullet"  -> toggleListMode(1)
        "number"  -> toggleListMode(2)
        "link"    -> showLinkDialog()
        "align_l" -> setComposeAlignment(Layout.Alignment.ALIGN_NORMAL)
        "align_c" -> setComposeAlignment(Layout.Alignment.ALIGN_CENTER)
        "align_r" -> setComposeAlignment(Layout.Alignment.ALIGN_OPPOSITE)
        "painter" -> toggleFormatPainter()
    }
}

internal fun MainActivity.applyCharFormat(key: String, s: Int, e: Int) {
    val text = composeBodyInput.text
    when (key) {
        "bold" -> {
            val ex = text.getSpans(s, e, StyleSpan::class.java).filter { it.style == Typeface.BOLD }
            if (ex.isNotEmpty()) ex.forEach { text.removeSpan(it) } else text.setSpan(StyleSpan(Typeface.BOLD), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        "italic" -> {
            val ex = text.getSpans(s, e, StyleSpan::class.java).filter { it.style == Typeface.ITALIC }
            if (ex.isNotEmpty()) ex.forEach { text.removeSpan(it) } else text.setSpan(StyleSpan(Typeface.ITALIC), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        "under" -> {
            val ex = text.getSpans(s, e, UnderlineSpan::class.java)
            if (ex.isNotEmpty()) ex.forEach { text.removeSpan(it) } else text.setSpan(UnderlineSpan(), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        "strike" -> {
            val ex = text.getSpans(s, e, StrikethroughSpan::class.java)
            if (ex.isNotEmpty()) ex.forEach { text.removeSpan(it) } else text.setSpan(StrikethroughSpan(), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}

internal fun MainActivity.getBodySelection(): Pair<Int, Int>? {
    val s = composeBodyInput.selectionStart; val e = composeBodyInput.selectionEnd
    return if (s < e) Pair(s, e) else null
}

internal fun MainActivity.getLineRange(pos: Int): Pair<Int, Int> {
    val str = composeBodyInput.text.toString()
    val start = str.lastIndexOf('\n', pos - 1).let { if (it < 0) 0 else it + 1 }
    val end   = str.indexOf('\n', pos).let { if (it < 0) str.length else it }
    return Pair(start, end)
}

/** On/off heading toggle (type-ahead, like bold) — applies to a selection if one exists. */
internal fun MainActivity.toggleHeading(level: Int) {
    val key = "h$level"
    val other = if (level == 1) "h2" else "h1"
    val sizeMult = if (level == 1) 1.8f else 1.4f
    val otherMult = if (level == 1) 1.4f else 1.8f
    val text = composeBodyInput.text
    val (s, e) = getBodySelection() ?: Pair(-1, -1)
    if (key in activeFormats) {
        activeFormats.remove(key)
        if (e > s && s >= 0) {
            text.getSpans(s, e, RelativeSizeSpan::class.java).filter { it.sizeChange == sizeMult }.forEach { text.removeSpan(it) }
            text.getSpans(s, e, StyleSpan::class.java).filter { it.style == Typeface.BOLD }.forEach { text.removeSpan(it) }
        }
    } else {
        activeFormats.add(key)
        activeFormats.remove(other)
        if (e > s && s >= 0) {
            text.getSpans(s, e, RelativeSizeSpan::class.java).filter { it.sizeChange == otherMult }.forEach { text.removeSpan(it) }
            text.setSpan(RelativeSizeSpan(sizeMult), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    updateFormatButtonStates()
}

internal const val BULLET_PREFIX = "•  "
internal val NUMBER_MARKER_REGEX = Regex("^(\\d+)\\.\\s+")

/** Toggles a text-prefix list (1 = bullet, 2 = numbered) that continues on Enter. */
internal fun MainActivity.toggleListMode(mode: Int) {
    if (composeListMode == mode) {
        composeListMode = 0
        removeListMarkerFromCurrentLine()
        updateFormatButtonStates()
        return
    }
    composeListMode = mode
    composeListNextNumber = 1
    val text = composeBodyInput.text
    val pos = composeBodyInput.selectionStart.coerceAtLeast(0)
    val lineStart = text.toString().lastIndexOf('\n', pos - 1) + 1
    val lineEndNl = text.toString().indexOf('\n', lineStart)
    val lineEnd = if (lineEndNl < 0) text.length else lineEndNl
    val line = text.substring(lineStart, lineEnd)
    composeSelfEdit = true
    try {
        // Strip any existing marker on the line before applying the new one.
        when {
            line.startsWith(BULLET_PREFIX) -> text.delete(lineStart, lineStart + BULLET_PREFIX.length)
            NUMBER_MARKER_REGEX.find(line) != null ->
                text.delete(lineStart, lineStart + NUMBER_MARKER_REGEX.find(line)!!.value.length)
        }
        val marker = if (mode == 1) BULLET_PREFIX else "1.  "
        text.insert(lineStart, marker)
        if (mode == 2) composeListNextNumber = 2
        composeBodyInput.setSelection((lineStart + marker.length).coerceAtMost(text.length))
    } finally {
        composeSelfEdit = false
    }
    updateFormatButtonStates()
}

/** Current paragraph bounds, with a paragraph-safe end (text end or just past a '\n'). */
private fun MainActivity.currentParagraphBounds(): Pair<Int, Int> {
    val text = composeBodyInput.text
    val len = text.length
    val selS = composeBodyInput.selectionStart.coerceIn(0, len)
    val selE = composeBodyInput.selectionEnd.coerceIn(selS, len)
    val s = text.toString().lastIndexOf('\n', selS - 1) + 1
    val eNl = text.toString().indexOf('\n', selE)
    val e = if (eNl < 0) len else eNl
    val pe = if (e < len && text[e] == '\n') e + 1 else e
    return Pair(s, pe)
}

/** Ensures the current line is a real paragraph so a block span renders immediately (even if empty). */
private fun MainActivity.ensureRenderableParagraph() {
    val text = composeBodyInput.text
    val pos = composeBodyInput.selectionStart.coerceAtLeast(0)
    val lineStart = text.toString().lastIndexOf('\n', pos - 1) + 1
    if (lineStart >= text.length) {
        composeSelfEdit = true
        try {
            text.insert(lineStart, "\n")
            composeBodyInput.setSelection(lineStart)
        } finally { composeSelfEdit = false }
    }
}

private fun MainActivity.removeListMarkerFromCurrentLine() {
    val text = composeBodyInput.text
    val pos = composeBodyInput.selectionStart.coerceAtLeast(0)
    val lineStart = text.toString().lastIndexOf('\n', pos - 1) + 1
    val lineEndNl = text.toString().indexOf('\n', lineStart)
    val lineEnd = if (lineEndNl < 0) text.length else lineEndNl
    val line = text.substring(lineStart, lineEnd)
    composeSelfEdit = true
    try {
        when {
            line.startsWith(BULLET_PREFIX) -> text.delete(lineStart, lineStart + BULLET_PREFIX.length)
            NUMBER_MARKER_REGEX.find(line) != null ->
                text.delete(lineStart, lineStart + NUMBER_MARKER_REGEX.find(line)!!.value.length)
        }
    } finally { composeSelfEdit = false }
}

/**
 * The paragraph containing [pos]: its start and the offset just past its newline.
 * A trailing newline belongs to the paragraph it closes; an empty line between two
 * newlines is its own paragraph.
 */
internal fun paragraphRangeOf(text: CharSequence, pos: Int): Pair<Int, Int> {
    val p = pos.coerceIn(0, text.length)
    val start = text.toString().lastIndexOf('\n', p - 1) + 1
    val nl = text.toString().indexOf('\n', p)
    return Pair(start, if (nl < 0) text.length else nl + 1)
}

private fun MainActivity.paragraphRangeAt(pos: Int): Pair<Int, Int> =
    paragraphRangeOf(composeBodyInput.text, pos)

/** Alignment of the paragraph holding the caret, so the toolbar shows that line's state. */
internal fun MainActivity.currentParagraphAlignment(): Layout.Alignment {
    val text = composeBodyInput.text
    val (s, pe) = currentParagraphBounds()
    return text.getSpans(s, pe, AlignmentSpan::class.java).lastOrNull()?.alignment
        ?: Layout.Alignment.ALIGN_NORMAL
}

private fun isParagraphBoundary(text: CharSequence, pos: Int): Boolean =
    pos <= 0 || pos >= text.length || text[pos - 1] == '\n'

/**
 * Removes alignment spans overlapping [start, end) but keeps whatever falls outside.
 * A span can cover several paragraphs — or spill into the next line after an edit —
 * and clearing it wholesale erased the alignment of the neighbouring line.
 */
private fun MainActivity.clearAlignmentInside(start: Int, end: Int) {
    val text = composeBodyInput.text
    val overlapping = text.getSpans(start, end, AlignmentSpan::class.java)
    if (overlapping.isEmpty()) return
    val pieces = overlapping.map {
        Triple(text.getSpanStart(it), text.getSpanEnd(it), it.alignment)
    }
    overlapping.forEach { text.removeSpan(it) }
    for ((s0, e0, align) in pieces) {
        if (s0 in 0 until start && isParagraphBoundary(text, s0)) {
            text.setSpan(AlignmentSpan.Standard(align), s0, start, Spannable.SPAN_PARAGRAPH)
        }
        if (e0 > end && e0 <= text.length && isParagraphBoundary(text, e0)) {
            text.setSpan(AlignmentSpan.Standard(align), end, e0, Spannable.SPAN_PARAGRAPH)
        }
    }
}

/**
 * Keeps the current paragraph's own alignment covering text typed at its end.
 * Reads the span from the paragraph, never a toolbar-global value: that used to leak
 * the last chosen alignment onto every line the user typed in.
 */
internal fun MainActivity.reapplyParagraphAlignment() {
    val text = composeBodyInput.text
    val (s, pe) = currentParagraphBounds()
    val spans = text.getSpans(s, pe, AlignmentSpan::class.java)
    if (spans.isEmpty()) return
    // The span closest to this paragraph: one that starts earlier may be spilling
    // in from the line above and still carries the alignment being continued here.
    val align = spans.maxByOrNull { text.getSpanStart(it) }!!.alignment
    composeSelfEdit = true
    try {
        clearAlignmentInside(s, pe)
        text.setSpan(AlignmentSpan.Standard(align), s, pe, Spannable.SPAN_PARAGRAPH)
    } finally { composeSelfEdit = false }
}

/**
 * A new paragraph inherits the alignment of the one it came from, including when the
 * user splits a paragraph in two: the first half keeps its span, the second gets one.
 */
internal fun MainActivity.inheritParagraphAlignment(newlinePos: Int) {
    val text = composeBodyInput.text
    if (newlinePos < 0 || newlinePos >= text.length) return
    val prevStart = text.toString().lastIndexOf('\n', newlinePos - 1) + 1
    val prevSpans = text.getSpans(prevStart, newlinePos + 1, AlignmentSpan::class.java)
    if (prevSpans.isEmpty()) return
    val align = prevSpans.maxByOrNull { text.getSpanStart(it) }!!.alignment
    val newStart = newlinePos + 1
    // Both halves go through the tested range helper: a paragraph span that ends on
    // the newline instead of past it makes SpannableStringBuilder throw.
    val (prevParaStart, prevParaEnd) = paragraphRangeAt(prevStart)
    val (_, newEnd) = paragraphRangeAt(newStart)
    composeSelfEdit = true
    try {
        clearAlignmentInside(prevParaStart, newEnd)
        if (prevParaEnd > prevParaStart) {
            text.setSpan(AlignmentSpan.Standard(align), prevParaStart, prevParaEnd, Spannable.SPAN_PARAGRAPH)
        }
        text.setSpan(AlignmentSpan.Standard(align), newStart, newEnd, Spannable.SPAN_PARAGRAPH)
    } finally { composeSelfEdit = false }
}

/** Centered rounded dialog (app style) asking for display text + URL, then inserts an anchor. */
internal fun MainActivity.showLinkDialog() {
    val dp = resources.displayMetrics.density
    val dialogBg = getDialogBackgroundColor()
    val textColor = tokens.textPrimary
    val secondaryColor = tokens.textSecondary
    val accentColor = currentAccentColor.toColorInt()

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = (22 * dp).toInt()
        setPadding(p, p, p, (14 * dp).toInt())
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20 * dp
            setColor(dialogBg)
        }
    }
    root.addView(TextView(this).apply {
        text = "Insert link"
        textSize = 18f
        setTypeface(null, Typeface.BOLD)
        setTextColor(textColor)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).also { it.bottomMargin = (16 * dp).toInt() }
    })

    fun field(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        setText("")
        setTextColor(textColor)
        setHintTextColor(secondaryColor)
        backgroundTintList = ColorStateList.valueOf(secondaryColor)
        textSize = 15f
        maxLines = 1
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).also { it.bottomMargin = (12 * dp).toInt() }
    }
    val nameInput = field("Text to display")
    val urlInput = field("https://example.com").apply { inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI }
    // Pre-fill the display text with the current selection.
    val sel = getBodySelection()
    if (sel != null) nameInput.setText(composeBodyInput.text.substring(sel.first, sel.second))
    root.addView(nameInput)
    root.addView(urlInput)

    val btnRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    root.addView(btnRow)

    val dialog = AlertDialog.Builder(this).setView(root).create()

    fun makeButton(label: String, color: Int, bold: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    btnRow.addView(makeButton("Cancel", secondaryColor, false) { dialog.dismiss() })
    btnRow.addView(makeButton("Insert", accentColor, true) {
        val rawUrl = urlInput.text.toString().trim()
        if (rawUrl.isBlank()) { dialog.dismiss(); return@makeButton }
        val finalUrl = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(rawUrl)) rawUrl else "https://$rawUrl"
        val display = nameInput.text.toString().trim().ifBlank { rawUrl }
        val span = android.text.SpannableString(display).apply {
            setSpan(android.text.style.URLSpan(finalUrl), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val body = composeBodyInput.text
        val s = sel?.first ?: composeBodyInput.selectionStart.coerceAtLeast(0)
        val e = sel?.second ?: s
        if (e > s) body.replace(s, e, span) else body.insert(s, span)
        composeBodyInput.setSelection(s + span.length)
        dialog.dismiss()
    })

    dialog.show()
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
    dialog.window?.attributes?.let { lp ->
        lp.width = (resources.displayMetrics.widthPixels * 0.88f).toInt()
        dialog.window?.attributes = lp
    }
}

/**
 * Applies an alignment to every paragraph touched by the caret. It never toggles the
 * current alignment off: clicking "center" on an already-centered line is a no-op,
 * and clicking it on another line applies it there instead of clearing the old one.
 */
internal fun MainActivity.setComposeAlignment(alignment: Layout.Alignment) {
    val text = composeBodyInput.text
    val (s, pe) = currentParagraphBounds()
    composeSelfEdit = true
    try {
        clearAlignmentInside(s, pe)
        if (alignment != Layout.Alignment.ALIGN_NORMAL) {
            var p = s
            while (p <= pe) {
                val (ps, pEnd) = paragraphRangeAt(p)
                text.setSpan(AlignmentSpan.Standard(alignment), ps, pEnd, Spannable.SPAN_PARAGRAPH)
                if (pEnd >= pe || pEnd >= text.length) break
                p = pEnd
            }
        }
    } finally { composeSelfEdit = false }
    updateFormatButtonStates()
}

private val CHAR_FORMAT_KEYS = listOf("bold", "italic", "under", "strike", "h1", "h2")

/** Selection when there is one, otherwise the run the caret is typing at the end of. */
private fun MainActivity.formatQueryRange(): Pair<Int, Int> {
    val len = composeBodyInput.text?.length ?: 0
    val selS = composeBodyInput.selectionStart.coerceIn(0, len)
    val selE = composeBodyInput.selectionEnd.coerceIn(selS, len)
    return when {
        selE > selS -> selS to selE
        selS > 0 -> (selS - 1) to selS
        else -> 0 to len.coerceAtMost(1)
    }
}

private fun MainActivity.charFormatsIn(from: Int, to: Int): Set<String> {
    val text = composeBodyInput.text ?: return emptySet()
    val styles = text.getSpans(from, to, StyleSpan::class.java)
    val sizes = text.getSpans(from, to, RelativeSizeSpan::class.java)
    val formats = mutableSetOf<String>()
    if (styles.any { it.style == Typeface.BOLD }) formats.add("bold")
    if (styles.any { it.style == Typeface.ITALIC }) formats.add("italic")
    if (text.getSpans(from, to, UnderlineSpan::class.java).isNotEmpty()) formats.add("under")
    if (text.getSpans(from, to, StrikethroughSpan::class.java).isNotEmpty()) formats.add("strike")
    if (sizes.any { it.sizeChange == 1.8f }) formats.add("h1")
    if (sizes.any { it.sizeChange == 1.4f }) formats.add("h2")
    return formats
}

/**
 * Mirrors the formatting where the caret sits, so the toolbar describes the text
 * instead of the last button pressed.
 */
internal fun MainActivity.syncFormatsAtCursor() {
    val (from, to) = formatQueryRange()
    activeFormats.removeAll(CHAR_FORMAT_KEYS)
    activeFormats.addAll(charFormatsIn(from, to))
}

/**
 * Format painter: the first tap copies the formatting at the caret/selection, the
 * second tap paints it onto the selected text, removing formats the source lacks.
 */
internal fun MainActivity.toggleFormatPainter() {
    val captured = formatPainterFormats
    if (captured == null) {
        val (from, to) = formatQueryRange()
        formatPainterFormats = charFormatsIn(from, to)
        formatPainterSticky = false
        updateFormatButtonStates()
        showThemedSnackbar(getString(R.string.compose_format_painter_copied))
        return
    }
    val (s, e) = getBodySelection() ?: Pair(-1, -1)
    if (e <= s) {
        // No target: tapping the button again cancels the tool.
        formatPainterFormats = null
        formatPainterSticky = false
    } else {
        applyPaintedFormats(captured, s, e)
        syncFormatsAtCursor()
        if (!formatPainterSticky) formatPainterFormats = null
    }
    updateFormatButtonStates()
}

/** Long-press: capture now and keep painting until the button is tapped again. */
internal fun MainActivity.armFormatPainterSticky() {
    val (from, to) = formatQueryRange()
    formatPainterFormats = charFormatsIn(from, to)
    formatPainterSticky = true
    updateFormatButtonStates()
    showThemedSnackbar(getString(R.string.compose_format_painter_sticky))
}

private fun MainActivity.applyPaintedFormats(formats: Set<String>, s: Int, e: Int) {
    if (e <= s) return
    val text = composeBodyInput.text
    composeSelfEdit = true
    try {
        text.getSpans(s, e, StyleSpan::class.java)
            .filter { it.style == Typeface.BOLD || it.style == Typeface.ITALIC }
            .forEach { text.removeSpan(it) }
        text.getSpans(s, e, UnderlineSpan::class.java).forEach { text.removeSpan(it) }
        text.getSpans(s, e, StrikethroughSpan::class.java).forEach { text.removeSpan(it) }
        text.getSpans(s, e, RelativeSizeSpan::class.java)
            .filter { it.sizeChange == 1.8f || it.sizeChange == 1.4f }
            .forEach { text.removeSpan(it) }

        val heading = when {
            "h1" in formats -> 1.8f
            "h2" in formats -> 1.4f
            else -> null
        }
        if (heading != null) {
            text.setSpan(RelativeSizeSpan(heading), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if ("bold" in formats) {
            text.setSpan(StyleSpan(Typeface.BOLD), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if ("italic" in formats) {
            text.setSpan(StyleSpan(Typeface.ITALIC), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if ("under" in formats) {
            text.setSpan(UnderlineSpan(), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if ("strike" in formats) {
            text.setSpan(StrikethroughSpan(), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    } finally { composeSelfEdit = false }
}

internal class FormatTextWatcher(private val activity: MainActivity) : TextWatcher {
    private var insertStart = -1
    private var insertCount = 0
    private var newlineInserted = false
    override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
        activity.composeEditInProgress = true
    }
    override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
        insertStart = if (before == 0 && count > 0) start else -1
        insertCount = count
        newlineInserted = before == 0 && count == 1 && start < s.length && s[start] == '\n'
    }
    override fun afterTextChanged(s: Editable) {
        activity.composeEditInProgress = false
        if (activity.composeSelfEdit) return
        // List continuation: pressing Enter inside an active list emits the next marker.
        if (newlineInserted && activity.composeListMode != 0) {
            newlineInserted = false
            handleListNewline(s, insertStart)
            return
        }
        if (insertStart < 0) return
        val iS = insertStart; val iE = insertStart + insertCount
        val wasNewline = newlineInserted
        insertStart = -1; newlineInserted = false
        val af = activity.activeFormats
        if ("bold"   in af) s.setSpan(StyleSpan(Typeface.BOLD),   iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if ("italic" in af) s.setSpan(StyleSpan(Typeface.ITALIC), iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if ("under"  in af) s.setSpan(UnderlineSpan(),            iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if ("strike" in af) s.setSpan(StrikethroughSpan(),        iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if ("h1" in af) {
            s.setSpan(RelativeSizeSpan(1.8f), iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(StyleSpan(Typeface.BOLD), iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if ("h2" in af) {
            s.setSpan(RelativeSizeSpan(1.4f), iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(StyleSpan(Typeface.BOLD), iS, iE, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (wasNewline) activity.inheritParagraphAlignment(iS)
        activity.reapplyParagraphAlignment()
    }

    private fun handleListNewline(s: Editable, newlinePos: Int) {
        val prevLineStart = s.toString().lastIndexOf('\n', newlinePos - 1) + 1
        val prevLine = s.substring(prevLineStart, newlinePos)
        val bullet = activity.composeListMode == 1
        val markerMatch = if (bullet) prevLine.startsWith(BULLET_PREFIX)
                          else NUMBER_MARKER_REGEX.containsMatchIn(prevLine)
        val content = when {
            bullet && markerMatch -> prevLine.removePrefix(BULLET_PREFIX)
            !bullet && markerMatch -> prevLine.substring(NUMBER_MARKER_REGEX.find(prevLine)!!.value.length)
            else -> prevLine
        }
        activity.composeSelfEdit = true
        try {
            if (markerMatch && content.isBlank()) {
                // Enter on an empty item ends the list and removes the dangling marker.
                s.delete(prevLineStart, newlinePos)
                activity.composeListMode = 0
                activity.composeBodyInput.setSelection((prevLineStart + 1).coerceAtMost(s.length))
                activity.updateFormatButtonStates()
            } else {
                val marker = if (bullet) BULLET_PREFIX else "${activity.composeListNextNumber}.  "
                s.insert(newlinePos + 1, marker)
                if (!bullet) activity.composeListNextNumber++
                activity.composeBodyInput.setSelection((newlinePos + 1 + marker.length).coerceAtMost(s.length))
            }
        } finally {
            activity.composeSelfEdit = false
        }
    }
}

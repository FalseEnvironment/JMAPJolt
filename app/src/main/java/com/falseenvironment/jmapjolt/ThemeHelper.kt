package com.falseenvironment.jmapjolt

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.CompoundButtonCompat

internal fun MainActivity.loadThemePreference() {
    val prefs = getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
    currentTheme = prefs.getString("app_theme", "gray") ?: "gray"
    val storedAccent = prefs.getString(MainActivity.KEY_ACCENT_COLOR, DEFAULT_ACCENT_HEX) ?: DEFAULT_ACCENT_HEX
    // Migrate accents saved with the pre-refinement palette to their new tones.
    currentAccentColor = LEGACY_ACCENT_MAP[storedAccent.uppercase()] ?: storedAccent
    themeIdx = when (currentTheme) {
        "light"  -> 1
        "oled"   -> 2
        "violet" -> 3
        else     -> 0
    }
}

internal fun MainActivity.saveThemePreference() {
    getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .edit()
            .putString("app_theme", currentTheme)
            .apply()
    InboxWidgetProvider.refreshAll(applicationContext)
    CalendarWidgetProvider.refreshAll(applicationContext)
    CalendarWeekWidgetProvider.refreshAll(applicationContext)
}

internal fun MainActivity.applyTheme() {
    val t = tokens
    val bgInt = t.background
    val toolbarInt = t.surface
    val textInt = t.textPrimary
    val secondaryTextInt = t.textSecondary

    // The window itself keeps the Material3 grey unless it is repainted: it shows through
    // wherever a view is translated or briefly uncovered (detail swipe), on every theme.
    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bgInt))
    drawerLayout.setBackgroundColor(bgInt)
    toolbar.setBackgroundColor(toolbarInt)
    toolbar.setTitleTextColor(textInt)
    drawerToggle.drawerArrowDrawable.color = textInt
    applyNavIconTint(textInt)
    customTopBar.setBackgroundColor(bgInt)
    folderLabel.setTextColor(secondaryTextInt)
    status.setBackgroundColor(toolbarInt)
    status.setTextColor(textInt)

    emptyStateTitle.setTextColor(textInt)
    emptyStateHint.setTextColor(secondaryTextInt)
    emptyStateIconView.imageTintList = ColorStateList.valueOf(t.textMuted)

    // Navigation drawer – force background aggressively
    navigationView.setBackgroundColor(bgInt)
    navigationView.background = android.graphics.drawable.ColorDrawable(bgInt)
    val navTextColors =
            ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(t.accentOnGround(currentAccentColor.toColorInt()), textInt)
            )
    navigationView.itemTextColor = navTextColors
    navigationView.itemIconTintList = navTextColors
    navigationView.itemBackground = null

    val header = navigationView.getHeaderView(0)
    header.setBackgroundColor(bgInt)
    header.findViewById<TextView>(R.id.drawerAccountName)?.setTextColor(textInt)
    findViewById<TextView>(R.id.drawerVersionText)?.apply {
        setTextColor(secondaryTextInt)
        setBackgroundColor(bgInt)
    }

    // Update all main containers
    updateContainerTextColors(onboardingContainer, textInt, secondaryTextInt)
    onboardingBottomBar.setBackgroundColor(bgInt)
    updateContainerTextColors(loginContainer, textInt, secondaryTextInt)
    updateContainerTextColors(mailboxContainer, textInt, secondaryTextInt)
    updateContainerTextColors(settingsContainer, textInt, secondaryTextInt)

    settingsContainer.setBackgroundColor(bgInt)
    onboardingContainer.setBackgroundColor(bgInt)
    loginContainer.setBackgroundColor(bgInt)
    styleLoginInputs()
    mailboxContainer.setBackgroundColor(bgInt)
    composeContainer.setBackgroundColor(bgInt)
    updateContainerTextColors(composeContainer, textInt, secondaryTextInt)
    formatToolbarRow.setBackgroundColor(t.surfaceVariant)

    // Recursively update text colors in settings container
    updateContainerTextColors(settingsContainer, textInt, secondaryTextInt)

    // Settings grouped-list cards: tint per theme instead of a single fixed gray,
    // so Iris/OLED/Snow read as their own surface instead of borrowing the app's
    // static Material3 colorSurfaceVariant.
    // Legacy included: it used to fall through to `bg_settings_card`, which resolves
    // `?attr/colorSurfaceVariant` against the system dark-mode setting, so on a
    // light-mode phone the card came out light under Legacy's light text.
    val cardBg = t.surfaceCard
    val d = resources.displayMetrics.density
    val cardDrawable = { GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 20 * d
        setColor(cardBg)
    } }
    listOf(
        settingsAccountContainer,
        settingsThemeContainer, settingsLabelsContainer,
        settingsUnifiedPushContainer, settingsCalendarContainer,
        settingsContactsContainer, settingsInfoRow,
        findViewById<LinearLayout>(R.id.settingsDisplayEntry),
        findViewById<LinearLayout>(R.id.settingsNotificationsEntry),
        findViewById<LinearLayout>(R.id.settingsCalendarEntry),
        findViewById<LinearLayout>(R.id.settingsContactsEntry),
        findViewById<LinearLayout>(R.id.settingsImagesCard),
        findViewById<LinearLayout>(R.id.settingsReadingCard),
        findViewById<LinearLayout>(R.id.settingsSwipeCard),
        findViewById<LinearLayout>(R.id.settingsIcsCard),
        findViewById<LinearLayout>(R.id.settingsVcfCard)
    ).forEach { it.background = cardDrawable() }
    settingsDetailPage.setBackgroundColor(bgInt)

    // Tint settings chevrons and info row icons with the on-ground accent
    val accentTint = ColorStateList.valueOf(tokens.accentOnGround(currentAccentColor.toColorInt()))
    settingsAccountAddRow.compoundDrawableTintList = accentTint
    // The pencil affordance on the profile row follows the accent like other chevrons.
    findViewById<ImageView>(R.id.settingsAccountEditIcon)?.imageTintList = accentTint
    settingsImportIcsRow.compoundDrawableTintList = accentTint
    settingsExportIcsRow.compoundDrawableTintList = accentTint
    settingsImportVcfRow.compoundDrawableTintList = accentTint
    settingsExportVcfRow.compoundDrawableTintList = accentTint
    settingsInfoIcon.imageTintList = accentTint
    settingsInfoArrow.imageTintList = accentTint

    // Update detail view header if visible
    if (isShowingEmailDetail) {
        // The container is what shows through while a swipe drags the body sideways.
        emailDetailContainer.setBackgroundColor(bgInt)
        detailHeaderRow.setBackgroundColor(toolbarInt)
        emailDetailContainer.getChildAt(0).setBackgroundColor(toolbarInt)
        detailFrom.setTextColor(textInt)
        detailSubject.setTextColor(textInt)
        detailDate.setTextColor(secondaryTextInt)
        detailToText.setTextColor(secondaryTextInt)
    }

    applySystemBars()

    // Tagged views (hairlines, secondary labels) — repainted last so this pass wins
    // over updateContainerTextColors, which paints every TextView with the primary colour.
    applyTokenTags(drawerLayout)

    applyAccentColor()
    emailAdapter.notifyDataSetChanged()
    // applyTheme nulls itemBackground above; rebuild to restore the accent highlight
    // stateList immediately instead of waiting for the next folder/category change.
    rebuildDrawerMenuPublic()
}

internal fun MainActivity.getOnAccentColor(): Int {
    val a = currentAccentColor.toColorInt()
    val lum = Color.red(a) * 0.299 + Color.green(a) * 0.587 + Color.blue(a) * 0.114
    return if (lum > 140) Color.BLACK else Color.WHITE
}

/**
 * Theme-aware colours for a floating-label outlined field (Courier-style): the hint
 * sits centered in the box while empty and animates to the top-start edge on focus.
 * Used by both the login screen and the add-account dialog.
 */
internal fun MainActivity.styleOutlinedField(
    layout: com.google.android.material.textfield.TextInputLayout
) {
    val accent = currentAccentColor.toColorInt()
    val t = tokens
    val textColor = t.inputText
    val idleLabel = t.inputLabel
    val idleStroke = t.inputStroke
    val boxFill = t.inputBox

    val states = arrayOf(
        intArrayOf(android.R.attr.state_focused),
        intArrayOf(-android.R.attr.state_focused)
    )
    layout.boxBackgroundColor = boxFill
    layout.setBoxStrokeColorStateList(ColorStateList(states, intArrayOf(accent, idleStroke)))
    layout.defaultHintTextColor = ColorStateList(states, intArrayOf(accent, idleLabel))
    layout.hintTextColor = ColorStateList.valueOf(accent)
    layout.setStartIconTintList(ColorStateList(states, intArrayOf(accent, idleLabel)))
    layout.setEndIconTintList(ColorStateList(states, intArrayOf(accent, idleLabel)))
    layout.editText?.apply {
        setTextColor(textColor)
        highlightColor = accent
    }
}

internal fun MainActivity.styleLoginInputs() {
    listOf(emailInputLayout, passwordInputLayout, serverUrlInputLayout)
        .forEach { styleOutlinedField(it) }
}

/** Pill-shaped accent button for primary actions (MD3 filled button shape). */
internal fun MainActivity.styleAccentButton(button: Button, forceColor: Int? = null) {
    val d = resources.displayMetrics.density
    val btnColor = forceColor ?: currentAccentColor.toColorInt()
    button.backgroundTintList = null
    button.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999 * d
        setColor(btnColor)
    }
    button.setTextColor(getOnAccentColor())
    button.isAllCaps = false
    button.stateListAnimator = null
    button.alpha = if (button.isEnabled) 1f else 0.4f
    button.setPadding(
        (24 * d).toInt(), (14 * d).toInt(),
        (24 * d).toInt(), (14 * d).toInt()
    )
    button.letterSpacing = 0.01f
}

internal fun MainActivity.applyAccentColor() {
    val accentInt = currentAccentColor.toColorInt()
    val onAccent = getOnAccentColor()
    val accentTint = ColorStateList.valueOf(accentInt)
    val t = tokens
    val barContent = topBarContentColor()
    // Tonal FAB (MD3 "secondary container" style): accent-tinted surface, accent icon.
    fabCompose.backgroundTintList = ColorStateList.valueOf(t.accentContainer(accentInt))
    // The top bar sits on the theme ground: the accent marks actions and selection,
    // it no longer paints the whole header and status bar.
    toolbar.setBackgroundColor(t.background)
    toolbar.setTitleTextColor(barContent)
    drawerToggle.drawerArrowDrawable.color = barContent
    applyNavIconTint(barContent)
    topBarAccentArea.setBackgroundColor(t.background)
    // The connection banner is themed here too: changing the accent must repaint its
    // Retry/Details actions immediately, not only on the next failure or app restart.
    styleConnectionBanner()
    // Pull-to-refresh spinner follows the palette instead of the stock blue/white:
    // accent arrow on the theme's card surface.
    mailSwipeRefresh.setColorSchemeColors(t.accentOnGround(accentInt))
    mailSwipeRefresh.setProgressBackgroundColorSchemeColor(t.surfaceCard)
    // Update settings entry icons and chevrons immediately
    val entryVisuals = listOf(
        intArrayOf(R.id.settingsDisplayIconBubble, R.id.settingsDisplayIcon, R.id.settingsDisplayChevron),
        intArrayOf(R.id.settingsNotificationsIconBubble, R.id.settingsNotificationsIcon, R.id.settingsNotificationsChevron),
        intArrayOf(R.id.settingsCalendarIconBubble, R.id.settingsCalendarIcon, R.id.settingsCalendarEntryChevron),
        intArrayOf(R.id.settingsContactsIconBubble, R.id.settingsContactsIcon, R.id.settingsContactsEntryChevron)
    )
    val bubbleRadius = 10 * resources.displayMetrics.density
    val bubbleColor = t.accentSoft(accentInt)
    val bubbleIconTint = ColorStateList.valueOf(t.accentOnGround(accentInt))
    for (ids in entryVisuals) {
        findViewById<android.widget.FrameLayout>(ids[0])?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = bubbleRadius
            setColor(bubbleColor)
        }
        findViewById<ImageView>(ids[1])?.imageTintList = bubbleIconTint
        findViewById<ImageView>(ids[2])?.imageTintList = accentTint
    }
    settingsImportIcsRow.compoundDrawableTintList = accentTint
    settingsExportIcsRow.compoundDrawableTintList = accentTint
    settingsImportVcfRow.compoundDrawableTintList = accentTint
    settingsExportVcfRow.compoundDrawableTintList = accentTint
    settingsInfoIcon.imageTintList = accentTint
    settingsInfoArrow.imageTintList = accentTint
    searchBarTitle.setTextColor(t.textSecondary)
    searchInput.setTextColor(t.textPrimary)
    searchInput.setHintTextColor(t.textMuted)
    searchClearBtn.imageTintList = ColorStateList.valueOf(t.textSecondary)
    val d = resources.displayMetrics.density
    searchBarContainer.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999 * d
        setColor(t.surfaceCard)
    }
    selectionBarContainer.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999 * d
        setColor(t.accentSoft(accentInt))
    }
    applySystemBars()
    // Switch tint: lighter accent when ON, darkened accent when OFF
    val darkAccent = darkenColor(accentInt, 0.5f)
    val lightAccent = lightenColor(accentInt, 1.3f)
    val thumbTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(lightAccent, darkAccent)
    )
    val trackTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(accentInt, darkAccent)
    )
    // Thumb press/toggle ripple ("aura"): default uses Android's blue colorControlHighlight.
    // Replace with an accent-tinted borderless ripple so it matches the chosen accent.
    val auraColor = ColorStateList.valueOf(
        android.graphics.Color.argb(
            90,
            android.graphics.Color.red(accentInt),
            android.graphics.Color.green(accentInt),
            android.graphics.Color.blue(accentInt)
        )
    )
    listOf(loadImagesSwitch, loadFaviconsSwitch, threadConversationsSwitch, showCategoryCountsSwitch,
        unifiedPushSwitch, sseSwitch, calendarEnabledSwitch, contactsEnabledSwitch).forEach {
        it.setThumbTintList(thumbTint)
        it.setTrackTintList(trackTint)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            it.background = android.graphics.drawable.RippleDrawable(auraColor, null, null)
        }
    }
    // Primary accent buttons (settings test, login, onboarding)
    styleAccentButton(loginButton, forceColor = DEFAULT_ACCENT_HEX.toColorInt())
    onboardingNextFab.backgroundTintList = ColorStateList.valueOf(accentInt)
    onboardingNextFab.imageTintList = ColorStateList.valueOf(onAccent)
    fabCompose.imageTintList = ColorStateList.valueOf(t.accentOnGround(accentInt))
    composeSendButton.imageTintList = ColorStateList.valueOf(tokens.accentOnGround(accentInt))
    composeAttachButton.imageTintList = ColorStateList.valueOf(tokens.accentOnGround(accentInt))
    val quoteTint = ColorStateList.valueOf(tokens.textSecondary)
    quoteIndicatorRemove.imageTintList = quoteTint
    updateAccentColorPreview()
    // Selection bar icons and count text
    val selIconTint = ColorStateList.valueOf(barContent)
    listOf(selectionCloseBtn, selectionArchiveBtn, selectionDeleteBtn, selectionReadBtn, selectionMoreBtn).forEach {
        it.imageTintList = selIconTint
    }
    selectionCountText.setTextColor(barContent)
    // Top-bar send button (shown during compose): the one primary action in the bar.
    topBarSendButton.imageTintList = ColorStateList.valueOf(t.accentOnGround(accentInt))
    // Settings value rows: plain rows with a secondary value and chevron on the
    // trailing edge; the whole row is the tap target.
    val valueTexts = listOf(
        themeDropdownText, settingsCalProviderText, settingsCalTimeFormatText,
        settingsCalTimeZoneText, settingsContactsShowText,
        markReadDelayDropdownText, swipeLeftDropdownText, swipeRightDropdownText)
    valueTexts.forEach { it.setTextColor(t.textSecondary) }
    val valueChevronTint = ColorStateList.valueOf(t.textSecondary)
    listOf(
        R.id.themeChevron, R.id.settingsCalProviderChevron,
        R.id.settingsCalTimeFormatChevron, R.id.settingsCalTimeZoneChevron,
        R.id.settingsContactsShowChevron, R.id.markReadDelayChevron,
        R.id.swipeLeftChevron, R.id.swipeRightChevron
    ).forEach { findViewById<ImageView>(it)?.imageTintList = valueChevronTint }
    val dropdownBg = Color.TRANSPARENT
    val dropdownStroke = t.inputStroke
    val dropdownText = t.textPrimary
    settingsEditLabelsButton.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999 * d
        setColor(dropdownBg)
        setStroke(d.toInt(), dropdownStroke)
    }
    settingsEditLabelsButton.setTextColor(dropdownText)
    settingsEditLabelsButton.gravity = android.view.Gravity.CENTER
    settingsEditLabelsButton.setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
    settingsEditFoldersButton.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999 * d
        setColor(dropdownBg)
        setStroke(d.toInt(), dropdownStroke)
    }
    settingsEditFoldersButton.setTextColor(dropdownText)
    settingsEditFoldersButton.gravity = android.view.Gravity.CENTER
    settingsEditFoldersButton.setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
    settingsCalAddProviderButton.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999 * d
        setColor(dropdownBg)
        setStroke(d.toInt(), dropdownStroke)
    }
    settingsCalAddProviderButton.setTextColor(dropdownText)
    settingsCalAddProviderButton.gravity = android.view.Gravity.CENTER
    settingsCalAddProviderButton.setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
    updateSettingsDropdownDisplays()
    // Refresh drawer account header/list so row backgrounds, pencil and arrow
    // pick up the new accent immediately.
    renderAccountHeader()
    // Rebuild the drawer menu so the selected-item accent bar (itemBackground)
    // updates now, instead of staying on the old colour until the next folder/category change.
    navigationView.post { rebuildDrawerMenuPublic() }
    refreshBottomNav()
}

internal fun MainActivity.saveAccentColorPreference() {
    getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        .edit().putString(MainActivity.KEY_ACCENT_COLOR, currentAccentColor).apply()
    InboxWidgetProvider.refreshAll(applicationContext)
    CalendarWidgetProvider.refreshAll(applicationContext)
    CalendarWeekWidgetProvider.refreshAll(applicationContext)
}

internal fun MainActivity.updateAccentColorPreview() {
    val dp = resources.displayMetrics.density
    val bg = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
        cornerRadius = 5 * dp
        setColor(currentAccentColor.toColorInt())
    }
    accentColorPreview.background = bg
}

internal fun MainActivity.showAccentColorDialog() {
    val dp = resources.displayMetrics.density

    // Parse current accent into HSV; ensure vibrant defaults
    val pendingHsv = FloatArray(3).also { hsv ->
        Color.colorToHSV(
            runCatching { currentAccentColor.toColorInt() }.getOrDefault(DEFAULT_ACCENT_HEX.toColorInt()),
            hsv
        )
        if (hsv[1] < 0.4f) hsv[1] = 0.85f
        if (hsv[2] < 0.4f) hsv[2] = 0.95f
    }

    val wheel = buildHueWheel(pendingHsv, 224)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        val p = (16 * dp).toInt()
        setPadding(p, (14 * dp).toInt(), p, (4 * dp).toInt())
        addView(wheel.also { (it.layoutParams as LinearLayout.LayoutParams).bottomMargin = (20 * dp).toInt() })
        addView(buildPresetSwatchRow(pendingHsv, wheel))
    }

    showCardDialog("Accent color", root, "Apply") {
        currentAccentColor = hsvHex(pendingHsv)
        saveAccentColorPreference()
        applyAccentColor()
        emailAdapter.notifyDataSetChanged()
        true
    }
}

internal fun MainActivity.showAccountColorDialog(email: String, onColorSet: () -> Unit) {
    val dp = resources.displayMetrics.density

    val pendingHsv = FloatArray(3).also { hsv ->
        Color.colorToHSV(getAccountColor(email), hsv)
        if (hsv[1] < 0.4f) hsv[1] = 0.85f
        if (hsv[2] < 0.4f) hsv[2] = 0.95f
    }

    val wheel = buildHueWheel(pendingHsv, 224)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        val p = (16 * dp).toInt()
        setPadding(p, (14 * dp).toInt(), p, (4 * dp).toInt())
        addView(wheel.also { (it.layoutParams as LinearLayout.LayoutParams).bottomMargin = (20 * dp).toInt() })
        addView(buildPresetSwatchRow(pendingHsv, wheel))
    }

    showCardDialog(email.substringBefore("@"), root, "Apply") {
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        prefs.edit().putInt("account_color_$email", Color.HSVToColor(pendingHsv)).apply()
        emailAdapter.notifyDataSetChanged()
        renderAccountHeader()
        onColorSet()
        true
    }
}

/** Re-tints the toolbar navigation icon (hamburger or back-arrow) to [color]. */
internal fun MainActivity.applyNavIconTint(color: Int) {
    toolbar.navigationIcon?.let { icon ->
        androidx.core.graphics.drawable.DrawableCompat.setTint(
                androidx.core.graphics.drawable.DrawableCompat.wrap(icon).mutate(),
                color
        )
    }
    searchBarMenuIcon.imageTintList = ColorStateList.valueOf(color)
}

internal fun MainActivity.handleNavigationClick() {
    when {
        composeContainer.visibility == View.VISIBLE -> attemptLeaveCompose()
        settingsContainer.visibility == View.VISIBLE -> {
            if (currentSettingsSection != MainActivity.SettingsSection.ROOT) attemptLeaveSettingsSubmenu()
            else showMailboxScreen()
        }
        isShowingEmailDetail -> closeEmailDetail()
        isSearchActive -> deactivateSearch()
    }
}

internal fun MainActivity.setDrawerIndicator(enabled: Boolean) {
    drawerToggle.isDrawerIndicatorEnabled = enabled
    searchBarMenuIcon.setImageResource(
        if (enabled) R.drawable.ic_menu_24dp else R.drawable.ic_arrow_back_24dp
    )
    searchBarMenuIcon.imageTintList = ColorStateList.valueOf(topBarContentColor())
}

/** Icon and title colour for the top bar, which sits on the theme background. */
internal fun MainActivity.topBarContentColor(): Int = tokens.textPrimary

/**
 * Insets the whole window by the system bars (and the IME) so the pre-edge-to-edge layout
 * — which has no per-view inset handling — stays clear of them. Android 15+ forces
 * edge-to-edge and Android 16 (targetSdk 36) disables the legacy opt-out, so the padding
 * has to be applied here; the bar areas themselves are painted by the window background
 * in [applySystemBars]. Installed once, right after setContentView.
 */
internal fun MainActivity.installSystemBarInsets() {
    val decor = window.decorView
    ViewCompat.setOnApplyWindowInsetsListener(decor) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
        insets
    }
    ViewCompat.requestApplyInsets(decor)
}

/**
 * Paints the transparent system bar areas and tints their icons. From Android 15 on the
 * window is always edge-to-edge and statusBarColor / navigationBarColor /
 * systemUiVisibility are ignored, so the bar areas take the window background colour
 * (the same colour the status bar used to have) and the icon tint is toggled through the
 * insets controller.
 */
internal fun MainActivity.applySystemBars() {
    val t = tokens
    window.decorView.setBackgroundColor(t.background)
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !t.isDark
        isAppearanceLightNavigationBars = !t.isDark
    }
    // Theme changes repaint the decor background and toggle the icon appearance,
    // which can coincide with a fresh insets dispatch where the padding applied by
    // installSystemBarInsets ends up stale/zero — the top bar and bottom nav then
    // slide under the system bars until the app is restarted. Re-installing the
    // listener and re-dispatching the live insets re-syncs the padding right away;
    // ids/params are fixed so this is idempotent and cheap.
    installSystemBarInsets()
}

internal fun MainActivity.updateCustomTopBar(title: String, inMailbox: Boolean = false) {
    // The fixed folder-label row is retired; the current category is shown
    // inside the search bar itself instead of "Search mail".
    folderLabel.visibility = View.GONE
    if (title.isNotBlank()) searchBarTitle.text = title
}

internal fun MainActivity.updateContainerTextColors(view: View, primaryColor: Int, secondaryColor: Int) {
    when (view) {
        // Outlined fields own their colours (see styleOutlinedField); recursing into
        // them would repaint the floating label and box with the generic text colours.
        is com.google.android.material.textfield.TextInputLayout -> return
        is EditText -> {
            view.setTextColor(primaryColor)
            view.setHintTextColor(secondaryColor)
            view.backgroundTintList = ColorStateList.valueOf(secondaryColor)
        }
        is CompoundButton -> {
            view.setTextColor(primaryColor)
            CompoundButtonCompat.setButtonTintList(view, ColorStateList.valueOf(primaryColor))
        }
        is Button -> {
            view.setTextColor(primaryColor)
        }
        is TextView -> {
            view.setTextColor(primaryColor)
        }
        is ViewGroup -> {
            for (i in 0 until view.childCount) {
                updateContainerTextColors(view.getChildAt(i), primaryColor, secondaryColor)
            }
        }
    }
}

internal fun MainActivity.tintActionModeBar() {
    val accent = currentAccentColor.toColorInt()
    val onAccent = getOnAccentColor()
    window.decorView.post {
        fun android.view.View.tintImages() {
            if (this is ImageView) imageTintList = ColorStateList.valueOf(onAccent)
            if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).tintImages()
        }
        fun android.view.View.applyAccent(): Boolean {
            if (javaClass.name.let { it.contains("ActionBarContextView") || it.contains("ActionModeBar") }) {
                setBackgroundColor(accent)
                if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).tintImages()
                return true
            }
            if (this is ViewGroup) for (i in 0 until childCount) { if (getChildAt(i).applyAccent()) return true }
            return false
        }
        window.decorView.applyAccent()
    }
}

internal fun MainActivity.darkenColor(color: Int, factor: Float = 0.72f): Int = Color.rgb(
    (Color.red(color) * factor).toInt().coerceIn(0, 255),
    (Color.green(color) * factor).toInt().coerceIn(0, 255),
    (Color.blue(color) * factor).toInt().coerceIn(0, 255)
)

internal fun MainActivity.lightenColor(color: Int, factor: Float = 1.3f): Int = Color.rgb(
    (Color.red(color) * factor).toInt().coerceIn(0, 255),
    (Color.green(color) * factor).toInt().coerceIn(0, 255),
    (Color.blue(color) * factor).toInt().coerceIn(0, 255)
)

/** Main surface colour of the active theme — the same value [applyTheme] paints containers with. */
internal fun MainActivity.getThemeBackgroundColor(): Int = tokens.background

/** Toolbar/header surface of the active theme (second slot of the palette). */
internal fun MainActivity.getThemeToolbarColor(): Int = tokens.surface

internal fun MainActivity.getDialogBackgroundColor(): Int = tokens.surfaceDialog

// ---------------------------------------------------------------------------
// Screen transition helpers
// ---------------------------------------------------------------------------

/**
 * Animate a container into view (forward navigation: enter from right).
 * Call AFTER setting visibility = VISIBLE.
 */
internal fun android.view.View.animateScreenIn() {
    alpha = 0f
    translationX = width * 0.06f
    animate()
        .alpha(1f)
        .translationX(0f)
        .setDuration(scaledDuration(300))
        .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
        .start()
}

/**
 * Animate a container out of view (forward navigation: exit to left), then hide it.
 */
internal fun android.view.View.animateScreenOut(onEnd: (() -> Unit)? = null) {
    animate()
        .alpha(0f)
        .setDuration(scaledDuration(160))
        .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
        .withEndAction {
            visibility = android.view.View.GONE
            alpha = 1f
            onEnd?.invoke()
        }
        .start()
}

/**
 * Animate a container back into view (back navigation: fade in).
 * Call AFTER setting visibility = VISIBLE.
 */
internal fun android.view.View.animateScreenInBack() {
    alpha = 0f
    translationX = 0f
    animate()
        .alpha(1f)
        .setDuration(scaledDuration(250))
        .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
        .start()
}

/**
 * Animate the detail container out (back nav: slide right), then hide it.
 */
internal fun android.view.View.animateScreenOutBack(onEnd: (() -> Unit)? = null) {
    animate()
        .alpha(0f)
        .translationX(width * 0.06f)
        .setDuration(scaledDuration(200))
        .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
        .withEndAction {
            visibility = android.view.View.GONE
            alpha = 1f
            translationX = 0f
            onEnd?.invoke()
        }
        .start()
}

/** Scale-pulse feedback for icon buttons (star, etc.). */
internal fun android.view.View.animateTap() {
    animate().scaleX(0.75f).scaleY(0.75f).setDuration(scaledDuration(80))
        .withEndAction {
            animate().scaleX(1f).scaleY(1f)
                .setDuration(scaledDuration(160))
                .setInterpolator(android.view.animation.OvershootInterpolator(2f))
                .start()
        }.start()
}

/** Show FAB with scale-in animation. */
internal fun android.view.View.animateFabIn() {
    if (visibility == android.view.View.VISIBLE) return
    scaleX = 0f; scaleY = 0f; alpha = 0f
    visibility = android.view.View.VISIBLE
    animate().scaleX(1f).scaleY(1f).alpha(1f)
        .setStartDelay(scaledDuration(120))
        .setDuration(scaledDuration(250))
        .setInterpolator(android.view.animation.OvershootInterpolator(1.5f))
        .start()
}

/** Hide FAB with scale-out animation. */
internal fun android.view.View.animateFabOut() {
    if (visibility != android.view.View.VISIBLE) return
    animate().scaleX(0f).scaleY(0f).alpha(0f)
        .setDuration(scaledDuration(150))
        .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
        .withEndAction { visibility = android.view.View.GONE; scaleX = 1f; scaleY = 1f; alpha = 1f }
        .start()
}

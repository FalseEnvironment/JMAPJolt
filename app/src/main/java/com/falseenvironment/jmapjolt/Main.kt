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
import android.os.PowerManager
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.viewpager2.widget.ViewPager2
import coil3.load
import com.google.android.material.navigation.NavigationView
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.unifiedpush.android.connector.INSTANCE_DEFAULT
import org.unifiedpush.android.connector.UnifiedPush

class MainActivity : AppCompatActivity() {

    internal enum class SwipeAction {
        DELETE,
        ARCHIVE,
        MARK_READ,
        MARK_SPAM
    }
    internal enum class SettingsSection {
        ROOT,
        GENERAL,
        SWIPE,
        UNIFIED_PUSH,
        THEME,
        CALENDAR,
        CONTACTS
    }

    internal lateinit var drawerLayout: DrawerLayout
    internal lateinit var navigationView: NavigationView
    internal lateinit var toolbar: Toolbar
    internal lateinit var drawerToggle: ActionBarDrawerToggle
    internal lateinit var onboardingContainer: LinearLayout
    internal lateinit var onboardingBottomBar: android.widget.RelativeLayout
    internal lateinit var onboardingPager: androidx.viewpager2.widget.ViewPager2
    internal lateinit var onboardingNextFab: com.google.android.material.floatingactionbutton.FloatingActionButton
    internal lateinit var onboardingDots: LinearLayout
    internal var loginFromOnboarding = false
    internal var onboardingPermRefresh: (() -> Unit)? = null
    internal var pendingMailboxShow = false
    internal lateinit var loginContainer: LinearLayout
    internal lateinit var loginBackBtn: ImageView
    internal lateinit var loadingOverlay: FrameLayout
    internal lateinit var settingsContainer: ScrollView
    internal lateinit var settingsRootPage: LinearLayout
    internal lateinit var settingsDetailPage: LinearLayout
    internal var settingsRootScrollY: Int = 0
    internal lateinit var settingsMenuContainer: LinearLayout
    internal lateinit var settingsLabelsContainer: LinearLayout
    internal lateinit var settingsSwipeContainer: LinearLayout
    internal lateinit var settingsUnifiedPushContainer: LinearLayout

    internal lateinit var settingsThemeContainer: LinearLayout
    internal lateinit var settingsCalendarContainer: LinearLayout
    internal lateinit var settingsImportIcsRow: TextView
    internal lateinit var settingsExportIcsRow: TextView
    internal lateinit var settingsContactsContainer: LinearLayout
    internal lateinit var settingsContactsOptions: LinearLayout
    internal lateinit var contactsEnabledSwitch: SwitchCompat
    internal lateinit var settingsImportVcfRow: TextView
    internal lateinit var settingsExportVcfRow: TextView
    internal lateinit var settingsInfoRow: LinearLayout
    internal lateinit var settingsInfoIcon: ImageView
    internal lateinit var settingsInfoArrow: ImageView
    internal lateinit var loadImagesSwitch: SwitchCompat
    internal lateinit var loadFaviconsSwitch: SwitchCompat
    internal lateinit var threadConversationsSwitch: SwitchCompat
    internal lateinit var showCategoryCountsSwitch: SwitchCompat
    /** Whether reply/forward chains are collapsed into chat-style conversations. */
    @Volatile internal var threadConversationsEnabled: Boolean = true
    /** Whether the drawer shows an unread/total count next to each category. */
    @Volatile internal var showCategoryCounts: Boolean = true
    // Guards the favicon switch listener against re-entry while we toggle it programmatically.
    internal var suppressFaviconToggle = false
    internal var themeIdx: Int = 0
    internal lateinit var themeDropdown: LinearLayout
    internal lateinit var themeDropdownText: TextView
    internal lateinit var emailInput: EditText
    internal lateinit var passwordInput: EditText
    internal lateinit var serverUrlInput: EditText
    internal lateinit var emailInputLayout: com.google.android.material.textfield.TextInputLayout
    internal lateinit var passwordInputLayout: com.google.android.material.textfield.TextInputLayout
    internal lateinit var serverUrlInputLayout: com.google.android.material.textfield.TextInputLayout
    internal lateinit var loginButton: Button
    internal lateinit var oauthLoginButton: Button
    internal lateinit var mailboxContainer: FrameLayout
    internal lateinit var emailsRecyclerView: RecyclerView
    internal lateinit var emailDetailContainer: EmailDetailContainer
    internal lateinit var detailFrom: TextView
    internal lateinit var detailHeaderRow: LinearLayout
    internal lateinit var detailSubject: TextView
    internal lateinit var detailDate: TextView
    internal lateinit var detailToText: TextView
    internal lateinit var detailMoreButton: ImageView
    internal lateinit var searchChipsScroll: android.widget.HorizontalScrollView
    internal lateinit var searchChipsRow: LinearLayout
    internal var searchScope: Int? = null
    internal lateinit var detailBody: LinearLayout
    internal lateinit var detailScroll: androidx.core.widget.NestedScrollView
    internal var detailBarHidden = false
    internal var detailBarHeight = 0
    // Scroll-linked header collapse: current upward offset in px (0 = fully shown).
    internal var detailBarOffset = 0f
    internal var detailSwipeAnimating = false
    internal val prefetchingIds = mutableSetOf<String>()
    internal lateinit var detailWebView: android.webkit.WebView
    // Async WebView startup: the WebView is built only once the engine is warm, so
    // launch never pays its constructor on the main thread.
    internal var detailWebViewStartupDone = false
    internal var detailWebViewStartupFailed = false
    internal var pendingDetailEmail: DisplayEmail? = null
    internal var pendingDetailFromSwipe = false
    internal fun hasDetailWebView(): Boolean = this::detailWebView.isInitialized
    // Shown in place of the body when the WebView renderer dies; tapping reloads.
    internal var detailRetryView: android.widget.TextView? = null
    // Preview panel that slides in with the finger during detail swipes,
    // showing the adjacent email's content instead of an empty gap.
    internal var detailPreviewPanel: LinearLayout? = null
    internal var detailPreviewWebView: android.webkit.WebView? = null
    internal var detailPreviewKey: String? = null
    // Built documents for the detail view, by theme/accent/id/body length. Sanitising a
    // body is tens of ms of main-thread work; a swipe must never pay it mid-gesture.
    internal val detailHtmlCache =
            object : android.util.LruCache<String, String>(2_000_000) {
                override fun sizeOf(key: String, value: String): Int = value.length
            }
    internal lateinit var mailSwipeRefresh: SwipeRefreshLayout
    /** Themed snackbar on screen; a new one replaces it instead of stacking. */
    internal var currentThemedPill: View? = null
    internal lateinit var connectionBanner: LinearLayout
    internal lateinit var connectionBannerIcon: ImageView
    internal lateinit var connectionBannerText: TextView
    internal lateinit var connectionBannerRetry: TextView
    internal lateinit var connectionBannerDetail: TextView
    internal val connectionUi = ConnectionUiState()
    internal var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    internal lateinit var unifiedPushSwitch: SwitchCompat
    internal lateinit var sseSwitch: SwitchCompat
    internal lateinit var settingsUnifiedPushStatus: TextView
    internal lateinit var emptyStateView: LinearLayout
    internal lateinit var emptyStateIconView: ImageView
    internal lateinit var emptyStateTitle: TextView
    internal lateinit var emptyStateHint: TextView
    internal lateinit var status: TextView
    internal lateinit var customTopBar: LinearLayout
    internal lateinit var topBarAccentArea: LinearLayout
    internal lateinit var settingsEditLabelsButton: TextView
    internal lateinit var settingsEditFoldersButton: TextView
    internal lateinit var folderLabel: TextView
    internal lateinit var searchBarMenuIcon: ImageView
    internal lateinit var searchBarTitle: TextView
    internal lateinit var searchBarContainer: LinearLayout
    internal var swipeRightActionIdx: Int = 0
    internal var swipeLeftActionIdx: Int = 0
    internal lateinit var swipeRightDropdown: LinearLayout
    internal lateinit var swipeLeftDropdown: LinearLayout
    internal lateinit var swipeRightDropdownText: TextView
    internal lateinit var swipeLeftDropdownText: TextView
    /** Seconds an email must stay open before it's marked seen; 0 = instant (default). */
    internal var markReadDelaySeconds: Int = 0
    internal lateinit var markReadDelayDropdown: LinearLayout
    internal lateinit var markReadDelayDropdownText: TextView
    internal lateinit var settingsCalProviderDropdown: LinearLayout
    internal lateinit var settingsCalProviderText: TextView
    internal lateinit var settingsCalTimeFormatDropdown: LinearLayout
    internal lateinit var settingsCalTimeFormatText: TextView
    internal lateinit var settingsCalTimeZoneDropdown: LinearLayout
    internal lateinit var settingsCalTimeZoneText: TextView
    internal lateinit var settingsContactsShowDropdown: LinearLayout
    internal lateinit var settingsContactsShowText: TextView
    internal lateinit var settingsAccountContainer: LinearLayout
    internal lateinit var settingsAccountProfileRow: LinearLayout
    internal lateinit var settingsAccountAddRow: TextView
    internal lateinit var calendarEnabledSwitch: SwitchCompat
    internal lateinit var settingsCalAddProviderButton: TextView
    internal lateinit var topBarSendButton: ImageView
    internal lateinit var detailReplyButton: ImageView
    internal lateinit var detailForwardButton: ImageView
    internal lateinit var detailArchiveButton: ImageView
    internal lateinit var detailTrashButton: ImageView
    internal lateinit var detailMoveButton: ImageView
    internal lateinit var detailStarButton: ImageView
    internal var currentDetailEmail: DisplayEmail? = null
    internal lateinit var quoteIndicatorRow: LinearLayout
    internal lateinit var quoteIndicatorLabel: TextView
    internal lateinit var quoteIndicatorRemove: ImageView
    internal lateinit var quoteIndicatorDivider: View
    // Faithful HTML of the original message, appended verbatim at send time (reply/forward).
    internal var pendingQuoteHtml: String? = null
    internal lateinit var fabCompose: com.google.android.material.floatingactionbutton.FloatingActionButton
    internal lateinit var composeContainer: LinearLayout
    internal lateinit var composeSendButton: ImageView
    internal lateinit var composeFromLabel: LinearLayout
    internal lateinit var composeFromText: TextView
    internal lateinit var composeToChipsGroup: com.google.android.material.chip.ChipGroup
    internal lateinit var composeCcChipsGroup: com.google.android.material.chip.ChipGroup
    internal lateinit var composeBccChipsGroup: com.google.android.material.chip.ChipGroup
    internal lateinit var composeToRow: LinearLayout
    internal lateinit var composeCcRow: LinearLayout
    internal lateinit var composeBccRow: LinearLayout
    internal lateinit var composeToExpand: ImageView
    internal lateinit var composeCcExpand: ImageView
    internal val recipientEmails = mutableListOf<String>()
    internal val ccEmails = mutableListOf<String>()
    internal val bccEmails = mutableListOf<String>()
    // Active recipient category: 0 = To, 1 = Cc, 2 = Bcc. Follows the focused input.
    internal var composeCategory = 0
    internal var selectedFromEmail = ""
    internal lateinit var composeToInput: EditText
    internal lateinit var composeCcInput: EditText
    internal lateinit var composeBccInput: EditText
    internal lateinit var composeContactsButton: ImageView
    internal lateinit var composeSubjectInput: EditText
    internal lateinit var composeBodyInput: ComposeBodyEditText
    internal lateinit var formatToolbar: LinearLayout
    internal lateinit var formatToolbarRow: LinearLayout
    internal lateinit var composeAttachButton: ImageView
    internal lateinit var attachmentChipScroll: HorizontalScrollView
    internal lateinit var attachmentChipContainer: LinearLayout
    internal lateinit var attachmentChipDivider: View
    internal val activeFormats = mutableSetOf<String>()
    internal val formatButtons = mutableMapOf<String, View>()
    // Idle/active backgrounds per toolbar button, built once per compose session.
    internal val formatButtonBackgrounds = mutableMapOf<String, Pair<android.graphics.drawable.Drawable, android.graphics.drawable.Drawable>>()
    // Formats captured by the format painter; null when the tool is off.
    internal var formatPainterFormats: Set<String>? = null
    internal var formatPainterSticky = false
    // List mode for the compose editor: 0 = none, 1 = bullet, 2 = numbered.
    internal var composeListMode = 0
    internal var composeListNextNumber = 1
    // Guards the body TextWatcher against re-entrancy during programmatic list edits.
    internal var composeSelfEdit = false
    // True between beforeTextChanged and afterTextChanged, so caret moves inside a
    // keystroke do not overwrite the formats armed for the text being typed.
    internal var composeEditInProgress = false

    data class AttachmentData(val uri: Uri, val name: String, val mimeType: String, val size: Long)
    internal val pendingAttachments = mutableListOf<AttachmentData>()
    /** Attachments carried over from a draft opened for editing — already on the server,
     * so save/send reuses their blobId instead of re-uploading. Not shown as removable
     * chips (those need a local Uri); cleared whenever the compose screen is reset. */
    internal val carriedAttachments = mutableListOf<EmailAttachmentInfo>()

    internal val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { addAttachment(it) } }

    internal val pickFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { addAttachment(it) } }

    internal val requestStoragePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* permissions resolved; user can try picking again */ }

    /** Import a .ics file picked via the Storage Access Framework. */
    internal val importIcsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { doImportIcs(it) } }

    /** Export all local events to a .ics file created via the Storage Access Framework. */
    internal val exportIcsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri -> uri?.let { doExportIcs(it) } }

    /** Import a .vcf address book picked via the Storage Access Framework. */
    internal val importVcfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { doImportVcf(it) } }

    /** Export the address book to a .vcf file created via the Storage Access Framework. */
    internal val exportVcfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/vcard")
    ) { uri -> uri?.let { doExportVcf(it) } }
    internal lateinit var drawerAccountName: TextView
    internal lateinit var drawerAccountEmail: TextView
    internal lateinit var drawerAccountAvatar: ImageView
    internal lateinit var drawerAccountRow: LinearLayout
    internal lateinit var drawerAccountArrow: ImageView
    internal lateinit var drawerAccountsList: LinearLayout

    /** Email whose avatar is being changed by the picker; refresh hook for the open dialog. */
    internal var editingAvatarEmail: String? = null
    internal var editProfileAvatarRefresh: (() -> Unit)? = null

    internal val pickAvatarLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val email = editingAvatarEmail ?: return@registerForActivityResult
        if (uri != null) showAvatarCropDialog(uri, email)
    }
    /** Set by [ContactEditor] while its avatar picker is open; cleared once the pick resolves. */
    internal var pendingContactPhoto: ((Uri) -> Unit)? = null

    internal val pickContactPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val callback = pendingContactPhoto
        pendingContactPhoto = null
        if (uri != null) callback?.invoke(uri)
    }

    internal lateinit var accentColorPreview: View
    internal lateinit var accentColorRow: LinearLayout
    internal var currentAccentColor: String = DEFAULT_ACCENT_HEX

    /** User labels (ordered) + drawer menu ids assigned to each label keyword. */
    internal val labels = mutableListOf<EmailLabel>()
    internal val accountLabelsCache = mutableMapOf<String, List<EmailLabel>>()
    internal val folderMeta = mutableListOf<FolderMeta>()
    internal val accountFolderMetaCache = mutableMapOf<String, List<FolderMeta>>()
    internal val labelNavIds = linkedMapOf<Int, String>()
    /** navId → mailbox server ID for user-defined subfolders (no JMAP role). */
    internal val subfolderNavIds = linkedMapOf<Int, String>()
    internal lateinit var detailLabelRowView: LinearLayout
    internal val isDetailLabelRowViewInit: Boolean get() = ::detailLabelRowView.isInitialized
    internal fun debugTs(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
    internal var labelDragHelper: ItemTouchHelper? = null
    /** Pencil shown after long-pressing a drawer label/folder, and the nav id it edits. */
    internal var drawerEditPencil: ImageView? = null
    internal var drawerEditPencilNavId = 0
    /** Uptime of the last drawer drag end, used to swallow the click the release generates. */
    internal var drawerDragEndedAt = 0L
    /** Theme+accent of the item background currently applied to the drawer. */
    internal var drawerItemBackgroundKey: String? = null
    /** mailboxIds in user-defined display order for the Folders section of the drawer. */
    internal var subfolderDisplayOrder: MutableList<String> = mutableListOf()

    internal val categoryOrder =
            mutableListOf(
                    R.id.nav_inbox,
                    R.id.nav_favourite,
                    R.id.nav_archive,
                    R.id.nav_sent,
                    R.id.nav_drafts,
                    R.id.nav_spam,
                    R.id.nav_trash
            )
    internal val categoryNames = mutableMapOf<Int, String>()
    internal val emails = mutableListOf<DisplayEmail>()
    // Current page size for the visible folder. Grows by PAGE_SIZE on scroll-to-bottom.
    internal var emailLimit = JMapClient.DEFAULT_EMAIL_LIMIT
    // True while a "load more" fetch is in flight, to avoid stacking requests.
    internal var isLoadingMore = false
    // Set when a page came back shorter than requested: the folder has no more rows.
    internal var reachedFolderEnd = false
    // Rows fetched from the folder's own query so far. Not the same as emails.size:
    // inbox threading adds members that live in other mailboxes, and counting those
    // would skip rows when asking for the next page's position.
    internal var folderQueryCount = 0
    // Last server summary loaded for a folder ("account|folder" key). The next page
    // queries from this anchor, so new mail arriving at the top cannot shift the window.
    internal val folderPageAnchors: MutableMap<String, String> =
        java.util.concurrent.ConcurrentHashMap()
    internal lateinit var emailAdapter: EmailAdapter
    internal lateinit var jmapClient: JMapClient
    internal var connectedAccount: JMapClient.ConnectedAccount? = null
    internal val savedAccounts = mutableListOf<AccountEntry>()
    internal var currentAccountEmail: String? = null
    internal var selectedFolder: Int = R.id.nav_inbox
    internal var prevUpdateFolder: Int = -1
    internal val folderCache = FolderCache()
    /**
     * Folders ("account|folder") already confirmed against the server in this session.
     * Switching to one of them shows the cache and lets the poll check for changes; a
     * folder never opened since launch still fetches immediately.
     */
    internal val syncedFolders = HashSet<String>()
    /**
     * Server summaries per "account|folder" for the folder currently in memory, so a delta
     * sync can rebuild the window without re-downloading summaries that did not change.
     * Never holds optimistic state: only what a full folder fetch returned.
     */
    internal val folderSummaryCache =
            android.util.LruCache<String, Map<String, JMapClient.EmailSummary>>(4)
    internal var syncJob: Job? = null

    /** Completion of the current sync job's first fetch, used by pull-to-refresh. */
    private var syncFirstResultCallback: (() -> Unit)? = null

    /** True while the periodic sync loop for the selected folder is running. */
    internal val isPeriodicSyncActive: Boolean get() = syncJob?.isActive == true
    internal var cacheSaveJob: Job? = null
    @Volatile private var lastSseRefreshAt = 0L
    /** Accounts whose SSE credentials were rejected this session; do not relaunch their loop. */
    internal val sseAuthFailed: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    internal var searchHintJob: Job? = null
    internal var searchJob: Job? = null
    internal var searchGeneration = 0
    internal var serverSearchShown = false
    internal var searchHasMore = false
    internal var currentSettingsSection: SettingsSection = SettingsSection.ROOT
    internal var currentTheme: String = "gray"
    internal val selectedEmails = mutableSetOf<String>()
    internal val baseEmails = mutableListOf<DisplayEmail>() // unfiltered list for search

    // --- Conversation threading (chat-style) ---
    // threadKey -> all member emails (newest first). Built by buildThreadedView().
    internal val threadMembers = LinkedHashMap<String, List<DisplayEmail>>()
    // Expanded thread keys: their child messages are shown indented under the head row.
    internal val expandedThreads = mutableSetOf<String>()
    // Per-thread cap on how many child messages are currently revealed. Grows by
    // THREAD_PAGE each time the user taps the "+N more" row.
    internal val threadChildLimit = HashMap<String, Int>()

    /**
     * Stable grouping key. Conversations are grouped by normalized subject (Re:/Fwd:
     * prefixes stripped) so a forwarded/replied chain collapses into one chat even when
     * the server hands out a fresh threadId per message. Falls back to threadId, then to
     * a per-id singleton for blank subjects.
     */

    internal val replyForwardPrefix =
        Regex("^\\s*(re|fwd|fw|r|i|aw|sv|antw)\\s*(\\[\\d+])?\\s*:\\s*", RegexOption.IGNORE_CASE)

    /** Lowercased subject with leading reply/forward markers and surrounding noise removed. */

    /**
     * Collapses [full] (newest-first) into a chat-style threaded list: one head row per
     * conversation, with the other messages emitted right after it only when expanded.
     * Bakes per-row thread state (count/head/child/key) onto each DisplayEmail so DiffUtil
     * rebinds rows when threading changes, and rebuilds [threadMembers] as a side effect.
     */

    /** Toggles a conversation's expanded state and rebuilds the visible list. */

    /** Reveals the next page of hidden messages in an expanded conversation. */
    // Pending request from a widget tap: open this email once its account's data is loaded.
    internal var pendingWidgetEmailId: String? = null
    internal var pendingWidgetAccount: String? = null
    internal var widgetSwitchAttempted = false
    // Pending request from the calendar widget: open calendar (WEEK) once the UI/session is ready.
    internal var pendingOpenCalendar = false
    internal var pendingCalendarNewEvent = false
    internal var pendingCalendarEventStart = 0L
    internal var isSearchActive = false
    internal lateinit var selectionBarContainer: LinearLayout
    internal lateinit var selectionCountText: TextView
    internal lateinit var selectionCloseBtn: ImageView
    internal lateinit var selectionArchiveBtn: ImageView
    internal lateinit var selectionDeleteBtn: ImageView
    internal lateinit var selectionReadBtn: ImageView
    internal lateinit var selectionMoreBtn: ImageView
    internal lateinit var searchInput: EditText
    internal lateinit var searchClearBtn: ImageView
    private val pushMessageReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        UnifiedPushService.ACTION_PUSH_MESSAGE_RECEIVED -> {
                            if (connectedAccount != null) refreshInboxNow()
                        }
                        PushSubscriptionManager.ACTION_PUSH_STATE_CHANGED -> {
                            updateUnifiedPushStatus()
                        }
                        JmapEventSourceService.ACTION_AUTH_FAILED -> {
                            val email = intent.getStringExtra(
                                JmapEventSourceService.EXTRA_ACCOUNT_EMAIL
                            )
                            val account = connectedAccount
                            if (account != null && account.email.equals(email, ignoreCase = true)) {
                                expireSession(account)
                            }
                        }
                    }
                }
            }

    internal val requestPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {
                    isGranted: Boolean ->
                if (isGranted) {
                    Log.d(TAG, "Notification permission granted")
                } else {
                    Log.w(TAG, "Notification permission denied")
                }
                onboardingPermRefresh?.invoke()
            }

    internal val batteryExemptionLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // The user answered the "Allow to always run in the background?" dialog. When
        // the exemption is still missing, Doze would throttle the SSE foreground
        // service's network (and can kill its persistent notification), so Direct
        // Server Push (JMAP EventSource) is switched off instead of running degraded.
        // Also covers dismissing the dialog (RESULT_CANCELED, still not exempt).
        val pm = getSystemService(PowerManager::class.java)
        if (pm == null || !pm.isIgnoringBatteryOptimizations(packageName)) {
            JmapEventSourceService.setEnabled(this, false)
            JmapEventSourceService.stop(this)
            sseSwitch.isChecked = false
            // The user wanted background notifications and refused the exemption. Without
            // it the eventsource would be throttled, so lean on Doze-friendly periodic
            // checks instead of going silent; UnifiedPush, if enabled, already covers it.
            if (!PushSubscriptionManager.isEnabled(this)) {
                EmailSyncWorker.scheduleFallback(this)
            }
            showThemedSnackbar(getString(R.string.settings_sse_denied_background))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Creating the EncryptedSharedPreferences (Tink keyset + Keystore) costs
        // tens of ms. Start it here so it runs alongside layout inflation and the
        // later loadAccounts()/loadUnifiedPushPreferences() hit the cached instance.
        // SecureStorage.prefs stays synchronized, so a main-thread call that wins
        // the race simply builds it itself — no behaviour depends on this landing.
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { SecureStorage.prefs(this@MainActivity) }
        }
        // Android 15+ forces edge-to-edge and Android 16 (targetSdk 36) ignores the
        // legacy opt-out; statusBarColor / navigationBarColor / systemUiVisibility are
        // no-ops too. The layout predates edge-to-edge, so inset the whole window by the
        // system bars to keep the top bar and bottom controls clear of them — the
        // equivalent of the old decor-fits-system-windows behaviour.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        installSystemBarInsets()
        FaviconRepository.init(cacheDir)

        drawerLayout = findViewById(R.id.drawerLayout)
        navigationView = findViewById(R.id.navigationView)
        toolbar = findViewById(R.id.toolbar)
        onboardingContainer = findViewById(R.id.onboardingContainer)
        onboardingBottomBar = findViewById(R.id.onboardingBottomBar)
        onboardingPager = findViewById(R.id.onboardingPager)
        onboardingNextFab = findViewById(R.id.onboardingNextFab)
        onboardingDots = findViewById(R.id.onboardingDots)
        loginContainer = findViewById(R.id.loginContainer)
        loginBackBtn = findViewById(R.id.loginBackBtn)
        loadingOverlay = findViewById(R.id.loadingOverlay)
        settingsContainer = findViewById(R.id.settingsContainer)
        settingsRootPage = findViewById(R.id.settingsRootPage)
        settingsDetailPage = findViewById(R.id.settingsDetailPage)
        settingsMenuContainer = findViewById(R.id.settingsMenuContainer)
        settingsLabelsContainer = findViewById(R.id.settingsLabelsContainer)
        settingsSwipeContainer = findViewById(R.id.settingsSwipeContainer)
        settingsUnifiedPushContainer = findViewById(R.id.settingsUnifiedPushContainer)

        settingsThemeContainer = findViewById(R.id.settingsThemeContainer)
        settingsCalendarContainer = findViewById(R.id.settingsCalendarContainer)
        settingsInfoRow = findViewById(R.id.settingsInfoRow)
        settingsInfoIcon = findViewById(R.id.settingsInfoIcon)
        settingsInfoArrow = findViewById(R.id.settingsInfoArrow)
        loadImagesSwitch = findViewById(R.id.loadImagesSwitch)
        loadFaviconsSwitch = findViewById(R.id.loadFaviconsSwitch)
        threadConversationsSwitch = findViewById(R.id.threadConversationsSwitch)
        showCategoryCountsSwitch = findViewById(R.id.showCategoryCountsSwitch)
        themeDropdown = findViewById(R.id.themeDropdown)
        themeDropdownText = findViewById(R.id.themeDropdownText)
        emailInput = findViewById(R.id.emailInput)
        passwordInput = findViewById(R.id.passwordInput)
        serverUrlInput = findViewById(R.id.serverUrlInput)
        emailInputLayout = findViewById(R.id.emailInputLayout)
        passwordInputLayout = findViewById(R.id.passwordInputLayout)
        serverUrlInputLayout = findViewById(R.id.serverUrlInputLayout)
        loginButton = findViewById(R.id.loginButton)
        oauthLoginButton = findViewById(R.id.oauthLoginButton)
        mailboxContainer = findViewById(R.id.mailboxContainer)
        emailsRecyclerView = findViewById(R.id.emailsRecyclerView)
        mailSwipeRefresh = findViewById(R.id.mailSwipeRefresh)
        connectionBanner = findViewById(R.id.connectionBanner)
        connectionBannerIcon = findViewById(R.id.connectionBannerIcon)
        connectionBannerText = findViewById(R.id.connectionBannerText)
        connectionBannerRetry = findViewById(R.id.connectionBannerRetry)
        connectionBannerDetail = findViewById(R.id.connectionBannerDetail)
        connectionBannerRetry.setOnClickListener { retryConnection() }
        connectionBannerDetail.setOnClickListener { showConnectionLogDialog() }
        fabCompose = findViewById(R.id.fabCompose)
        composeContainer = findViewById(R.id.composeContainer)
        composeSendButton = findViewById(R.id.composeSendButton)
        composeFromLabel = findViewById(R.id.composeFromLabel)
        composeFromText = findViewById(R.id.composeFromText)
        composeToChipsGroup = findViewById(R.id.composeToChipsGroup)
        composeCcChipsGroup = findViewById(R.id.composeCcChipsGroup)
        composeBccChipsGroup = findViewById(R.id.composeBccChipsGroup)
        composeToRow = findViewById(R.id.composeToRow)
        composeCcRow = findViewById(R.id.composeCcRow)
        composeBccRow = findViewById(R.id.composeBccRow)
        composeToExpand = findViewById(R.id.composeToExpand)
        composeCcExpand = findViewById(R.id.composeCcExpand)
        composeToInput = findViewById(R.id.composeToInput)
        composeCcInput = findViewById(R.id.composeCcInput)
        composeBccInput = findViewById(R.id.composeBccInput)
        composeContactsButton = findViewById(R.id.composeContactsButton)
        composeSubjectInput = findViewById(R.id.composeSubjectInput)
        composeBodyInput = findViewById(R.id.composeBodyInput)
        formatToolbar = findViewById(R.id.formatToolbar)
        formatToolbarRow = findViewById(R.id.formatToolbarRow)
        composeAttachButton = findViewById(R.id.composeAttachButton)
        attachmentChipScroll = findViewById(R.id.attachmentChipScroll)
        attachmentChipContainer = findViewById(R.id.attachmentChipContainer)
        attachmentChipDivider = findViewById(R.id.attachmentChipDivider)
        unifiedPushSwitch = findViewById(R.id.unifiedPushSwitch)
        sseSwitch = findViewById(R.id.sseSwitch)
        settingsUnifiedPushStatus = findViewById(R.id.settingsUnifiedPushStatus)
        val frameLayout =
                FrameLayout(this).apply {
                    layoutParams =
                            ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                            )
                }
        mailSwipeRefresh.removeView(emailsRecyclerView)
        frameLayout.addView(emailsRecyclerView)

        // Empty state: icon, title and an optional recovery hint. Text and colours are
        // set per context by updateEmptyState/applyTheme.
        val emptyDp = resources.displayMetrics.density
        emptyStateView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding((32 * emptyDp).toInt(), 0, (32 * emptyDp).toInt(), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        emptyStateIconView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = null
            layoutParams = LinearLayout.LayoutParams(
                (56 * emptyDp).toInt(), (56 * emptyDp).toInt()
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (16 * emptyDp).toInt()
            }
        }
        emptyStateTitle = TextView(this).apply {
            typeRole(TextRole.Title)
            gravity = Gravity.CENTER
            maxWidth = (280 * emptyDp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        emptyStateHint = TextView(this).apply {
            typeRole(TextRole.Body)
            gravity = Gravity.CENTER
            maxWidth = (280 * emptyDp).toInt()
            setLineSpacing(0f, 1.3f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * emptyDp).toInt() }
        }
        emptyStateView.addView(emptyStateIconView)
        emptyStateView.addView(emptyStateTitle)
        emptyStateView.addView(emptyStateHint)
        frameLayout.addView(emptyStateView)
        mailSwipeRefresh.addView(frameLayout)

        status =
                findViewById<TextView>(R.id.status).apply {
                    text = getString(R.string.status_initial)
                }
        customTopBar = findViewById(R.id.customTopBar)
        topBarAccentArea = findViewById(R.id.topBarAccentArea)
        folderLabel = findViewById(R.id.folderLabel)
        searchBarMenuIcon = findViewById(R.id.searchBarMenuIcon)
        searchBarTitle = findViewById(R.id.searchBarTitle)
        searchBarContainer = findViewById(R.id.searchBarContainer)
        selectionBarContainer = findViewById(R.id.selectionBarContainer)
        selectionCountText = findViewById(R.id.selectionCountText)
        selectionCloseBtn = findViewById(R.id.selectionCloseBtn)
        selectionArchiveBtn = findViewById(R.id.selectionArchiveBtn)
        selectionDeleteBtn = findViewById(R.id.selectionDeleteBtn)
        selectionReadBtn = findViewById(R.id.selectionReadBtn)
        selectionMoreBtn = findViewById(R.id.selectionMoreBtn)
        searchInput = findViewById(R.id.searchInput)
        searchChipsScroll = findViewById(R.id.searchChipsScroll)
        searchChipsRow = findViewById(R.id.searchChipsRow)
        searchClearBtn = findViewById(R.id.searchClearBtn)
        swipeRightDropdown = findViewById(R.id.swipeRightDropdown)
        swipeLeftDropdown = findViewById(R.id.swipeLeftDropdown)
        swipeRightDropdownText = findViewById(R.id.swipeRightDropdownText)
        swipeLeftDropdownText = findViewById(R.id.swipeLeftDropdownText)
        markReadDelayDropdown = findViewById(R.id.markReadDelayDropdown)
        markReadDelayDropdownText = findViewById(R.id.markReadDelayDropdownText)
        settingsCalProviderDropdown = findViewById(R.id.settingsCalProviderDropdown)
        settingsCalProviderText = findViewById(R.id.settingsCalProviderText)
        settingsCalTimeFormatDropdown = findViewById(R.id.settingsCalTimeFormatDropdown)
        settingsCalTimeFormatText = findViewById(R.id.settingsCalTimeFormatText)
        settingsCalTimeZoneDropdown = findViewById(R.id.settingsCalTimeZoneDropdown)
        settingsCalTimeZoneText = findViewById(R.id.settingsCalTimeZoneText)
        settingsContactsShowDropdown = findViewById(R.id.settingsContactsShowDropdown)
        settingsContactsShowText = findViewById(R.id.settingsContactsShowText)
        settingsAccountContainer = findViewById(R.id.settingsAccountContainer)
        settingsAccountProfileRow = findViewById(R.id.settingsAccountProfileRow)
        settingsAccountAddRow = findViewById(R.id.settingsAccountAddRow)
        calendarEnabledSwitch = findViewById(R.id.calendarEnabledSwitch)
        settingsCalAddProviderButton = findViewById(R.id.settingsCalAddProviderRow)
        settingsContactsContainer = findViewById(R.id.settingsContactsContainer)
        settingsContactsOptions = findViewById(R.id.settingsContactsOptions)
        contactsEnabledSwitch = findViewById(R.id.contactsEnabledSwitch)
        settingsImportVcfRow = findViewById(R.id.settingsImportVcfRow)
        settingsExportVcfRow = findViewById(R.id.settingsExportVcfRow)
        topBarSendButton = findViewById(R.id.topBarSendButton)
        quoteIndicatorRow = findViewById(R.id.quoteIndicatorRow)
        quoteIndicatorLabel = findViewById(R.id.quoteIndicatorLabel)
        quoteIndicatorRemove = findViewById(R.id.quoteIndicatorRemove)
        quoteIndicatorDivider = findViewById(R.id.quoteIndicatorDivider)
        settingsEditLabelsButton = findViewById(R.id.settingsEditLabelsButton)
        settingsEditFoldersButton = findViewById(R.id.settingsEditFoldersButton)
        quoteIndicatorRemove.setOnClickListener { clearPendingQuote() }
        val drawerHeader = navigationView.getHeaderView(0)
        drawerAccountName = drawerHeader.findViewById(R.id.drawerAccountName)
        drawerAccountEmail = drawerHeader.findViewById(R.id.drawerAccountEmail)
        drawerAccountAvatar = drawerHeader.findViewById(R.id.drawerAccountAvatar)
        drawerAccountRow = drawerHeader.findViewById(R.id.drawerAccountRow)
        drawerAccountArrow = drawerHeader.findViewById(R.id.drawerAccountArrow)
        drawerAccountsList = drawerHeader.findViewById(R.id.drawerAccountsList)
        val drawerVersionText = findViewById<TextView>(R.id.drawerVersionText)
        drawerVersionText.text = "JMAPJolt v${BuildConfig.VERSION_NAME}"
        accentColorPreview = findViewById(R.id.accentColorPreview)
        accentColorRow = findViewById(R.id.accentColorRow)

        jmapClient = JMapClient(this)
        // Results of background sends come back through this flow while the activity is
        // alive; the worker also posts a system notification so the outcome is visible
        // when the app is closed.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                EmailSender.events.collect { event ->
                    when (event) {
                        is EmailSender.Event.Sent -> showThemedSnackbar(getString(R.string.send_sent_title))
                        is EmailSender.Event.Failed -> {
                            val entryId = event.entryId
                            if (entryId == null) {
                                showThemedSnackbar("${getString(R.string.send_failed_title)}: ${event.message}")
                            } else {
                                showThemedSnackbar(
                                    "${getString(R.string.send_failed_title)}: ${event.message}",
                                    actionLabel = getString(R.string.send_action_edit)
                                ) { openOutboxEntry(entryId) }
                            }
                        }
                    }
                }
            }
        }
        // The one-shot WebView disk-cache purge runs after the async WebView startup:
        // instantiating the first WebView here would pay engine startup on the main thread.
        // One-time cleanup of the legacy flat JSON cache (replaced by the Room store), plus
        // the attachments staged for other apps, which are only needed while the share or
        // open is in flight.
        lifecycleScope.launch(Dispatchers.IO) {
            filesDir.listFiles()
                ?.filter { it.name.startsWith("cache_") && it.name.endsWith(".json") }
                ?.forEach { it.delete() }
            runCatching { AttachmentCache.purgeExpired(this@MainActivity) }
            // Outbox folders are durable now and owned by OutboxStore; nothing to sweep
            // here. resumeOutbox() migrates leftovers from the cache and drops orphans.
        }

        // Warm the address book once so the email list can draw contact photos for known senders
        // (and the compose picker opens instantly) without waiting for the contacts tab.
        // The book lands after the first rows are already bound, so repaint the list once the
        // photo index exists (and again whenever the address book is reloaded or edited).
        ContactAvatars.onIndexed = { runOnUiThread { rebindVisibleAvatars() } }
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { ContactsRepository(this@MainActivity).warmCache() }
        }

        setSupportActionBar(toolbar)
        drawerToggle =
                ActionBarDrawerToggle(
                        this,
                        drawerLayout,
                        toolbar,
                        R.string.drawer_open,
                        R.string.drawer_close
                )
        drawerLayout.addDrawerListener(drawerToggle)
        drawerToggle.setToolbarNavigationClickListener { handleNavigationClick() }
        searchBarMenuIcon.setOnClickListener {
            if (drawerToggle.isDrawerIndicatorEnabled) drawerLayout.openDrawer(GravityCompat.START)
            else handleNavigationClick()
        }

        setupEmailDetailView()
        setupComposeView()
        loadCategoryPreferences()
        loadLabels()
        loadSubfolderOrder()
        loadFolderMeta()
        setupAdapters()
        setupSwipeSpinners()
        setupThemeSpinner()
        setupMarkReadDelaySpinner()
        loadThemePreference()
        // Calendar views read the zone override from a static cache (no Context there).
        CalendarPrefs.warmTimeZone(this)
        loadUnifiedPushPreferences()
        loadGeneralPreferences()
        rebuildDrawerMenu()
        bindSettingsActions()
        bindDrawerNavigation()
        bindSettingsMenuNavigation()
        bindPullToRefresh()
        loadAccounts()
        ensurePushSubscription(register = true)
        applyTheme()
        handleWidgetIntent(intent)
        handleCalendarIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    composeContainer.visibility == View.VISIBLE -> attemptLeaveCompose()
                    drawerLayout.isDrawerOpen(GravityCompat.START) ->
                        drawerLayout.closeDrawer(GravityCompat.START)
                    calendarPanelView?.visibility == View.VISIBLE ->
                        if (calendarPanelView?.onBackPressed() != true) {
                            if (!restorePreviousRoot()) showMailboxScreen()
                        }
                    contactsPanelView?.visibility == View.VISIBLE ->
                        if (contactsPanelView?.onBackPressed() != true) {
                            if (!restorePreviousRoot()) showMailboxScreen()
                        }
                    // Detail first: opening a message hides the search keyboard, so back
                    // must leave the email and land back on the results with the query
                    // intact — never dismiss the search from inside the message.
                    isShowingEmailDetail -> closeEmailDetail()
                    selectedEmails.isNotEmpty() -> clearSelection()
                    isSearchActive -> {
                        // Leave search in one press. The keyboard needs no handling here:
                        // while it is visible the IME registers its own back callback and
                        // swallows the press to hide itself, so this callback only runs when
                        // the keyboard is already gone. Reading the cached window insets to
                        // "detect" the IME was unreliable (they stay stale after the IME
                        // hides), which left back presses doing nothing until a later press
                        // fell through and closed the app.
                        deactivateSearch()
                    }
                    settingsContainer.visibility == View.VISIBLE -> {
                        if (currentSettingsSection != SettingsSection.ROOT) attemptLeaveSettingsSubmenu()
                        else if (!restorePreviousRoot()) showMailboxScreen()
                    }
                    loginContainer.visibility == View.VISIBLE -> showOnboarding()
                    onboardingContainer.visibility == View.VISIBLE && onboardingPager.currentItem > 0 ->
                        onboardingPager.setCurrentItem(onboardingPager.currentItem - 1, true)
                    // Walk back through the root screens visited this session before
                    // letting the system close the app.
                    else -> if (!restorePreviousRoot()) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        setupOnboardingPager()
        drawerAccountRow.setOnClickListener {
            val open = drawerAccountsList.visibility != View.VISIBLE
            drawerAccountArrow.animate().rotation(if (open) 180f else 0f).setDuration(200).start()
            if (open) {
                // Expand like the settings accordions: grow + fade.
                drawerAccountsList.visibility = View.VISIBLE
                drawerAccountsList.measure(
                    View.MeasureSpec.makeMeasureSpec(navigationView.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val target = drawerAccountsList.measuredHeight
                drawerAccountsList.layoutParams.height = 0
                drawerAccountsList.alpha = 0f
                android.animation.ValueAnimator.ofInt(0, target).apply {
                    duration = 300
                    interpolator = androidx.interpolator.view.animation.FastOutSlowInInterpolator()
                    addUpdateListener {
                        drawerAccountsList.layoutParams.height = it.animatedValue as Int
                        // Fade in faster than the height grows so content lands settled.
                        drawerAccountsList.alpha = kotlin.math.min(1f, it.animatedFraction * 1.6f)
                        drawerAccountsList.requestLayout()
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            drawerAccountsList.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            drawerAccountsList.alpha = 1f
                            drawerAccountsList.requestLayout()
                        }
                    })
                    start()
                }
            } else {
                val start = drawerAccountsList.height
                android.animation.ValueAnimator.ofInt(start, 0).apply {
                    duration = 240
                    interpolator = androidx.interpolator.view.animation.FastOutSlowInInterpolator()
                    addUpdateListener {
                        drawerAccountsList.layoutParams.height = it.animatedValue as Int
                        drawerAccountsList.alpha = 1f - it.animatedFraction
                        drawerAccountsList.requestLayout()
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            drawerAccountsList.visibility = View.GONE
                            drawerAccountsList.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            drawerAccountsList.alpha = 1f
                            drawerAccountsList.requestLayout()
                        }
                    })
                    start()
                }
            }
        }
        drawerLayout.addDrawerListener(object : androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                // The category counts can be stale after local read/unread changes: rebuild on
                // open so the drawer always reflects the current state without a sync round-trip.
                if (showCategoryCounts) rebuildDrawerMenu()
            }

            override fun onDrawerClosed(drawerView: View) {
                hideDrawerEditPencil()
                drawerAccountsList.visibility = View.GONE
                drawerAccountArrow.rotation = 0f
            }
        })

        // An OAuth redirect may have launched this process from scratch: finish that
        // sign-in instead of restoring the previous (or no) session.
        val oauthRedirectHandled = handleOAuthRedirect(intent)
        if (!oauthRedirectHandled && !restoreLastAccountSession()) {
            if (getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_WELCOME_SHOWN, false)) {
                showLoginScreen()
            } else {
                showOnboarding()
            }
        } else if (unifiedPushSwitch.isChecked) {
            // Restored a saved session: UnifiedPush-only mode — cancel any periodic
            // email-sync job left over from an older build (WorkManager persists it).
            EmailSyncWorker.cancel(this)
        }
        handleLoginRequiredIntent(intent)
        // After the session restore decided the initial screen, honor a pending calendar
        // widget tap so it lands on the calendar (WEEK) instead of the inbox.
        applyPendingCalendarIntent()
        // Compose hand-offs run last so the mailbox restore cannot repaint the top bar
        // over the draft opened from a mailto: link or a share-sheet attachment.
        handleMailtoIntent(intent)
        handleSendIntent(intent)
        handleOutboxIntent(intent)
        emailInput.addTextChangedListener(simpleWatcher)
        passwordInput.addTextChangedListener(simpleWatcher)
        serverUrlInput.addTextChangedListener(simpleWatcher)
        loginButton.setOnClickListener { connectAndOpenMailbox() }
        oauthLoginButton.setOnClickListener { beginOAuthLogin() }
        androidx.core.content.ContextCompat.registerReceiver(
                this,
                pushMessageReceiver,
                IntentFilter().apply {
                    addAction(UnifiedPushService.ACTION_PUSH_MESSAGE_RECEIVED)
                    addAction(PushSubscriptionManager.ACTION_PUSH_STATE_CHANGED)
                    addAction(JmapEventSourceService.ACTION_AUTH_FAILED)
                },
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        startForegroundSse()
        resumeOutbox()
        updateFormState()
        // Notification permission is only requested from the onboarding permission screen,
        // never automatically on launch.
        // Re-arm calendar reminders on every launch: the reschedule chain only advances when
        // a reminder fires or the calendar screen is touched, so it can stall silently.
        if (CalendarPrefs.isEnabled(this)) CalendarReminderScheduler.reschedule(this)
        // Same self-healing idea for the widgets' midnight rollover alarm.
        WidgetDayRollReceiver.schedule(applicationContext)
    }

    private val simpleWatcher =
            object : TextWatcher {
                override fun beforeTextChanged(
                        s: CharSequence?,
                        start: Int,
                        count: Int,
                        after: Int
                ) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) =
                        updateFormState()
                override fun afterTextChanged(s: Editable?) = Unit
            }

    internal fun completeOnboardingToLogin() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_WELCOME_SHOWN, true)
                .apply()
        loginFromOnboarding = true
        showLoginScreen()
    }

    internal var isShowingEmailDetail = false

    /** Root screens (folders, tabs) visited this session, most recent last. */
    internal val rootDestinationHistory = ArrayDeque<RootDestination>()

    /** Pending "mark as read" coroutine honoring [markReadDelaySeconds]; cancelled on navigation away. */
    internal var markSeenJob: Job? = null

    /** Calendar UI hosted in the content area so the app drawer stays available over it. */
    internal var calendarPanelView: CalendarPanel? = null

    /** Opens the app navigation drawer (used by the calendar panel's hamburger). */
    internal fun openMainDrawer() {
        drawerLayout.openDrawer(GravityCompat.START)
    }

    /** Launches the .ics import picker and refreshes the calendar panel on return. */
    internal fun launchCalendarIcsImport() {
        runCatching { importIcsLauncher.launch(arrayOf("text/calendar", "*/*")) }
    }

    /** Shows the calendar inside MainActivity (keeps the real drawer). */
    internal fun showCalendarScreen() {
        if (composeContainer.visibility == View.VISIBLE) hideCompose()
        onboardingContainer.visibility = View.GONE
        loginContainer.visibility = View.GONE
        loginBackBtn.visibility = View.GONE
        mailboxContainer.visibility = View.GONE
        settingsContainer.visibility = View.GONE
        emailDetailContainer.visibility = View.GONE
        hideContactsScreen()
        fabCompose.visibility = View.GONE
        customTopBar.visibility = View.GONE
        isShowingEmailDetail = false
        val panel = calendarPanelView ?: CalendarPanel(this).also { p ->
            calendarPanelView = p
            val parent = mailboxContainer.parent as android.view.ViewGroup
            parent.addView(p, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        }
        panel.visibility = View.VISIBLE
        panel.bringToFront()
        panel.refreshIfStale()
        panel.onShown()
        navigationView.post { rebuildDrawerMenu() }
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
        refreshBottomNav()
    }

    internal fun hideCalendarScreen() {
        calendarPanelView?.visibility = View.GONE
    }

    /** Address book UI, hosted the same way as the calendar so the drawer stays available. */
    internal var contactsPanelView: ContactsPanel? = null

    internal fun showContactsScreen() {
        if (composeContainer.visibility == View.VISIBLE) hideCompose()
        onboardingContainer.visibility = View.GONE
        loginContainer.visibility = View.GONE
        loginBackBtn.visibility = View.GONE
        mailboxContainer.visibility = View.GONE
        settingsContainer.visibility = View.GONE
        emailDetailContainer.visibility = View.GONE
        calendarPanelView?.visibility = View.GONE
        fabCompose.visibility = View.GONE
        customTopBar.visibility = View.GONE
        isShowingEmailDetail = false
        val panel = contactsPanelView ?: ContactsPanel(this).also { p ->
            contactsPanelView = p
            val parent = mailboxContainer.parent as android.view.ViewGroup
            parent.addView(p, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        }
        panel.visibility = View.VISIBLE
        panel.bringToFront()
        panel.onShown()
        navigationView.post { rebuildDrawerMenu() }
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
        refreshBottomNav()
    }

    internal fun hideContactsScreen() {
        contactsPanelView?.visibility = View.GONE
    }

    /** Id of the draft currently being edited, so it can be replaced (destroyed) on save/send. */
    internal var editingDraftId: String? = null
    /** Outbox entry this compose screen is reworking; discarded once a new attempt stages. */
    internal var editingOutboxId: String? = null

    /** Optimistic favorite state per email id, kept until the server sync reflects it. */
    internal val optimisticFavorite = mutableMapOf<String, Boolean>()

    /** Mailboxes cached so the "Move to" sheet opens instantly without a network round-trip. */
    internal var mailboxCache: List<JMapClient.MailboxInfo>? = null

    internal fun showMailboxScreen(skipRefresh: Boolean = false) {
        onboardingContainer.visibility = View.GONE
        loginContainer.visibility = View.GONE
        loginBackBtn.visibility = View.GONE
        hideCalendarScreen()
        hideContactsScreen()
        // Switching folder or tab while mail is already on screen must not fade the
        // list out and back in: that is what read as the screen flickering on load.
        val wasOnMail = mailboxContainer.visibility == View.VISIBLE
        mailboxContainer.visibility = View.VISIBLE
        if (!wasOnMail) mailboxContainer.animateScreenInBack()
        emailDetailContainer.visibility = View.GONE
        mailSwipeRefresh.visibility = View.VISIBLE
        fabCompose.animateFabIn()
        settingsContainer.visibility = View.GONE
        customTopBar.visibility = View.VISIBLE
        connectionBanner.visibility =
            if (connectionUi.problem != null) View.VISIBLE else View.GONE
        isShowingEmailDetail = false
        currentSettingsSection = SettingsSection.ROOT
        invalidateOptionsMenu()
        setDrawerIndicator(true)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
        drawerToggle.syncState()
        applyNavIconTint(topBarContentColor())
        updateTopBarState()
        // The drawer is closed here: rebuild its menu after this frame, not inside it.
        navigationView.post { rebuildDrawerMenu() }
        refreshBottomNav()
        if (!skipRefresh) applyFolderFilterAndRefresh()

    }




    /** Lazily builds the sliding preview panel (a second WebView) used during detail swipes. */

    /** Loads [target]'s content into the preview (cached body, or the shimmer skeleton). */

    /** Content follows the finger; the adjacent email slides in alongside it (no empty gap). */

    /** Overflow menu (3 dots) on the detail header: actions that used to be inline icons. */

    /** Moves an archived email back to the inbox (detail-view counterpart of swipe unarchive). */

    /** Re-syncs body inset and the swipe zone with the (content-dependent) header height. */

    /** "to me ▾" tap: floating popup card with full addresses; tap anywhere outside to dismiss. */

    /** Heuristic: true when the body carries real HTML markup (full document or fragment). */

    /**
     * Collapses deeply-nested quote/forward chains behind a no-JS <details> toggle.
     * Once the nesting of quote containers (`.quoted-html-island` divs or <blockquote>)
     * exceeds [threshold], the container that crosses the threshold — and everything inside
     * it — is wrapped in a collapsible <details class="jj-quote-collapse"> element so long
     * forward chains don't flood the view. Pure HTML/CSS, no JavaScript required.
     *
     * Only `div` and `blockquote` elements are balanced (they form quote nesting); void and
     * other tags are ignored for depth tracking. Insertions are applied right-to-left so
     * earlier indices stay valid.
     */

    /** Captures a widget tap so the target email opens once its data is available. */

    /** Navigates to the inbox the inbox-widget header represents (single account or unified). */

    /** Opens a pending widget email when its account is active and the message is loaded. */

    internal fun showEmailDetail(email: DisplayEmail, fromSwipe: Boolean = false) {
        if (detailWebViewStartupFailed) {
            showThemedSnackbar(getString(R.string.detail_webview_unavailable))
            return
        }
        if (!ensureDetailWebView()) {
            // The engine is still warming: open this message as soon as it is ready.
            pendingDetailEmail = email
            pendingDetailFromSwipe = fromSwipe
            return
        }
        // Opening a message from search results must put the search keyboard away right
        // away: the query and results stay loaded behind the detail, so back returns to
        // them instead of first swallowing a press to dismiss the IME.
        hideKeyboard()
        if (!fromSwipe) {
            mailSwipeRefresh.visibility = View.GONE
            fabCompose.animateFabOut()
            emailDetailContainer.visibility = View.VISIBLE
            emailDetailContainer.animateScreenIn()
        }
        isShowingEmailDetail = true
        refreshBottomNav()
        currentDetailEmail = email
        // The theme may have changed while the detail was hidden; the container is the
        // surface uncovered by the next/previous swipe, so keep it on the current theme.
        emailDetailContainer.setBackgroundColor(getThemeBackgroundColor())
        detailHeaderRow.setBackgroundColor(getThemeToolbarColor())
        updateDetailStarIcon(email.isFavorite)
        // Reset the auto-hide action row to fully visible on open.
        detailBarHidden = false
        detailBarOffset = 0f
        detailHeaderRow.animate().cancel()
        detailHeaderRow.visibility = View.VISIBLE
        detailHeaderRow.translationY = 0f
        detailHeaderRow.alpha = 1f
        detailBody.setPadding(0, detailBarHeight, 0, 0)
        setDrawerIndicator(false)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        drawerToggle.syncState()
        toolbar.setNavigationIcon(R.drawable.ic_arrow_back_24dp)
        applyNavIconTint(topBarContentColor())
        val textColor = tokens.textPrimary
        val secondaryTextColor = tokens.textSecondary

        detailHeaderRow.setBackgroundColor(getThemeToolbarColor())
        detailSubject.text = email.subject.ifBlank { "(no subject)" }
        detailSubject.setTextColor(textColor)
        detailFrom.setTextColor(textColor)
        detailFrom.text = SenderName.clean(email.from).ifBlank { email.fromEmail }
        detailDate.text = if (email.receivedAt > 0) formatRelativeDate(email.receivedAt) else ""
        detailDate.setTextColor(secondaryTextColor)
        val toLabel = when {
            email.toEmail.isBlank() -> "to me"
            email.toEmail.equals(email.accountEmail, ignoreCase = true) -> "to me"
            else -> "to ${email.toEmail}"
        }
        detailToText.text = "$toLabel  ▾"
        detailToText.setTextColor(secondaryTextColor)

        // Tint the pinned action icons to contrast the header; star reflects favourite state.
        val actionTint = ColorStateList.valueOf(textColor)
        listOf(detailReplyButton, detailForwardButton, detailArchiveButton,
               detailTrashButton, detailMoveButton, detailMoreButton).forEach { it.imageTintList = actionTint }
        updateDetailStarIcon(email.isFavorite)
        updateDetailLabelIcon()

        // Header height is content-dependent now (subject wraps): sync the body
        // inset and the swipe-from-header zone once it is laid out.
        syncDetailHeaderHeight()

        // Remove previous attachment footer if present (detailBody: 0=WebView, 1=spacer, 2=attRow)
        if (detailBody.childCount > 2) detailBody.removeViewAt(2)

        val account = resolveAccountFor(email)
        if (email.attachments.isNotEmpty() && account != null) {
            val attRow = buildEmailAttachmentRow(email.attachments, account)
            detailBody.addView(attRow)
        }

        // Email view background = the home/inbox background per theme, so the whole screen matches.
        val wvBgInt = tokens.background
        // Paint the whole scroll area (webview + spacer + attachment footer) with one colour so
        // the screen reads as a single email view. The webview itself is transparent so its own
        // (possibly skeleton) backdrop never shows a different shade.
        detailWebView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        detailScroll.setBackgroundColor(wvBgInt)
        detailBody.setBackgroundColor(wvBgInt)
        // Show cached body immediately (zero latency) or a shimmer skeleton while fetching.
        val bodyAvailableNow = email.fullBody.isNotBlank()
        // Apply the image preference before the load starts: setting it after
        // loadEmailHtml leaves a cached body's image requests on the old value.
        detailWebView.settings.blockNetworkImage = !EmailWebView.isImageLoadingEnabled(this)
        detailWebView.loadEmailHtml(detailHtml(email))

        lifecycleScope.launch {
            try {
                val account = resolveAccountFor(email)
                val needsFetch = email.fullBody.isBlank() || email.attachments.isEmpty()
                var displayEmail = email
                if (needsFetch && account != null) {
                    val fresh = jmapClient.fetchEmailsById(account, listOf(email.id)).firstOrNull()
                    if (fresh != null) {
                        val updated = email.copy(
                            fullBody = if (fresh.fullBody.isNotBlank()) fresh.fullBody else email.fullBody,
                            preview = fresh.preview.ifBlank { email.preview },
                            attachments = fresh.attachments
                        )
                        displayEmail = updated
                        applyFetchedBody(updated)
                        // Refresh attachment footer
                        if (detailBody.childCount > 2) detailBody.removeViewAt(2)
                        if (updated.attachments.isNotEmpty()) {
                            val attRow = buildEmailAttachmentRow(updated.attachments, account)
                            detailBody.addView(attRow)
                        }
                    }
                }
                currentDetailEmail = displayEmail
                // Only render if body was skeleton (not already rendered synchronously above).
                if (!bodyAvailableNow) {
                    detailWebView.loadEmailHtml(detailHtml(displayEmail))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load email HTML", e)
            }
        }

        // No sender label in the top bar: the pinned header already shows it.
        updateCustomTopBar("", inMailbox = false)
        searchChipsScroll.visibility = View.GONE


        markSeenJob?.cancel()
        if (!email.seen) {
            val account = connectedAccount
            if (account != null) {
                markSeenJob = lifecycleScope.launch {
                    if (markReadDelaySeconds > 0) delay(markReadDelaySeconds * 1000L)
                    // The user may have swiped away or closed the detail while waiting.
                    if (currentDetailEmail?.id != email.id) return@launch

                    // 1. Optimistic local UI update
                    email.seen = true
                    PendingMutations.markSeen(email.id, true)
                    emailAdapter.notifyItemsChangedByIds(listOf(email.id))
                    saveEmailCache()

                    // 2. Asynchronous JMAP server update
                    try {
                        jmapClient.setSeen(account, email.id, true)
                    } catch (e: Exception) {
                        PendingMutations.forget(email.id)
                        Log.e(TAG, "Failed to mark email seen on server", e)
                    }
                }
            }
        }

        // Prefetch adjacent emails so swipe navigation loads instantly.
        val curIdx = emails.indexOfFirst { it.id == email.id }
        if (curIdx >= 0) {
            emails.getOrNull(curIdx - 1)?.let { prefetchEmailBody(it) }
            emails.getOrNull(curIdx + 1)?.let { prefetchEmailBody(it) }
        }
        // Sanitise the neighbours once the open animation is over: doing it here, on an idle
        // frame, keeps the first touch move of a swipe free of HTML work.
        detailWebView.postDelayed({ warmDetailNeighbours() }, 400)
    }



    /** Requests READ/WRITE_CALENDAR; invokes [onResult] once the user responds. */

    internal var calendarPermissionCallback: (() -> Unit)? = null
    internal val calendarPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> calendarPermissionCallback?.invoke(); calendarPermissionCallback = null }

    /** Requests READ/WRITE_CONTACTS; invokes [onResult] once the user responds. */
    internal var contactsPermissionCallback: (() -> Unit)? = null
    internal val contactsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> contactsPermissionCallback?.invoke(); contactsPermissionCallback = null }

    internal fun requestContactsPermissions(onResult: () -> Unit) {
        contactsPermissionCallback = onResult
        contactsPermissionLauncher.launch(arrayOf(
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.WRITE_CONTACTS
        ))
    }

    /** Reflects the selected calendar provider in the dropdown text, hint, add button + account. */

    /** Handles a provider switch: warn here (not in the calendar tab) when the choice can't sync. */

    /** App-styled bottom in-app message (matches the snackbars used elsewhere). */




    /**
     * Theme-aware snackbar with an optional action button that can show a leading icon.
     * Background and text colours follow the active theme; the action uses the accent colour.
     */

    /** Extension-visible wrapper (label helpers live in LabelHelper.kt). */


    /**
     * Grows the page size when the user scrolls near the bottom, so more emails
     * load on demand instead of being capped at the first page. The periodic sync
     * loop refetches the folder with the larger [emailLimit].
     */

    /** Long-press drag to reorder label rows inside the drawer's internal RecyclerView. */



    /** Cache bucket for a folder, scoped per account (or "unified" for the merged inbox). */

    /** Display the persisted snapshot for a folder before the network responds. */

    /** Persist a freshly fetched folder snapshot for offline viewing. */



    /** Collapses the scope chips bar height + fades it, so it retracts up behind the top bar. */

    // Search scope chips: label -> drawer folder id (null = search everywhere).
    internal val searchScopes = listOf<Pair<String, Int?>>(
        "All" to null,
        "Inbox" to R.id.nav_inbox,
        "Favorite" to R.id.nav_favourite,
        "Archive" to R.id.nav_archive,
        "Sent" to R.id.nav_sent,
        "Trash" to R.id.nav_trash
    )


    /** Emails to search through, based on the selected scope chip. */


    /**
     * Removes the given emails from the visible list (and the search base list) with a
     * per-row removal animation. Call any clearSelection()/ActionMode.finish() BEFORE this,
     * since those trigger a full notifyDataSetChanged that would cancel the animation.
     */

    /** Overlays pending favorite toggles on freshly synced data until the server reflects them. */

    /** Inserts a just-saved draft into the Drafts list immediately, before the next sync. */
    internal fun insertOptimisticDraft(
        to: String,
        subject: String,
        bodyHtml: String,
        accountEmail: String,
        removeId: String?,
        cc: String = "",
        bcc: String = "",
        attachments: List<EmailAttachmentInfo> = emptyList()
    ): String {
        @Suppress("DEPRECATION")
        val plain = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            Html.fromHtml(bodyHtml, Html.FROM_HTML_MODE_LEGACY)
        else
            Html.fromHtml(bodyHtml)).toString().trim()

        val localId = "local-draft-" + System.currentTimeMillis()
        val draft = DisplayEmail(
            id = localId,
            subject = if (subject.isBlank()) "(No Subject)" else subject,
            from = accountEmail,
            fromEmail = accountEmail,
            preview = plain.take(140),
            fullBody = bodyHtml,
            seen = true,
            isFavorite = false,
            receivedAt = System.currentTimeMillis(),
            toEmail = to,
            ccEmail = cc,
            bccEmail = bcc,
            attachments = attachments
        )
        val current = (folderCache[R.id.nav_drafts] ?: emptyList()).toMutableList()
        if (removeId != null) current.removeAll { it.id == removeId }
        current.add(0, draft)
        folderCache[R.id.nav_drafts] = current
        if (selectedFolder == R.id.nav_drafts) updateEmailsList(current)
        return localId
    }

    /**
     * Swaps a just-saved draft's local placeholder id for its real server id once
     * [JMapClient.saveDraft] returns it, so opening the draft right after saving
     * fetches the body/attachments by an id the server actually recognises instead
     * of silently failing on the throwaway local-draft-<timestamp> id.
     */
    internal fun replaceOptimisticDraftId(localId: String, realId: String) {
        val current = folderCache[R.id.nav_drafts] ?: return
        folderCache[R.id.nav_drafts] = current.map { if (it.id == localId) it.copy(id = realId) else it }
        if (selectedFolder == R.id.nav_drafts) {
            val idx = emails.indexOfFirst { it.id == localId }
            if (idx >= 0) {
                emails[idx] = emails[idx].copy(id = realId)
                emailAdapter.notifyItemChanged(idx)
            }
        }
        saveEmailCache()
    }

    /**
     * True when deleting this email has to be permanent because it already sits in Trash.
     * Search results mix folders, so there the row's own origin decides, not [selectedFolder].
     */
    internal fun isTrashedEmail(email: DisplayEmail): Boolean =
        selectedFolder == R.id.nav_trash ||
            (isSearchActive && email.originFolderId == R.id.nav_trash)

    /**
     * True when the top-bar action for this email is "move back to Inbox" instead of
     * "archive". In search the list mixes folders, so the row's own origin decides:
     * an archived or trashed hit gets restored, everything else gets archived.
     */
    internal fun isRestorableEmail(email: DisplayEmail): Boolean =
        selectedFolder == R.id.nav_archive ||
            (isSearchActive &&
                (email.originFolderId == R.id.nav_archive ||
                    email.originFolderId == R.id.nav_trash))

    /** True when the email already sits in Spam — the overflow entry then reads "Not spam". */
    internal fun isSpamEmail(email: DisplayEmail): Boolean =
        selectedFolder == R.id.nav_spam ||
            (isSearchActive && email.originFolderId == R.id.nav_spam)

    /** True when the email already sits in Archive — used to disable a redundant swipe/action. */
    internal fun isArchivedEmail(email: DisplayEmail): Boolean =
        selectedFolder == R.id.nav_archive ||
            (isSearchActive && email.originFolderId == R.id.nav_archive)

    /** Asks for confirmation, then permanently destroys emails (used in Trash). */
    internal fun confirmPermanentDelete(account: JMapClient.ConnectedAccount, ids: List<String>) {
        showThemedConfirmDialog(
            title = "Delete permanently",
            message = if (ids.size == 1)
                "Permanently delete this email? This can't be undone."
            else
                "Permanently delete ${ids.size} emails? This can't be undone.",
            confirmLabel = "Delete",
            isDangerous = true
        ) {
            clearSelection()
            removeEmailsAnimated(ids)
            PendingMutations.markDestroyed(ids)
            // Outside Trash (e.g. deleting a trashed hit from search results) the visible
            // list isn't the Trash folder, so drop the ids from its cache instead.
            folderCache[R.id.nav_trash] =
                if (selectedFolder == R.id.nav_trash) emails.toList()
                else (folderCache[R.id.nav_trash] ?: emptyList()).filterNot { it.id in ids }
            saveEmailCache()
            lifecycleScope.launch {
                ids.forEach {
                    try { jmapClient.destroyEmail(account, it) }
                    catch (e: Exception) { Log.e(TAG, "destroyEmail failed", e) }
                }
            }
        }
    }

    internal fun performAction(action: String) {
        val account = connectedAccount ?: return
        var ids = selectedEmails.toList()
        if (ids.isEmpty()) return

        if (selectedFolder == R.id.nav_drafts && (action == "archive" || action == "toggleRead")) {
            showThemedSnackbar("Not available for drafts")
            clearSelection()
            return
        }

        if (action == "archive" || action == "unarchive") {
            // The action follows each email's own folder, not the visible one: in search
            // a trashed/archived hit must go back to the Inbox even from the inbox view.
            val restorableIds = emails.filter { it.id in ids && isRestorableEmail(it) }
                .map { it.id }
                .toSet()
            val archivableIds = ids.filterNot { it in restorableIds }
            if (restorableIds.isNotEmpty() && archivableIds.isNotEmpty()) {
                selectedEmails.clear()
                selectedEmails.addAll(restorableIds)
                performAction("unarchive")
                selectedEmails.clear()
                selectedEmails.addAll(archivableIds)
                performAction("archive")
                return
            }
            val resolved = if (restorableIds.isNotEmpty()) "unarchive" else "archive"
            if (resolved != action) {
                performAction(resolved)
                return
            }
        }

        if (action == "delete") {
            // A search selection can mix trashed and non-trashed hits: the trashed ones
            // need the permanent-delete confirmation, the rest just move to Trash.
            val trashedIds = emails.filter { it.id in ids && isTrashedEmail(it) }.map { it.id }
            if (trashedIds.size == ids.size) {
                confirmPermanentDelete(account, ids)
                return
            }
            if (trashedIds.isNotEmpty()) {
                confirmPermanentDelete(account, trashedIds)
                selectedEmails.removeAll(trashedIds.toSet())
                ids = ids - trashedIds.toSet()
            }
        }

        when (action) {
            "archive", "delete" -> {
                // Archiving from Favourites keeps the email flagged, so it must stay
                // visible there (an email can be both favourited and archived).
                if (action == "archive" && selectedFolder == R.id.nav_favourite) {
                    clearSelection()
                    emailAdapter.notifyItemsChangedByIds(ids)
                    showThemedSnackbar("Moved to Archive")
                    lifecycleScope.launch {
                        try {
                            ids.forEach { id ->
                                val acc = resolveAccountForId(id) ?: return@forEach
                                val archiveId = resolveOrCreateArchive(acc) ?: return@forEach
                                jmapClient.setMailbox(acc, id, archiveId)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Archive from favourites failed", e)
                        }
                    }
                    return
                }
                val movedEmails = emails.filter { it.id in ids }
                // Resolve accounts before removeEmailsAnimated wipes baseEmails
                val accountsById = movedEmails.associate { it.id to (resolveAccountFor(it) ?: connectedAccount) }
                clearSelection()
                removeEmailsAnimated(ids)
                val targetNavId = if (action == "archive") R.id.nav_archive else R.id.nav_trash
                movedEmails.forEach { updateFolderCachesForMove(it, targetNavId) }
                saveEmailCache()

                lifecycleScope.launch {
                    try {
                        when (action) {
                            "archive" -> ids.forEach { id ->
                                val acc = accountsById[id] ?: return@forEach
                                val archiveId = resolveOrCreateArchive(acc) ?: return@forEach
                                jmapClient.setMailbox(acc, id, archiveId)
                            }
                            "delete" -> ids.forEach { id ->
                                val acc = accountsById[id] ?: return@forEach
                                val trashId = resolveMailboxIdByRole(acc, "trash") ?: return@forEach
                                jmapClient.setMailbox(acc, id, trashId)
                            }
                        }
                    } catch (e: Exception) {
                        PendingMutations.forget(ids)
                        Log.e(TAG, "Action failed", e)
                    }
                }
            }
            "unarchive" -> {
                val movedEmails = emails.filter { it.id in ids }
                // Resolve accounts before removeEmailsAnimated wipes baseEmails
                val accountsById = movedEmails.associate { it.id to (resolveAccountFor(it) ?: connectedAccount) }
                clearSelection()
                removeEmailsAnimated(ids)
                movedEmails.forEach { updateFolderCachesForInbox(it) }
                saveEmailCache()
                lifecycleScope.launch {
                    try {
                        ids.forEach { id ->
                            val acc = accountsById[id] ?: return@forEach
                            val inboxId = resolveMailboxIdByRole(acc, "inbox") ?: return@forEach
                            jmapClient.setMailbox(acc, id, inboxId)
                            BackgroundEmailSyncReceiver.addToBaseline(this@MainActivity, acc.email, listOf(id))
                        }
                    } catch (e: Exception) {
                        PendingMutations.forget(ids)
                        Log.e(TAG, "Unarchive failed", e)
                    }
                }
            }
            "toggleRead" -> {
                val allSeen = ids.all { id -> baseEmails.find { it.id == id }?.seen == true }
                val newState = !allSeen
                emails.forEach { if (it.id in ids) it.seen = newState }
                baseEmails.forEach { if (it.id in ids) it.seen = newState }
                PendingMutations.markSeen(ids, newState)
                clearSelection()
                emailAdapter.notifyItemsChangedByIds(ids)
                saveEmailCache()
                lifecycleScope.launch {
                    try {
                        ids.forEach { id ->
                            val acc = resolveAccountForId(id) ?: return@forEach
                            jmapClient.setSeen(acc, id, newState)
                        }
                    }
                    catch (e: Exception) {
                        PendingMutations.forget(ids)
                        Log.e(TAG, "toggleRead failed", e)
                    }
                }
            }
            "more" -> showMoreOptionsPopup(null)
        }
    }

    /**
     * Inserts an email into a receivedAt-descending list at its correct chronological
     * position, so optimistic updates match the order the server sync will produce
     * (no visible "jump" once the background sync lands).
     */
    internal fun insertSortedByDate(
        list: List<DisplayEmail>,
        email: DisplayEmail
    ): List<DisplayEmail> {
        val result = ArrayList<DisplayEmail>(list.size + 1)
        var inserted = false
        for (e in list) {
            if (!inserted && email.receivedAt >= e.receivedAt) {
                result.add(email)
                inserted = true
            }
            result.add(e)
        }
        if (!inserted) result.add(email)
        return result
    }

    internal fun updateFolderCachesForFavorite(email: DisplayEmail, isFavorite: Boolean) {
        val favKey = R.id.nav_favourite
        if (isFavorite) {
            // Only add to favourites cache when the email is not from Trash
            if (selectedFolder != R.id.nav_trash) {
                val current = folderCache[favKey]
                if (current != null && current.none { it.id == email.id }) {
                    folderCache[favKey] = insertSortedByDate(current, email.copy(isFavorite = true))
                }
            }
        } else {
            val current = folderCache[favKey]
            if (current != null) {
                folderCache[favKey] = current.filter { it.id != email.id }
            }
        }
    }

    /** Moves an email back from Archive to the Inbox cache, keeping date order. */
    internal fun updateFolderCachesForInbox(email: DisplayEmail) {
        // Hold the move until the server confirms it, so a sync landing meanwhile
        // doesn't push the email back into Archive/Trash.
        PendingMutations.markMoved(email.id, R.id.nav_inbox)
        val archiveCurrent = folderCache[R.id.nav_archive]
        if (archiveCurrent != null) {
            folderCache[R.id.nav_archive] = archiveCurrent.filter { it.id != email.id }
        }
        // Restoring also happens from Trash (e.g. a trashed hit picked in search).
        val trashCurrent = folderCache[R.id.nav_trash]
        if (trashCurrent != null) {
            folderCache[R.id.nav_trash] = trashCurrent.filter { it.id != email.id }
        }
        val inboxCurrent = folderCache[R.id.nav_inbox]
        if (inboxCurrent != null && inboxCurrent.none { it.id == email.id }) {
            folderCache[R.id.nav_inbox] = insertSortedByDate(inboxCurrent, email)
        }
    }

    /**
     * Drawer nav id that renders [mbox], used to record where an optimistic move landed.
     * Custom folders resolve through the subfolder map; 0 for a folder with no drawer entry
     * (the rows then simply stay hidden everywhere until the server confirms).
     */
    internal fun navIdForMailbox(mbox: JMapClient.MailboxInfo): Int =
        when (mbox.role?.lowercase()) {
            "inbox" -> R.id.nav_inbox
            "archive" -> R.id.nav_archive
            "trash" -> R.id.nav_trash
            "junk", "spam" -> R.id.nav_spam
            "sent" -> R.id.nav_sent
            "drafts" -> R.id.nav_drafts
            else -> subfolderNavIds.entries.firstOrNull { it.value == mbox.id }?.key ?: 0
        }

    internal fun updateFolderCachesForMove(email: DisplayEmail, targetNavId: Int) {
        // The server call runs in the background: keep the move authoritative until it
        // lands, otherwise a sync in flight re-adds the row to the folder it just left.
        PendingMutations.markMoved(email.id, targetNavId)

        // Insert into the destination as soon as it is loaded, for every target: moving
        // back to the Inbox must not wait for a fetch to show the message again.
        val target = folderCache[targetNavId]
        if (target != null && target.none { it.id == email.id }) {
            folderCache[targetNavId] = insertSortedByDate(target, email)
        }

        fun leave(folderId: Int) {
            if (folderId == targetNavId) return
            val current = folderCache[folderId] ?: return
            folderCache[folderId] = current.filter { it.id != email.id }
        }
        leave(R.id.nav_inbox)
        leave(R.id.nav_archive)
        leave(R.id.nav_trash)
        // Favourite is a flag view, not a folder: keep the row there when the message is
        // only filed somewhere else (archive, inbox), drop it when it is trashed or spam.
        if (targetNavId != R.id.nav_archive && targetNavId != R.id.nav_inbox) {
            leave(R.id.nav_favourite)
        }
    }

    private val actionModeCallback =
            object : androidx.appcompat.view.ActionMode.Callback {
                override fun onCreateActionMode(
                        mode: androidx.appcompat.view.ActionMode,
                        menu: Menu
                ): Boolean {
                    menu.add(0, 1, 0, getString(R.string.swipe_action_archive))
                            .setIcon(R.drawable.ic_lucide_archive)
                            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    menu.add(0, 2, 0, getString(R.string.swipe_action_delete))
                            .setIcon(R.drawable.ic_lucide_trash)
                            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    menu.add(0, 3, 0, "Mark Unread")
                            .setIcon(R.drawable.ic_lucide_eye)
                            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    menu.add(0, 6, 0, "More")
                            .setIcon(R.drawable.ic_lucide_more_vertical)
                            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    val barTint = topBarContentColor()
                    for (i in 0 until menu.size()) {
                        menu.getItem(i).icon?.mutate()?.setTint(barTint)
                    }
                    tintActionModeBar()
                    return true
                }

                override fun onPrepareActionMode(
                        mode: androidx.appcompat.view.ActionMode,
                        menu: Menu
                ): Boolean {
                    val allSeen =
                            selectedEmails.isNotEmpty() &&
                                    selectedEmails.all { id ->
                                        emails.find { it.id == id }?.seen == true
                                    }
                    menu.findItem(3)?.title = if (allSeen) "Mark Unread" else "Mark Read"
                    return true
                }

                override fun onActionItemClicked(
                        mode: androidx.appcompat.view.ActionMode,
                        item: MenuItem
                ): Boolean {
                    val account = connectedAccount ?: return false
                    val ids = selectedEmails.toList()

                    if (item.itemId == 6) {
                        showMoreOptionsPopup(mode)
                        return true
                    }

                    mode.finish()
                    val movedEmails = emails.filter { it.id in ids }
                    val accountsById = movedEmails.associate { it.id to (resolveAccountFor(it) ?: account) }
                    when (item.itemId) {
                        1 -> { // Archive
                            // Archiving from Favourites keeps the email flagged, so it
                            // must stay visible there instead of being removed.
                            val keepVisible = selectedFolder == R.id.nav_favourite
                            if (!keepVisible) {
                                removeEmailsAnimated(ids)
                                PendingMutations.markMoved(ids, R.id.nav_archive)
                                saveEmailCache()
                            }

                            lifecycleScope.launch {
                                try {
                                    ids.forEach { id ->
                                        val acc = accountsById[id] ?: return@forEach
                                        val archiveId = resolveOrCreateArchive(acc) ?: return@forEach
                                        jmapClient.setMailbox(acc, id, archiveId)
                                    }
                                } catch (e: Exception) {
                                    PendingMutations.forget(ids)
                                    Log.e(TAG, "Failed to archive selection", e)
                                }
                            }
                        }
                        2 -> { // Delete
                            removeEmailsAnimated(ids)
                            PendingMutations.markMoved(ids, R.id.nav_trash)
                            saveEmailCache()

                            lifecycleScope.launch {
                                try {
                                    ids.forEach { id ->
                                        val acc = accountsById[id] ?: return@forEach
                                        val trashId = resolveMailboxIdByRole(acc, "trash") ?: return@forEach
                                        jmapClient.setMailbox(acc, id, trashId)
                                    }
                                } catch (e: Exception) {
                                    PendingMutations.forget(ids)
                                    Log.e(TAG, "Failed to delete selection", e)
                                }
                            }
                        }
                        3 -> { // Toggle Read/Unread
                            val allSeen = ids.all { id -> emails.find { e -> e.id == id }?.seen == true }
                            val newState = !allSeen
                            emails.forEach { if (it.id in ids) it.seen = newState }
                            PendingMutations.markSeen(ids, newState)
                            emailAdapter.notifyItemsChangedByIds(ids)
                            saveEmailCache()

                            lifecycleScope.launch {
                                try {
                                    ids.forEach { id ->
                                        val acc = resolveAccountForId(id) ?: return@forEach
                                        jmapClient.setSeen(acc, id, newState)
                                    }
                                } catch (e: Exception) {
                                    PendingMutations.forget(ids)
                                    Log.e(TAG, "Failed to toggle seen state for selection", e)
                                }
                            }
                        }
                    }
                    return true
                }

                override fun onDestroyActionMode(mode: androidx.appcompat.view.ActionMode) {
                    val wasSelected = selectedEmails.toList()
                    selectedEmails.clear()
                    emailAdapter.notifyItemsChangedByIds(wasSelected)
                }
            }

    internal suspend fun resolveMailboxIdByRole(
            account: JMapClient.ConnectedAccount,
            role: String
    ): String? {
        val fromQuery = jmapClient.resolveMailboxIdByRole(account, role)
        if (fromQuery != null) return fromQuery
        // Some servers don't assign the IMAP special-use role, so the query returns
        // nothing. Fall back to fetching all mailboxes and matching by role, then by name.
        return try {
            val mailboxes = jmapClient.fetchMailboxes(account)
            mailboxes.firstOrNull { it.role?.lowercase() == role.lowercase() }?.id
                ?: mailboxes.firstOrNull { mbox ->
                    mailboxNameMatchesRole(mbox.name, role)
                }?.id
                ?: run {
                    Log.w(TAG, "resolveMailboxIdByRole: no '$role' mailbox for ${LogRedact.email(account.email)}; " +
                            "available=${mailboxes.joinToString { "${it.name}/${it.role}" }}")
                    null
                }
        } catch (e: Exception) {
            Log.w(TAG, "resolveMailboxIdByRole fallback failed for $role", e)
            null
        }
    }

    /**
     * Resolves the archive mailbox for an account, creating it if the server doesn't ship
     * one. Stalwart (and some other servers) don't provision an Archive folder by default
     * but recognise the "archive" special-use role, so we create it on first use.
     */
    internal suspend fun resolveOrCreateArchive(account: JMapClient.ConnectedAccount): String? {
        resolveMailboxIdByRole(account, "archive")?.let { return it }
        val created = jmapClient.createMailbox(account, "Archive", "archive")
        if (created != null) {
            Log.i(TAG, "Created Archive mailbox for ${LogRedact.email(account.email)}")
            // Invalidate cached mailbox list so the new folder shows up in pickers.
            mailboxCache = null
        } else {
            Log.w(TAG, "Could not resolve or create Archive mailbox for ${LogRedact.email(account.email)}")
        }
        return created
    }

    /** Heuristic name match for servers that don't expose IMAP special-use roles. */
    private fun mailboxNameMatchesRole(name: String, role: String): Boolean {
        val n = name.trim().lowercase()
        val candidates = when (role.lowercase()) {
            "archive" -> listOf("archive", "archived", "all mail", "archivio")
            "junk", "spam" -> listOf("junk", "spam", "junk e-mail", "junk email", "posta indesiderata")
            "trash" -> listOf("trash", "deleted", "deleted items", "bin", "cestino")
            "sent" -> listOf("sent", "sent items", "sent mail", "posta inviata", "inviata")
            "drafts" -> listOf("drafts", "draft", "bozze")
            "inbox" -> listOf("inbox", "posta in arrivo")
            else -> listOf(role.lowercase())
        }
        return candidates.any { n == it }
    }

    /**
     * One-shot WebView disk cache purge. Runs after the async engine startup, so the
     * throwaway instance does not pay that cost on the main thread. The flag is versioned
     * so a future cleanup can re-run by bumping the key.
     */
    internal fun purgeWebViewCacheOnce() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_WEBVIEW_CACHE_CLEARED, false)) return
        window.decorView.post {
            try {
                android.webkit.WebView(this).apply { clearCache(true); destroy() }
                prefs.edit().putBoolean(KEY_WEBVIEW_CACHE_CLEARED, true).apply()
            } catch (_: Exception) {
                // Leave the flag unset so the purge is retried on the next launch.
            }
        }
    }

    /**
     * Repaints the avatars of the rows currently on screen. The contact photo index
     * lands after the first rows are bound; off-screen rows pick the photo up when
     * they are bound, so only the visible range needs the nudge.
     */
    internal fun rebindVisibleAvatars() {
        if (!::emailAdapter.isInitialized || !::emailsRecyclerView.isInitialized) return
        // A notify during a layout pass corrupts RecyclerView child state; defer past it.
        emailsRecyclerView.post {
            val lm = emailsRecyclerView.layoutManager as? LinearLayoutManager ?: return@post
            val first = lm.findFirstVisibleItemPosition()
            val last = lm.findLastVisibleItemPosition()
            if (first == RecyclerView.NO_POSITION || last < first) return@post
            emailAdapter.notifyItemRangeChanged(first, last - first + 1, EmailAdapter.PAYLOAD_AVATAR)
        }
    }

    internal fun startPeriodicSync(
        onFirstResult: (() -> Unit)? = null,
        skipInitialRefresh: Boolean = false
    ) {
        syncJob?.cancel()
        // A superseded refresh (e.g. the user switches folder mid-pull) must not
        // leave the spinner up forever: close it out before starting the new job.
        syncFirstResultCallback?.invoke()
        syncFirstResultCallback = null
        if (DemoInbox.isEnabled(this)) {
            onFirstResult?.invoke()
            return
        }
        // No battery-optimization prompt here: this loop only polls while the app is
        // open (Doze doesn't throttle foreground network access), and with UnifiedPush
        // the distributor keeps its own push connection alive in the background.
        // The only exemption requests are user-initiated: the onboarding
        // "Background activity" row (SSE mode without a distributor) and the SSE
        // switch in Settings when it is turned on.
        val account = connectedAccount ?: run {
            onFirstResult?.invoke()
            return
        }
        val currentFolderId = selectedFolder
        val role = getFolderRole(selectedFolder)
        val isFav = selectedFolder == R.id.nav_favourite
        val isInbox = selectedFolder == R.id.nav_inbox
        val isUnifiedInbox = selectedFolder == R.id.nav_unified_inbox
        val labelKeyword = labelNavIds[selectedFolder]
        val subfolderMailboxId = subfolderNavIds[selectedFolder]
        val folderTitle = getCurrentMailboxTitle()

        syncFirstResultCallback = onFirstResult
        syncJob =
                lifecycleScope.launch {
                    var firstResultReported = false
                    fun reportFirstResult() {
                        if (firstResultReported) return
                        firstResultReported = true
                        if (syncFirstResultCallback === onFirstResult) {
                            syncFirstResultCallback = null
                        }
                        onFirstResult?.invoke()
                    }
                    // Account-wide Email state seen at the last full fetch; when the
                    // cheap probe matches, the heavy refetch is skipped entirely.
                    val lastEmailStates = HashMap<String, String>()
                    var signedOut = false
                    // Exponential backoff for consecutive failures, so a rate-limited or
                    // flapping server is not hit again every 10 seconds.
                    var consecutiveFailures = 0
                    // Consumed on the first pass: switching onto a folder already confirmed
                    // this session does not need an immediate round trip.
                    var skipFreshPass = skipInitialRefresh
                    // Poll only while the screen is started. In the background the
                    // UnifiedPush distributor (or the SSE service) owns delivery, and this
                    // loop used to keep probing every 10 s just because the activity was
                    // still in the back stack. repeatOnLifecycle cancels the block on STOP
                    // and re-runs it on START, so coming back to the app refreshes at once.
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        // Refresh mailbox list each sync cycle so new/deleted folders appear promptly.
                        // Compare by id set, not list equality: the server may return mailboxes
                        // in a different order each call, and a list-equality check would then
                        // force a menu rebuild every cycle — fighting the user's local drag
                        // reorder (subfolderDisplayOrder) with a visible flicker/reset.
                        runCatching {
                            val fresh = jmapClient.fetchMailboxes(account)
                            // Counts are part of the identity comparison: the drawer shows them,
                            // so a seen-state change on the server must rebuild the menu too.
                            val freshIds = fresh.map {
                                it.id to it.name to it.parentId to it.role to it.totalEmails to it.unreadEmails
                            }.toSet()
                            val cachedIds = mailboxCache?.map {
                                it.id to it.name to it.parentId to it.role to it.totalEmails to it.unreadEmails
                            }?.toSet()
                            mailboxCache = fresh
                            if (freshIds != cachedIds) {
                                navigationView.post { rebuildDrawerMenu() }
                            }
                        }.onFailure {
                            // fetchMailboxes throws now, so a transient failure keeps the
                            // previous list instead of blanking the folder drawer.
                            Log.w(TAG, "Mailbox refresh failed; keeping the cached list", it)
                        }
                        while (true) {
                            var nextDelay = SYNC_POLL_INTERVAL_MS
                            if (skipFreshPass) {
                                skipFreshPass = false
                                if (folderCache[currentFolderId] != null &&
                                                isFolderSynced(currentFolderId)) {
                                    // Already confirmed this session: show what is on screen
                                    // and let the next poll catch anything new, instead of
                                    // forcing a fetch on every single folder switch.
                                    reportFirstResult()
                                    delay(SYNC_POLL_INTERVAL_MS)
                                    continue
                                }
                            }
                            try {
                                if (folderCache[currentFolderId] == null) {
                                    status.text =
                                            getString(R.string.status_sync_contacting, folderTitle, debugTs())
                                }

                                if (isUnifiedInbox) {
                                    val allAccounts = BackgroundEmailSyncReceiver.readAllAccounts(this@MainActivity)
                                    val freshStates = fetchEmailStates(allAccounts)
                                    if (folderCache[currentFolderId] != null &&
                                                emailStatesUnchanged(allAccounts, freshStates, lastEmailStates)
                                    ) {
                                        consecutiveFailures = 0
                                        markFolderSynced(currentFolderId)
                                        notifySyncSuccess()
                                        reportFirstResult()
                                        delay(SYNC_POLL_INTERVAL_MS)
                                        continue
                                    }
                                    lastEmailStates.putAll(freshStates)
                                    val failures = mutableListOf<Throwable>()
                                    val merged = allAccounts.flatMap { acc ->
                                        try {
                                            val base = jmapClient.fetchEmails(acc, limit = emailLimit).map { e ->
                                                DisplayEmail(
                                                    e.id, e.subject, e.from, e.fromEmail,
                                                    e.preview, e.fullBody, e.seen, e.isStarred,
                                                    e.receivedAt, e.toEmail,
                                                    ccEmail = e.ccEmail, bccEmail = e.bccEmail,
                                                    attachments = e.attachments,
                                                    accountEmail = acc.email,
                                                    labels = e.keywords.toList(),
                                                    threadId = e.threadId
                                                )
                                            }
                                            // Chat-style threading: pull replies from other mailboxes
                                            // (e.g. Sent) so a conversation groups under one head, same
                                            // as the single-account inbox does.
                                            val extra = if (threadConversationsEnabled) {
                                                val threadIds = base.mapNotNull { it.threadId.ifBlank { null } }.toSet()
                                                val haveIds = base.map { it.id }.toSet()
                                                try {
                                                    jmapClient.fetchThreadMembers(acc, threadIds, haveIds).map {
                                                        DisplayEmail(
                                                            it.id, it.subject, it.from, it.fromEmail, it.preview,
                                                            it.fullBody, it.seen, it.isStarred, it.receivedAt, it.toEmail,
                                                            ccEmail = it.ccEmail, bccEmail = it.bccEmail,
                                                            attachments = it.attachments, accountEmail = acc.email,
                                                            labels = it.keywords.toList(), threadId = it.threadId
                                                        )
                                                    }
                                                } catch (e: kotlinx.coroutines.CancellationException) {
                                                    throw e
                                                } catch (_: Exception) { emptyList() }
                                            } else emptyList()
                                            base + extra
                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            failures += e
                                            emptyList()
                                        }
                                    }.sortedByDescending { it.receivedAt }
                                        .let { withLocalBodies(currentFolderId, it) }
                                        .let { PendingMutations.apply(it, currentFolderId) }
                                    // An all-account outage used to look like an empty inbox:
                                    // surface it so the banner and the retry path can react.
                                    if (failures.isNotEmpty() && failures.size == allAccounts.size) {
                                        throw failures.first()
                                    }
                                    folderCache[currentFolderId] = merged
                                    updateEmailsList(merged)
                                    persistOfflineCache(currentFolderId, merged)
                                    status.text = if (merged.isEmpty())
                                        getString(R.string.status_sync_ok_empty, folderTitle, debugTs())
                                    else getString(R.string.status_sync_ok, merged.size, debugTs(), folderTitle)
                                    consecutiveFailures = 0
                                    markFolderSynced(currentFolderId)
                                    notifySyncSuccess()
                                    reportFirstResult()
                                    delay(SYNC_POLL_INTERVAL_MS)
                                    continue
                                }

                                val freshStates = fetchEmailStates(listOf(account))
                                if (folderCache[currentFolderId] != null &&
                                            emailStatesUnchanged(listOf(account), freshStates, lastEmailStates)
                                ) {
                                    consecutiveFailures = 0
                                    markFolderSynced(currentFolderId)
                                    notifySyncSuccess()
                                    reportFirstResult()
                                    delay(SYNC_POLL_INTERVAL_MS)
                                    continue
                                }
                                // State the list in memory was built from, captured before this
                                // cycle's probe overwrites it: Email/changes needs the old one.
                                val previousEmailState = lastEmailStates[account.email]
                                lastEmailStates.putAll(freshStates)

                                val mailboxId =
                                        if (role != null) resolveMailboxIdByRole(account, role)
                                        else null
                                val summaryKey = "${account.email}|$currentFolderId"
                                val cachedSummaries = folderSummaryCache.get(summaryKey).orEmpty()
                                // Delta path: Email/changes says which summaries changed and
                                // Email/query ids says what the window holds, so one new mail
                                // no longer re-downloads every summary in the folder. Favourite
                                // and label folders keep the full path: their extra filters are
                                // not worth duplicating, and their windows are usually small.
                                val deltaMailboxId = subfolderMailboxId ?: mailboxId
                                val deltaApplies =
                                        !isFav && labelKeyword == null &&
                                                (isInbox || deltaMailboxId != null) &&
                                                previousEmailState != null &&
                                                cachedSummaries.isNotEmpty()
                                val delta = if (deltaApplies && previousEmailState != null) {
                                    jmapClient.fetchEmailChanges(
                                            account, previousEmailState, MAX_DELTA_CHANGES.toLong()
                                    )
                                } else null
                                val deltaFresh: List<JMapClient.EmailSummary>? =
                                        if (delta != null && !delta.hasMoreChanges &&
                                                        delta.changedIds.size <= MAX_DELTA_CHANGES
                                        ) {
                                            try {
                                                val ids = jmapClient.fetchEmailIds(
                                                        account, deltaMailboxId, emailLimit
                                                )
                                                val stale = ids.filter {
                                                    cachedSummaries[it] == null ||
                                                            it in delta.changedIds
                                                }.toSet()
                                                val fetched = if (stale.isEmpty()) emptyMap()
                                                        else jmapClient.fetchEmailsById(
                                                                account, stale.toList(), withBodies = false
                                                        ).associateBy { it.id }
                                                // An id we asked for and did not get back is gone:
                                                // keep only what the server actually returned.
                                                mergeEmailWindow(
                                                        ids, cachedSummaries, fetched, stale
                                                )
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                Log.w(TAG, "Delta sync failed, full folder fetch", e)
                                                null
                                            }
                                        } else null
                                val fresh =
                                        deltaFresh ?: if (labelKeyword != null) {
                                            jmapClient.fetchEmailsByKeyword(account, labelKeyword, emailLimit)
                                        } else if (subfolderMailboxId != null) {
                                            jmapClient.fetchEmails(account, subfolderMailboxId, emailLimit)
                                        } else if (isFav) {
                                            jmapClient.fetchStarredEmails(account, emailLimit)
                                        } else if (isInbox) {
                                            jmapClient.fetchEmails(account, limit = emailLimit)
                                        } else if (role != null && mailboxId == null) {
                                            emptyList()
                                        } else {
                                            jmapClient.fetchEmails(account, mailboxId, emailLimit)
                                        }
                                // The oldest row of this window is the stable cursor for
                                // the next page; new mail at the top cannot shift it.
                                if (fresh.isEmpty()) {
                                    folderPageAnchors.remove(folderSyncKey(currentFolderId))
                                } else {
                                    folderPageAnchors[folderSyncKey(currentFolderId)] = fresh.last().id
                                }
                                // Cache the server truth for the next delta pass; optimistic
                                // state is applied later and never stored here.
                                folderSummaryCache.put(summaryKey, fresh.associateBy { it.id })

                                val newEmailsList =
                                        fresh.map {
                                            DisplayEmail(
                                                    it.id,
                                                    it.subject,
                                                    it.from,
                                                    it.fromEmail,
                                                    it.preview,
                                                    it.fullBody,
                                                    it.seen,
                                                    it.isStarred,
                                                    it.receivedAt,
                                                    it.toEmail,
                                                    ccEmail = it.ccEmail,
                                                    bccEmail = it.bccEmail,
                                                    attachments = it.attachments,
                                                    accountEmail = account.email,
                                                    labels = it.keywords.toList(),
                                                    threadId = it.threadId
                                            )
                                        }
                                // Chat-style threading: pull in replies that live in other
                                // mailboxes (e.g. Sent) so a conversation groups under one head.
                                val threadedList = if (isInbox && threadConversationsEnabled) {
                                    val threadIds = newEmailsList.mapNotNull { it.threadId.ifBlank { null } }.toSet()
                                    val haveIds = newEmailsList.map { it.id }.toSet()
                                    val extra = try {
                                        jmapClient.fetchThreadMembers(account, threadIds, haveIds).map {
                                            DisplayEmail(
                                                it.id, it.subject, it.from, it.fromEmail, it.preview,
                                                it.fullBody, it.seen, it.isStarred, it.receivedAt, it.toEmail,
                                                ccEmail = it.ccEmail, bccEmail = it.bccEmail,
                                                attachments = it.attachments, accountEmail = account.email,
                                                labels = it.keywords.toList(), threadId = it.threadId
                                            )
                                        }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (_: Exception) { emptyList() }
                                    (newEmailsList + extra).sortedByDescending { it.receivedAt }
                                } else newEmailsList
                                // A window shorter than requested is the whole folder.
                                reachedFolderEnd = fresh.size < emailLimit
                                folderQueryCount = fresh.size
                                val mergedList = PendingMutations.apply(
                                    applyOptimisticFavorite(withLocalBodies(currentFolderId, threadedList), isFav),
                                    currentFolderId
                                )
                                folderCache[currentFolderId] = mergedList
                                updateEmailsList(mergedList)
                                persistOfflineCache(currentFolderId, mergedList)

                                status.text =
                                        if (fresh.isEmpty())
                                                getString(R.string.status_sync_ok_empty, folderTitle, debugTs())
                                        else getString(R.string.status_sync_ok, fresh.size, debugTs(), folderTitle)
                                consecutiveFailures = 0
                                markFolderSynced(currentFolderId)
                                notifySyncSuccess()
                                reportFirstResult()
                            } catch (e: CancellationException) {
                                // A STOP cancels this pass only: repeatOnLifecycle restarts it
                                // on START. Returning from the launch would kill the loop for good.
                                throw e
                            } catch (e: Throwable) {
                                Log.e(TAG, "Sync failed", e)
                                if (handleOAuthReauth(e)) {
                                    // Dead credentials: stop polling until the user signs in.
                                    signedOut = true
                                    break
                                }
                                val failure = classifyConnectionFailure(e, currentNetworkStatus())
                                status.text =
                                        getString(
                                                R.string.status_sync_failed,
                                                AuthError.describe(this@MainActivity, e),
                                                debugTs()
                                        )
                                notifySyncFailure(e)
                                reportFirstResult()
                                if (pendingMailboxShow) {
                                    pendingMailboxShow = false
                                    showMailboxScreen(skipRefresh = true)
                                    loadingOverlay.animate().alpha(0f).setDuration(350).withEndAction {
                                        loadingOverlay.visibility = View.GONE
                                        loadingOverlay.alpha = 1f
                                    }.start()
                                }
                                if (failure.problem == ConnectionProblem.AUTH) {
                                    // Wrong or expired password: retrying cannot fix it and some
                                    // servers lock the account, so wait for the sign-in action.
                                    signedOut = true
                                    break
                                }
                                consecutiveFailures++
                                nextDelay = syncRetryDelayMs(consecutiveFailures, failure.problem)
                            }
                            delay(nextDelay)
                        }
                    }
                    if (signedOut) return@launch
                }
    }

    /**
     * Launch-time self-heal for the outgoing queue: migrate entries older builds kept in
     * the cache, re-queue anything still waiting, and surface messages that need the user.
     */
    internal fun resumeOutbox() {
        if (DemoInbox.isEnabled(this)) return
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                OutboxStore.migrateLegacy(this@MainActivity)
                OutboxStore.sweepOrphans(this@MainActivity)
                val all = OutboxStore.list(this@MainActivity)
                // SENDING means a previous process died mid-attempt: it is not running now.
                all.filter { it.state == OutboxState.QUEUED || it.state == OutboxState.SENDING }
                    .forEach {
                        if (it.state == OutboxState.SENDING) {
                            OutboxStore.mark(it.dir, OutboxState.QUEUED)
                        }
                        EmailSender.enqueue(this@MainActivity, it.dir)
                    }
                all
            }
            val stuck = entries.filter {
                it.state == OutboxState.FAILED || it.state == OutboxState.UNKNOWN
            }
            if (stuck.isEmpty()) return@launch
            // With the account signed out the compose screen has no From to offer; the
            // entries stay on disk and the prompt returns after the next sign-in.
            if (connectedAccount == null) return@launch
            showThemedSnackbar(
                getString(R.string.send_outbox_stuck, stuck.size),
                actionLabel = getString(R.string.send_action_edit)
            ) { openOutboxEntry(stuck.first().id) }
        }
    }

    /**
     * "account|folder" identity for [syncedFolders]. The unified inbox merges accounts,
     * so it gets one key of its own.
     */
    internal fun folderSyncKey(folderId: Int): String =
            (if (folderId == R.id.nav_unified_inbox) "unified" else connectedAccount?.email.orEmpty()) +
                    "|" + folderId

    /** Records that the list for [folderId] has been confirmed against the server. */
    internal fun markFolderSynced(folderId: Int) {
        syncedFolders.add(folderSyncKey(folderId))
    }

    /**
     * True when [folderId] was confirmed at least once since launch. No age limit: the
     * poll re-checks the list within one interval anyway, so an old confirmation only
     * moves the fetch a few seconds later instead of blocking it.
     */
    internal fun isFolderSynced(folderId: Int): Boolean = folderSyncKey(folderId) in syncedFolders

    /** Cheap per-account Email state probe; a missing entry means the probe failed. */
    private suspend fun fetchEmailStates(
        accounts: List<JMapClient.ConnectedAccount>
    ): Map<String, String> =
            accounts.mapNotNull { acc ->
                try {
                    jmapClient.fetchEmailState(acc)?.let { acc.email to it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }.toMap()

    /** True when every account's probed state matches the one from the last full fetch. */
    private fun emailStatesUnchanged(
        accounts: List<JMapClient.ConnectedAccount>,
        fresh: Map<String, String>,
        last: Map<String, String>
    ): Boolean =
            accounts.isNotEmpty() &&
                    fresh.size == accounts.size &&
                    accounts.all { fresh[it.email] != null && fresh[it.email] == last[it.email] }

    // Foreground SSE: while the activity is STARTED, hold a direct EventSource
    // connection per account. No foreground service involved, so the Android 15
    // dataSync FGS time budget never applies here. A StateChange triggers an
    // immediate refresh; the periodic state-gated poll remains as fallback.
    private fun startForegroundSse() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val accounts = try {
                        BackgroundEmailSyncReceiver.readAllAccounts(this@MainActivity)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }.filterNot {
                        it.email in sseAuthFailed ||
                            ReauthState.isRequired(this@MainActivity, it.email)
                    }
                    if (accounts.isEmpty()) {
                        delay(SSE_NO_ACCOUNT_RETRY_MS)
                        continue
                    }
                    // Suspends until STOP cancels the scope; one listener per account.
                    coroutineScope {
                        accounts.forEach { acc ->
                            launch(Dispatchers.IO) { foregroundSseLoop(acc) }
                        }
                    }
                }
            }
        }
    }

    private suspend fun foregroundSseLoop(account: JMapClient.ConnectedAccount) {
        var backoffMs = SSE_BACKOFF_INITIAL_MS
        while (true) {
            try {
                val url = JmapSse.resolveEventSourceUrl(this@MainActivity, account)
                if (url == null) {
                    delay(backoffMs)
                    backoffMs = minOf(backoffMs * 2, SSE_BACKOFF_MAX_MS)
                    continue
                }
                val startedAt = android.os.SystemClock.elapsedRealtime()
                JmapSse.connectAndListen(this@MainActivity, account, url) { _, data ->
                    if (JmapSse.isRelevantStateChange(data)) onSseStateChange()
                }
                // A normal close after a healthy stream reconnects immediately; one that
                // died right away backs off instead of spinning on the server.
                val reconnect = sseReconnectAfterClose(
                    livedMs = android.os.SystemClock.elapsedRealtime() - startedAt,
                    currentBackoffMs = backoffMs,
                    maxBackoffMs = SSE_BACKOFF_MAX_MS,
                    initialBackoffMs = SSE_BACKOFF_INITIAL_MS,
                )
                backoffMs = reconnect.nextBackoffMs
                if (reconnect.delayMs > 0) delay(reconnect.delayMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthReauthRequired) {
                handleForegroundSseAuthFailure(account)
                return
            } catch (e: SseAuthFailure) {
                handleForegroundSseAuthFailure(account)
                return
            } catch (e: Exception) {
                Log.d(TAG, "Foreground SSE error for ${LogRedact.email(account.email)}, retry in ${backoffMs}ms", e)
                delay(backoffMs)
                backoffMs = minOf(backoffMs * 2, SSE_BACKOFF_MAX_MS)
            }
        }
    }

    /**
     * A rejected credential is terminal for this session: stop relaunching this account's
     * listener and, when it is the account on screen, clear the session and ask to sign in
     * again. Other accounts keep their own listeners.
     */
    private suspend fun handleForegroundSseAuthFailure(
        account: JMapClient.ConnectedAccount
    ) {
        Log.w(TAG, "Foreground SSE credentials rejected for ${LogRedact.email(account.email)}")
        sseAuthFailed.add(account.email)
        ReauthState.mark(this, account.email)
        if (account.authType == AuthType.OAUTH) OAuthTokenStore.clear(this, account.email)
        withContext(Dispatchers.Main) {
            val active = connectedAccount
            if (active != null && active.email.equals(account.email, ignoreCase = true)) {
                expireSession(active)
            }
        }
    }

    private fun onSseStateChange() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastSseRefreshAt < SSE_REFRESH_DEBOUNCE_MS) return
        lastSseRefreshAt = now
        runOnUiThread { if (connectedAccount != null) refreshInboxNow() }
    }

    internal fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        // currentFocus is already null when the focused view was hidden first
        // (e.g. searchInput on back-arrow); the decorView token always works.
        val token = currentFocus?.windowToken ?: window.decorView.windowToken
        imm?.hideSoftInputFromWindow(token, 0)
        currentFocus?.clearFocus()
    }

    internal fun getCategoryDisplayName(id: Int): String =
        categoryNames[id]?.takeIf { it.isNotBlank() } ?: getDefaultCategoryTitle(id)

    internal fun getDefaultCategoryTitle(id: Int): String {
        return when (id) {
            R.id.nav_unified_inbox -> "Unified Inbox"
            R.id.nav_inbox -> "Inbox"
            R.id.nav_favourite -> "Favorite"
            R.id.nav_archive -> "Archive"
            R.id.nav_sent -> "Sent"
            R.id.nav_drafts -> "Drafts"
            R.id.nav_spam -> "Spam"
            R.id.nav_trash -> "Trash"
            else -> "Folder"
        }
    }

    internal fun getCategoryIcon(id: Int): Int {
        return when (id) {
            R.id.nav_unified_inbox -> R.drawable.ic_lucide_inbox
            R.id.nav_inbox -> R.drawable.ic_lucide_inbox
            R.id.nav_favourite -> R.drawable.ic_lucide_star
            R.id.nav_archive -> R.drawable.ic_lucide_archive
            R.id.nav_sent -> R.drawable.ic_lucide_send
            R.id.nav_drafts -> R.drawable.ic_lucide_file_text
            R.id.nav_spam -> R.drawable.ic_lucide_ban
            R.id.nav_trash -> R.drawable.ic_lucide_trash
            else -> R.drawable.ic_lucide_inbox
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        drawerToggle.syncState()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.clear()
        return super.onCreateOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        // Only intercept home/up when drawer indicator is NOT showing (i.e. we are in a sub-view)
        if (item.itemId == android.R.id.home && !drawerToggle.isDrawerIndicatorEnabled) {
            if (settingsContainer.visibility == View.VISIBLE) {
                if (currentSettingsSection != SettingsSection.ROOT) {
                    attemptLeaveSettingsSubmenu()
                } else if (!restorePreviousRoot()) {
                    showMailboxScreen()
                }
                return true
            }
            if (isShowingEmailDetail) {
                closeEmailDetail()
                return true
            }
        }

        if (drawerToggle.onOptionsItemSelected(item)) {
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        syncJob?.cancel()
        unregisterReceiver(pushMessageReceiver)
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        if (settingsContainer.visibility == View.VISIBLE &&
                        currentSettingsSection != SettingsSection.ROOT
        ) {
            attemptLeaveSettingsSubmenu()
            return true
        } else if (settingsContainer.visibility == View.VISIBLE &&
                        currentSettingsSection == SettingsSection.ROOT
        ) {
            if (!restorePreviousRoot()) showMailboxScreen()
            return true
        } else if (isShowingEmailDetail) {
            closeEmailDetail()
            return true
        }
        return super.onSupportNavigateUp()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handleOAuthRedirect(intent)) return
        handleMailtoIntent(intent)
        handleSendIntent(intent)
        handleOutboxIntent(intent)
        handleWidgetIntent(intent)
        handleCalendarIntent(intent)
        handleLoginRequiredIntent(intent)
        applyPendingCalendarIntent()
    }

    override fun onStart() {
        super.onStart()
        registerNetworkCallback()
    }

    override fun onResume() {
        super.onResume()
        onboardingPermRefresh?.invoke()
        // The push handshake can finish (or the notification permission change) while this
        // activity is not receiving broadcasts: re-read the stored state on every resume so
        // Settings cannot keep showing a stale "waiting for verification".
        updateUnifiedPushStatus()
        if (JmapEventSourceService.isEnabled(this) &&
            BackgroundEmailSyncReceiver.readCurrentAccount(this) != null) {
            JmapEventSourceService.start(this)
        }
    }

    override fun onPause() {
        super.onPause()
        // Leaving the screen: write now instead of waiting out the debounce.
        saveEmailCache(immediate = true)
    }

    override fun onStop() {
        unregisterNetworkCallback()
        super.onStop()
        saveEmailCache(immediate = true)
    }

    internal fun getCurrentMailboxTitle(): String {
        labelNavIds[selectedFolder]?.let { kw ->
            labelByKeyword(kw)?.let { return it.name }
        }
        subfolderNavIds[selectedFolder]?.let { mailboxId ->
            mailboxCache?.find { it.id == mailboxId }?.let { return folderDisplayName(it) }
        }
        return categoryNames[selectedFolder]?.takeIf { it.isNotBlank() }
                ?: getDefaultCategoryTitle(selectedFolder)
    }

    private class SimpleSelectionListener(private val onSelected: () -> Unit) :
            AdapterView.OnItemSelectedListener {
        private var firstEvent = true

        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (firstEvent) {
                firstEvent = false
                return
            }
            onSelected()
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    companion object {
        internal const val TAG = "MainActivity"
        internal const val KEY_LAST_SELECTED_FOLDER = "last_selected_folder"
        /** Outbox entry id the app was opened to rework (send notification "Edit"). */
        internal const val EXTRA_OUTBOX_ENTRY = "outbox_entry"
        private const val KEY_WEBVIEW_CACHE_CLEARED = "webview_cache_cleared_v1"
        // Fallback poll cadence; each tick is only a cheap Email-state probe,
        // the full refetch runs just when the state actually moved.
        private const val SYNC_POLL_INTERVAL_MS = 10_000L
        private const val SSE_REFRESH_DEBOUNCE_MS = 3_000L
        // A burst of swipes/stars lands within this window and produces one write.
        internal const val CACHE_SAVE_DEBOUNCE_MS = 500L
        private const val SSE_BACKOFF_INITIAL_MS = 5_000L
        private const val SSE_BACKOFF_MAX_MS = 60_000L
        private const val SSE_NO_ACCOUNT_RETRY_MS = 30_000L
        // Cap on Email/changes before a full folder refetch: a huge change set (long
        // offline, bulk move) costs more to reconcile than to download again.
        private const val MAX_DELTA_CHANGES = 200
        // Chat-thread expansion reveals messages this many at a time.
        internal const val THREAD_PAGE = 5
        internal const val PREFS_NAME = "mail_prefs"
        internal const val EXTRA_OPEN_CALENDAR = "open_calendar"
        internal const val EXTRA_NEW_EVENT = "open_calendar_new_event"
        internal const val EXTRA_OPEN_EVENT_START = "open_calendar_event_start"
        internal const val EXTRA_OPEN_DRAWER = "open_drawer"
        // Set by the widget config screen when no account is signed in: open the app
        // on login and explain why, instead of showing a dead-end config page.
        internal const val EXTRA_LOGIN_REQUIRED = "login_required"

        // Pull-to-refresh trigger distance (default is ~64dp; raised to avoid
        // accidental refreshes while swiping the top email row horizontally).
        internal const val PULL_TO_REFRESH_TRIGGER_DP = 160
        // Trigger the next page when within this many rows of the bottom.
        internal const val LOAD_MORE_THRESHOLD = 10

        // Detects common HTML elements so HTML fragments (no <html> root) are rendered as
        // markup instead of being escaped and shown as raw text.
        internal val HTML_MARKUP_REGEX = Regex(
            "</?(?:p|div|br|span|a|table|tr|td|th|tbody|thead|ul|ol|li|blockquote|" +
                "h[1-6]|strong|em|b|i|u|img|pre|code|font|hr|center|dl|dt|dd|figure|" +
                "article|section|head|body|html)\\b",
            RegexOption.IGNORE_CASE
        )

        private const val KEY_WELCOME_SHOWN = "welcome_shown"
        internal const val KEY_CATEGORY_ORDER = "category_order"
        // The UnifiedPush keys (KEY_UP_*) live in UnifiedPushHelper.kt as internal consts:
        // duplicating them here shadowed the helper functions and broke the test push.
        internal const val KEY_SWIPE_RIGHT_ACTION = "swipe_right_action"
        internal const val KEY_SWIPE_LEFT_ACTION = "swipe_left_action"
        internal const val KEY_MARK_READ_DELAY_SECONDS = "mark_read_delay_seconds"
        internal const val KEY_THREAD_CONVERSATIONS = "thread_conversations"
        internal const val KEY_SHOW_CATEGORY_COUNTS = "show_category_counts"
        internal const val MARK_READ_DELAY_MAX_SECONDS = 300
        internal const val KEY_ACCOUNTS_JSON = "accounts_json"
        internal const val KEY_LAST_SYNC_APP_VERSION = "last_sync_app_version"
        internal const val KEY_ACCENT_COLOR = "accent_color"
        internal const val KEY_LABELS_JSON = "labels_json"
    }

}

/** InputFilter that rejects Arabic-script characters (used for account names and labels). */
internal fun noArabicFilter(): android.text.InputFilter = android.text.InputFilter { source, start, end, _, _, _ ->
    val arabic = source.subSequence(start, end).any { ch ->
        ch in '؀'..'ۿ' || ch in 'ݐ'..'ݿ' || ch in 'ࢠ'..'ࣿ' ||
            ch in 'ﭐ'..'﷿' || ch in 'ﹰ'..'﻿'
    }
    if (arabic) "" else null
}

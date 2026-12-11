package com.mexo.browser.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.mexo.browser.R
import com.mexo.browser.core.AdBlocker
import com.mexo.browser.core.BrowserEvents
import com.mexo.browser.core.BrowserPrefs
import com.mexo.browser.core.BrowserTab
import com.mexo.browser.core.DownloadHelper
import com.mexo.browser.core.Verdict
import com.mexo.browser.data.SearchEngine
import com.mexo.browser.data.SettingsStore
import com.mexo.browser.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), BrowserEvents {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var settings: SettingsStore

    private val tabs = mutableListOf<BrowserTab>()
    private var activeTab: BrowserTab? = null
    private var nextTabId = 1L

    @Volatile
    private var prefs = BrowserPrefs()
    private var searchEngine: SearchEngine = SearchEngine.GOOGLE
    private var customSearchUrl: String = ""
    private var suggestionsEnabled = true
    private var newsEnabled = true
    private var downloadNotify = true
    private var addressAtBottom = false

    private var loading = false
    private var urlBarFocused = false
    private var lastRecordedUrl: String = ""
    private var pendingBlocked = 0L
    private var pendingTrackers = 0L
    private val pendingSiteStats = mutableMapOf<String, Long>()
    private var nightModeEnabled = false
    private var pipEnabled = false
    private var fsOrientation = "sensor"
    private var startupBehavior = "restore"
    private var homepageUrl = ""
    private var offlineEnabled = true
    private var externalDownload = false
    private var clearOnExit = false
    private var blockCookies = false
    private var askBeforeDownload = false
    private var lockIncognito = false
    private var incognitoUnlocked = false
    private var showLogo = true
    private var showSettingsShortcut = true
    private var wallpaperVariant = "wave"
    /** Remembered per-site permission decisions: "origin|kind" -> allowed. */
    private val sitePermissions = mutableMapOf<String, Boolean>()
    private var panelExpanded = false
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenMode = false
    private var suggestionJob: Job? = null
    private var unlocked = false

    private lateinit var speedDialAdapter: SpeedDialAdapter
    private lateinit var recentAdapter: LinkRowAdapter
    private lateinit var newsAdapter: LinkRowAdapter
    private lateinit var suggestionAdapter: LinkRowAdapter

    private val mainHandler = Handler(Looper.getMainLooper())

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = fileChooserCallback ?: return@registerForActivityResult
            fileChooserCallback = null
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data
                val uris = when {
                    data?.clipData != null -> Array(data.clipData!!.itemCount) { i ->
                        data.clipData!!.getItemAt(i).uri
                    }
                    data?.data != null -> arrayOf(data.data!!)
                    else -> null
                }
                callback.onReceiveValue(uris)
            } else {
                callback.onReceiveValue(null)
            }
        }

    // ------------------------------------------------------------------ setup

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = SettingsStore(this)
        // Read settings synchronously once so theme + WebView prefs are right from the start.
        val snapshot = kotlinx.coroutines.runBlocking { settings.prefs.first() }
        applySnapshot(snapshot)
        when (SettingsStore.str(snapshot, SettingsStore.Keys.THEME_MODE, "system")) {
            "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
        ThemeHelper.mirrorAccent(this, SettingsStore.str(snapshot, SettingsStore.Keys.ACCENT, "pink"))
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        AdBlocker.init(this)
        AdBlocker.onBlocked = { verdict, pageHost ->
            if (verdict == Verdict.BLOCK_TRACKER) pendingTrackers++ else pendingBlocked++
            val host = pageHost?.lowercase()
            if (!host.isNullOrBlank()) {
                synchronized(pendingSiteStats) {
                    pendingSiteStats[host] = (pendingSiteStats[host] ?: 0L) + 1L
                }
            }
        }

        setupHome()
        setupBars()
        setupPanel()
        setupBackPress()

        // Restore previous session (private tabs are never saved), unless the
        // user chose "Open homepage" as the startup behaviour.
        val savedTabs = if (startupBehavior == "home") ""
            else SettingsStore.str(snapshot, SettingsStore.Keys.SAVED_TABS, "")
        val startUrl = intent?.dataString?.takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        }
        var restored = false
        var restoredActive: BrowserTab? = null
        if (savedTabs.isNotBlank()) {
            try {
                val arr = JSONArray(savedTabs)
                for (i in 0 until arr.length()) {
                    // v3 format: objects; v2 format: plain URL strings.
                    val obj = arr.optJSONObject(i)
                    val url = obj?.optString("url") ?: arr.optString(i)
                    if (url.startsWith("http")) {
                        val tab = createTab(isPrivate = false, attach = false)
                        tab.pendingUrl = url
                        if (obj != null) {
                            tab.pinned = obj.optBoolean("pinned", false)
                            tab.groupTag = obj.optInt("group", 0).coerceIn(0, 4)
                            if (obj.optBoolean("active", false)) restoredActive = tab
                        }
                        restored = true
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (!restored) {
            createTab(isPrivate = false, attach = false)
        }
        val first = restoredActive ?: tabs.firstOrNull()
        if (first != null) switchTab(first)
        if (startUrl != null) {
            openInNewTab(startUrl)
        }
        if (startupBehavior == "home" && homepageUrl.isNotBlank() && startUrl == null) {
            loadInActiveTab(homepageUrl)
        }
        handleSpecialIntent(intent)

        observeSettings()
        observeHomeData()
        maybeLockApp()
    }

    /** Playlist "open offline page" and Privacy Guard "open private tab" intents. */
    private fun handleSpecialIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_PRIVATE, false)) {
            intent.removeExtra(EXTRA_OPEN_PRIVATE)
            createTab(isPrivate = true)
        }
        val file = intent.getStringExtra(EXTRA_OPEN_FILE)
        if (!file.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_FILE)
            loadInActiveTab("file://" + file)
        }
    }

    private fun applySnapshot(p: androidx.datastore.preferences.core.Preferences) {
        prefs = BrowserPrefs(
            javaScriptEnabled = SettingsStore.bool(p, SettingsStore.Keys.JAVASCRIPT, true),
            textZoom = SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100),
            desktopModeDefault = SettingsStore.bool(p, SettingsStore.Keys.DESKTOP_DEFAULT, false),
            doNotTrack = SettingsStore.bool(p, SettingsStore.Keys.DNT, false),
            mediaAutoplay = SettingsStore.bool(p, SettingsStore.Keys.MEDIA_AUTOPLAY, true),
            zoomControls = SettingsStore.bool(p, SettingsStore.Keys.ZOOM_CONTROLS, true),
            thirdPartyCookies = SettingsStore.bool(p, SettingsStore.Keys.THIRD_PARTY_COOKIES, false),
            httpsUpgrade = SettingsStore.bool(p, SettingsStore.Keys.HTTPS_UPGRADE, true),
            darkenWeb = SettingsStore.bool(p, SettingsStore.Keys.DARKEN_WEB, false),
            stopAppRedirects = SettingsStore.bool(p, SettingsStore.Keys.STOP_APP_REDIRECTS, false),
            forcedZoom = SettingsStore.bool(p, SettingsStore.Keys.FORCED_ZOOM, false)
        )
        searchEngine = SearchEngine.fromId(SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google"))
        customSearchUrl = SettingsStore.str(p, SettingsStore.Keys.CUSTOM_SEARCH_URL, "")
        suggestionsEnabled = SettingsStore.bool(p, SettingsStore.Keys.SUGGESTIONS, true)
        newsEnabled = SettingsStore.bool(p, SettingsStore.Keys.NEWS, true)
        downloadNotify = SettingsStore.bool(p, SettingsStore.Keys.DOWNLOAD_NOTIFY, true)
        addressAtBottom = SettingsStore.bool(p, SettingsStore.Keys.ADDRESS_AT_BOTTOM, true)
        nightModeEnabled = SettingsStore.bool(p, SettingsStore.Keys.EXT_NIGHT_MODE, false)
        pipEnabled = SettingsStore.bool(p, SettingsStore.Keys.PIP_ENABLED, false)
        fsOrientation = SettingsStore.str(p, SettingsStore.Keys.FS_ORIENTATION, "sensor")
        startupBehavior = SettingsStore.str(p, SettingsStore.Keys.STARTUP_BEHAVIOR, "restore")
        homepageUrl = SettingsStore.str(p, SettingsStore.Keys.HOMEPAGE_URL, "")
        offlineEnabled = SettingsStore.bool(p, SettingsStore.Keys.EXT_OFFLINE_PAGES, true)
        externalDownload = SettingsStore.bool(p, SettingsStore.Keys.EXTERNAL_DOWNLOAD, false)
        clearOnExit = SettingsStore.bool(p, SettingsStore.Keys.CLEAR_ON_EXIT, false)
        blockCookies = SettingsStore.bool(p, SettingsStore.Keys.BLOCK_COOKIES, false)
        askBeforeDownload = SettingsStore.bool(p, SettingsStore.Keys.ASK_BEFORE_DOWNLOAD, false)
        lockIncognito = SettingsStore.bool(p, SettingsStore.Keys.LOCK_INCOGNITO, false)
        showLogo = SettingsStore.bool(p, SettingsStore.Keys.SHOW_LOGO, true)
        showSettingsShortcut = SettingsStore.bool(p, SettingsStore.Keys.SHOW_SETTINGS_SHORTCUT, true)
        wallpaperVariant = SettingsStore.str(p, SettingsStore.Keys.WALLPAPER, "wave")
        try {
            CookieManager.getInstance().setAcceptCookie(!blockCookies)
        } catch (_: Exception) {
        }
        sitePermissions.clear()
        val permJson = SettingsStore.str(p, SettingsStore.Keys.SITE_PERMISSIONS_JSON, "")
        if (permJson.isNotBlank()) {
            try {
                val obj = JSONObject(permJson)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    sitePermissions[k] = obj.optBoolean(k)
                }
            } catch (_: Exception) {
            }
        }
        AdBlocker.enabled = SettingsStore.bool(p, SettingsStore.Keys.AD_BLOCK, true)
        AdBlocker.trackerProtection = SettingsStore.bool(p, SettingsStore.Keys.TRACKER_PROTECTION, true)
        AdBlocker.whitelist = p[SettingsStore.Keys.WHITELIST] ?: emptySet()
        ThemeHelper.mirrorAccent(this, SettingsStore.str(p, SettingsStore.Keys.ACCENT, "pink"))
    }

    private fun observeSettings() {
        lifecycleScope.launch {
            settings.prefs.collect { p ->
                val wasAddressAtBottom = addressAtBottom
                applySnapshot(p)
                // Apply live-updatable WebView settings to all open tabs.
                tabs.forEach { t ->
                    try {
                        t.webView.settings.textZoom = prefs.textZoom
                        t.webView.settings.javaScriptEnabled = prefs.javaScriptEnabled
                        t.webView.settings.mediaPlaybackRequiresUserGesture = !prefs.mediaAutoplay
                        t.webView.settings.builtInZoomControls = prefs.zoomControls || prefs.forcedZoom
                        t.stopAppRedirects = prefs.stopAppRedirects
                        CookieManager.getInstance()
                            .setAcceptThirdPartyCookies(t.webView, prefs.thirdPartyCookies)
                        t.httpsUpgrade = prefs.httpsUpgrade
                        t.applyDarken(prefs.darkenWeb)
                    } catch (_: Exception) {
                    }
                }
                applyAddressBarPosition()
                if (wasAddressAtBottom != addressAtBottom) applyAddressBarPosition()
                // Start page: wallpaper variant / custom photo / logo
                binding.homeWallpaper.variant =
                    if (wallpaperVariant == "photo") "plain" else wallpaperVariant
                val bg = SettingsStore.str(p, SettingsStore.Keys.HOME_BG_URI, "")
                if (wallpaperVariant == "photo" && bg.isNotBlank()) {
                    binding.homeBg.visibility = View.VISIBLE
                    try {
                        binding.homeBg.setImageURI(Uri.parse(bg))
                    } catch (_: Exception) {
                    }
                } else {
                    binding.homeBg.visibility = View.GONE
                }
                binding.homeWordmark.visibility = if (showLogo) View.VISIBLE else View.GONE
                updateEngineBadge()
                binding.newsHeader.visibility = if (newsEnabled) View.VISIBLE else View.GONE
                binding.newsList.visibility = if (newsEnabled) View.VISIBLE else View.GONE
                if (newsEnabled) loadNews()
                loadSpeedDial(p)
            }
        }
    }

    private fun applyAddressBarPosition() {
        val parent = binding.mainColumn
        val topBar = binding.topBar
        val panel = binding.controlPanel
        val content = binding.contentFrame
        if (addressAtBottom) {
            // Quetta layout: content, panel sheet, address pill at the bottom.
            if (parent.indexOfChild(topBar) != parent.childCount - 1) {
                parent.removeView(topBar)
                parent.removeView(panel)
                parent.addView(panel)
                parent.addView(topBar)
            }
        } else {
            if (parent.indexOfChild(topBar) != 0) {
                parent.removeView(topBar)
                parent.removeView(panel)
                parent.addView(topBar, 0)
                parent.addView(panel, parent.indexOfChild(content) + 1)
            }
        }
    }

    // ------------------------------------------------------------------ home

    private fun setupHome() {
        speedDialAdapter = SpeedDialAdapter(emptyList(),
            onClick = { item ->
                when (item.url) {
                    ADD_TILE_URL -> showAddShortcutDialog()
                    SETTINGS_TILE_URL -> startActivity(Intent(this, SettingsActivity::class.java))
                    else -> loadInActiveTab(item.url)
                }
            },
            onLongClick = { item ->
                if (item.custom) confirmDeleteShortcut(item)
            })
        binding.speedDialList.layoutManager = GridLayoutManager(this, 4)
        binding.speedDialList.adapter = speedDialAdapter

        recentAdapter = LinkRowAdapter(emptyList()) { loadInActiveTab(it.second) }
        binding.recentList.layoutManager = LinearLayoutManager(this)
        binding.recentList.adapter = recentAdapter

        newsAdapter = LinkRowAdapter(emptyList()) { loadInActiveTab(it.second) }
        binding.newsList.layoutManager = LinearLayoutManager(this)
        binding.newsList.adapter = newsAdapter

        suggestionAdapter = LinkRowAdapter(emptyList()) { pair ->
            hideSuggestions()
            submitAddress(pair.second)
        }
        binding.suggestionsList.layoutManager = LinearLayoutManager(this)
        binding.suggestionsList.adapter = suggestionAdapter

    }

    private fun observeHomeData() {
        lifecycleScope.launch {
            viewModel.recentHistory.collect { list ->
                val pairs = list.take(6).map { (it.title.ifBlank { it.url }) to it.url }
                binding.recentHeader.visibility = if (pairs.isEmpty()) View.GONE else View.VISIBLE
                binding.recentList.visibility = if (pairs.isEmpty()) View.GONE else View.VISIBLE
                recentAdapter.submit(pairs)
            }
        }
    }

    private fun loadSpeedDial(p: androidx.datastore.preferences.core.Preferences) {
        val items = DEFAULT_DIAL.toMutableList()
        val json = SettingsStore.str(p, SettingsStore.Keys.SPEED_DIAL, "")
        if (json.isNotBlank()) {
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items.add(SpeedDialItem(o.getString("name"), o.getString("url"), custom = true))
                }
            } catch (_: Exception) {
            }
        }
        if (showSettingsShortcut) {
            items.add(SpeedDialItem("Settings", SETTINGS_TILE_URL, iconRes = R.drawable.ic_settings))
        }
        items.add(SpeedDialItem("Add", ADD_TILE_URL, iconRes = R.drawable.ic_add))
        speedDialAdapter.submit(items)
    }

    private fun showAddShortcutDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val nameInput = EditText(this).apply { hint = "Name (e.g. My Site)" }
        val urlInput = EditText(this).apply {
            hint = "URL (e.g. example.com)"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        layout.addView(nameInput)
        layout.addView(urlInput)
        AlertDialog.Builder(this)
            .setTitle("Add shortcut")
            .setView(layout)
            .setPositiveButton("Add") { _, _ ->
                val name = nameInput.text.toString().trim()
                val url = normalizeUrl(urlInput.text.toString().trim())
                if (name.isNotEmpty() && url != null) {
                    lifecycleScope.launch {
                        val p = settings.prefs.first()
                        val existing = SettingsStore.str(p, SettingsStore.Keys.SPEED_DIAL, "")
                        val arr = if (existing.isBlank()) JSONArray() else try {
                            JSONArray(existing)
                        } catch (_: Exception) {
                            JSONArray()
                        }
                        arr.put(JSONObject().put("name", name).put("url", url))
                        settings.set(SettingsStore.Keys.SPEED_DIAL, arr.toString())
                        Toast.makeText(this@MainActivity, "Shortcut added", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteShortcut(item: SpeedDialItem) {
        AlertDialog.Builder(this)
            .setTitle("Remove shortcut?")
            .setMessage(item.name)
            .setPositiveButton("Remove") { _, _ ->
                lifecycleScope.launch {
                    val p = settings.prefs.first()
                    val json = SettingsStore.str(p, SettingsStore.Keys.SPEED_DIAL, "")
                    if (json.isNotBlank()) {
                        try {
                            val arr = JSONArray(json)
                            val kept = JSONArray()
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i)
                                if (o.getString("url") != item.url) kept.put(o)
                            }
                            settings.set(SettingsStore.Keys.SPEED_DIAL, kept.toString())
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadNews() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { fetchNews() }
            if (items.isEmpty()) {
                binding.newsHeader.visibility = View.GONE
                binding.newsList.visibility = View.GONE
            } else if (newsEnabled) {
                binding.newsHeader.visibility = View.VISIBLE
                binding.newsList.visibility = View.VISIBLE
                newsAdapter.submit(items.take(8))
            }
        }
    }

    /** Free Google News RSS headlines. No API key. Failures just hide the section. */
    private fun fetchNews(): List<Pair<String, String>> {
        return try {
            val url = URL("https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en")
            val conn = url.openConnection()
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            parseRss(conn.getInputStream())
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseRss(input: InputStream): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        try {
            val factory = org.xmlpull.v1.XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(input, null)
            var event = parser.eventType
            var inItem = false
            var title: String? = null
            var link: String? = null
            while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && result.size < 10) {
                when (event) {
                    org.xmlpull.v1.XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "item" -> {
                                inItem = true; title = null; link = null
                            }
                            "title" -> if (inItem) title = parser.nextText()
                            "link" -> if (inItem && link == null) link = parser.nextText()
                        }
                    }
                    org.xmlpull.v1.XmlPullParser.END_TAG -> {
                        if (parser.name == "item" && inItem) {
                            val t = title?.trim()
                            val l = link?.trim()
                            if (!t.isNullOrEmpty() && !l.isNullOrEmpty()) result.add(t to l)
                            inItem = false
                        }
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
        }
        return result
    }

    // ------------------------------------------------------------------ bars

    private fun setupBars() {
        binding.urlBar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitAddress(binding.urlBar.text.toString())
                true
            } else false
        }
        binding.urlBar.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            urlBarFocused = hasFocus
            if (hasFocus) {
                binding.urlBar.setText(activeTab?.currentUrl ?: "")
                binding.urlBar.selectAll()
            } else {
                hideSuggestions()
                refreshUrlBar()
            }
        }
        binding.urlBar.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (urlBarFocused) scheduleSuggestions(s?.toString() ?: "")
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        binding.btnReload.setOnClickListener {
            activeTab?.webView?.stopLoading()
        }
        binding.engineBadge.setOnClickListener { showEnginePicker() }
        binding.engineBadge.setOnLongClickListener { showSiteInfo(); true }
        binding.btnHome.setOnClickListener { showHome() }
        binding.btnTabs.setOnClickListener { showTabsSheet() }
        binding.btnMenu.setOnClickListener { showMainMenu(it) }

        // Swipe on the address bar: left/right switches tabs, up opens the
        // panel sheet, down closes it.
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (kotlin.math.abs(dx) > kotlin.math.abs(dy) && kotlin.math.abs(dx) > 90) {
                    switchByOffset(if (dx < 0) 1 else -1)
                    return true
                }
                if (dy < -60 && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                    setPanelExpanded(true)
                    return true
                }
                if (dy > 60 && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                    setPanelExpanded(false)
                    return true
                }
                return false
            }
        })
        val touchListener = View.OnTouchListener { _, ev -> detector.onTouchEvent(ev); false }
        binding.topBar.setOnTouchListener(touchListener)

        // Find bar
        binding.btnFindClose.setOnClickListener { hideFindBar() }
        binding.btnFindNext.setOnClickListener { activeTab?.webView?.findNext(true) }
        binding.btnFindPrev.setOnClickListener { activeTab?.webView?.findNext(false) }
        binding.findInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                val wv = activeTab?.webView ?: return
                if (q.isEmpty()) {
                    wv.clearMatches()
                    binding.findCount.text = ""
                } else {
                    wv.findAllAsync(q)
                }
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }

    // ------------------------------------------------------------------ control panel

    private fun setupPanel() {
        var downY = 0f
        binding.panelHandle.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = ev.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dy = ev.y - downY
                    when {
                        dy < -40 -> setPanelExpanded(true)
                        dy > 40 -> setPanelExpanded(false)
                        else -> setPanelExpanded(!panelExpanded)
                    }
                    true
                }
                else -> true
            }
        }
        binding.btnPanelFavorites.setOnClickListener { openLibrary("favorites") }
        binding.btnPanelHistory.setOnClickListener { openLibrary("history") }
        binding.btnPanelDownloads.setOnClickListener { openLibrary("downloads") }
        binding.btnPanelPlaylist.setOnClickListener { openLibrary("playlist") }
        binding.btnSetDefault.setOnClickListener { DefaultBrowser.request(this) }
        binding.rowPrivacyGuard.setOnClickListener {
            setPanelExpanded(false)
            startActivity(Intent(this, PrivacyGuardActivity::class.java))
        }
        binding.rowPanelSettings.setOnClickListener {
            setPanelExpanded(false)
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnPanelForward.setOnClickListener {
            activeTab?.webView?.let { if (it.canGoForward()) it.goForward() }
        }
        binding.btnPanelAddBookmark.setOnClickListener { showAddBookmarkDialog() }
        binding.btnPanelPower.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Close Mexo Browser?")
                .setMessage("The app will close. Your tabs are saved for next time (private tabs are not).")
                .setPositiveButton("Close") { _, _ -> finishAffinity() }
                .setNegativeButton("Cancel", null)
                .show()
        }
        binding.btnPanelExtensions.setOnClickListener {
            setPanelExpanded(false)
            startActivity(Intent(this, ExtensionsActivity::class.java))
        }
        binding.btnPanelRefresh.setOnClickListener {
            val tab = activeTab ?: return@setOnClickListener
            if (!tab.showingHome) tab.webView.reload()
        }
        binding.btnHomeCustomize.setOnClickListener {
            startActivity(
                Intent(this, SettingsSubActivity::class.java)
                    .putExtra(SettingsSubActivity.EXTRA_MODE, SettingsSubActivity.MODE_START_PAGE)
            )
        }
    }

    private fun setPanelExpanded(expanded: Boolean) {
        panelExpanded = expanded
        if (expanded) {
            binding.controlPanel.visibility = View.VISIBLE
            binding.controlPanel.translationY = 120f
            binding.controlPanel.alpha = 0f
            binding.controlPanel.animate().translationY(0f).alpha(1f).setDuration(220).start()
            updateNavButtons()
        } else {
            binding.controlPanel.visibility = View.GONE
        }
    }

    private fun openLibrary(tab: String) {
        setPanelExpanded(false)
        startActivity(
            Intent(this, LibraryActivity::class.java)
                .putExtra(LibraryActivity.EXTRA_TAB, tab)
        )
    }

    private fun setupBackPress() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    panelExpanded -> setPanelExpanded(false)
                    fullscreenView != null || fullscreenMode -> exitFullscreen()
                    binding.findBar.visibility == View.VISIBLE -> hideFindBar()
                    binding.suggestionsList.visibility == View.VISIBLE -> hideSuggestions()
                    else -> {
                        val tab = activeTab
                        if (tab != null && !tab.showingHome && tab.webView.canGoBack()) {
                            tab.webView.goBack()
                        } else if (tab != null && !tab.showingHome) {
                            showHome()
                        } else {
                            finish()
                        }
                    }
                }
            }
        })
    }

    // ------------------------------------------------------------------ tabs

    private fun createTab(isPrivate: Boolean, attach: Boolean = true): BrowserTab {
        val tab = BrowserTab(nextTabId++, isPrivate, this)
        tab.createWebView(this, prefs)
        tab.webView.setOnLongClickListener { handleWebViewLongClick(tab) }
        tab.webView.setFindListener { _, numberOfMatches, isDoneCounting ->
            if (isDoneCounting && binding.findBar.visibility == View.VISIBLE) {
                binding.findCount.text = if (numberOfMatches == 0) "0/0" else "$numberOfMatches found"
            }
        }
        if (isPrivate) {
            // Ask WebView not to keep form/autofill data for private tabs.
            tab.webView.settings.saveFormData = false
        }
        tabs.add(tab)
        if (attach) switchTab(tab)
        updateTabCount()
        return tab
    }

    private fun switchTab(tab: BrowserTab) {
        if (tab.isPrivate && lockIncognito && !incognitoUnlocked) {
            promptIncognitoUnlock { doSwitchTab(tab) }
            return
        }
        doSwitchTab(tab)
    }

    private fun promptIncognitoUnlock(onUnlocked: () -> Unit) {
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                incognitoUnlocked = true
                onUnlocked()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Private tabs are locked")
            .setSubtitle("Unlock to view private tabs")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        try {
            prompt.authenticate(info)
        } catch (_: Exception) {
            // No biometric hardware / no lock set up: don't trap the user.
            incognitoUnlocked = true
            onUnlocked()
        }
    }

    private fun doSwitchTab(tab: BrowserTab) {
        captureThumbnail(activeTab)
        activeTab = tab
        binding.webContainer.removeAllViews()
        binding.webContainer.addView(
            tab.webView,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        binding.homeView.visibility = if (tab.showingHome) View.VISIBLE else View.GONE
        if (tab.pendingUrl != null) {
            val url = tab.pendingUrl!!
            tab.pendingUrl = null
            loadInActiveTab(url)
        }
        refreshChrome()
    }

    private fun switchByOffset(offset: Int) {
        val idx = tabs.indexOf(activeTab)
        if (idx < 0) return
        val next = idx + offset
        if (next in tabs.indices) switchTab(tabs[next])
    }

    private fun closeTab(tab: BrowserTab) {
        if (tab.pinned) {
            Toast.makeText(this, "Tab is pinned. Unpin it first (long-press the tab card).", Toast.LENGTH_SHORT).show()
            return
        }
        // Remember enough to offer "Undo" like desktop Chromium does.
        val closedUrl = tab.pendingUrl ?: tab.currentUrl
        val closedPrivate = tab.isPrivate
        val closedGroup = tab.groupTag
        val wasActive = tab == activeTab
        val idx = tabs.indexOf(tab)
        tabs.remove(tab)
        tab.destroy()
        if (tabs.isEmpty()) {
            createTab(isPrivate = false)
        } else if (wasActive) {
            switchTab(tabs[minOf(idx, tabs.size - 1)])
        }
        updateTabCount()
        if (closedUrl.startsWith("http")) {
            Snackbar.make(binding.root, "Tab closed", Snackbar.LENGTH_LONG)
                .setAction("Undo") {
                    val reopened = createTab(isPrivate = closedPrivate, attach = false)
                    reopened.groupTag = closedGroup
                    switchTab(reopened)
                    loadInActiveTab(closedUrl)
                }
                .show()
        }
    }

    private fun closeAllTabs() {
        val pinnedTabs = tabs.filter { it.pinned }
        tabs.filter { !it.pinned }.forEach { it.destroy() }
        tabs.clear()
        tabs.addAll(pinnedTabs)
        activeTab = null
        if (tabs.isEmpty()) {
            createTab(isPrivate = false)
        } else {
            switchTab(tabs.first())
        }
        updateTabCount()
    }

    private fun duplicateTab(source: BrowserTab) {
        val copy = createTab(isPrivate = source.isPrivate, attach = false)
        copy.groupTag = source.groupTag
        copy.applyDesktopMode(source.desktopMode)
        val url = when {
            source.pendingUrl != null -> source.pendingUrl
            source.currentUrl.startsWith("http") || source.currentUrl.startsWith("file:") -> source.currentUrl
            else -> null
        }
        switchTab(copy)
        if (url != null) loadInActiveTab(url) else showHome()
    }

    private fun closeDuplicateTabs() {
        val seen = HashSet<String>()
        var closed = 0
        tabs.toList().forEach { tab ->
            val key = if (tab.showingHome) "" else tab.currentUrl
            if (key.isBlank() || tab.pinned) {
                if (key.isNotBlank()) seen.add(key)
                return@forEach
            }
            if (!seen.add(key)) {
                val wasActive = tab == activeTab
                val idx = tabs.indexOf(tab)
                tabs.remove(tab)
                tab.destroy()
                closed++
                if (wasActive && tabs.isNotEmpty()) {
                    switchTab(tabs[minOf(idx, tabs.size - 1)])
                }
            }
        }
        if (tabs.isEmpty()) createTab(isPrivate = false)
        updateTabCount()
        Toast.makeText(
            this,
            if (closed > 0) "Closed $closed duplicate tab(s)" else "No duplicate tabs",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun captureThumbnail(tab: BrowserTab?) {
        val wv = tab?.webView ?: return
        if (tab.showingHome || wv.width <= 0 || wv.height <= 0) return
        try {
            val scale = 360f / wv.width
            val bmp = Bitmap.createBitmap(
                360, (wv.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            wv.draw(canvas)
            tab.thumbnail = bmp
        } catch (_: Exception) {
        }
    }

    private fun updateTabCount() {
        binding.tabCountBadge.text = tabs.size.toString()
    }

    private fun showTabsSheet() {
        captureThumbnail(activeTab)
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.sheet_tabs, null)
        val list = view.findViewById<RecyclerView>(R.id.tabsList)
        var searchQuery = ""
        var groupFilter = -1 // -1 = all groups, 0..4 = group tag
        var privateOnly = false
        var columns = 2

        fun filteredTabs(): List<BrowserTab> {
            var result = tabs.toList()
            if (privateOnly) result = result.filter { it.isPrivate }
            if (groupFilter > 0) result = result.filter { it.groupTag == groupFilter }
            if (searchQuery.isNotBlank()) {
                val q = searchQuery.lowercase()
                result = result.filter {
                    it.title.lowercase().contains(q) || it.currentUrl.lowercase().contains(q)
                }
            }
            return result
        }

        val countText = view.findViewById<android.widget.TextView>(R.id.tabCountText)
        fun refresh() {
            (list.adapter as? TabCardAdapter)?.submit(filteredTabs(), activeTab?.id ?: -1)
            countText.text = tabs.size.toString()
        }

        val adapter = TabCardAdapter(filteredTabs(), activeTab?.id ?: -1,
            onSelect = { tab -> dialog.dismiss(); switchTab(tab) },
            onClose = { tab -> closeTab(tab); refresh() },
            onLongClick = { tab -> showTabActions(tab) { refresh() } })
        list.layoutManager = GridLayoutManager(this, columns)
        list.adapter = adapter
        countText.text = tabs.size.toString()

        val search = view.findViewById<EditText>(R.id.tabsSearch)
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim() ?: ""
                refresh()
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        view.findViewById<View>(R.id.btnTabsSearch).setOnClickListener {
            search.visibility =
                if (search.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (search.visibility == View.VISIBLE) search.requestFocus()
        }

        // Segmented filter: all / private / groups
        val segAll = view.findViewById<android.widget.ImageButton>(R.id.segAllTabs)
        val segPrivate = view.findViewById<android.widget.ImageButton>(R.id.segPrivateTabs)
        val segGroups = view.findViewById<android.widget.ImageButton>(R.id.segGroupTabs)
        val chipsRow = view.findViewById<View>(R.id.groupChipsRow)
        fun selectSegment(which: Int) {
            val segs = listOf(segAll, segPrivate, segGroups)
            segs.forEachIndexed { i, btn ->
                if (i == which) {
                    btn.setBackgroundResource(R.drawable.bg_circle_accent)
                    btn.imageTintList =
                        android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
                } else {
                    btn.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    btn.imageTintList = null
                }
            }
            privateOnly = which == 1
            chipsRow.visibility = if (which == 2) View.VISIBLE else View.GONE
            if (which != 2) groupFilter = -1
            refresh()
        }
        segAll.setOnClickListener { selectSegment(0) }
        segPrivate.setOnClickListener { selectSegment(1) }
        segGroups.setOnClickListener { selectSegment(2) }

        fun chip(id: Int, group: Int) {
            view.findViewById<View>(id).setOnClickListener {
                groupFilter = group
                refresh()
            }
        }
        chip(R.id.chipGroupAll, -1)
        chip(R.id.chipGroup1, 1)
        chip(R.id.chipGroup2, 2)
        chip(R.id.chipGroup3, 3)
        chip(R.id.chipGroup4, 4)

        view.findViewById<View>(R.id.btnTabsOverflow).setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menu.add("Close duplicate tabs")
            popup.menu.add("Close all tabs")
            popup.setOnMenuItemClickListener { item ->
                when (item.title) {
                    "Close duplicate tabs" -> closeDuplicateTabs()
                    "Close all tabs" -> closeAllTabs()
                }
                refresh()
                true
            }
            popup.show()
        }
        view.findViewById<View>(R.id.btnTabGrid).setOnClickListener {
            columns = if (columns == 2) 3 else 2
            list.layoutManager = GridLayoutManager(this, columns)
        }
        view.findViewById<View>(R.id.btnCloseDupes).setOnClickListener {
            closeDuplicateTabs()
            refresh()
        }
        view.findViewById<View>(R.id.btnNewTab).setOnClickListener {
            dialog.dismiss(); createTab(isPrivate = false)
        }
        view.findViewById<View>(R.id.btnNewPrivateTab).setOnClickListener {
            dialog.dismiss(); createTab(isPrivate = true)
        }
        view.findViewById<View>(R.id.btnCloseAllTabs).setOnClickListener {
            closeAllTabs()
            refresh()
        }
        dialog.setContentView(view)
        dialog.setOnShowListener {
            val behavior = dialog.behavior
            behavior.state =
                com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
            behavior.peekHeight = resources.displayMetrics.heightPixels
        }
        dialog.show()
    }

    private fun showTabActions(tab: BrowserTab, onChanged: () -> Unit) {
        val groupNames = arrayOf("No group", "Pink group", "Blue group", "Green group", "Orange group")
        val items = arrayOf(
            if (tab.pinned) "Unpin tab" else "Pin tab",
            "Duplicate tab",
            "Set group: ${groupNames[tab.groupTag]}",
            "Close other tabs",
            "Close tab"
        )
        AlertDialog.Builder(this)
            .setTitle(tab.title.ifBlank { "Tab" })
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        tab.pinned = !tab.pinned
                        onChanged()
                    }
                    1 -> {
                        duplicateTab(tab)
                        onChanged()
                    }
                    2 -> {
                        AlertDialog.Builder(this)
                            .setTitle("Tab group")
                            .setItems(groupNames) { _, g ->
                                tab.groupTag = g
                                onChanged()
                            }
                            .show()
                    }
                    3 -> {
                        tabs.toList().forEach { other ->
                            if (other != tab && !other.pinned) {
                                tabs.remove(other)
                                other.destroy()
                            }
                        }
                        if (!tabs.contains(tab)) tabs.add(tab)
                        switchTab(tab)
                        updateTabCount()
                        onChanged()
                    }
                    4 -> {
                        closeTab(tab)
                        onChanged()
                    }
                }
            }
            .show()
    }

    fun openInNewTab(url: String) {
        val tab = createTab(isPrivate = false)
        loadInActiveTab(url)
        // ensure the new tab is the one loading
        if (activeTab != tab) switchTab(tab)
    }

    // ------------------------------------------------------------------ navigation

    /** Turns typed text into either a URL or a search, then loads it. */
    private fun submitAddress(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        hideKeyboard()
        hideSuggestions()
        binding.urlBar.clearFocus()
        val url = resolveInput(text) ?: return
        loadInActiveTab(url)
    }

    private fun resolveInput(text: String): String? {
        if (text.startsWith("http://") || text.startsWith("https://")) return text
        val looksLikeHost = !text.contains(' ') &&
            (text.contains('.') || text.equals("localhost", ignoreCase = true))
        if (looksLikeHost) return "https://$text"
        return searchEngine.searchUrl(text, customSearchUrl)
    }

    private fun normalizeUrl(text: String): String? {
        if (text.isBlank()) return null
        return resolveInput(text)
    }

    private fun loadInActiveTab(url: String) {
        var tab = activeTab
        if (tab == null) tab = createTab(isPrivate = false)
        if (url == BrowserTab.HOME_URL) {
            showHome()
            return
        }
        tab.showingHome = false
        binding.homeView.visibility = View.GONE
        tab.load(url, prefs)
        refreshUrlBar()
    }

    private fun showHome() {
        val tab = activeTab ?: return
        if (homepageUrl.isNotBlank()) {
            loadInActiveTab(homepageUrl)
            return
        }
        tab.showingHome = true
        binding.homeView.visibility = View.VISIBLE
        binding.urlBar.setText("")
        binding.urlBar.hint = "Search or type URL"
        loading = false
        updateReloadIcon()
        updateNavButtons()
    }

    private fun refreshChrome() {
        refreshUrlBar()
        updateNavButtons()
        updateTabCount()
        val tab = activeTab
        binding.privateIndicator.visibility =
            if (tab?.isPrivate == true) View.VISIBLE else View.GONE
    }

    private fun refreshUrlBar() {
        val tab = activeTab ?: return
        if (urlBarFocused) return
        updateEngineBadge()
        if (tab.showingHome) {
            binding.urlBar.setText("")
            binding.urlBar.hint = "Search or type URL"
            return
        }
        val url = tab.currentUrl
        binding.urlBar.setText(url.removePrefix("https://").removePrefix("http://"))
    }

    private fun updateNavButtons() {
        val wv = activeTab?.webView
        binding.btnPanelForward.alpha = if (wv?.canGoForward() == true) 1f else 0.4f
    }

    private fun updateReloadIcon() {
        binding.btnReload.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun updateEngineBadge() {
        binding.engineBadge.text =
            searchEngine.label.firstOrNull()?.uppercase() ?: "?"
    }

    /** Search-engine picker card (tap the engine badge in the address bar). */
    private fun showEnginePicker() {
        val dialog = BottomSheetDialog(this)
        val column = SettingsUi.column(this)
        column.addView(SettingsUi.topBar(this, "Search Engine") { dialog.dismiss() })
        val card = SettingsUi.card(this)
        SearchEngine.entries.forEachIndexed { index, engine ->
            if (index > 0) card.addView(SettingsUi.divider(this))
            card.addView(
                SettingsUi.radioRow(
                    this, engine.label,
                    subtitle = engine.domain.ifBlank { "Your own search URL" },
                    selected = engine == searchEngine
                ) {
                    dialog.dismiss()
                    if (engine == SearchEngine.CUSTOM) {
                        showCustomEngineDialog()
                    } else {
                        searchEngine = engine
                        lifecycleScope.launch {
                            settings.set(SettingsStore.Keys.SEARCH_ENGINE, engine.id)
                        }
                        updateEngineBadge()
                    }
                }
            )
        }
        column.addView(card)
        dialog.setContentView(SettingsUi.scrollRoot(this, column))
        dialog.show()
    }

    private fun showCustomEngineDialog() {
        val input = EditText(this).apply {
            hint = "https://example.com/search?q=%s"
            setText(customSearchUrl)
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Custom search engine")
            .setMessage("Use %s where the search text goes.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val url = input.text.toString().trim()
                if (url.contains("%s")) {
                    customSearchUrl = url
                    searchEngine = SearchEngine.CUSTOM
                    lifecycleScope.launch {
                        settings.set(SettingsStore.Keys.CUSTOM_SEARCH_URL, url)
                        settings.set(SettingsStore.Keys.SEARCH_ENGINE, SearchEngine.CUSTOM.id)
                    }
                    updateEngineBadge()
                } else {
                    Toast.makeText(this, "URL must contain %s", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.urlBar.windowToken, 0)
    }

    // ------------------------------------------------------------------ BrowserEvents

    override fun onProgress(tab: BrowserTab, progress: Int) {
        if (tab != activeTab) return
        binding.progressBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
        binding.progressBar.progress = progress
        loading = progress < 100
        updateReloadIcon()
    }

    override fun onFavicon(tab: BrowserTab, icon: Bitmap?) {
        // Stored on the tab; shown on tab cards in the tabs sheet.
        if (icon != null) tab.favicon = icon
    }

    override fun onTitleChanged(tab: BrowserTab, title: String?) {
        // Tab cards read the title live from the WebView; nothing else needed.
    }

    override fun onPageStarted(tab: BrowserTab, url: String) {
        if (url.startsWith("http")) tab.errorPageActive = false
        if (tab != activeTab) return
        loading = true
        updateReloadIcon()
        refreshUrlBar()
    }

    override fun onPageFinished(tab: BrowserTab, url: String, title: String?) {
        if (tab == activeTab) {
            loading = false
            updateReloadIcon()
            binding.progressBar.visibility = View.GONE
            refreshUrlBar()
            updateNavButtons()
        }
        if (!tab.isPrivate && !tab.errorPageActive && url.startsWith("http") && url != lastRecordedUrl) {
            lastRecordedUrl = url
            viewModel.addHistory(title ?: "", url)
        }
        if (nightModeEnabled && url.startsWith("http")) {
            applyNightMode(tab)
        }
    }

    /** Night Mode module (Extensions): invert page colours, keep media normal. */
    private fun applyNightMode(tab: BrowserTab) {
        val js = """
            (function(){
              if (document.getElementById('mexo-night')) return;
              var s = document.createElement('style');
              s.id = 'mexo-night';
              s.textContent = 'html{filter:invert(1) hue-rotate(180deg)!important;background:#111!important}' +
                'img,video,canvas,picture,svg image{filter:invert(1) hue-rotate(180deg)!important}';
              if (document.head) document.head.appendChild(s);
            })()
        """.trimIndent()
        try {
            tab.webView.evaluateJavascript(js, null)
        } catch (_: Exception) {
        }
    }

    override fun onPageError(tab: BrowserTab, url: String, description: String) {
        if (tab.errorPageActive) return
        tab.errorPageActive = true
        tab.lastErrorUrl = url
        tab.showingHome = false
        val safeUrl = url.replace("\"", "%22")
        val httpFallback = tab.upgradedFromUrl?.takeIf { it != url }
        val fallbackHtml = if (httpFallback != null) {
            "<br><a href=\"" + httpFallback.replace("\"", "%22") +
                "\" style=\"background:#444\">Open original HTTP site</a>"
        } else ""
        val upgradeNote = if (httpFallback != null) {
            "<p>Mexo Browser tried the secure (HTTPS) version first.</p>"
        } else ""

        val html = """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>body{font-family:sans-serif;background:#121212;color:#eee;text-align:center;padding:48px 24px}
            h1{font-size:52px;margin:0}h2{font-weight:600}p{color:#aaa;word-break:break-all}
            a{display:inline-block;margin-top:20px;background:#E84393;color:#fff;padding:12px 28px;
            border-radius:24px;text-decoration:none;font-weight:600}</style></head>
            <body><h1>⚠</h1><h2>Page couldn't load</h2><p>$description</p><p>$url</p>
            $upgradeNote
            <a href="$safeUrl">Retry</a>$fallbackHtml</body></html>
        """.trimIndent()
        tab.webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        if (tab == activeTab) {
            binding.homeView.visibility = View.GONE
            loading = false
            updateReloadIcon()
            binding.progressBar.visibility = View.GONE
        }
    }

    override fun onDownloadRequested(
        url: String,
        suggestedFilename: String?,
        mimeType: String?,
        contentLength: Long
    ) {
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT <= 28
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 42)
        }
        downloadUrl(url, suggestedFilename, mimeType)
    }

    /**
     * One download path for every trigger (page download, long-press link or
     * image). Handles the cases DownloadManager cannot: blob: URLs (bytes
     * live inside the page) and data: URLs, plus the optional external
     * download-manager hand-off.
     */
    private fun downloadUrl(
        url: String, suggestedFilename: String?, mimeType: String?,
        confirmed: Boolean = false
    ) {
        if (askBeforeDownload && !confirmed) {
            AlertDialog.Builder(this)
                .setTitle("Download file?")
                .setMessage(suggestedFilename ?: url)
                .setPositiveButton("Download") { _, _ ->
                    downloadUrl(url, suggestedFilename, mimeType, true)
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        when {
            url.startsWith("blob:") -> downloadBlob(url, suggestedFilename, mimeType)
            url.startsWith("data:") ->
                DownloadHelper.saveDataUrl(this, url, suggestedFilename)
            externalDownload -> {
                try {
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                            "Download with"
                        )
                    )
                } catch (_: Exception) {
                    Toast.makeText(this, "No download app found", Toast.LENGTH_SHORT).show()
                }
            }
            else -> DownloadHelper.enqueue(
                this, url, suggestedFilename, mimeType,
                activeTab?.webView?.settings?.userAgentString, downloadNotify
            )
        }
    }

    /**
     * Reads a blob: URL inside the page and saves the bytes. Uses a one-shot
     * script evaluation (no permanent JavaScript bridge is exposed to pages).
     */
    private fun downloadBlob(url: String, suggestedFilename: String?, mimeType: String?) {
        val wv = activeTab?.webView
        if (wv == null) {
            Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Preparing download…", Toast.LENGTH_SHORT).show()
        val safeUrl = url.replace("\\", "\\\\").replace("'", "\\'")
        val script = """
            (function() {
              return fetch('$safeUrl')
                .then(function(r) { return r.blob(); })
                .then(function(b) {
                  return new Promise(function(resolve) {
                    var reader = new FileReader();
                    reader.onloadend = function() {
                      resolve(JSON.stringify({type: b.type, data: reader.result}));
                    };
                    reader.onerror = function() { resolve(''); };
                    reader.readAsDataURL(b);
                  });
                })
                .catch(function() { return ''; });
            })()
        """.trimIndent()
        wv.evaluateJavascript(script) { result ->
            try {
                if (result.isNullOrBlank() || result == "null" || result == "\"\"") {
                    Toast.makeText(this, "Download failed", Toast.LENGTH_LONG).show()
                    return@evaluateJavascript
                }
                val decoded = JSONArray("[$result]").getString(0)
                if (decoded.isBlank()) {
                    Toast.makeText(this, "Download failed", Toast.LENGTH_LONG).show()
                    return@evaluateJavascript
                }
                val obj = JSONObject(decoded)
                val dataUrl = obj.optString("data")
                val type = obj.optString("type").ifBlank { mimeType ?: "application/octet-stream" }
                val base64 = dataUrl.substringAfter("base64,", "")
                if (base64.isBlank()) {
                    Toast.makeText(this, "Download failed", Toast.LENGTH_LONG).show()
                    return@evaluateJavascript
                }
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                if (bytes.size > DownloadHelper.MAX_INLINE_BYTES) {
                    Toast.makeText(
                        this, "File is too large to download this way", Toast.LENGTH_LONG
                    ).show()
                    return@evaluateJavascript
                }
                val name = suggestedFilename?.takeIf { it.isNotBlank() }
                    ?: ("download_${System.currentTimeMillis()}." +
                        type.substringAfter('/', "bin").substringBefore(';'))
                DownloadHelper.saveBytes(this, name, type, bytes)
            } catch (_: Exception) {
                Toast.makeText(this, "Download failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onFileChooser(
        filePathCallback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams
    ): Boolean {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = filePathCallback
        return try {
            fileChooserLauncher.launch(params.createIntent())
            true
        } catch (_: Exception) {
            fileChooserCallback = null
            false
        }
    }

    private fun rememberPermission(origin: String, kind: String, allowed: Boolean) {
        sitePermissions["$origin|$kind"] = allowed
        val obj = JSONObject()
        sitePermissions.forEach { (k, v) -> obj.put(k, v) }
        lifecycleScope.launch {
            settings.set(SettingsStore.Keys.SITE_PERMISSIONS_JSON, obj.toString())
        }
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val origin = request.origin?.toString() ?: ""
        val kinds = request.resources.map {
            when (it) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "microphone"
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> "media"
                else -> it
            }
        }
        // Apply a remembered decision without asking again.
        val remembered = kinds.map { sitePermissions["$origin|$it"] }
        if (remembered.all { it != null }) {
            if (remembered.all { it == true }) request.grant(request.resources) else request.deny()
            return
        }
        val resources = kinds.joinToString(", ") { it.replaceFirstChar { c -> c.uppercase() } }
        AlertDialog.Builder(this)
            .setTitle("Site permission")
            .setMessage("$origin wants to use: $resources\n\nMexo Browser will remember your choice for this site.")
            .setPositiveButton("Allow") { _, _ ->
                kinds.forEach { rememberPermission(origin, it, true) }
                request.grant(request.resources)
            }
            .setNegativeButton("Deny") { _, _ ->
                kinds.forEach { rememberPermission(origin, it, false) }
                request.deny()
            }
            .setOnCancelListener { request.deny() }
            .show()
    }

    override fun onGeolocationPrompt(origin: String, callback: GeolocationPermissions.Callback) {
        val remembered = sitePermissions["$origin|location"]
        if (remembered != null) {
            callback.invoke(origin, remembered, false)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Location permission")
            .setMessage("$origin wants to know your location\n\nMexo Browser will remember your choice for this site.")
            .setPositiveButton("Allow") { _, _ ->
                rememberPermission(origin, "location", true)
                callback.invoke(origin, true, false)
            }
            .setNegativeButton("Deny") { _, _ ->
                rememberPermission(origin, "location", false)
                callback.invoke(origin, false, false)
            }
            .setOnCancelListener { callback.invoke(origin, false, false) }
            .show()
    }

    override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullscreenView != null) {
            callback.onCustomViewHidden()
            return
        }
        fullscreenView = view
        fullscreenCallback = callback
        binding.fullscreenContainer.addView(
            view,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        binding.fullscreenContainer.visibility = View.VISIBLE
        setSystemBarsHidden(true)
        requestedOrientation = when (fsOrientation) {
            "landscape" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "portrait" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    override fun onHideCustomView() {
        exitFullscreen()
    }

    override fun onCreateNewWindow(isDialog: Boolean): BrowserTab? {
        if (isDialog) return null
        val current = activeTab
        val tab = createTab(isPrivate = current?.isPrivate == true)
        return tab
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun exitFullscreen() {
        if (fullscreenView != null) {
            binding.fullscreenContainer.removeView(fullscreenView)
            binding.fullscreenContainer.visibility = View.GONE
            fullscreenView = null
            try {
                fullscreenCallback?.onCustomViewHidden()
            } catch (_: Exception) {
            }
            fullscreenCallback = null
        }
        if (fullscreenMode) {
            fullscreenMode = false
            binding.topBar.visibility = View.VISIBLE
            binding.controlPanel.visibility = View.VISIBLE
        }
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setSystemBarsHidden(false)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Picture-in-picture (Video Options): keep a full-screen video playing
        // in a floating window when the user leaves the app mid-video.
        if (pipEnabled && fullscreenView != null && android.os.Build.VERSION.SDK_INT >= 26) {
            try {
                enterPictureInPictureMode(
                    android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(android.util.Rational(16, 9))
                        .build()
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun enterFullscreenMode() {
        fullscreenMode = true
        binding.topBar.visibility = View.GONE
        binding.controlPanel.visibility = View.GONE
        setSystemBarsHidden(true)
        Toast.makeText(this, "Full-screen on. Press Back to exit.", Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ menu

    private fun showMainMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.main_menu, popup.menu)
        val tab = activeTab
        val url = tab?.currentUrl ?: ""
        popup.menu.findItem(R.id.menu_desktop).isChecked = tab?.desktopMode == true
        popup.menu.findItem(R.id.menu_pin).isChecked = tab?.pinned == true
        val host = try {
            Uri.parse(url).host
        } catch (_: Exception) {
            null
        }
        popup.menu.findItem(R.id.menu_adblock_site).isChecked =
            !(AdBlocker.enabled && !AdBlocker.isWhitelisted(host))
        popup.setOnMenuItemClickListener { item -> onMenuItem(item) }
        popup.show()
    }

    private fun onMenuItem(item: MenuItem): Boolean {
        val tab = activeTab
        val url = tab?.currentUrl ?: ""
        when (item.itemId) {
            R.id.menu_new_tab -> createTab(isPrivate = false)
            R.id.menu_new_private -> createTab(isPrivate = true)
            R.id.menu_duplicate -> if (tab != null) duplicateTab(tab)
            R.id.menu_pin -> {
                if (tab != null) {
                    tab.pinned = !tab.pinned
                    Toast.makeText(
                        this, if (tab.pinned) "Tab pinned" else "Tab unpinned", Toast.LENGTH_SHORT
                    ).show()
                }
            }
            R.id.menu_close_dupes -> closeDuplicateTabs()
            R.id.menu_bookmarks -> openLibrary("favorites")
            R.id.menu_history -> openLibrary("history")
            R.id.menu_downloads -> openLibrary("downloads")
            R.id.menu_site_info -> showSiteInfo()
            R.id.menu_add_bookmark -> showAddBookmarkDialog()
            R.id.menu_playlist_add -> addToPlaylist()
            R.id.menu_save_offline -> savePageOffline()
            R.id.menu_find -> showFindBar()
            R.id.menu_reader -> showReaderMode()
            R.id.menu_print -> printPage()
            R.id.menu_translate -> {
                if (url.startsWith("http")) {
                    openInNewTab(
                        "https://translate.google.com/translate?sl=auto&tl=en&u=" + Uri.encode(url)
                    )
                }
            }
            R.id.menu_share -> {
                if (url.startsWith("http")) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, url)
                        putExtra(Intent.EXTRA_SUBJECT, tab?.title ?: "")
                    }
                    startActivity(Intent.createChooser(send, "Share page"))
                }
            }
            R.id.menu_copy_url -> {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("URL", url))
                Toast.makeText(this, "URL copied", Toast.LENGTH_SHORT).show()
            }
            R.id.menu_qr -> showQrDialog(url)
            R.id.menu_desktop -> {
                if (tab != null) {
                    tab.applyDesktopMode(!tab.desktopMode)
                    tab.webView.reload()
                }
            }
            R.id.menu_fullscreen -> enterFullscreenMode()
            R.id.menu_adblock_site -> toggleAdBlockForSite()
            R.id.menu_blocked_stats -> startActivity(Intent(this, PrivacyGuardActivity::class.java))
            R.id.menu_privacy_guard -> startActivity(Intent(this, PrivacyGuardActivity::class.java))
            R.id.menu_clear_data -> showClearDataDialog()
            R.id.menu_settings -> startActivity(Intent(this, SettingsActivity::class.java))
            R.id.menu_close_all -> closeAllTabs()
            else -> return false
        }
        return true
    }

    /** Prints the current page (or saves it as PDF) via Android's print service. */
    private fun printPage() {
        val tab = activeTab
        if (tab == null || tab.showingHome) {
            Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
            val jobName = tab.title.ifBlank { "Mexo Browser page" }
            val adapter = tab.webView.createPrintDocumentAdapter(jobName)
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
        } catch (_: Exception) {
            Toast.makeText(this, "Printing is not available", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleAdBlockForSite() {
        val tab = activeTab ?: return
        val host = try {
            Uri.parse(tab.currentUrl).host
        } catch (_: Exception) {
            null
        } ?: return
        lifecycleScope.launch {
            val current = settings.prefs.first()[SettingsStore.Keys.WHITELIST] ?: emptySet()
            val updated = if (AdBlocker.isWhitelisted(host)) current - host else current + host
            settings.setWhitelist(updated)
            Toast.makeText(
                this@MainActivity,
                if (AdBlocker.isWhitelisted(host)) "Ads will be blocked on $host after reload"
                else "Ad blocking paused for $host",
                Toast.LENGTH_SHORT
            ).show()
            tab.webView.reload()
        }
    }

    private fun addToPlaylist() {
        val tab = activeTab ?: return
        val url = tab.currentUrl
        if (!url.startsWith("http")) {
            Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val existing = viewModel.findBookmark(url)
            if (existing == null) {
                viewModel.addBookmark(tab.title.ifBlank { url }, url, PlaylistActivity.PLAYLIST_FOLDER)
                Toast.makeText(this@MainActivity, "Saved to Playlist", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "Already in your bookmarks", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun savePageOffline() {
        val tab = activeTab ?: return
        val url = tab.currentUrl
        if (tab.showingHome || !url.startsWith("http")) {
            Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show()
            return
        }
        if (!offlineEnabled) {
            Toast.makeText(this, "Offline Pages module is off — enable it in Extensions", Toast.LENGTH_LONG).show()
            return
        }
        val dir = java.io.File(filesDir, "offline")
        if (!dir.exists()) dir.mkdirs()
        val file = java.io.File(dir, "page_${System.currentTimeMillis()}.mht")
        val title = tab.title.ifBlank { url }
        try {
            tab.webView.saveWebArchive(file.absolutePath, false) { savedPath ->
                if (savedPath == null) {
                    Toast.makeText(this, "Could not save this page offline", Toast.LENGTH_SHORT).show()
                    return@saveWebArchive
                }
                lifecycleScope.launch {
                    try {
                        val existing = SettingsStore.str(
                            settings.prefs.first(), SettingsStore.Keys.OFFLINE_PAGES_JSON, ""
                        )
                        val arr = if (existing.isBlank()) JSONArray() else try {
                            JSONArray(existing)
                        } catch (_: Exception) {
                            JSONArray()
                        }
                        arr.put(
                            JSONObject()
                                .put("title", title)
                                .put("url", url)
                                .put("path", savedPath)
                                .put("savedAt", System.currentTimeMillis())
                        )
                        settings.set(SettingsStore.Keys.OFFLINE_PAGES_JSON, arr.toString())
                        Toast.makeText(
                            this@MainActivity, "Saved offline — find it in Playlist", Toast.LENGTH_SHORT
                        ).show()
                    } catch (_: Exception) {
                        Toast.makeText(this@MainActivity, "Saved, but listing it failed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Could not save this page offline", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showClearDataDialog() {
        val choices = arrayOf("Browsing history", "Cookies", "Cache", "All website data")
        val checked = booleanArrayOf(true, true, true, false)
        AlertDialog.Builder(this)
            .setTitle("Clear browsing data")
            .setMultiChoiceItems(choices, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Clear") { _, _ ->
                if (checked[0]) viewModel.clearHistory()
                if (checked[1] || checked[3]) CookieManager.getInstance().removeAllCookies(null)
                if (checked[2] || checked[3]) tabs.forEach { it.webView.clearCache(true) }
                if (checked[3]) {
                    WebStorage.getInstance().deleteAllData()
                    tabs.forEach { it.webView.clearHistory() }
                }
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSiteInfo() {
        val tab = activeTab ?: return
        if (tab.showingHome) return
        val url = tab.currentUrl
        val secure = url.startsWith("https://")
        val host = try {
            Uri.parse(url).host
        } catch (_: Exception) {
            null
        }
        val origin = try {
            val u = Uri.parse(url)
            if (u.scheme != null && u.host != null) "${u.scheme}://${u.host}" else ""
        } catch (_: Exception) {
            ""
        }
        val permLines = listOf("camera", "microphone", "location").mapNotNull { kind ->
            sitePermissions["$origin|$kind"]?.let { allowed ->
                "${kind.replaceFirstChar { it.uppercase() }}: ${if (allowed) "Allowed" else "Blocked"}"
            }
        }
        val adLine = when {
            !AdBlocker.enabled -> "Ad blocking: off"
            AdBlocker.isWhitelisted(host) -> "Ad blocking: paused for this site"
            else -> "Ad blocking: on for this site"
        }
        val message = buildString {
            append(url)
            append("\n\n").append(adLine)
            if (permLines.isNotEmpty()) {
                append("\n").append(permLines.joinToString("\n"))
            }
            if (tab.isPrivate) append("\nPrivate tab: history is not saved")
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (secure) "Connection is secure (HTTPS)" else "Connection is not secure (HTTP)")
            .setMessage(message)
            .setPositiveButton("OK", null)
        if (permLines.isNotEmpty()) {
            builder.setNeutralButton("Reset site permissions") { _, _ ->
                sitePermissions.keys.removeAll { it.startsWith("$origin|") }
                val obj = JSONObject()
                sitePermissions.forEach { (k, v) -> obj.put(k, v) }
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.SITE_PERMISSIONS_JSON, obj.toString())
                }
                Toast.makeText(this, "Site permissions reset", Toast.LENGTH_SHORT).show()
            }
        }
        builder.show()
    }

    private fun showAddBookmarkDialog(prefillUrl: String? = null, prefillTitle: String? = null) {
        val tab = activeTab
        val url = prefillUrl ?: tab?.currentUrl ?: ""
        if (!url.startsWith("http")) {
            Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show()
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val titleInput = EditText(this).apply {
            setText(prefillTitle ?: tab?.title ?: "")
            hint = "Name"
        }
        val folderInput = EditText(this).apply {
            setText("General")
            hint = "Folder"
        }
        layout.addView(titleInput)
        layout.addView(folderInput)
        AlertDialog.Builder(this)
            .setTitle("Add bookmark")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                viewModel.addBookmark(
                    titleInput.text.toString().trim(),
                    url,
                    folderInput.text.toString().trim().ifBlank { "General" }
                )
                Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showQrDialog(url: String) {
        if (!url.startsWith("http")) {
            Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val size = 640
            val matrix = MultiFormatWriter().encode(url, BarcodeFormat.QR_CODE, size, size)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            for (x in 0 until size) {
                for (y in 0 until size) {
                    bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            val image = ImageView(this).apply {
                setImageBitmap(bmp)
                setPadding(48, 48, 48, 24)
                adjustViewBounds = true
            }
            AlertDialog.Builder(this)
                .setTitle("QR code for this page")
                .setView(image)
                .setPositiveButton("Close", null)
                .show()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not create QR code", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------ find + reader

    private fun showFindBar() {
        binding.findBar.visibility = View.VISIBLE
        binding.findInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(binding.findInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideFindBar() {
        binding.findBar.visibility = View.GONE
        activeTab?.webView?.clearMatches()
        binding.findInput.text.clear()
        hideKeyboard()
    }

    private fun showReaderMode() {
        val wv = activeTab?.webView ?: return
        if (activeTab?.showingHome == true) return
        val script = """
            (function(){
              var clone = document.body.cloneNode(true);
              var junk = clone.querySelectorAll('script,style,nav,header,footer,aside,iframe,form,button,svg');
              for (var i=0;i<junk.length;i++) junk[i].remove();
              var main = clone.querySelector('article') || clone.querySelector('main') || clone;
              var text = (main.innerText || '').replace(/\n{3,}/g,'\n\n').trim();
              return JSON.stringify({title: document.title, text: text});
            })()
        """.trimIndent()
        wv.evaluateJavascript(script) { result ->
            if (result == null || result == "null") {
                Toast.makeText(this, "Reader mode not available for this page", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            try {
                val decoded = JSONArray("[$result]").getString(0)
                val obj = JSONObject(decoded)
                val title = obj.optString("title")
                val text = obj.optString("text")
                if (text.length < 200) {
                    Toast.makeText(this, "Not enough article text on this page", Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }
                showReaderDialog(title, text)
            } catch (_: Exception) {
                Toast.makeText(this, "Reader mode failed for this page", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showReaderDialog(title: String, text: String) {
        val zoom = prefs.textZoom / 100f
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_reader, null)
        view.findViewById<TextView>(R.id.readerTitle).text = title
        view.findViewById<TextView>(R.id.readerBody).apply {
            this.text = text
            textSize = 17f * zoom
        }
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Close", null)
            .create()
        view.findViewById<View>(R.id.readerClose).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    // ------------------------------------------------------------------ suggestions

    private fun scheduleSuggestions(text: String) {
        suggestionJob?.cancel()
        if (!suggestionsEnabled) return
        val q = text.trim()
        if (q.length < 2 || q.contains('.') && !q.contains(' ')) {
            hideSuggestions()
            return
        }
        suggestionJob = lifecycleScope.launch {
            delay(250)
            val results = withContext(Dispatchers.IO) { fetchSuggestions(q) }
            if (results.isNotEmpty() && urlBarFocused) {
                suggestionAdapter.submit(results.map { it to it })
                binding.suggestionsList.visibility = View.VISIBLE
            } else {
                hideSuggestions()
            }
        }
    }

    private fun fetchSuggestions(query: String): List<String> {
        val base = searchEngine.suggestionUrl ?: return emptyList()
        return try {
            val conn = URL(base + Uri.encode(query)).openConnection()
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            val text = conn.getInputStream().bufferedReader().readText()
            val arr = JSONArray(text)
            val inner = arr.optJSONArray(1) ?: return emptyList()
            (0 until minOf(inner.length(), 6)).map { inner.optString(it) }.filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun hideSuggestions() {
        binding.suggestionsList.visibility = View.GONE
    }

    // ------------------------------------------------------------------ long press

    private fun handleWebViewLongClick(tab: BrowserTab): Boolean {
        val result = tab.webView.hitTestResult
        val extra = result.extra ?: return false
        when (result.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                showLinkMenu(extra)
                return true
            }
            WebView.HitTestResult.IMAGE_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                showImageMenu(extra)
                return true
            }
        }
        return false
    }

    private fun showLinkMenu(url: String) {
        val items = arrayOf(
            "Open in new tab", "Open in private tab", "Download link", "Copy link", "Share link"
        )
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openInNewTab(url)
                    1 -> {
                        createTab(isPrivate = true)
                        loadInActiveTab(url)
                    }
                    2 -> downloadUrl(url, null, null)
                    3 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Link", url))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
                    4 -> startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url)
                            }, "Share link"
                        )
                    )
                }
            }
            .show()
    }

    private fun showImageMenu(url: String) {
        val items = arrayOf(
            "Download image", "Open image in new tab", "Copy image link", "Share image link"
        )
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> downloadUrl(url, null, null)
                    1 -> openInNewTab(url)
                    2 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Image link", url))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
                    3 -> startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url)
                            }, "Share image link"
                        )
                    )
                }
            }
            .show()
    }

    // ------------------------------------------------------------------ app lock

    private fun maybeLockApp() {
        lifecycleScope.launch {
            val enabled = SettingsStore.bool(
                settings.prefs.first(), SettingsStore.Keys.BIOMETRIC_LOCK, false
            )
            if (!enabled || unlockedThisProcess) {
                binding.lockOverlay.visibility = View.GONE
                unlocked = true
                return@launch
            }
            binding.lockOverlay.visibility = View.VISIBLE
            binding.btnUnlock.setOnClickListener { promptBiometric() }
            promptBiometric()
        }
    }

    private fun promptBiometric() {
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                unlocked = true
                unlockedThisProcess = true
                binding.lockOverlay.visibility = View.GONE
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Mexo Browser is locked")
            .setSubtitle("Unlock to continue browsing")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        try {
            prompt.authenticate(info)
        } catch (_: Exception) {
            // No biometric hardware / no lock set up: don't trap the user.
            unlocked = true
            unlockedThisProcess = true
            binding.lockOverlay.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.dataString
        if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
            openInNewTab(url)
        }
        handleSpecialIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        captureThumbnail(activeTab)
        // Save open (non-private) tabs for session restore, keeping tab
        // order, pinned state, group tag and which tab was active.
        val savedArr = JSONArray()
        tabs.filter { !it.isPrivate && !it.showingHome }
            .forEach { t ->
                val u = t.pendingUrl ?: t.currentUrl
                if (u.startsWith("http")) {
                    savedArr.put(
                        JSONObject()
                            .put("url", u)
                            .put("pinned", t.pinned)
                            .put("group", t.groupTag)
                            .put("active", t == activeTab)
                    )
                }
            }
        val ordered = savedArr
        val adsToFlush = pendingBlocked
        val trackersToFlush = pendingTrackers
        pendingBlocked = 0
        pendingTrackers = 0
        val siteStatsSnapshot: Map<String, Long> = synchronized(pendingSiteStats) {
            val copy = pendingSiteStats.toMap()
            pendingSiteStats.clear()
            copy
        }
        lifecycleScope.launch {
            settings.set(SettingsStore.Keys.SAVED_TABS, ordered.toString())
            if (adsToFlush + trackersToFlush > 0) {
                settings.addBlocked(adsToFlush + trackersToFlush)
            }
            if (trackersToFlush > 0 || siteStatsSnapshot.isNotEmpty()) {
                val p = settings.prefs.first()
                if (trackersToFlush > 0) {
                    settings.set(
                        SettingsStore.Keys.TRACKERS_BLOCKED,
                        (p[SettingsStore.Keys.TRACKERS_BLOCKED] ?: 0L) + trackersToFlush
                    )
                }
                if (siteStatsSnapshot.isNotEmpty()) {
                    val merged = mutableMapOf<String, Long>()
                    val existing = SettingsStore.str(p, SettingsStore.Keys.STATS_JSON, "")
                    if (existing.isNotBlank()) {
                        try {
                            val obj = JSONObject(existing)
                            val keys = obj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                merged[k] = obj.optLong(k)
                            }
                        } catch (_: Exception) {
                        }
                    }
                    siteStatsSnapshot.forEach { (host, count) ->
                        merged[host] = (merged[host] ?: 0L) + count
                    }
                    // Keep the top 200 sites so the stored JSON stays small.
                    val trimmed = merged.entries.sortedByDescending { it.value }.take(200)
                    val out = JSONObject()
                    trimmed.forEach { out.put(it.key, it.value) }
                    settings.set(SettingsStore.Keys.STATS_JSON, out.toString())
                }
            }
        }
        tabs.forEach { it.webView.onPause() }
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { it.webView.onResume() }
    }

    override fun onDestroy() {
        tabs.forEach { it.destroy() }
        if (clearOnExit && isFinishing) {
            // "Clear browsing data on exit": cookies, cache and site storage
            // go; bookmarks stay. History is cleared through the view model.
            try {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                val throwaway = WebView(this)
                throwaway.clearCache(true)
                throwaway.destroy()
            } catch (_: Exception) {
            }
            viewModel.clearHistory()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_PRIVATE = "mexo_open_private"
        const val EXTRA_OPEN_FILE = "mexo_open_file"
        private const val ADD_TILE_URL = "mexo://add"
        private const val SETTINGS_TILE_URL = "mexo://settings"
        @Volatile
        private var unlockedThisProcess = false

        private val DEFAULT_DIAL = listOf(
            SpeedDialItem("Google", "https://www.google.com"),
            SpeedDialItem("YouTube", "https://www.youtube.com"),
            SpeedDialItem("Wikipedia", "https://www.wikipedia.org"),
            SpeedDialItem("GitHub", "https://github.com"),
            SpeedDialItem("X", "https://x.com"),
            SpeedDialItem("Instagram", "https://www.instagram.com"),
            SpeedDialItem("Amazon", "https://www.amazon.in"),
            SpeedDialItem("WhatsApp", "https://web.whatsapp.com")
        )
    }
}

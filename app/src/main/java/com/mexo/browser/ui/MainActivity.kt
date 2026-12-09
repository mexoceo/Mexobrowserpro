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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.mexo.browser.R
import com.mexo.browser.core.AdBlocker
import com.mexo.browser.core.BrowserEvents
import com.mexo.browser.core.BrowserPrefs
import com.mexo.browser.core.BrowserTab
import com.mexo.browser.core.DownloadHelper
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
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        AdBlocker.loadExtra(this)
        AdBlocker.onBlocked = { pendingBlocked++ }

        setupHome()
        setupBars()
        setupBackPress()

        // Restore previous session (private tabs are never saved).
        val savedTabs = SettingsStore.str(snapshot, SettingsStore.Keys.SAVED_TABS, "")
        val startUrl = intent?.dataString?.takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        }
        var restored = false
        if (savedTabs.isNotBlank()) {
            try {
                val arr = JSONArray(savedTabs)
                for (i in 0 until arr.length()) {
                    val url = arr.optString(i)
                    if (url.startsWith("http")) {
                        val tab = createTab(isPrivate = false, attach = false)
                        tab.pendingUrl = url
                        restored = true
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (!restored) {
            createTab(isPrivate = false, attach = false)
        }
        val first = tabs.firstOrNull()
        if (first != null) switchTab(first)
        if (startUrl != null) {
            openInNewTab(startUrl)
        }

        observeSettings()
        observeHomeData()
        maybeLockApp()
    }

    private fun applySnapshot(p: androidx.datastore.preferences.core.Preferences) {
        prefs = BrowserPrefs(
            javaScriptEnabled = SettingsStore.bool(p, SettingsStore.Keys.JAVASCRIPT, true),
            textZoom = SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100),
            desktopModeDefault = SettingsStore.bool(p, SettingsStore.Keys.DESKTOP_DEFAULT, false),
            doNotTrack = SettingsStore.bool(p, SettingsStore.Keys.DNT, false)
        )
        searchEngine = SearchEngine.fromId(SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google"))
        customSearchUrl = SettingsStore.str(p, SettingsStore.Keys.CUSTOM_SEARCH_URL, "")
        suggestionsEnabled = SettingsStore.bool(p, SettingsStore.Keys.SUGGESTIONS, true)
        newsEnabled = SettingsStore.bool(p, SettingsStore.Keys.NEWS, true)
        downloadNotify = SettingsStore.bool(p, SettingsStore.Keys.DOWNLOAD_NOTIFY, true)
        addressAtBottom = SettingsStore.bool(p, SettingsStore.Keys.ADDRESS_AT_BOTTOM, false)
        AdBlocker.enabled = SettingsStore.bool(p, SettingsStore.Keys.AD_BLOCK, true)
        AdBlocker.whitelist = p[SettingsStore.Keys.WHITELIST] ?: emptySet()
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
                    } catch (_: Exception) {
                    }
                }
                applyAddressBarPosition()
                if (wasAddressAtBottom != addressAtBottom) applyAddressBarPosition()
                // Homepage background
                val bg = SettingsStore.str(p, SettingsStore.Keys.HOME_BG_URI, "")
                if (bg.isNotBlank()) {
                    try {
                        binding.homeBg.setImageURI(Uri.parse(bg))
                    } catch (_: Exception) {
                    }
                }
                binding.newsHeader.visibility = if (newsEnabled) View.VISIBLE else View.GONE
                binding.newsList.visibility = if (newsEnabled) View.VISIBLE else View.GONE
                if (newsEnabled) loadNews()
                loadSpeedDial(p)
            }
        }
    }

    private fun applyAddressBarPosition() {
        val column = binding.mainColumn
        val topBar = binding.topBar
        val bottomBar = binding.bottomBar
        val parent = topBar.parent as? LinearLayout ?: return
        if (addressAtBottom && parent.indexOfChild(topBar) < parent.indexOfChild(bottomBar)) {
            parent.removeView(topBar)
            parent.addView(topBar, parent.indexOfChild(bottomBar))
        } else if (!addressAtBottom && parent.indexOfChild(topBar) != 0) {
            parent.removeView(topBar)
            parent.addView(topBar, 0)
        }
    }

    // ------------------------------------------------------------------ home

    private fun setupHome() {
        speedDialAdapter = SpeedDialAdapter(emptyList(),
            onClick = { item ->
                if (item.url == ADD_TILE_URL) showAddShortcutDialog()
                else loadInActiveTab(item.url)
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

        binding.homeSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitAddress(binding.homeSearch.text.toString())
                true
            } else false
        }
        binding.btnHomeGo.setOnClickListener { submitAddress(binding.homeSearch.text.toString()) }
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
        items.add(SpeedDialItem("+ Add", ADD_TILE_URL))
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
            val tab = activeTab ?: return@setOnClickListener
            if (tab.showingHome) return@setOnClickListener
            if (loading) tab.webView.stopLoading() else tab.webView.reload()
        }
        binding.btnLock.setOnClickListener { showSiteInfo() }
        binding.btnBack.setOnClickListener { activeTab?.webView?.let { if (it.canGoBack()) it.goBack() } }
        binding.btnForward.setOnClickListener { activeTab?.webView?.let { if (it.canGoForward()) it.goForward() } }
        binding.btnHome.setOnClickListener { showHome() }
        binding.btnTabs.setOnClickListener { showTabsSheet() }
        binding.btnMenu.setOnClickListener { showMainMenu(it) }

        // Swipe left/right on the bottom bar switches tabs.
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                if (kotlin.math.abs(dx) > 120 && kotlin.math.abs(vx) > 200) {
                    switchByOffset(if (dx < 0) 1 else -1)
                    return true
                }
                return false
            }
        })
        val touchListener = View.OnTouchListener { _, ev -> detector.onTouchEvent(ev); false }
        binding.bottomBar.setOnTouchListener(touchListener)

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

    private fun setupBackPress() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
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
    }

    private fun closeAllTabs() {
        tabs.toList().forEach { it.destroy() }
        tabs.clear()
        activeTab = null
        createTab(isPrivate = false)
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
        val adapter = TabCardAdapter(tabs.toList(), activeTab?.id ?: -1,
            onSelect = { tab -> dialog.dismiss(); switchTab(tab) },
            onClose = { tab ->
                closeTab(tab)
                (list.adapter as? TabCardAdapter)?.submit(tabs.toList(), activeTab?.id ?: -1)
                if (tabs.isEmpty()) dialog.dismiss()
            })
        list.layoutManager = GridLayoutManager(this, 2)
        list.adapter = adapter
        view.findViewById<View>(R.id.btnNewTab).setOnClickListener {
            dialog.dismiss(); createTab(isPrivate = false)
        }
        view.findViewById<View>(R.id.btnNewPrivateTab).setOnClickListener {
            dialog.dismiss(); createTab(isPrivate = true)
        }
        view.findViewById<View>(R.id.btnCloseAllTabs).setOnClickListener {
            dialog.dismiss(); closeAllTabs()
        }
        dialog.setContentView(view)
        dialog.show()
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
        binding.homeSearch.text.clear()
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
        tab.showingHome = true
        binding.homeView.visibility = View.VISIBLE
        binding.urlBar.setText("")
        binding.urlBar.hint = "Search or type a URL"
        binding.btnLock.setImageResource(R.drawable.ic_search)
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
        if (tab.showingHome) {
            binding.urlBar.setText("")
            binding.btnLock.setImageResource(R.drawable.ic_search)
            return
        }
        val url = tab.currentUrl
        binding.urlBar.setText(url.removePrefix("https://").removePrefix("http://"))
        binding.btnLock.setImageResource(
            if (url.startsWith("https://")) R.drawable.ic_lock else R.drawable.ic_info
        )
    }

    private fun updateNavButtons() {
        val wv = activeTab?.webView
        binding.btnBack.alpha = if (wv?.canGoBack() == true) 1f else 0.4f
        binding.btnForward.alpha = if (wv?.canGoForward() == true) 1f else 0.4f
    }

    private fun updateReloadIcon() {
        binding.btnReload.setImageResource(if (loading) R.drawable.ic_close else R.drawable.ic_refresh)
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
    }

    override fun onPageError(tab: BrowserTab, url: String, description: String) {
        if (tab.errorPageActive) return
        tab.errorPageActive = true
        tab.lastErrorUrl = url
        tab.showingHome = false
        val safeUrl = url.replace("\"", "%22")
        val html = """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>body{font-family:sans-serif;background:#121212;color:#eee;text-align:center;padding:48px 24px}
            h1{font-size:52px;margin:0}h2{font-weight:600}p{color:#aaa;word-break:break-all}
            a{display:inline-block;margin-top:20px;background:#7C4DFF;color:#fff;padding:12px 28px;
            border-radius:24px;text-decoration:none;font-weight:600}</style></head>
            <body><h1>⚠</h1><h2>Page couldn't load</h2><p>$description</p><p>$url</p>
            <a href="$safeUrl">Retry</a></body></html>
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
        DownloadHelper.enqueue(
            this, url, suggestedFilename, mimeType,
            activeTab?.webView?.settings?.userAgentString, downloadNotify
        )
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

    override fun onPermissionRequest(request: PermissionRequest) {
        val resources = request.resources.joinToString(", ") {
            when (it) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "Camera"
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "Microphone"
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> "Protected media"
                else -> it
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Site permission")
            .setMessage("${request.origin} wants to use: $resources")
            .setPositiveButton("Allow") { _, _ -> request.grant(request.resources) }
            .setNegativeButton("Deny") { _, _ -> request.deny() }
            .setOnCancelListener { request.deny() }
            .show()
    }

    override fun onGeolocationPrompt(origin: String, callback: GeolocationPermissions.Callback) {
        AlertDialog.Builder(this)
            .setTitle("Location permission")
            .setMessage("$origin wants to know your location")
            .setPositiveButton("Allow") { _, _ -> callback.invoke(origin, true, false) }
            .setNegativeButton("Deny") { _, _ -> callback.invoke(origin, false, false) }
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
            binding.bottomBar.visibility = View.VISIBLE
        }
        setSystemBarsHidden(false)
    }

    private fun enterFullscreenMode() {
        fullscreenMode = true
        binding.topBar.visibility = View.GONE
        binding.bottomBar.visibility = View.GONE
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
            R.id.menu_bookmarks -> startActivity(Intent(this, BookmarksActivity::class.java))
            R.id.menu_history -> startActivity(Intent(this, HistoryActivity::class.java))
            R.id.menu_downloads -> startActivity(Intent(this, DownloadsActivity::class.java))
            R.id.menu_add_bookmark -> showAddBookmarkDialog()
            R.id.menu_find -> showFindBar()
            R.id.menu_reader -> showReaderMode()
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
            R.id.menu_blocked_stats -> showBlockedStats()
            R.id.menu_clear_data -> showClearDataDialog()
            R.id.menu_settings -> startActivity(Intent(this, SettingsActivity::class.java))
            R.id.menu_close_all -> closeAllTabs()
            else -> return false
        }
        return true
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

    private fun showBlockedStats() {
        lifecycleScope.launch {
            val total = settings.prefs.first()[SettingsStore.Keys.BLOCKED_COUNT] ?: 0L
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Ad blocker")
                .setMessage(
                    "Blocked so far: ${total + pendingBlocked} ad/tracker requests.\n\n" +
                        "Built-in list: ${180}+ domains, plus ${AdBlocker.extraCount()} from the updated list.\n\n" +
                        "Note: ads served from the same domain as the site itself (for example most " +
                        "YouTube ads) cannot be blocked by any host-based blocker."
                )
                .setPositiveButton("OK", null)
                .show()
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
        AlertDialog.Builder(this)
            .setTitle(if (secure) "Connection is secure (HTTPS)" else "Connection is not secure (HTTP)")
            .setMessage(url)
            .setPositiveButton("OK", null)
            .show()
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
        val items = arrayOf("Open in new tab", "Download link", "Copy link", "Share link")
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openInNewTab(url)
                    1 -> DownloadHelper.enqueue(this, url, null, null, activeTab?.webView?.settings?.userAgentString, downloadNotify)
                    2 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Link", url))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
                    3 -> startActivity(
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
        val items = arrayOf("Download image", "Open image in new tab", "Copy image link")
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> DownloadHelper.enqueue(this, url, null, null, activeTab?.webView?.settings?.userAgentString, downloadNotify)
                    1 -> openInNewTab(url)
                    2 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Image link", url))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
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
    }

    override fun onPause() {
        super.onPause()
        captureThumbnail(activeTab)
        // Save open (non-private) tabs for session restore.
        val urls = tabs.filter { !it.isPrivate && !it.showingHome }
            .map { it.currentUrl }
            .filter { it.startsWith("http") }
        val activeUrl = activeTab?.currentUrl
        val ordered = if (activeUrl != null && urls.contains(activeUrl)) {
            listOf(activeUrl) + urls.filter { it != activeUrl }
        } else urls
        lifecycleScope.launch {
            settings.set(SettingsStore.Keys.SAVED_TABS, JSONArray(ordered).toString())
            if (pendingBlocked > 0) {
                settings.addBlocked(pendingBlocked)
                pendingBlocked = 0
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
        super.onDestroy()
    }

    companion object {
        private const val ADD_TILE_URL = "mexo://add"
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

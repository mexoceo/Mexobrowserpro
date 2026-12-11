package com.mexo.browser.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
import com.mexo.browser.R
import com.mexo.browser.data.Bookmark
import com.mexo.browser.data.SearchEngine
import com.mexo.browser.data.SettingsStore
import com.mexo.browser.ui.SettingsUi.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Quetta-style settings sub-screens. One activity, eight modes selected with
 * [EXTRA_MODE]: appearance, startpage, searchengine, video, downloads,
 * accessibility, lock and personal. Every control writes a real preference
 * (or performs the real action it names); the UI is rebuilt from DataStore
 * on resume, like SettingsActivity / PrivacyGuardActivity.
 */
class SettingsSubActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore
    private lateinit var root: LinearLayout
    private val viewModel: BrowserViewModel by viewModels()

    private val mode: String
        get() = intent.getStringExtra(EXTRA_MODE) ?: MODE_APPEARANCE

    private val photoPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                setAndRebuild {
                    settings.set(SettingsStore.Keys.HOME_BG_URI, uri.toString())
                    settings.set(SettingsStore.Keys.WALLPAPER, "photo")
                }
                toast("Start page photo set")
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importBookmarks(uri)
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportBookmarks(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        val outer = SettingsUi.column(this)
        outer.addView(SettingsUi.topBar(this, titleFor(mode)) { finish() })
        root = SettingsUi.column(this)
        outer.addView(SettingsUi.scrollRoot(this, root))
        setContentView(outer)
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    // ------------------------------------------------------------ plumbing

    private fun titleFor(mode: String): String = when (mode) {
        MODE_START_PAGE -> "Start Page"
        MODE_SEARCH_ENGINE -> "Search Engine"
        MODE_VIDEO -> "Video Options"
        MODE_DOWNLOADS -> "Download Settings"
        MODE_ACCESSIBILITY -> "Accessibility"
        MODE_LOCK -> "Lock Access"
        MODE_PERSONAL -> "Manage Personal Data"
        else -> "Appearance"
    }

    private fun rebuild() {
        if (!::root.isInitialized) return
        lifecycleScope.launch {
            val p = settings.prefs.first()
            root.removeAllViews()
            when (mode) {
                MODE_START_PAGE -> buildStartPage(p)
                MODE_SEARCH_ENGINE -> buildSearchEngine(p)
                MODE_VIDEO -> buildVideo(p)
                MODE_DOWNLOADS -> buildDownloads(p)
                MODE_ACCESSIBILITY -> buildAccessibility(p)
                MODE_LOCK -> buildLock(p)
                MODE_PERSONAL -> buildPersonal(p)
                else -> buildAppearance(p)
            }
        }
    }

    private fun setAndRebuild(block: suspend () -> Unit) {
        lifecycleScope.launch {
            block()
            rebuild()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** Optional uppercase section header + one grouped card, rows divider-separated. */
    private fun addSection(header: String?, vararg rows: View) {
        if (header != null) root.addView(SettingsUi.sectionHeader(this, header))
        val card = SettingsUi.card(this)
        rows.forEachIndexed { index, row ->
            if (index > 0) card.addView(SettingsUi.divider(this))
            card.addView(row)
        }
        root.addView(card)
    }

    private fun boolSwitch(
        p: Preferences,
        key: Preferences.Key<Boolean>,
        default: Boolean,
        title: String,
        subtitle: String? = null,
        icon: Int = 0
    ): View = SettingsUi.switchRow(
        this, title, subtitle,
        SettingsStore.bool(p, key, default),
        icon = icon
    ) { on -> setAndRebuild { settings.set(key, on) } }

    private fun singleChoiceDialog(
        title: String,
        options: Array<String>,
        checkedIndex: Int,
        onPick: (Int) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(options, checkedIndex.coerceIn(0, options.lastIndex)) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editTextDialog(
        title: String,
        hint: String,
        initial: String,
        onSave: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            this.hint = hint
            setText(initial)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("Save") { _, _ -> onSave(input.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openMode(targetMode: String) {
        startActivity(
            Intent(this, SettingsSubActivity::class.java)
                .putExtra(EXTRA_MODE, targetMode)
        )
    }

    private fun wallpaperLabel(wallpaper: String): String = when (wallpaper) {
        "gradient" -> "Gradient"
        "plain" -> "Plain"
        "photo" -> "Custom photo"
        else -> "Wave"
    }

    // ------------------------------------------------------------ appearance

    private fun buildAppearance(p: Preferences) {
        val theme = SettingsStore.str(p, SettingsStore.Keys.THEME_MODE, "system")
        val themeRows = listOf(
            "system" to "Use Device Theme",
            "light" to "Light",
            "dark" to "Dark"
        ).map { (id, label) ->
            SettingsUi.radioRow(this, label, selected = theme == id) {
                if (theme != id) applyTheme(id)
            }
        }
        addSection(
            "THEME",
            *themeRows.toTypedArray(),
            boolSwitch(
                p, SettingsStore.Keys.DARKEN_WEB, false,
                "Enhance Dark Theme",
                "Apply dark theme to sites, when possible",
                icon = R.drawable.ic_sliders
            ),
            SettingsUi.row(
                this, "Start Page",
                "Wallpaper, logo and homepage",
                icon = R.drawable.ic_home
            ) { openMode(MODE_START_PAGE) }
        )

        val accent = SettingsStore.str(p, SettingsStore.Keys.ACCENT, "pink")
        val addressAtBottom =
            SettingsStore.bool(p, SettingsStore.Keys.ADDRESS_AT_BOTTOM, true)
        val wallpaper = SettingsStore.str(p, SettingsStore.Keys.WALLPAPER, "wave")
        addSection(
            "CUSTOMIZE",
            SettingsUi.row(
                this, "Accent colour",
                value = accent.replaceFirstChar { it.uppercase() },
                icon = R.drawable.ic_star
            ) { showAccentDialog(accent) },
            SettingsUi.row(
                this, "Address bar position",
                value = if (addressAtBottom) "Bottom" else "Top",
                icon = R.drawable.ic_sliders
            ) {
                singleChoiceDialog(
                    "Address bar position",
                    arrayOf("Bottom", "Top"),
                    if (addressAtBottom) 0 else 1
                ) { which ->
                    setAndRebuild {
                        settings.set(SettingsStore.Keys.ADDRESS_AT_BOTTOM, which == 0)
                    }
                }
            },
            SettingsUi.row(
                this, "Homepage wallpaper",
                value = wallpaperLabel(wallpaper),
                icon = R.drawable.ic_heart
            ) { openMode(MODE_START_PAGE) }
        )
    }

    private fun applyTheme(themeMode: String) {
        // Persist first: changing the night mode recreates this activity,
        // which would cancel a still-running write.
        lifecycleScope.launch {
            settings.set(SettingsStore.Keys.THEME_MODE, themeMode)
            AppCompatDelegate.setDefaultNightMode(
                when (themeMode) {
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
            rebuild()
        }
    }

    private fun showAccentDialog(current: String) {
        val options = arrayOf("Pink", "Purple", "Blue", "Green", "Orange")
        val ids = arrayOf("pink", "purple", "blue", "green", "orange")
        singleChoiceDialog("Accent colour", options, ids.indexOf(current).coerceAtLeast(0)) { which ->
            val accent = ids[which]
            if (accent != current) {
                ThemeHelper.mirrorAccent(this, accent)
                // Persist before recreate(), for the same reason as applyTheme().
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.ACCENT, accent)
                    recreate()
                }
            }
        }
    }

    // ------------------------------------------------------------ start page

    private fun buildStartPage(p: Preferences) {
        val wallpaper = SettingsStore.str(p, SettingsStore.Keys.WALLPAPER, "wave")
        val photoUri = SettingsStore.str(p, SettingsStore.Keys.HOME_BG_URI, "")

        root.addView(SettingsUi.sectionHeader(this, "WALLPAPER"))
        val tiles = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(2))
        }
        tiles.addView(
            wallpaperTile(
                "Add",
                selected = wallpaper == "photo",
                preview = if (photoUri.isNotBlank()) photoPreview(photoUri)
                else glyphPreview("+")
            ) { photoPicker.launch(arrayOf("image/*")) }
        )
        tiles.addView(
            wallpaperTile(
                "Wave",
                selected = wallpaper == "wave",
                preview = WallpaperView(this).apply { variant = "wave" }
            ) { setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "wave") } }
        )
        tiles.addView(
            wallpaperTile(
                "Gradient",
                selected = wallpaper == "gradient",
                preview = WallpaperView(this).apply { variant = "gradient" }
            ) { setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "gradient") } }
        )
        tiles.addView(
            wallpaperTile(
                "Plain",
                selected = wallpaper == "plain",
                preview = plainPreview()
            ) { setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "plain") } }
        )
        tiles.addView(
            wallpaperTile(
                "View all",
                selected = false,
                preview = glyphPreview("›")
            ) { showAllWallpapersDialog(p) }
        )
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(tiles)
        })

        addSection(
            "STYLE SETTINGS",
            boolSwitch(
                p, SettingsStore.Keys.SHOW_LOGO, true,
                "Mexo Logo", "Show logo on start page",
                icon = R.drawable.ic_star
            ),
            boolSwitch(
                p, SettingsStore.Keys.SHOW_SETTINGS_SHORTCUT, true,
                "Settings Shortcut", "Show settings shortcut on start page",
                icon = R.drawable.ic_settings
            )
        )

        val homepage = SettingsStore.str(p, SettingsStore.Keys.HOMEPAGE_URL, "")
        val startup = SettingsStore.str(p, SettingsStore.Keys.STARTUP_BEHAVIOR, "restore")
        addSection(
            "BEHAVIOUR",
            SettingsUi.row(
                this, "Homepage",
                value = if (homepage.isBlank()) "Mexo Home" else "Custom",
                icon = R.drawable.ic_home
            ) {
                editTextDialog(
                    "Homepage",
                    "Leave empty for Mexo Home, or type a URL",
                    homepage
                ) { entered ->
                    var url = entered
                    if (url.isNotEmpty() &&
                        !url.startsWith("http://") && !url.startsWith("https://")
                    ) {
                        url = "https://$url"
                    }
                    setAndRebuild { settings.set(SettingsStore.Keys.HOMEPAGE_URL, url) }
                }
            },
            SettingsUi.row(
                this, "Startup",
                value = if (startup == "home") "Open homepage" else "Restore tabs",
                icon = R.drawable.ic_refresh
            ) {
                singleChoiceDialog(
                    "Startup",
                    arrayOf("Restore tabs", "Open homepage"),
                    if (startup == "home") 1 else 0
                ) { which ->
                    setAndRebuild {
                        settings.set(
                            SettingsStore.Keys.STARTUP_BEHAVIOR,
                            if (which == 1) "home" else "restore"
                        )
                    }
                }
            },
            boolSwitch(
                p, SettingsStore.Keys.NEWS, true,
                "Trending news on start page",
                icon = R.drawable.ic_globe
            )
        )
    }

    private fun showAllWallpapersDialog(p: Preferences) {
        val photoUri = SettingsStore.str(p, SettingsStore.Keys.HOME_BG_URI, "")
        val options = arrayOf(
            "Wave", "Gradient", "Plain", "Custom photo", "Remove custom photo"
        )
        AlertDialog.Builder(this)
            .setTitle("Homepage wallpaper")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "wave") }
                    1 -> setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "gradient") }
                    2 -> setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "plain") }
                    3 -> if (photoUri.isNotBlank()) {
                        setAndRebuild { settings.set(SettingsStore.Keys.WALLPAPER, "photo") }
                    } else {
                        photoPicker.launch(arrayOf("image/*"))
                    }
                    4 -> setAndRebuild {
                        settings.set(SettingsStore.Keys.HOME_BG_URI, "")
                        val current = SettingsStore.str(
                            settings.prefs.first(), SettingsStore.Keys.WALLPAPER, "wave"
                        )
                        if (current == "photo") {
                            settings.set(SettingsStore.Keys.WALLPAPER, "wave")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** One 64x84dp rounded wallpaper tile with a label under it. */
    private fun wallpaperTile(
        label: String,
        selected: Boolean,
        preview: View,
        onClick: () -> Unit
    ): View {
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(84))
            background = roundedFieldBackground()
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat())
                }
            }
            clipToOutline = true
            isClickable = true
            setOnClickListener { onClick() }
        }
        preview.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        frame.addView(preview)
        if (selected) {
            frame.addView(TextView(this).apply {
                text = "✓"
                textSize = 12f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ContextCompat.getColor(this@SettingsSubActivity, R.color.mexo_pink))
                }
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22)).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = dp(6)
                    marginEnd = dp(6)
                }
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(12) }
            addView(frame)
            addView(TextView(this@SettingsSubActivity).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            })
        }
    }

    private fun roundedFieldBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(14).toFloat()
        setColor(ContextCompat.getColor(this@SettingsSubActivity, R.color.field_bg))
    }

    private fun glyphPreview(glyph: String): View = TextView(this).apply {
        text = glyph
        textSize = 28f
        alpha = 0.7f
        gravity = Gravity.CENTER
        background = roundedFieldBackground()
    }

    private fun plainPreview(): View = View(this).apply {
        background = roundedFieldBackground()
    }

    private fun photoPreview(uri: String): View = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = roundedFieldBackground()
        try {
            setImageURI(Uri.parse(uri))
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ search engine

    private fun buildSearchEngine(p: Preferences) {
        val currentId = SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google")
        val customUrl = SettingsStore.str(p, SettingsStore.Keys.CUSTOM_SEARCH_URL, "")
        val rows = SearchEngine.entries.map { engine ->
            val subtitle = if (engine == SearchEngine.CUSTOM) {
                customUrl.ifBlank { "Set your own search URL" }
            } else {
                engine.domain
            }
            SettingsUi.radioRow(
                this, engine.label, subtitle,
                selected = engine.id == currentId
            ) {
                if (engine == SearchEngine.CUSTOM) {
                    showCustomSearchDialog(customUrl)
                } else {
                    setAndRebuild { settings.set(SettingsStore.Keys.SEARCH_ENGINE, engine.id) }
                }
            }
        }
        addSection(null, *rows.toTypedArray())

        addSection(
            "SEARCH",
            boolSwitch(
                p, SettingsStore.Keys.SUGGESTIONS, true,
                "Search suggestions",
                "Show suggestions while you type in the address bar",
                icon = R.drawable.ic_search
            )
        )
    }

    private fun showCustomSearchDialog(currentUrl: String) {
        editTextDialog(
            "Custom search URL (use %s for the query)",
            "https://example.com/search?q=%s",
            currentUrl
        ) { entered ->
            if (entered.isBlank()) {
                toast("Enter a search URL first")
            } else {
                setAndRebuild {
                    settings.set(SettingsStore.Keys.CUSTOM_SEARCH_URL, entered)
                    settings.set(SettingsStore.Keys.SEARCH_ENGINE, SearchEngine.CUSTOM.id)
                }
            }
        }
    }

    // ------------------------------------------------------------ video

    private fun buildVideo(p: Preferences) {
        val orientation = SettingsStore.str(p, SettingsStore.Keys.FS_ORIENTATION, "sensor")
        addSection(
            null,
            boolSwitch(
                p, SettingsStore.Keys.MEDIA_AUTOPLAY, true,
                "Media autoplay",
                "Let videos and audio start playing automatically",
                icon = R.drawable.ic_video
            ),
            boolSwitch(
                p, SettingsStore.Keys.PIP_ENABLED, false,
                "Picture-in-picture",
                "Keep full-screen video playing in a floating window",
                icon = R.drawable.ic_playlist
            ),
            SettingsUi.row(
                this, "Full-screen video orientation",
                value = orientation.replaceFirstChar { it.uppercase() },
                icon = R.drawable.ic_sliders
            ) {
                val options = arrayOf("Sensor", "Landscape", "Portrait")
                val ids = arrayOf("sensor", "landscape", "portrait")
                singleChoiceDialog(
                    "Full-screen video orientation",
                    options,
                    ids.indexOf(orientation).coerceAtLeast(0)
                ) { which ->
                    setAndRebuild { settings.set(SettingsStore.Keys.FS_ORIENTATION, ids[which]) }
                }
            }
        )
    }

    // ------------------------------------------------------------ downloads

    private fun buildDownloads(p: Preferences) {
        addSection(
            null,
            boolSwitch(
                p, SettingsStore.Keys.ASK_BEFORE_DOWNLOAD, false,
                "Ask Before Downloading",
                "Confirm before each download",
                icon = R.drawable.ic_download
            ),
            boolSwitch(
                p, SettingsStore.Keys.EXTERNAL_DOWNLOAD, false,
                "Use External Downloader",
                "Hand downloads to another download manager app",
                icon = R.drawable.ic_share
            ),
            boolSwitch(
                p, SettingsStore.Keys.DOWNLOAD_NOTIFY, true,
                "Download notifications",
                "Notify when a download finishes",
                icon = R.drawable.ic_bell
            )
        )
        addSection(
            "DOWNLOAD LOCATION",
            SettingsUi.row(
                this, "Download location",
                "Download/MexoBrowser",
                icon = R.drawable.ic_folder
            ) {
                startActivity(
                    Intent(this, LibraryActivity::class.java)
                        .putExtra("library_tab", "downloads")
                )
            }
        )
    }

    // ------------------------------------------------------------ accessibility

    private fun buildAccessibility(p: Preferences) {
        val zoom = SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100).coerceIn(50, 150)
        addSection(
            null,
            SettingsUi.sliderRow(this, "Page Zoom", zoom, 50, 150) { percent ->
                setAndRebuild { settings.set(SettingsStore.Keys.TEXT_ZOOM, percent) }
            },
            boolSwitch(
                p, SettingsStore.Keys.FORCED_ZOOM, false,
                "Forced Zoom",
                "Allow pinch zoom even on sites that disable it",
                icon = R.drawable.ic_accessibility
            ),
            boolSwitch(
                p, SettingsStore.Keys.ZOOM_CONTROLS, true,
                "Pinch-to-zoom controls",
                "Show on-screen zoom buttons while pinch-zooming",
                icon = R.drawable.ic_sliders
            )
        )
    }

    // ------------------------------------------------------------ lock

    private fun buildLock(p: Preferences) {
        val canAuthenticate = try {
            BiometricManager.from(this).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            ) == BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) {
            false
        }
        addSection(
            null,
            boolSwitch(
                p, SettingsStore.Keys.BIOMETRIC_LOCK, false,
                "Lock App",
                "Ask for fingerprint / device unlock when the app opens",
                icon = R.drawable.ic_lock
            ),
            boolSwitch(
                p, SettingsStore.Keys.LOCK_INCOGNITO, false,
                "Lock Incognito Tabs",
                "Ask for verification before showing private tabs",
                icon = R.drawable.ic_shield
            ),
            SettingsUi.row(
                this, "Device unlock",
                "Fingerprint or device screen lock",
                value = if (canAuthenticate) "Available" else "Not set up",
                icon = R.drawable.ic_info
            ) {
                try {
                    startActivity(Intent(AndroidSettings.ACTION_SECURITY_SETTINGS))
                } catch (_: Exception) {
                    toast("Security settings not available")
                }
            }
        )
        root.addView(
            SettingsUi.noteText(
                this,
                "Mexo uses your device biometric or screen lock. " +
                    "No password is stored by the app."
            )
        )
    }

    // ------------------------------------------------------------ personal data

    private fun buildPersonal(p: Preferences) {
        addSection(
            "BROWSING DATA",
            SettingsUi.row(
                this, "Delete Browsing Data",
                "History, cookies, cache and site data",
                icon = R.drawable.ic_trash
            ) { showDeleteBrowsingDataDialog() },
            boolSwitch(
                p, SettingsStore.Keys.CLEAR_ON_EXIT, false,
                "Delete on Exit",
                "Cookies, cache, site data and history are cleared when you close the app",
                icon = R.drawable.ic_power
            ),
            SettingsUi.row(
                this, "Delete Specific Data",
                "Clear only one kind of data, or only recent history",
                icon = R.drawable.ic_clock
            ) { showDeleteSpecificDataDialog() }
        )
        addSection(
            "TRANSFER DATA",
            SettingsUi.row(
                this, "Import Bookmarks",
                "Add bookmarks from a JSON file",
                icon = R.drawable.ic_folder
            ) { importLauncher.launch(arrayOf("application/json", "text/plain")) },
            SettingsUi.row(
                this, "Export Bookmarks",
                "Save all bookmarks to a JSON file",
                icon = R.drawable.ic_share
            ) { exportLauncher.launch("mexo-bookmarks.json") }
        )
        addSection(
            "RESET",
            SettingsUi.row(
                this, "Reset all settings",
                "Restore every setting to its default",
                icon = R.drawable.ic_refresh
            ) { showResetDialog() }
        )
    }

    private fun clearCookies() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    private fun clearCache() {
        try {
            val throwaway = WebView(this)
            throwaway.clearCache(true)
            throwaway.destroy()
        } catch (_: Exception) {
        }
    }

    private fun showDeleteBrowsingDataDialog() {
        val choices = arrayOf("History", "Cookies", "Cache", "All website data")
        val checked = booleanArrayOf(true, true, true, false)
        AlertDialog.Builder(this)
            .setTitle("Delete Browsing Data")
            .setMultiChoiceItems(choices, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Delete") { _, _ ->
                if (checked[0]) viewModel.clearHistory()
                if (checked[1] || checked[3]) clearCookies()
                if (checked[2] || checked[3]) clearCache()
                if (checked[3]) WebStorage.getInstance().deleteAllData()
                toast("Browsing data deleted")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDeleteSpecificDataDialog() {
        val choices = arrayOf(
            "History: last hour",
            "History: today",
            "History: older than 30 days",
            "Cookies",
            "Cache"
        )
        AlertDialog.Builder(this)
            .setTitle("Delete Specific Data")
            .setItems(choices) { _, which ->
                val now = System.currentTimeMillis()
                when (which) {
                    0 -> {
                        viewModel.clearHistoryFrom(now - 3_600_000L)
                        toast("Last hour of history deleted")
                    }
                    1 -> {
                        viewModel.clearHistoryFrom(startOfTodayMillis())
                        toast("Today's history deleted")
                    }
                    2 -> {
                        viewModel.clearHistoryOlderThan(now - 30L * 24 * 60 * 60 * 1000)
                        toast("History older than 30 days deleted")
                    }
                    3 -> {
                        clearCookies()
                        toast("Cookies deleted")
                    }
                    4 -> {
                        clearCache()
                        toast("Cache deleted")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startOfTodayMillis(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun importBookmarks(uri: Uri) {
        lifecycleScope.launch {
            val imported = try {
                withContext(Dispatchers.IO) { readBookmarksJson(uri) }
            } catch (_: Exception) {
                null
            }
            if (imported == null) {
                toast("Could not read that file")
                return@launch
            }
            imported.forEach { bookmark ->
                viewModel.addBookmark(
                    bookmark.title, bookmark.url, bookmark.folder, bookmark.isFavorite
                )
            }
            toast(
                if (imported.size == 1) "Imported 1 bookmark"
                else "Imported ${imported.size} bookmarks"
            )
        }
    }

    /** Parses a JSONArray of {title, url, folder, favorite}; http(s) URLs only. */
    private fun readBookmarksJson(uri: Uri): List<Bookmark> {
        val text = contentResolver.openInputStream(uri)
            ?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalStateException("Unreadable file")
        val trimmed = text.trim()
        val array = if (trimmed.startsWith("{")) {
            JSONObject(trimmed).optJSONArray("bookmarks") ?: JSONArray()
        } else {
            JSONArray(trimmed)
        }
        val result = mutableListOf<Bookmark>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val url = obj.optString("url").trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            result.add(
                Bookmark(
                    title = obj.optString("title").ifBlank { url },
                    url = url,
                    folder = obj.optString("folder").ifBlank { "General" },
                    isFavorite = obj.optBoolean("favorite", obj.optBoolean("isFavorite", false))
                )
            )
        }
        return result
    }

    private fun exportBookmarks(uri: Uri) {
        lifecycleScope.launch {
            try {
                val bookmarks = viewModel.exportBookmarks()
                val array = JSONArray()
                bookmarks.forEach { bookmark ->
                    array.put(
                        JSONObject()
                            .put("title", bookmark.title)
                            .put("url", bookmark.url)
                            .put("folder", bookmark.folder)
                            .put("favorite", bookmark.isFavorite)
                    )
                }
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(array.toString(2).toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Unwritable file")
                }
                toast(
                    if (bookmarks.size == 1) "Exported 1 bookmark"
                    else "Exported ${bookmarks.size} bookmarks"
                )
            } catch (_: Exception) {
                toast("Export failed")
            }
        }
    }

    private fun showResetDialog() {
        AlertDialog.Builder(this)
            .setTitle("Reset all settings?")
            .setMessage("Settings return to defaults. Bookmarks and history are kept.")
            .setPositiveButton("Reset") { _, _ ->
                lifecycleScope.launch {
                    settings.resetAll()
                    // ACCENT is back to its pink default; keep the synchronous
                    // mirror in step so the next screen opens with it too.
                    ThemeHelper.mirrorAccent(this@SettingsSubActivity, "pink")
                    toast("Settings reset")
                    rebuild()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        const val EXTRA_MODE = "mode"

        const val MODE_APPEARANCE = "appearance"
        const val MODE_START_PAGE = "startpage"
        const val MODE_SEARCH_ENGINE = "searchengine"
        const val MODE_VIDEO = "video"
        const val MODE_DOWNLOADS = "downloads"
        const val MODE_ACCESSIBILITY = "accessibility"
        const val MODE_LOCK = "lock"
        const val MODE_PERSONAL = "personal"
    }
}

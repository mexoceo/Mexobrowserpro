package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
import com.mexo.browser.BuildConfig
import com.mexo.browser.R
import com.mexo.browser.data.SearchEngine
import com.mexo.browser.data.SettingsStore
import com.mexo.browser.databinding.ActivitySettingsBinding
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Settings home, Quetta-style: grouped rounded cards.
 * GENERAL / PRIVACY & SECURITY / ABOUT / ADVANCED — every row is functional;
 * detailed controls open dialogs or their own screens (Privacy Guard,
 * Extensions). The UI is rebuilt from the current preferences on resume.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: SettingsStore
    private lateinit var container: LinearLayout
    private val viewModel: BrowserViewModel by viewModels()
    private var current: Preferences? = null

    private val bgPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.HOME_BG_URI, uri.toString())
                    toast("Homepage background set")
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
        settings = SettingsStore(this)
        container = binding.settingsContainer
        com.mexo.browser.core.AdBlocker.init(this)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            current = settings.prefs.first()
            buildUi(current!!)
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun setAndRebuild(block: suspend () -> Unit) {
        lifecycleScope.launch {
            block()
            current = settings.prefs.first()
            buildUi(current!!)
        }
    }

    // ------------------------------------------------------------------ UI

    private fun buildUi(p: Preferences) {
        container.removeAllViews()
        buildGeneral(p)
        buildPrivacy(p)
        buildAbout(p)
        buildDeveloper(p)
        buildAdvanced(p)
    }

    private fun buildGeneral(p: Preferences) {
        container.addView(SettingsUi.sectionHeader(this, "General"))
        val card = SettingsUi.card(this)
        val engine = SearchEngine.fromId(SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google"))
        card.addView(SettingsUi.row(this, "Search Engine", value = engine.label, icon = R.drawable.ic_search) { showSearchEngineDialog(p) })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Appearance", "Theme, accent colour, text size, wallpaper", icon = R.drawable.ic_sliders) { showAppearanceDialog(p) })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Extensions", "Built-in modules", value = "Beta", icon = R.drawable.ic_puzzle) {
            startActivity(Intent(this, ExtensionsActivity::class.java))
        })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Video Options", "Autoplay, full-screen, picture-in-picture", icon = R.drawable.ic_playlist) { showVideoDialog(p) })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Download Settings", icon = R.drawable.ic_download) { showDownloadDialog(p) })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Accessibility", "Text size and zoom", icon = R.drawable.ic_info) { showAccessibilityDialog(p) })
        card.addView(SettingsUi.divider(this))
        val homepage = SettingsStore.str(p, SettingsStore.Keys.HOMEPAGE_URL, "")
        card.addView(
            SettingsUi.row(
                this, "Homepage", icon = R.drawable.ic_home,
                value = if (homepage.isBlank()) "Mexo Home" else "Custom"
            ) { showHomepageDialog(p) })
        card.addView(SettingsUi.divider(this))
        val startup = SettingsStore.str(p, SettingsStore.Keys.STARTUP_BEHAVIOR, "restore")
        card.addView(
            SettingsUi.row(
                this, "Startup", icon = R.drawable.ic_refresh,
                value = if (startup == "home") "Homepage" else "Restore tabs"
            ) { showStartupDialog(p) })
        container.addView(card)
    }

    private fun buildPrivacy(p: Preferences) {
        container.addView(SettingsUi.sectionHeader(this, "Privacy & Security"))
        val card = SettingsUi.card(this)
        card.addView(SettingsUi.row(this, "Privacy Guard", "Ad blocker, trackers, statistics, filter lists", icon = R.drawable.ic_shield) {
            startActivity(Intent(this, PrivacyGuardActivity::class.java))
        })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Lock Access",
                "Ask for fingerprint / device unlock when the app opens",
                SettingsStore.bool(p, SettingsStore.Keys.BIOMETRIC_LOCK, false), icon = R.drawable.ic_lock
            ) { on -> setAndRebuild { settings.set(SettingsStore.Keys.BIOMETRIC_LOCK, on) } })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Always use secure connections",
                "Upgrade http:// sites to https:// automatically",
                SettingsStore.bool(p, SettingsStore.Keys.HTTPS_UPGRADE, true), icon = R.drawable.ic_globe
            ) { on -> setAndRebuild { settings.set(SettingsStore.Keys.HTTPS_UPGRADE, on) } })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Block all cookies",
                "Sites cannot save cookies; some logins may not work",
                SettingsStore.bool(p, SettingsStore.Keys.BLOCK_COOKIES, false), icon = R.drawable.ic_close
            ) { on -> setAndRebuild { settings.set(SettingsStore.Keys.BLOCK_COOKIES, on) } })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Clear browsing data on exit",
                "Cookies, cache, site data and history are cleared when you close the app",
                SettingsStore.bool(p, SettingsStore.Keys.CLEAR_ON_EXIT, false), icon = R.drawable.ic_power
            ) { on -> setAndRebuild { settings.set(SettingsStore.Keys.CLEAR_ON_EXIT, on) } })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Manage Personal Data", "Clear data, whitelist, reset", icon = R.drawable.ic_settings) { showPersonalDataDialog(p) })
        container.addView(card)
    }

    private fun buildDeveloper(p: Preferences) {
        container.addView(SettingsUi.sectionHeader(this, "Developer"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.row(
                this, "Developer on Telegram",
                "Updates, feedback and support",
                value = "@mexopro", icon = R.drawable.ic_heart
            ) {
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/mexopro"))
                    )
                } catch (_: Exception) {
                    toast("Could not open Telegram link")
                }
            })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Mexo Browser",
                "Made by Mexo",
                value = "v${BuildConfig.VERSION_NAME}", icon = R.drawable.ic_logo
            ) { showAboutDialog() })
        container.addView(card)
    }

    private fun buildAbout(p: Preferences) {
        container.addView(SettingsUi.sectionHeader(this, "About"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.row(
                this, "Set Mexo as Default Browser",
                value = if (DefaultBrowser.isDefault(this)) "Default ✓" else null, icon = R.drawable.ic_globe
            ) { DefaultBrowser.request(this) })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Notifications", icon = R.drawable.ic_info) {
            try {
                val intent = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName)
                startActivity(intent)
            } catch (_: Exception) {
                toast("Notification settings not available")
            }
        })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Invite Friends", icon = R.drawable.ic_heart) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Try Mexo Browser — a free Android browser with a built-in ad & tracker " +
                        "blocker, private tabs and no ads or tracking. Package: $packageName"
                )
            }
            startActivity(Intent.createChooser(send, "Invite friends"))
        })
        card.addView(SettingsUi.divider(this))
        val stars = SettingsStore.int(p, SettingsStore.Keys.RATE_STARS, 0)
        card.addView(
            SettingsUi.row(
                this, "Rate Us",
                value = if (stars > 0) "You rated $stars★" else null, icon = R.drawable.ic_star
            ) { showRateDialog() })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "About", icon = R.drawable.ic_info) { showAboutDialog() })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Feedback", icon = R.drawable.ic_search) { showFeedbackDialog() })
        container.addView(card)
    }

    private fun buildAdvanced(p: Preferences) {
        container.addView(SettingsUi.sectionHeader(this, "Advanced"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.switchRow(
                this, "JavaScript",
                "Needed by most websites; turning off breaks many pages",
                SettingsStore.bool(p, SettingsStore.Keys.JAVASCRIPT, true), icon = R.drawable.ic_puzzle
            ) { on -> setAndRebuild { settings.set(SettingsStore.Keys.JAVASCRIPT, on) } })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Desktop mode by default",
                "New tabs request desktop sites",
                SettingsStore.bool(p, SettingsStore.Keys.DESKTOP_DEFAULT, false), icon = R.drawable.ic_globe
            ) { on -> setAndRebuild { settings.set(SettingsStore.Keys.DESKTOP_DEFAULT, on) } })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Website permissions", "Camera, mic and location choices are remembered per site", icon = R.drawable.ic_lock) {
            showWebsitePermissionsDialog()
        })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Filter management", "Update EasyList / EasyPrivacy", icon = R.drawable.ic_shield) {
            startActivity(Intent(this, PrivacyGuardActivity::class.java))
        })
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Debug information", icon = R.drawable.ic_info) { showDebugDialog() })
        container.addView(card)
    }

    // ------------------------------------------------------------------ dialogs: General

    private fun showSearchEngineDialog(p: Preferences) {
        val engines = SearchEngine.entries
        val currentId = SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google")
        val checked = engines.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        val suggestionsOn = SettingsStore.bool(p, SettingsStore.Keys.SUGGESTIONS, true)
        AlertDialog.Builder(this)
            .setTitle("Search engine")
            .setSingleChoiceItems(engines.map { it.label }.toTypedArray(), checked) { dialog, which ->
                val engine = engines[which]
                dialog.dismiss()
                if (engine == SearchEngine.CUSTOM) {
                    showCustomSearchDialog(p)
                } else {
                    setAndRebuild { settings.set(SettingsStore.Keys.SEARCH_ENGINE, engine.id) }
                }
            }
            .setNeutralButton(if (suggestionsOn) "Suggestions: ON" else "Suggestions: OFF") { _, _ ->
                setAndRebuild { settings.set(SettingsStore.Keys.SUGGESTIONS, !suggestionsOn) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCustomSearchDialog(p: Preferences) {
        val input = EditText(this).apply {
            hint = "https://example.com/search?q=%s"
            setText(SettingsStore.str(p, SettingsStore.Keys.CUSTOM_SEARCH_URL, ""))
            setPadding(48, 24, 48, 8)
        }
        AlertDialog.Builder(this)
            .setTitle("Custom search URL (use %s for the query)")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val url = input.text.toString().trim()
                setAndRebuild {
                    settings.set(SettingsStore.Keys.CUSTOM_SEARCH_URL, url)
                    settings.set(SettingsStore.Keys.SEARCH_ENGINE, SearchEngine.CUSTOM.id)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAppearanceDialog(p: Preferences) {
        val theme = SettingsStore.str(p, SettingsStore.Keys.THEME_MODE, "system")
        val accent = ThemeHelper.currentAccent(this)
        val zoom = SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100)
        val items = arrayOf(
            "Theme: ${theme.replaceFirstChar { it.uppercase() }}",
            "Accent colour: ${accent.replaceFirstChar { it.uppercase() }}",
            "Website text size: $zoom%",
            "Address bar position: ${if (SettingsStore.bool(p, SettingsStore.Keys.ADDRESS_AT_BOTTOM, false)) "Bottom" else "Top"}",
            "Homepage wallpaper: ${if (SettingsStore.str(p, SettingsStore.Keys.HOME_BG_URI, "").isBlank()) "None" else "Custom photo"}",
            "Darken websites: ${if (SettingsStore.bool(p, SettingsStore.Keys.DARKEN_WEB, false)) "ON" else "OFF"} (Android 13+)"
        )
        AlertDialog.Builder(this)
            .setTitle("Appearance")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showThemeDialog(p)
                    1 -> showAccentDialog(p)
                    2 -> showTextSizeDialog(p)
                    3 -> {
                        val now = SettingsStore.bool(p, SettingsStore.Keys.ADDRESS_AT_BOTTOM, false)
                        setAndRebuild { settings.set(SettingsStore.Keys.ADDRESS_AT_BOTTOM, !now) }
                    }
                    4 -> showWallpaperDialog(p)
                    5 -> {
                        val now = SettingsStore.bool(p, SettingsStore.Keys.DARKEN_WEB, false)
                        setAndRebuild { settings.set(SettingsStore.Keys.DARKEN_WEB, !now) }
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showThemeDialog(p: Preferences) {
        val options = arrayOf("System", "Light", "Dark")
        val ids = arrayOf("system", "light", "dark")
        val current = SettingsStore.str(p, SettingsStore.Keys.THEME_MODE, "system")
        AlertDialog.Builder(this)
            .setTitle("Theme")
            .setSingleChoiceItems(options, ids.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                when (ids[which]) {
                    "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                    "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                    else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
                }
                setAndRebuild { settings.set(SettingsStore.Keys.THEME_MODE, ids[which]) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAccentDialog(p: Preferences) {
        val options = arrayOf("Pink", "Purple", "Blue", "Green", "Orange")
        val ids = arrayOf("pink", "purple", "blue", "green", "orange")
        val current = ThemeHelper.currentAccent(this)
        AlertDialog.Builder(this)
            .setTitle("Accent colour")
            .setSingleChoiceItems(options, ids.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                val accent = ids[which]
                ThemeHelper.mirrorAccent(this, accent)
                setAndRebuild {
                    settings.set(SettingsStore.Keys.ACCENT, accent)
                }
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTextSizeDialog(p: Preferences) {
        val zoom = SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 32, 56, 8)
        }
        val label = TextView(this).apply { text = "$zoom%"; textSize = 16f }
        val seek = SeekBar(this).apply {
            max = 100 // 50% .. 150%
            progress = (zoom - 50).coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    label.text = "${value + 50}%"
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(label)
        layout.addView(seek)
        AlertDialog.Builder(this)
            .setTitle("Website text size")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                setAndRebuild { settings.set(SettingsStore.Keys.TEXT_ZOOM, seek.progress + 50) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWallpaperDialog(p: Preferences) {
        val has = SettingsStore.str(p, SettingsStore.Keys.HOME_BG_URI, "").isNotBlank()
        val items = if (has) arrayOf("Choose a photo", "Remove wallpaper") else arrayOf("Choose a photo")
        AlertDialog.Builder(this)
            .setTitle("Homepage wallpaper")
            .setItems(items) { _, which ->
                if (which == 0) bgPicker.launch(arrayOf("image/*"))
                else setAndRebuild { settings.set(SettingsStore.Keys.HOME_BG_URI, "") }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVideoDialog(p: Preferences) {
        val autoplay = SettingsStore.bool(p, SettingsStore.Keys.MEDIA_AUTOPLAY, true)
        val pip = SettingsStore.bool(p, SettingsStore.Keys.PIP_ENABLED, false)
        val orientation = SettingsStore.str(p, SettingsStore.Keys.FS_ORIENTATION, "sensor")
        val items = arrayOf(
            "Media autoplay: ${if (autoplay) "ON" else "OFF"}",
            "Picture-in-picture: ${if (pip) "ON" else "OFF"}",
            "Full-screen video orientation: ${orientation.replaceFirstChar { it.uppercase() }}"
        )
        AlertDialog.Builder(this)
            .setTitle("Video Options")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> setAndRebuild { settings.set(SettingsStore.Keys.MEDIA_AUTOPLAY, !autoplay) }
                    1 -> setAndRebuild { settings.set(SettingsStore.Keys.PIP_ENABLED, !pip) }
                    2 -> showOrientationDialog(p)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showOrientationDialog(p: Preferences) {
        val options = arrayOf("Sensor (auto)", "Landscape", "Portrait")
        val ids = arrayOf("sensor", "landscape", "portrait")
        val current = SettingsStore.str(p, SettingsStore.Keys.FS_ORIENTATION, "sensor")
        AlertDialog.Builder(this)
            .setTitle("Full-screen video orientation")
            .setSingleChoiceItems(options, ids.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                setAndRebuild { settings.set(SettingsStore.Keys.FS_ORIENTATION, ids[which]) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDownloadDialog(p: Preferences) {
        val notify = SettingsStore.bool(p, SettingsStore.Keys.DOWNLOAD_NOTIFY, true)
        val external = SettingsStore.bool(p, SettingsStore.Keys.EXTERNAL_DOWNLOAD, false)
        val items = arrayOf(
            "Download notifications: ${if (notify) "ON" else "OFF"}",
            "External download manager: ${if (external) "ON" else "OFF"}",
            "Open Downloads",
            "Files go to: Download/MexoBrowser (Android DownloadManager folder)"
        )
        AlertDialog.Builder(this)
            .setTitle("Download Settings")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> setAndRebuild { settings.set(SettingsStore.Keys.DOWNLOAD_NOTIFY, !notify) }
                    1 -> setAndRebuild { settings.set(SettingsStore.Keys.EXTERNAL_DOWNLOAD, !external) }
                    2 -> startActivity(Intent(this, DownloadsActivity::class.java))
                    else -> Unit
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAccessibilityDialog(p: Preferences) {
        val zoom = SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100)
        val zoomControls = SettingsStore.bool(p, SettingsStore.Keys.ZOOM_CONTROLS, true)
        val items = arrayOf(
            "Website text size: $zoom%",
            "Pinch-to-zoom controls: ${if (zoomControls) "ON" else "OFF"}"
        )
        AlertDialog.Builder(this)
            .setTitle("Accessibility")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showTextSizeDialog(p)
                    1 -> setAndRebuild { settings.set(SettingsStore.Keys.ZOOM_CONTROLS, !zoomControls) }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showHomepageDialog(p: Preferences) {
        val current = SettingsStore.str(p, SettingsStore.Keys.HOMEPAGE_URL, "")
        val input = EditText(this).apply {
            hint = "Leave empty for Mexo Home, or type a URL"
            setText(current)
            setPadding(48, 24, 48, 8)
        }
        AlertDialog.Builder(this)
            .setTitle("Homepage")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                var url = input.text.toString().trim()
                if (url.isNotEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) {
                    url = "https://$url"
                }
                setAndRebuild { settings.set(SettingsStore.Keys.HOMEPAGE_URL, url) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showStartupDialog(p: Preferences) {
        val options = arrayOf("Restore previous tabs", "Open homepage")
        val ids = arrayOf("restore", "home")
        val current = SettingsStore.str(p, SettingsStore.Keys.STARTUP_BEHAVIOR, "restore")
        AlertDialog.Builder(this)
            .setTitle("Startup")
            .setSingleChoiceItems(options, ids.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                setAndRebuild { settings.set(SettingsStore.Keys.STARTUP_BEHAVIOR, ids[which]) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ dialogs: Privacy / About

    private fun showPersonalDataDialog(p: Preferences) {
        val items = arrayOf("Clear browsing data", "Site whitelist (Privacy Guard)", "Reset all settings")
        AlertDialog.Builder(this)
            .setTitle("Manage Personal Data")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showClearDataDialog()
                    1 -> startActivity(Intent(this, PrivacyGuardActivity::class.java))
                    2 -> {
                        AlertDialog.Builder(this)
                            .setTitle("Reset all settings?")
                            .setMessage("Settings return to defaults. Bookmarks and history are kept.")
                            .setPositiveButton("Reset") { _, _ ->
                                lifecycleScope.launch {
                                    settings.resetAll()
                                    toast("Settings reset")
                                    current = settings.prefs.first()
                                    buildUi(current!!)
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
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
                if (checked[2] || checked[3]) {
                    try {
                        val throwaway = WebView(this)
                        throwaway.clearCache(true)
                        throwaway.destroy()
                    } catch (_: Exception) {
                    }
                }
                if (checked[3]) WebStorage.getInstance().deleteAllData()
                toast("Browsing data cleared")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRateDialog() {
        val options = arrayOf("1★", "2★", "3★", "4★", "5★")
        AlertDialog.Builder(this)
            .setTitle("Rate Mexo Browser")
            .setItems(options) { _, which ->
                val stars = which + 1
                setAndRebuild { settings.set(SettingsStore.Keys.RATE_STARS, stars) }
                toast("Thanks for rating $stars★")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("Mexo Browser")
            .setMessage(
                "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                    "Package: $packageName\n\n" +
                    "A free, private Android browser: multi-layer ad & tracker blocking " +
                    "(EasyList + EasyPrivacy), private tabs, no ads, no analytics, no tracking."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showFeedbackDialog() {
        val input = EditText(this).apply {
            hint = "Write your feedback…"
            minLines = 3
            setPadding(48, 24, 48, 8)
        }
        AlertDialog.Builder(this)
            .setTitle("Feedback")
            .setView(input)
            .setPositiveButton("Send via…") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) {
                    toast("Write something first")
                    return@setPositiveButton
                }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Mexo Browser feedback")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(send, "Send feedback"))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWebsitePermissionsDialog() {
        val items = arrayOf(
            "Clear remembered site permissions",
            "Manage app permissions (Android settings)"
        )
        AlertDialog.Builder(this)
            .setTitle("Website permissions")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> setAndRebuild {
                        settings.set(SettingsStore.Keys.SITE_PERMISSIONS_JSON, "")
                        toast("Remembered site permissions cleared")
                    }
                    1 -> try {
                        startActivity(
                            Intent(
                                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Exception) {
                        toast("App settings not available")
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showDebugDialog() {
        val webViewPkg = try {
            WebView.getCurrentWebViewPackage()?.packageName ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
        AlertDialog.Builder(this)
            .setTitle("Debug information")
            .setMessage(
                "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                    "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                    "Device: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                    "WebView package: $webViewPkg\n" +
                    "EasyList rules: ${com.mexo.browser.core.AdBlocker.engine.adsList.ruleCount}\n" +
                    "EasyPrivacy rules: ${com.mexo.browser.core.AdBlocker.engine.privacyList.ruleCount}"
            )
            .setPositiveButton("OK", null)
            .show()
    }
}

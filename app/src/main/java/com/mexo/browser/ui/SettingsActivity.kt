package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.mexo.browser.core.AdBlocker
import com.mexo.browser.data.BrowserDatabase
import com.mexo.browser.data.SearchEngine
import com.mexo.browser.data.SettingsStore
import com.mexo.browser.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: SettingsStore
    private lateinit var container: LinearLayout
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
                    Toast.makeText(this@SettingsActivity, "Homepage background set", Toast.LENGTH_SHORT).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
        settings = SettingsStore(this)
        container = binding.settingsContainer

        lifecycleScope.launch {
            current = settings.prefs.first()
            buildUi(current!!)
        }
    }

    // ------------------------------------------------------------------ UI building

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun section(title: String) {
        val tv = TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(0xFF7C4DFF.toInt())
            setPadding(dp(20), dp(22), dp(20), dp(6))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        container.addView(tv)
    }

    private fun switchRow(
        title: String,
        subtitle: String?,
        key: Preferences.Key<Boolean>,
        default: Boolean,
        onChanged: ((Boolean) -> Unit)? = null
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(20), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply { text = title; textSize = 16f })
        if (subtitle != null) {
            texts.addView(TextView(this).apply {
                text = subtitle; textSize = 13f; alpha = 0.65f
            })
        }
        val sw = MaterialSwitch(this).apply {
            isChecked = SettingsStore.bool(current!!, key, default)
            setOnCheckedChangeListener { _, checked ->
                lifecycleScope.launch { settings.set(key, checked) }
                onChanged?.invoke(checked)
            }
        }
        row.addView(texts)
        row.addView(sw)
        container.addView(row)
    }

    private fun actionRow(title: String, subtitle: String?, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(TextView(this).apply { text = title; textSize = 16f })
        if (subtitle != null) {
            row.addView(TextView(this).apply {
                text = subtitle; textSize = 13f; alpha = 0.65f
            })
        }
        container.addView(row)
    }

    private fun choiceRow(
        title: String,
        key: Preferences.Key<String>,
        options: List<Pair<String, String>>, // value -> label
        default: String,
        onChosen: ((String) -> Unit)? = null
    ) {
        val currentValue = SettingsStore.str(current!!, key, default)
        val currentLabel = options.firstOrNull { it.first == currentValue }?.second ?: currentValue
        actionRow(title, currentLabel) {
            val labels = options.map { it.second }.toTypedArray()
            val checkedIdx = options.indexOfFirst { it.first == currentValue }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                    val value = options[which].first
                    lifecycleScope.launch { settings.set(key, value) }
                    onChosen?.invoke(value)
                    dialog.dismiss()
                    rebuild()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun rebuild() {
        lifecycleScope.launch {
            current = settings.prefs.first()
            container.removeAllViews()
            buildUi(current!!)
        }
    }

    // ------------------------------------------------------------------ sections

    private fun buildUi(p: Preferences) {
        val engine = SearchEngine.fromId(SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google"))

        section("General")
        choiceRow(
            "Default search engine", SettingsStore.Keys.SEARCH_ENGINE,
            SearchEngine.entries.map { it.id to it.label }, "google"
        ) { rebuild() }
        if (engine == SearchEngine.CUSTOM) {
            actionRow("Custom search URL", SettingsStore.str(p, SettingsStore.Keys.CUSTOM_SEARCH_URL, "")
                .ifBlank { "Use %s where the query goes" }) { editCustomSearchUrl() }
        }
        choiceRow(
            "Theme", SettingsStore.Keys.THEME_MODE,
            listOf("system" to "System default", "light" to "Light", "dark" to "Dark"),
            "system"
        ) { value ->
            when (value) {
                "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            }
        }
        actionRow("Language", "Follows your phone language") {
            Toast.makeText(this, "Mexo Browser uses your phone's language", Toast.LENGTH_SHORT).show()
        }
        actionRow("Homepage", "Mexo home page with your shortcuts, recent sites and news") {
            Toast.makeText(this, "The home page opens on every new tab", Toast.LENGTH_SHORT).show()
        }

        section("Privacy")
        switchRow(
            "Ad blocker", "Blocks known ad and tracking domains",
            SettingsStore.Keys.AD_BLOCK, true
        ) { checked -> AdBlocker.enabled = checked }
        actionRow(
            "Update block lists",
            "Downloads a fresh domain list (currently ${AdBlocker.extraCount()} extra domains)"
        ) { updateBlockList() }
        actionRow("Ads blocked so far", "${(p[SettingsStore.Keys.BLOCKED_COUNT] ?: 0L)} requests") {
            lifecycleScope.launch {
                settings.resetBlockedCount()
                Toast.makeText(this@SettingsActivity, "Counter reset", Toast.LENGTH_SHORT).show()
                rebuild()
            }
        }
        actionRow("Ad-block whitelist", manageWhitelistSubtitle(p)) { manageWhitelist() }
        switchRow(
            "Do Not Track", "Asks websites not to track you (sites may ignore it)",
            SettingsStore.Keys.DNT, false
        )
        switchRow(
            "Search suggestions", "Shows suggestions while typing (sends keystrokes to your search engine)",
            SettingsStore.Keys.SUGGESTIONS, true
        )
        switchRow(
            "App lock", "Require fingerprint / PIN when the app opens",
            SettingsStore.Keys.BIOMETRIC_LOCK, false
        )
        actionRow("Clear browsing data", "History, cookies, cache and site data") {
            showClearDataDialog()
        }

        section("Appearance")
        switchRow(
            "Address bar at bottom", "Moves the address bar above the bottom toolbar",
            SettingsStore.Keys.ADDRESS_AT_BOTTOM, false
        )
        actionRow("Homepage background", "Pick a photo for the home page") {
            bgPicker.launch(arrayOf("image/*"))
        }
        actionRow("Remove homepage background", null) {
            lifecycleScope.launch {
                settings.set(SettingsStore.Keys.HOME_BG_URI, "")
                Toast.makeText(this@SettingsActivity, "Background removed", Toast.LENGTH_SHORT).show()
            }
        }
        actionRow(
            "Website text size",
            "${SettingsStore.int(p, SettingsStore.Keys.TEXT_ZOOM, 100)}%"
        ) { editTextZoom() }
        switchRow(
            "Trending news on home page", "Headlines from Google News (free RSS)",
            SettingsStore.Keys.NEWS, true
        )

        section("Downloads")
        switchRow(
            "Download notifications", "Show a notification when a download finishes",
            SettingsStore.Keys.DOWNLOAD_NOTIFY, true
        )
        actionRow("Download location", "Internal storage / Download / MexoBrowser") {
            Toast.makeText(this, "Files are saved to Download/MexoBrowser", Toast.LENGTH_LONG).show()
        }
        actionRow("Open download manager", null) {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }

        section("Advanced")
        switchRow(
            "JavaScript", "Most websites need this on",
            SettingsStore.Keys.JAVASCRIPT, true
        )
        switchRow(
            "Desktop mode by default", "New tabs request desktop websites",
            SettingsStore.Keys.DESKTOP_DEFAULT, false
        )
        actionRow("Website permissions", "Camera, microphone and location are asked per site, every time") {
            Toast.makeText(this, "Mexo Browser asks before granting any site permission", Toast.LENGTH_LONG).show()
        }
        actionRow("Reset browser settings", "Restores every setting to its default") {
            AlertDialog.Builder(this)
                .setTitle("Reset settings?")
                .setMessage("Bookmarks and history are not deleted.")
                .setPositiveButton("Reset") { _, _ ->
                    lifecycleScope.launch {
                        settings.resetAll()
                        AdBlocker.enabled = true
                        Toast.makeText(this@SettingsActivity, "Settings reset", Toast.LENGTH_SHORT).show()
                        rebuild()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        actionRow("About", "Mexo Browser 1.0 • Free forever • No ads, no trackers") {
            Toast.makeText(this, "Made with ❤ by Mexo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showClearDataDialog() {
        val choices = arrayOf("Browsing history", "Cookies", "Cache", "All website data")
        val checked = booleanArrayOf(true, true, true, false)
        AlertDialog.Builder(this)
            .setTitle("Clear browsing data")
            .setMultiChoiceItems(choices, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Clear") { _, _ ->
                if (checked[0]) {
                    lifecycleScope.launch { BrowserDatabase.get(this@SettingsActivity).historyDao().clearAll() }
                }
                if (checked[1] || checked[3]) CookieManager.getInstance().removeAllCookies(null)
                if (checked[2] || checked[3]) {
                    // The WebView HTTP cache is per-app; clearing via a throwaway WebView clears it.
                    val wv = WebView(this)
                    wv.clearCache(true)
                    wv.destroy()
                }
                if (checked[3]) WebStorage.getInstance().deleteAllData()
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun manageWhitelistSubtitle(p: Preferences): String {
        val hosts = p[SettingsStore.Keys.WHITELIST] ?: emptySet()
        return if (hosts.isEmpty()) "No sites whitelisted" else "${hosts.size} site(s): ${hosts.joinToString(", ")}"
    }

    private fun manageWhitelist() {
        lifecycleScope.launch {
            val hosts = (settings.prefs.first()[SettingsStore.Keys.WHITELIST] ?: emptySet()).sorted()
            if (hosts.isEmpty()) {
                Toast.makeText(this@SettingsActivity, "No whitelisted sites. Use the browser menu on a site to pause ad blocking there.", Toast.LENGTH_LONG).show()
                return@launch
            }
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle("Whitelisted sites (tap to remove)")
                .setItems(hosts.toTypedArray()) { _, which ->
                    lifecycleScope.launch {
                        val updated = (settings.prefs.first()[SettingsStore.Keys.WHITELIST]
                            ?: emptySet()) - hosts[which]
                        settings.setWhitelist(updated)
                        AdBlocker.whitelist = updated
                        rebuild()
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun editCustomSearchUrl() {
        val input = EditText(this).apply {
            hint = "https://example.com/search?q=%s"
            setText(SettingsStore.str(current!!, SettingsStore.Keys.CUSTOM_SEARCH_URL, ""))
        }
        AlertDialog.Builder(this)
            .setTitle("Custom search URL")
            .setMessage("Use %s where the search text should go.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.CUSTOM_SEARCH_URL, input.text.toString().trim())
                    rebuild()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editTextZoom() {
        val currentZoom = SettingsStore.int(current!!, SettingsStore.Keys.TEXT_ZOOM, 100)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(8))
        }
        val label = TextView(this).apply { text = "$currentZoom%" }
        val seek = SeekBar(this).apply {
            max = 150 // 50..200
            progress = currentZoom - 50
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
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.TEXT_ZOOM, seek.progress + 50)
                    Toast.makeText(this@SettingsActivity, "Text size updated", Toast.LENGTH_SHORT).show()
                    rebuild()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Downloads a maintained, plain-text domain block list (yoyo.org ad servers list). */
    private fun updateBlockList() {
        Toast.makeText(this, "Updating block list…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val conn = URL(
                        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0"
                    ).openConnection()
                    conn.connectTimeout = 10000
                    conn.readTimeout = 15000
                    val lines = conn.getInputStream().bufferedReader().readLines()
                    AdBlocker.saveExtra(this@SettingsActivity, lines)
                } catch (e: Exception) {
                    -1
                }
            }
            if (result >= 0) {
                settings.set(SettingsStore.Keys.BLOCKLIST_EXTRA_COUNT, result)
                Toast.makeText(this@SettingsActivity, "Block list updated: $result domains", Toast.LENGTH_LONG).show()
                rebuild()
            } else {
                Toast.makeText(this@SettingsActivity, "Update failed. Check your connection.", Toast.LENGTH_LONG).show()
            }
        }
    }
}

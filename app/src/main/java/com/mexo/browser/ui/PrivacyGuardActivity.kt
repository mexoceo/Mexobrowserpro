package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
import com.mexo.browser.R
import com.mexo.browser.core.AdBlocker
import com.mexo.browser.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * Privacy Guard, Quetta-style: a "PRIVACY CONTROL" card whose rows open
 * focused sub-pages (ads & trackers, scripts, cookies, site settings,
 * advanced). Every switch is real, and the blocked-request statistics —
 * counted only from requests the filter engine actually blocked — stay
 * visible on the main page.
 */
class PrivacyGuardActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore
    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var root: LinearLayout
    private lateinit var titleBar: LinearLayout
    private var page = PAGE_MAIN

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        AdBlocker.init(this)
        root = SettingsUi.column(this)
        titleBar = SettingsUi.column(this)
        val outer = SettingsUi.column(this)
        outer.addView(titleBar)
        outer.addView(SettingsUi.scrollRoot(this, root))
        setContentView(outer)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page != PAGE_MAIN) {
                    page = PAGE_MAIN
                    rebuild()
                } else {
                    finish()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun goTo(newPage: String) {
        page = newPage
        rebuild()
    }

    private fun rebuild() {
        lifecycleScope.launch {
            val p = settings.prefs.first()
            val title = when (page) {
                PAGE_ADS -> "Ads & Trackers Blocker"
                PAGE_SCRIPT -> "Script Control"
                PAGE_COOKIES -> "Cookie Management"
                PAGE_SITES -> "Site Settings"
                PAGE_ADVANCED -> "Advanced"
                else -> "Privacy Guard"
            }
            titleBar.removeAllViews()
            titleBar.addView(SettingsUi.topBar(this@PrivacyGuardActivity, title) {
                if (page != PAGE_MAIN) goTo(PAGE_MAIN) else finish()
            })
            root.removeAllViews()
            when (page) {
                PAGE_ADS -> buildAdsPage(p)
                PAGE_SCRIPT -> buildScriptPage(p)
                PAGE_COOKIES -> buildCookiesPage(p)
                PAGE_SITES -> buildSitesPage(p)
                PAGE_ADVANCED -> buildAdvancedPage(p)
                else -> buildMainPage(p)
            }
        }
    }

    // ------------------------------------------------------------ main page

    private fun buildMainPage(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "PRIVACY CONTROL"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.row(
                this, "Ads & Trackers Blocker",
                subtitle = "Block ads and trackers with EasyList + EasyPrivacy",
                icon = R.drawable.ic_block,
                value = onOff(
                    SettingsStore.bool(p, SettingsStore.Keys.AD_BLOCK, true) ||
                        SettingsStore.bool(p, SettingsStore.Keys.TRACKER_PROTECTION, true)
                )
            ) { goTo(PAGE_ADS) }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Always Use HTTPS",
                "Upgrade insecure HTTP pages to HTTPS when possible",
                SettingsStore.bool(p, SettingsStore.Keys.HTTPS_UPGRADE, true),
                icon = R.drawable.ic_lock
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.HTTPS_UPGRADE, on) }
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Do Not Track",
                "Ask websites not to track you (sites may ignore it)",
                SettingsStore.bool(p, SettingsStore.Keys.DNT, false),
                icon = R.drawable.ic_shield
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.DNT, on) }
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Script Control",
                subtitle = "JavaScript on or off",
                icon = R.drawable.ic_code,
                value = onOff(SettingsStore.bool(p, SettingsStore.Keys.JAVASCRIPT, true))
            ) { goTo(PAGE_SCRIPT) }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Cookie Management",
                subtitle = "Block cookies and third-party cookies",
                icon = R.drawable.ic_cookie
            ) { goTo(PAGE_COOKIES) }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Stop App Redirects",
                "Pages cannot bounce you into other apps (tel:, market:, intent: links)",
                SettingsStore.bool(p, SettingsStore.Keys.STOP_APP_REDIRECTS, false),
                icon = R.drawable.ic_external
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.STOP_APP_REDIRECTS, on) }
                Toast.makeText(this, "Applied to all open tabs", Toast.LENGTH_SHORT).show()
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Site Settings",
                subtitle = "Remembered per-site permissions",
                icon = R.drawable.ic_globe
            ) { goTo(PAGE_SITES) }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Advanced",
                subtitle = "Desktop mode, suggestions, filter lists, data",
                icon = R.drawable.ic_settings
            ) { goTo(PAGE_ADVANCED) }
        )
        root.addView(card)

        buildStats(p)

        root.addView(SettingsUi.sectionHeader(this, "PRIVATE BROWSING"))
        val privateCard = SettingsUi.card(this)
        privateCard.addView(
            SettingsUi.row(
                this, "Open a private tab",
                "Private tabs keep no history, cache or form data",
                icon = R.drawable.ic_lock
            ) {
                val intent = Intent(this, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_PRIVATE, true)
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(intent)
                finish()
            }
        )
        root.addView(privateCard)
    }

    private fun onOff(on: Boolean) = if (on) "On" else "Off"

    private fun buildStats(p: Preferences) {
        val total = p[SettingsStore.Keys.BLOCKED_COUNT] ?: 0L
        val trackers = p[SettingsStore.Keys.TRACKERS_BLOCKED] ?: 0L
        root.addView(SettingsUi.sectionHeader(this, "BLOCKED SO FAR"))
        val card = SettingsUi.card(this)
        card.addView(SettingsUi.row(this, "Total requests blocked", value = total.toString()))
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Trackers blocked", value = trackers.toString()))
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Ads blocked",
                value = (total - trackers).coerceAtLeast(0).toString()
            )
        )
        val topSites = topSites(p)
        if (topSites.isNotEmpty()) {
            card.addView(SettingsUi.divider(this))
            card.addView(SettingsUi.noteText(this, "Most protected sites:"))
            topSites.forEach { (host, count) ->
                card.addView(SettingsUi.row(this, host, value = "$count blocked"))
            }
        }
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Reset statistics") {
            lifecycleScope.launch {
                settings.resetBlockedCount()
                settings.set(SettingsStore.Keys.TRACKERS_BLOCKED, 0L)
                settings.set(SettingsStore.Keys.STATS_JSON, "")
                Toast.makeText(this@PrivacyGuardActivity, "Statistics reset", Toast.LENGTH_SHORT)
                    .show()
                rebuild()
            }
        })
        root.addView(card)
        root.addView(
            SettingsUi.noteText(
                this,
                "Only requests the filter engine actually blocked are counted. Ads served " +
                    "from a site's own domain (for example most YouTube ads) cannot be " +
                    "blocked by any rule-based blocker."
            )
        )
    }

    private fun topSites(p: Preferences): List<Pair<String, Long>> {
        val json = SettingsStore.str(p, SettingsStore.Keys.STATS_JSON, "")
        if (json.isBlank()) return emptyList()
        return try {
            val obj = JSONObject(json)
            val list = mutableListOf<Pair<String, Long>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                list.add(k to obj.optLong(k))
            }
            list.sortedByDescending { it.second }.take(5)
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ------------------------------------------------------------ sub-pages

    private fun buildAdsPage(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "ADS & TRACKERS"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.switchRow(
                this, "Ad blocker",
                "Blocks ads using EasyList filter rules",
                SettingsStore.bool(p, SettingsStore.Keys.AD_BLOCK, true),
                icon = R.drawable.ic_block
            ) { on ->
                AdBlocker.enabled = on
                lifecycleScope.launch { settings.set(SettingsStore.Keys.AD_BLOCK, on) }
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Tracker protection",
                "Blocks known trackers using EasyPrivacy rules",
                SettingsStore.bool(p, SettingsStore.Keys.TRACKER_PROTECTION, true),
                icon = R.drawable.ic_shield
            ) { on ->
                AdBlocker.trackerProtection = on
                lifecycleScope.launch { settings.set(SettingsStore.Keys.TRACKER_PROTECTION, on) }
            }
        )
        root.addView(card)
        buildFilterLists()
        buildWhitelist(p)
    }

    private fun buildFilterLists() {
        root.addView(SettingsUi.sectionHeader(this, "FILTER LISTS"))
        val card = SettingsUi.card(this)
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        AdBlocker.listInfo(this).forEachIndexed { index, info ->
            if (index > 0) card.addView(SettingsUi.divider(this))
            val updated = when {
                info.updatedAtMillis > 0 -> "Updated " + fmt.format(Date(info.updatedAtMillis))
                else -> "Built-in starter list"
            }
            val version = info.version?.let { " • v$it" } ?: ""
            card.addView(
                SettingsUi.row(this, info.name, "${info.rules} rules$version • $updated")
            )
        }
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.row(
                this, "Update filter lists now",
                "Downloads full EasyList + EasyPrivacy (about 3 MB)"
            ) {
                Toast.makeText(this, "Updating filter lists…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val rules = withContext(Dispatchers.IO) {
                        AdBlocker.updateLists(this@PrivacyGuardActivity)
                    }
                    if (rules >= 0) {
                        Toast.makeText(
                            this@PrivacyGuardActivity,
                            "Filter lists updated: $rules rules", Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Toast.makeText(
                            this@PrivacyGuardActivity,
                            "Update failed. Check your connection.", Toast.LENGTH_LONG
                        ).show()
                    }
                    rebuild()
                }
            }
        )
        root.addView(card)
    }

    private fun buildWhitelist(p: Preferences) {
        val hosts = (p[SettingsStore.Keys.WHITELIST] ?: emptySet()).sorted()
        root.addView(SettingsUi.sectionHeader(this, "WHITELIST (PROTECTION PAUSED)"))
        val card = SettingsUi.card(this)
        if (hosts.isEmpty()) {
            card.addView(
                SettingsUi.noteText(
                    this,
                    "No sites. Pause protection for a site from the browser menu " +
                        "(⋮ → Block ads on this site)."
                )
            )
        } else {
            hosts.forEachIndexed { index, host ->
                if (index > 0) card.addView(SettingsUi.divider(this))
                card.addView(SettingsUi.row(this, host, "Tap to remove from whitelist") {
                    lifecycleScope.launch {
                        val current =
                            settings.prefs.first()[SettingsStore.Keys.WHITELIST] ?: emptySet()
                        settings.setWhitelist(current - host)
                        AdBlocker.whitelist = current - host
                        rebuild()
                    }
                })
            }
        }
        root.addView(card)
    }

    private fun buildScriptPage(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "SCRIPT CONTROL"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.switchRow(
                this, "JavaScript",
                "Off stops scripts on every site. Many sites will not work without it.",
                SettingsStore.bool(p, SettingsStore.Keys.JAVASCRIPT, true),
                icon = R.drawable.ic_code
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.JAVASCRIPT, on) }
                Toast.makeText(this, "Applied to all open tabs", Toast.LENGTH_SHORT).show()
            }
        )
        root.addView(card)
        root.addView(
            SettingsUi.noteText(
                this,
                "Script Control applies to every site. For one site only, use Site Settings " +
                    "for remembered camera, microphone and location choices."
            )
        )
    }

    private fun buildCookiesPage(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "COOKIE MANAGEMENT"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.switchRow(
                this, "Block all cookies",
                "No site can store cookies. Logins will not stick.",
                SettingsStore.bool(p, SettingsStore.Keys.BLOCK_COOKIES, false),
                icon = R.drawable.ic_cookie
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.BLOCK_COOKIES, on) }
                try {
                    CookieManager.getInstance().setAcceptCookie(!on)
                } catch (_: Exception) {
                }
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Allow third-party cookies",
                "Off is more private: sites cannot use cookies set by other sites. " +
                    "Some logins may need it on.",
                SettingsStore.bool(p, SettingsStore.Keys.THIRD_PARTY_COOKIES, false),
                icon = R.drawable.ic_cookie
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.THIRD_PARTY_COOKIES, on) }
                Toast.makeText(this, "Applied to all open tabs", Toast.LENGTH_SHORT).show()
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Clear cookies now", icon = R.drawable.ic_trash) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            Toast.makeText(this, "Cookies cleared", Toast.LENGTH_SHORT).show()
        })
        root.addView(card)
    }

    private fun buildSitesPage(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "REMEMBERED SITE PERMISSIONS"))
        val card = SettingsUi.card(this)
        val entries = sitePermissionEntries(p)
        if (entries.isEmpty()) {
            card.addView(
                SettingsUi.noteText(
                    this,
                    "Nothing remembered yet. When a site asks for camera, microphone or " +
                        "location and you choose \"Remember\", it will appear here."
                )
            )
        } else {
            entries.forEachIndexed { index, (label, key) ->
                if (index > 0) card.addView(SettingsUi.divider(this))
                card.addView(SettingsUi.row(this, label, "Tap to forget this choice") {
                    lifecycleScope.launch {
                        val current = settings.prefs.first()
                        val json = SettingsStore.str(
                            current, SettingsStore.Keys.SITE_PERMISSIONS_JSON, ""
                        )
                        val obj = try {
                            if (json.isBlank()) JSONObject() else JSONObject(json)
                        } catch (_: Exception) {
                            JSONObject()
                        }
                        obj.remove(key)
                        settings.set(SettingsStore.Keys.SITE_PERMISSIONS_JSON, obj.toString())
                        rebuild()
                    }
                })
            }
            card.addView(SettingsUi.divider(this))
            card.addView(SettingsUi.row(this, "Forget all site permissions") {
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.SITE_PERMISSIONS_JSON, "")
                    rebuild()
                }
            })
        }
        root.addView(card)

        root.addView(SettingsUi.sectionHeader(this, "APP PERMISSIONS"))
        val appCard = SettingsUi.card(this)
        appCard.addView(
            SettingsUi.row(
                this, "Android app settings",
                "Camera, microphone and location permissions for Mexo Browser",
                icon = R.drawable.ic_settings,
                trailingIcon = R.drawable.ic_external
            ) {
                try {
                    startActivity(
                        Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:$packageName"))
                    )
                } catch (_: Exception) {
                    Toast.makeText(this, "Could not open app settings", Toast.LENGTH_SHORT).show()
                }
            }
        )
        root.addView(appCard)
    }

    /** "origin|kind" -> allowed, rendered as readable rows. */
    private fun sitePermissionEntries(p: Preferences): List<Pair<String, String>> {
        val json = SettingsStore.str(p, SettingsStore.Keys.SITE_PERMISSIONS_JSON, "")
        if (json.isBlank()) return emptyList()
        return try {
            val obj = JSONObject(json)
            val list = mutableListOf<Pair<String, String>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val parts = k.split("|", limit = 2)
                val origin = parts.getOrElse(0) { k }
                    .removePrefix("https://").removePrefix("http://").trimEnd('/')
                val kind = parts.getOrElse(1) { "permission" }
                    .replaceFirstChar { it.uppercase() }
                val verdict = if (obj.optBoolean(k)) "Allowed" else "Blocked"
                list.add("$origin — $kind: $verdict" to k)
            }
            list.sortedBy { it.first }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun buildAdvancedPage(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "ADVANCED"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.switchRow(
                this, "Desktop mode by default",
                "New tabs request the desktop version of sites",
                SettingsStore.bool(p, SettingsStore.Keys.DESKTOP_DEFAULT, false),
                icon = R.drawable.ic_globe
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.DESKTOP_DEFAULT, on) }
            }
        )
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Search suggestions",
                "Show suggestions from your search engine while typing",
                SettingsStore.bool(p, SettingsStore.Keys.SUGGESTIONS, true),
                icon = R.drawable.ic_search
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.SUGGESTIONS, on) }
            }
        )
        root.addView(card)

        root.addView(SettingsUi.sectionHeader(this, "BROWSING DATA"))
        val dataCard = SettingsUi.card(this)
        dataCard.addView(
            SettingsUi.row(
                this, "Clear browsing data", "History, cookies, cache and site data",
                icon = R.drawable.ic_trash
            ) { showClearDataDialog() }
        )
        root.addView(dataCard)
        buildFilterLists()
    }

    private fun showClearDataDialog() {
        val choices = arrayOf("Browsing history", "Cookies", "Cache", "All website data")
        val checked = booleanArrayOf(true, true, true, false)
        AlertDialog.Builder(this)
            .setTitle("Clear browsing data")
            .setMultiChoiceItems(choices, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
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
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private const val PAGE_MAIN = "main"
        private const val PAGE_ADS = "ads"
        private const val PAGE_SCRIPT = "script"
        private const val PAGE_COOKIES = "cookies"
        private const val PAGE_SITES = "sites"
        private const val PAGE_ADVANCED = "advanced"
    }
}

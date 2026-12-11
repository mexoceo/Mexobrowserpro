package com.mexo.browser.ui

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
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
 * Privacy Guard: the ad-blocker / tracker-protection dashboard.
 * Every number shown here comes from requests the filter engine actually
 * blocked (counted in MainActivity and persisted in DataStore).
 */
class PrivacyGuardActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore
    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        AdBlocker.init(this)
        root = SettingsUi.column(this)
        val outer = SettingsUi.column(this)
        outer.addView(SettingsUi.topBar(this, "Privacy Guard") { finish() })
        outer.addView(SettingsUi.scrollRoot(this, root))
        setContentView(outer)
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun rebuild() {
        lifecycleScope.launch {
            val p = settings.prefs.first()
            root.removeAllViews()
            buildProtection(p)
            buildStats(p)
            buildFilterLists()
            buildWhitelist(p)
            buildData(p)
        }
    }

    private fun buildProtection(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "Protection"))
        val card = SettingsUi.card(this)
        card.addView(
            SettingsUi.switchRow(
                this, "Ad blocker",
                "Blocks ads using EasyList filter rules",
                SettingsStore.bool(p, SettingsStore.Keys.AD_BLOCK, true)
            ) { on ->
                AdBlocker.enabled = on
                lifecycleScope.launch { settings.set(SettingsStore.Keys.AD_BLOCK, on) }
            })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Tracker protection",
                "Blocks known trackers using EasyPrivacy rules",
                SettingsStore.bool(p, SettingsStore.Keys.TRACKER_PROTECTION, true)
            ) { on ->
                AdBlocker.trackerProtection = on
                lifecycleScope.launch { settings.set(SettingsStore.Keys.TRACKER_PROTECTION, on) }
            })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Allow third-party cookies",
                "Off is more private: sites cannot use cookies set by other sites. Some logins may need it on.",
                SettingsStore.bool(p, SettingsStore.Keys.THIRD_PARTY_COOKIES, false)
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.THIRD_PARTY_COOKIES, on) }
                Toast.makeText(this, "Applied to all open tabs", Toast.LENGTH_SHORT).show()
            })
        card.addView(SettingsUi.divider(this))
        card.addView(
            SettingsUi.switchRow(
                this, "Do Not Track header",
                "Asks websites not to track you (sites may ignore it)",
                SettingsStore.bool(p, SettingsStore.Keys.DNT, false)
            ) { on ->
                lifecycleScope.launch { settings.set(SettingsStore.Keys.DNT, on) }
            })
        root.addView(card)
        root.addView(
            SettingsUi.row(this, "Open a private tab", "Private tabs keep no history, cache or form data") {
                val intent = Intent(this, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_PRIVATE, true)
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(intent)
                finish()
            })
    }

    private fun buildStats(p: Preferences) {
        val total = p[SettingsStore.Keys.BLOCKED_COUNT] ?: 0L
        val trackers = p[SettingsStore.Keys.TRACKERS_BLOCKED] ?: 0L
        root.addView(SettingsUi.sectionHeader(this, "Blocked so far"))
        val card = SettingsUi.card(this)
        card.addView(SettingsUi.row(this, "Total requests blocked", value = total.toString()))
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Trackers blocked", value = trackers.toString()))
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Ads blocked", value = (total - trackers).coerceAtLeast(0).toString()))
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
                Toast.makeText(this@PrivacyGuardActivity, "Statistics reset", Toast.LENGTH_SHORT).show()
                rebuild()
            }
        })
        root.addView(card)
        root.addView(
            SettingsUi.noteText(
                this,
                "Only requests the filter engine actually blocked are counted. Ads served from a " +
                    "site's own domain (for example most YouTube ads) cannot be blocked by any " +
                    "rule-based blocker."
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

    private fun buildFilterLists() {
        root.addView(SettingsUi.sectionHeader(this, "Filter lists"))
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
                SettingsUi.row(
                    this, info.name,
                    "${info.rules} rules$version • $updated"
                )
            )
        }
        card.addView(SettingsUi.divider(this))
        card.addView(SettingsUi.row(this, "Update filter lists now", "Downloads full EasyList + EasyPrivacy (about 3 MB)") {
            Toast.makeText(this, "Updating filter lists…", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val rules = withContext(Dispatchers.IO) { AdBlocker.updateLists(this@PrivacyGuardActivity) }
                if (rules >= 0) {
                    Toast.makeText(this@PrivacyGuardActivity, "Filter lists updated: $rules rules", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@PrivacyGuardActivity, "Update failed. Check your connection.", Toast.LENGTH_LONG).show()
                }
                rebuild()
            }
        })
        root.addView(card)
    }

    private fun buildWhitelist(p: Preferences) {
        val hosts = (p[SettingsStore.Keys.WHITELIST] ?: emptySet()).sorted()
        root.addView(SettingsUi.sectionHeader(this, "Whitelist (protection paused)"))
        val card = SettingsUi.card(this)
        if (hosts.isEmpty()) {
            card.addView(SettingsUi.noteText(this, "No sites. Pause protection for a site from the browser menu (⋮ → Block ads on this site)."))
        } else {
            hosts.forEachIndexed { index, host ->
                if (index > 0) card.addView(SettingsUi.divider(this))
                card.addView(SettingsUi.row(this, host, "Tap to remove from whitelist") {
                    lifecycleScope.launch {
                        val current = settings.prefs.first()[SettingsStore.Keys.WHITELIST] ?: emptySet()
                        settings.setWhitelist(current - host)
                        AdBlocker.whitelist = current - host
                        rebuild()
                    }
                })
            }
        }
        root.addView(card)
    }

    private fun buildData(p: Preferences) {
        root.addView(SettingsUi.sectionHeader(this, "Browsing data"))
        val card = SettingsUi.card(this)
        card.addView(SettingsUi.row(this, "Clear browsing data", "History, cookies, cache and site data") {
            showClearDataDialog()
        })
        root.addView(card)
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
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

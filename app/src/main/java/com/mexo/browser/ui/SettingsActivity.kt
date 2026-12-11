package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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
 * Settings home, Quetta-style grouped cards:
 * GENERAL / PRIVACY & SECURITY / ABOUT / DEVELOPER.
 * Every row is real — sub-screens live in [SettingsSubActivity],
 * Privacy Guard and Extensions have their own screens.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: SettingsStore
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
        settings = SettingsStore(this)
        container = binding.settingsContainer
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { buildUi(settings.prefs.first()) }
    }

    private fun openSub(mode: String) {
        startActivity(
            Intent(this, SettingsSubActivity::class.java)
                .putExtra(SettingsSubActivity.EXTRA_MODE, mode)
        )
    }

    private fun buildUi(p: Preferences) {
        container.removeAllViews()
        val engine = SearchEngine.fromId(
            SettingsStore.str(p, SettingsStore.Keys.SEARCH_ENGINE, "google")
        )
        val theme = when (SettingsStore.str(p, SettingsStore.Keys.THEME_MODE, "system")) {
            "light" -> "Light"
            "dark" -> "Dark"
            else -> "Use Device Theme"
        }

        // ---------------------------------------------------------- GENERAL
        container.addView(SettingsUi.sectionHeader(this, "GENERAL"))
        val general = SettingsUi.card(this)
        general.addView(
            SettingsUi.row(
                this, "Search Engine", value = engine.label, icon = R.drawable.ic_search
            ) { openSub(SettingsSubActivity.MODE_SEARCH_ENGINE) }
        )
        general.addView(SettingsUi.divider(this))
        general.addView(
            SettingsUi.row(
                this, "Appearance", value = theme, icon = R.drawable.ic_sliders
            ) { openSub(SettingsSubActivity.MODE_APPEARANCE) }
        )
        general.addView(SettingsUi.divider(this))
        general.addView(
            SettingsUi.row(
                this, "Extensions", icon = R.drawable.ic_puzzle, chip = "Beta"
            ) { startActivity(Intent(this, ExtensionsActivity::class.java)) }
        )
        general.addView(SettingsUi.divider(this))
        general.addView(
            SettingsUi.row(
                this, "Video Options", icon = R.drawable.ic_video
            ) { openSub(SettingsSubActivity.MODE_VIDEO) }
        )
        general.addView(SettingsUi.divider(this))
        general.addView(
            SettingsUi.row(
                this, "Download Settings", icon = R.drawable.ic_download
            ) { openSub(SettingsSubActivity.MODE_DOWNLOADS) }
        )
        general.addView(SettingsUi.divider(this))
        general.addView(
            SettingsUi.row(
                this, "Accessibility", icon = R.drawable.ic_accessibility
            ) { openSub(SettingsSubActivity.MODE_ACCESSIBILITY) }
        )
        container.addView(general)

        // ------------------------------------------------- PRIVACY & SECURITY
        container.addView(SettingsUi.sectionHeader(this, "PRIVACY & SECURITY"))
        val privacy = SettingsUi.card(this)
        privacy.addView(
            SettingsUi.row(
                this, "Privacy Guard", icon = R.drawable.ic_shield
            ) { startActivity(Intent(this, PrivacyGuardActivity::class.java)) }
        )
        privacy.addView(SettingsUi.divider(this))
        privacy.addView(
            SettingsUi.row(
                this, "Lock Access", icon = R.drawable.ic_lock
            ) { openSub(SettingsSubActivity.MODE_LOCK) }
        )
        privacy.addView(SettingsUi.divider(this))
        privacy.addView(
            SettingsUi.row(
                this, "Manage Personal Data", icon = R.drawable.ic_person
            ) { openSub(SettingsSubActivity.MODE_PERSONAL) }
        )
        container.addView(privacy)

        // ------------------------------------------------------------ ABOUT
        container.addView(SettingsUi.sectionHeader(this, "ABOUT"))
        val about = SettingsUi.card(this)
        about.addView(
            SettingsUi.row(
                this, "Set Mexo As Default Browser",
                subtitle = if (DefaultBrowser.isDefault(this)) "Mexo is your default browser"
                else "Open links in Mexo by default",
                icon = R.drawable.ic_globe
            ) { DefaultBrowser.request(this) }
        )
        about.addView(SettingsUi.divider(this))
        about.addView(
            SettingsUi.row(
                this, "Notifications", icon = R.drawable.ic_bell
            ) { openNotificationSettings() }
        )
        about.addView(SettingsUi.divider(this))
        about.addView(
            SettingsUi.row(
                this, "Invite Friends", icon = R.drawable.ic_share
            ) { inviteFriends() }
        )
        about.addView(SettingsUi.divider(this))
        val stars = SettingsStore.int(p, SettingsStore.Keys.RATE_STARS, 0)
        about.addView(
            SettingsUi.row(
                this, "Rate Us",
                value = if (stars > 0) "★".repeat(stars) else null,
                icon = R.drawable.ic_star
            ) { showRateDialog(stars) }
        )
        about.addView(SettingsUi.divider(this))
        about.addView(
            SettingsUi.row(
                this, "About", value = "Version ${BuildConfig.VERSION_NAME}",
                icon = R.drawable.ic_info
            ) { showAboutDialog() }
        )
        about.addView(SettingsUi.divider(this))
        about.addView(
            SettingsUi.row(
                this, "Feedback", subtitle = "Message the developer on Telegram",
                icon = R.drawable.ic_feedback
            ) { openTelegram() }
        )
        container.addView(about)

        // -------------------------------------------------------- DEVELOPER
        container.addView(SettingsUi.sectionHeader(this, "DEVELOPER"))
        val developer = SettingsUi.card(this)
        developer.addView(
            SettingsUi.row(
                this, "Developer • Telegram: @mexopro",
                subtitle = "Updates, feedback and support",
                icon = R.drawable.ic_feedback,
                trailingIcon = R.drawable.ic_external
            ) { openTelegram() }
        )
        container.addView(developer)
    }

    private fun openTelegram() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/mexopro")))
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open the link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= 26) {
            Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:$packageName"))
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open notification settings", Toast.LENGTH_SHORT).show()
        }
    }

    private fun inviteFriends() {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Mexo Browser")
            putExtra(
                Intent.EXTRA_TEXT,
                "Try Mexo Browser — a fast private browser with a built-in ad blocker. " +
                    "Updates: https://t.me/mexopro"
            )
        }
        startActivity(Intent.createChooser(share, "Invite friends"))
    }

    private fun showRateDialog(current: Int) {
        val labels = arrayOf("★", "★★", "★★★", "★★★★", "★★★★★")
        AlertDialog.Builder(this)
            .setTitle("Rate Mexo Browser")
            .setSingleChoiceItems(labels, current - 1) { dialog, which ->
                lifecycleScope.launch {
                    settings.set(SettingsStore.Keys.RATE_STARS, which + 1)
                }
                Toast.makeText(this, "Thanks for rating ${which + 1} stars!", Toast.LENGTH_SHORT)
                    .show()
                dialog.dismiss()
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun showAboutDialog() {
        val text = TextView(this).apply {
            text = "Mexo Browser ${BuildConfig.VERSION_NAME}\n\n" +
                "A fast, private Android browser with a built-in ads & trackers " +
                "blocker, private tabs, downloads and a playlist.\n\n" +
                "Developer: @mexopro on Telegram"
            setPadding(48, 32, 48, 8)
            textSize = 15f
        }
        AlertDialog.Builder(this)
            .setTitle("About Mexo Browser")
            .setView(text)
            .setPositiveButton("OK", null)
            .show()
    }
}

package com.mexo.browser.ui

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mexo.browser.data.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Extensions (Beta).
 *
 * Honest scope: Android WebView cannot run Chrome extensions or Firefox
 * add-ons — no WebView-based browser can install .crx/.xpi files. Mexo
 * "extensions" are built-in modules that ship with the app; each toggle below
 * genuinely enables or disables that module.
 */
class ExtensionsActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        root = SettingsUi.column(this)
        val outer = SettingsUi.column(this)
        outer.addView(SettingsUi.topBar(this, "Extensions (Beta)") { finish() })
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

            root.addView(SettingsUi.sectionHeader(this@ExtensionsActivity, "Installed modules"))
            val card = SettingsUi.card(this@ExtensionsActivity)
            card.addView(
                SettingsUi.switchRow(
                    this@ExtensionsActivity, "Night Mode for web pages",
                    "Darkens bright pages by inverting colours; photos stay normal",
                    SettingsStore.bool(p, SettingsStore.Keys.EXT_NIGHT_MODE, false)
                ) { on ->
                    lifecycleScope.launch { settings.set(SettingsStore.Keys.EXT_NIGHT_MODE, on) }
                })
            card.addView(SettingsUi.divider(this@ExtensionsActivity))
            card.addView(
                SettingsUi.switchRow(
                    this@ExtensionsActivity, "Offline pages",
                    "Enables 'Save page offline' in the menu and the Playlist screen",
                    SettingsStore.bool(p, SettingsStore.Keys.EXT_OFFLINE_PAGES, true)
                ) { on ->
                    lifecycleScope.launch { settings.set(SettingsStore.Keys.EXT_OFFLINE_PAGES, on) }
                })
            card.addView(SettingsUi.divider(this@ExtensionsActivity))
            card.addView(
                SettingsUi.row(
                    this@ExtensionsActivity, "Ad Blocker engine",
                    "EasyList + EasyPrivacy filter engine — open Privacy Guard"
                ) {
                    startActivity(Intent(this@ExtensionsActivity, PrivacyGuardActivity::class.java))
                })
            root.addView(card)

            root.addView(SettingsUi.sectionHeader(this@ExtensionsActivity, "Compatibility"))
            val compat = SettingsUi.card(this@ExtensionsActivity)
            compat.addView(
                SettingsUi.noteText(
                    this@ExtensionsActivity,
                    "Chrome extensions and Firefox add-ons cannot run in Android WebView, so " +
                        ".crx / .xpi files cannot be installed in Mexo Browser (or any WebView " +
                        "browser). Built-in modules above are the supported kind of extension; " +
                        "new modules arrive with app updates."
                )
            )
            root.addView(compat)
        }
    }
}

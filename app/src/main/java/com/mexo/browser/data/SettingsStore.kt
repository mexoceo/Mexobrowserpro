package com.mexo.browser.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mexo_settings")

/** All user settings, stored with DataStore Preferences. */
class SettingsStore(private val context: Context) {

    object Keys {
        val SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val CUSTOM_SEARCH_URL = stringPreferencesKey("custom_search_url")
        val THEME_MODE = stringPreferencesKey("theme_mode") // system | light | dark
        val AD_BLOCK = booleanPreferencesKey("ad_block")
        val DNT = booleanPreferencesKey("do_not_track")
        val JAVASCRIPT = booleanPreferencesKey("javascript_enabled")
        val DESKTOP_DEFAULT = booleanPreferencesKey("desktop_default")
        val TEXT_ZOOM = intPreferencesKey("text_zoom")
        val SUGGESTIONS = booleanPreferencesKey("search_suggestions")
        val NEWS = booleanPreferencesKey("news_enabled")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val ADDRESS_AT_BOTTOM = booleanPreferencesKey("address_at_bottom")
        val HOME_BG_URI = stringPreferencesKey("home_bg_uri")
        val BLOCKED_COUNT = longPreferencesKey("blocked_count")
        val BLOCKLIST_EXTRA_COUNT = intPreferencesKey("blocklist_extra_count")
        val WHITELIST = stringSetPreferencesKey("adblock_whitelist")
        val SPEED_DIAL = stringPreferencesKey("speed_dial_json")
        val SAVED_TABS = stringPreferencesKey("saved_tabs_json")
        val DOWNLOAD_NOTIFY = booleanPreferencesKey("download_notify")
        // v2 additions
        val TRACKER_PROTECTION = booleanPreferencesKey("tracker_protection")
        val THIRD_PARTY_COOKIES = booleanPreferencesKey("third_party_cookies")
        val STATS_JSON = stringPreferencesKey("block_stats_json")
        val TRACKERS_BLOCKED = longPreferencesKey("trackers_blocked")
        val FILTER_META_JSON = stringPreferencesKey("filter_meta_json")
        val STARTUP_BEHAVIOR = stringPreferencesKey("startup_behavior") // restore | home
        val HOMEPAGE_URL = stringPreferencesKey("homepage_url")
        val ACCENT = stringPreferencesKey("accent_color") // pink | purple | blue | green | orange
        val MEDIA_AUTOPLAY = booleanPreferencesKey("media_autoplay")
        val FS_ORIENTATION = stringPreferencesKey("fullscreen_orientation") // sensor | landscape | portrait
        val PIP_ENABLED = booleanPreferencesKey("pip_enabled")
        val ZOOM_CONTROLS = booleanPreferencesKey("zoom_controls")
        val EXT_NIGHT_MODE = booleanPreferencesKey("ext_night_mode")
        val EXT_OFFLINE_PAGES = booleanPreferencesKey("ext_offline_pages")
        val OFFLINE_PAGES_JSON = stringPreferencesKey("offline_pages_json")
        val RATE_STARS = intPreferencesKey("rate_stars")
        // v3 additions (privacy defaults + Chromium-style features)
        val HTTPS_UPGRADE = booleanPreferencesKey("https_upgrade")
        val BLOCK_COOKIES = booleanPreferencesKey("block_all_cookies")
        val CLEAR_ON_EXIT = booleanPreferencesKey("clear_data_on_exit")
        val DARKEN_WEB = booleanPreferencesKey("darken_websites")
        val EXTERNAL_DOWNLOAD = booleanPreferencesKey("external_download_manager")
        val SITE_PERMISSIONS_JSON = stringPreferencesKey("site_permissions_json")
        // v5 additions (Quetta-style start page / privacy / downloads / lock)
        val SHOW_LOGO = booleanPreferencesKey("show_start_logo")
        val SHOW_SETTINGS_SHORTCUT = booleanPreferencesKey("show_settings_shortcut")
        val WALLPAPER = stringPreferencesKey("start_wallpaper") // wave | gradient | plain | photo
        val ASK_BEFORE_DOWNLOAD = booleanPreferencesKey("ask_before_download")
        val STOP_APP_REDIRECTS = booleanPreferencesKey("stop_app_redirects")
        val LOCK_INCOGNITO = booleanPreferencesKey("lock_incognito_tabs")
        val FORCED_ZOOM = booleanPreferencesKey("forced_zoom")
    }

    val prefs: Flow<Preferences> = context.dataStore.data

    suspend fun set(key: Preferences.Key<String>, value: String) {
        context.dataStore.edit { it[key] = value }
    }

    suspend fun set(key: Preferences.Key<Boolean>, value: Boolean) {
        context.dataStore.edit { it[key] = value }
    }

    suspend fun set(key: Preferences.Key<Int>, value: Int) {
        context.dataStore.edit { it[key] = value }
    }

    suspend fun set(key: Preferences.Key<Long>, value: Long) {
        context.dataStore.edit { it[key] = value }
    }

    suspend fun setWhitelist(hosts: Set<String>) {
        context.dataStore.edit { it[Keys.WHITELIST] = hosts }
    }

    suspend fun addBlocked(count: Long) {
        context.dataStore.edit { p ->
            p[Keys.BLOCKED_COUNT] = (p[Keys.BLOCKED_COUNT] ?: 0L) + count
        }
    }

    suspend fun resetBlockedCount() {
        context.dataStore.edit { it[Keys.BLOCKED_COUNT] = 0L }
    }

    suspend fun resetAll() {
        context.dataStore.edit { it.clear() }
    }

    companion object {
        fun bool(p: Preferences, key: Preferences.Key<Boolean>, default: Boolean): Boolean =
            p[key] ?: default

        fun str(p: Preferences, key: Preferences.Key<String>, default: String): String =
            p[key] ?: default

        fun int(p: Preferences, key: Preferences.Key<Int>, default: Int): Int =
            p[key] ?: default
    }
}

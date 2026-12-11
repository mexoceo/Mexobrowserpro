package com.mexo.browser.core

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.URL

/**
 * Multi-layer ad & tracker blocking, built on [FilterEngine] (EasyList subset).
 *
 * Layers, in order:
 *  1. Per-site whitelist (user pauses protection for a site).
 *  2. Exception rules (`@@...`) from the loaded lists.
 *  3. EasyPrivacy rules  -> counted as trackers.
 *  4. EasyList rules     -> counted as ads.
 *
 * Lists: the app ships a compact built-in list (assets/filters/mexo_blocklist.txt).
 * "Update filter lists" in Privacy Guard downloads the full EasyList and
 * EasyPrivacy from easylist.to and caches them in the app's private storage;
 * the cached full lists then replace the built-in starter list.
 *
 * Honest limits (also in the README):
 *  - Ads served from the site's own domain (first-party, e.g. most YouTube ads)
 *    are deliberately not blocked, and host/rule filtering cannot remove them.
 *  - Cosmetic (element-hiding) rules are not applied; WebView has no native
 *    cosmetic filtering and Mexo does not inject page CSS for hiding.
 */
object AdBlocker {

    val engine = FilterEngine()

    /** Master switch for ad blocking (EasyList layer). */
    var enabled: Boolean
        get() = engine.adsEnabled
        set(value) {
            engine.adsEnabled = value
        }

    /** Switch for the EasyPrivacy tracker layer. */
    var trackerProtection: Boolean
        get() = engine.privacyEnabled
        set(value) {
            engine.privacyEnabled = value
        }

    @Volatile
    var whitelist: Set<String> = emptySet()

    /** Called on the WebView request thread for every blocked request. */
    @Volatile
    var onBlocked: ((verdict: Verdict, pageHost: String?) -> Unit)? = null

    @Volatile
    private var initialized = false

    private const val FILTER_DIR = "filters"
    private const val EASYLIST_FILE = "easylist.txt"
    private const val EASYPRIVACY_FILE = "easyprivacy.txt"
    private const val LEGACY_EXTRA_FILE = "blocklist_extra.txt"
    private const val EASYLIST_URL = "https://easylist.to/easylist/easylist.txt"
    private const val EASYPRIVACY_URL = "https://easylist.to/easylist/easyprivacy.txt"

    data class ListInfo(
        val name: String,
        val version: String?,
        val rules: Int,
        val updatedAtMillis: Long,
        val isBundled: Boolean
    )

    /** Loads the best available lists. Safe to call more than once. */
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        try {
            val dir = File(context.filesDir, FILTER_DIR)
            val easy = File(dir, EASYLIST_FILE)
            val privacy = File(dir, EASYPRIVACY_FILE)
            if (easy.exists()) {
                easy.useLines { lines -> engine.adsList.load(lines) }
            } else {
                loadBundled(context, engine.adsList)
            }
            if (privacy.exists()) {
                privacy.useLines { lines -> engine.privacyList.load(lines) }
            } else {
                loadBundled(context, engine.privacyList)
            }
            // Legacy v1 downloaded domain list: fold it into the ads list.
            val legacy = File(context.filesDir, LEGACY_EXTRA_FILE)
            if (legacy.exists()) {
                legacy.readLines().forEach { d ->
                    val host = d.trim().lowercase()
                    if (host.contains('.') && !host.contains(' ')) {
                        engine.adsList.addLine("||$host^")
                    }
                }
            }
        } catch (_: Exception) {
            // A corrupt list must never break browsing.
        }
    }

    private fun loadBundled(context: Context, list: FilterList) {
        try {
            context.assets.open("filters/mexo_blocklist.txt").bufferedReader().use { reader ->
                reader.lineSequence().forEach { list.addLine(it) }
            }
        } catch (_: Exception) {
        }
    }

    fun isWhitelisted(pageHost: String?): Boolean {
        if (pageHost.isNullOrBlank()) return false
        val h = pageHost.lowercase()
        return whitelist.any { w -> h == w || h.endsWith(".$w") }
    }

    /** Decides one request. Only call for http/https URLs. */
    fun decide(url: String, pageHost: String?, kind: ResourceKind, isMainFrame: Boolean): Verdict {
        if (!engine.adsEnabled && !engine.privacyEnabled) return Verdict.ALLOW
        if (isWhitelisted(pageHost)) return Verdict.ALLOW
        val host = try {
            Uri.parse(url).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return Verdict.ALLOW
        val verdict = engine.decide(FilterRequest(url, host, pageHost?.lowercase(), kind, isMainFrame))
        if (verdict != Verdict.ALLOW) {
            try {
                onBlocked?.invoke(verdict, pageHost)
            } catch (_: Exception) {
            }
        }
        return verdict
    }

    fun listInfo(context: Context): List<ListInfo> {
        val dir = File(context.filesDir, FILTER_DIR)
        fun info(list: FilterList, file: File): ListInfo {
            val downloaded = file.exists()
            return ListInfo(
                name = list.name,
                version = list.version,
                rules = list.ruleCount,
                updatedAtMillis = if (downloaded) file.lastModified() else 0L,
                isBundled = !downloaded
            )
        }
        return listOf(
            info(engine.adsList, File(dir, EASYLIST_FILE)),
            info(engine.privacyList, File(dir, EASYPRIVACY_FILE))
        )
    }

    /**
     * Downloads the full EasyList + EasyPrivacy, caches them and reloads the
     * engine. Blocking call — run on an IO dispatcher.
     * Returns the number of active rules, or -1 on failure.
     */
    fun updateLists(context: Context): Int {
        return try {
            val dir = File(context.filesDir, FILTER_DIR)
            if (!dir.exists()) dir.mkdirs()
            val easyText = download(EASYLIST_URL) ?: return -1
            val privacyText = download(EASYPRIVACY_URL) ?: return -1
            File(dir, EASYLIST_FILE).writeText(easyText)
            File(dir, EASYPRIVACY_FILE).writeText(privacyText)
            engine.adsList.load(easyText.lineSequence())
            engine.privacyList.load(privacyText.lineSequence())
            engine.adsList.ruleCount + engine.privacyList.ruleCount
        } catch (_: Exception) {
            -1
        }
    }

    private fun download(url: String): String? {
        val conn = URL(url).openConnection()
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "MexoBrowser/2.0")
        return conn.getInputStream().bufferedReader().readText()
    }
}

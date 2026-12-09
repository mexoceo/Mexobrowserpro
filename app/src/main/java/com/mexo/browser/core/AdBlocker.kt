package com.mexo.browser.core

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Host-based ad and tracker blocking.
 *
 * How it works: every resource request a page makes is checked. If the request
 * host is a known advertising/tracking domain (or a subdomain of one), the
 * request is answered with an empty response and never reaches the network.
 *
 * Honest limits (also stated in the README):
 *  - Ads served from the same domain as the website itself (first-party ads,
 *    e.g. most YouTube ads) cannot be blocked by host filtering.
 *  - Some sites detect blocking and ask you to disable it; use the per-site
 *    whitelist for those.
 */
object AdBlocker {

    @Volatile
    var enabled: Boolean = true

    @Volatile
    var whitelist: Set<String> = emptySet()

    /** Extra domains downloaded by "Update block lists" in Settings. */
    @Volatile
    private var extraHosts: Set<String> = emptySet()

    /** Called on the WebView request thread whenever a request is blocked. */
    @Volatile
    var onBlocked: (() -> Unit)? = null

    private const val EXTRA_FILE = "blocklist_extra.txt"

    fun loadExtra(context: Context) {
        try {
            val f = File(context.filesDir, EXTRA_FILE)
            if (f.exists()) {
                extraHosts = f.readLines()
                    .map { it.trim().lowercase() }
                    .filter { it.contains('.') && !it.contains(' ') }
                    .toHashSet()
            }
        } catch (_: Exception) {
            // A corrupt list must never break browsing.
        }
    }

    fun extraCount(): Int = extraHosts.size

    fun saveExtra(context: Context, hosts: Collection<String>): Int {
        val clean = hosts.map { it.trim().lowercase() }
            .filter { it.contains('.') && !it.contains(' ') && it.length <= 253 }
            .distinct()
            .take(200_000)
        File(context.filesDir, EXTRA_FILE).writeText(clean.joinToString("\n"))
        extraHosts = clean.toHashSet()
        return clean.size
    }

    fun isWhitelisted(pageHost: String?): Boolean {
        if (pageHost.isNullOrBlank()) return false
        val h = pageHost.lowercase()
        return whitelist.any { w -> h == w || h.endsWith(".$w") }
    }

    /** Returns true when this request should be blocked. */
    fun shouldBlock(requestUrl: String, pageHost: String?): Boolean {
        if (!enabled) return false
        if (isWhitelisted(pageHost)) return false
        val uri = try {
            Uri.parse(requestUrl)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        // Never block the page's own host (first-party content).
        if (!pageHost.isNullOrBlank() && host == pageHost.lowercase()) return false
        val blocked = isBlockedHost(host) || matchesAdPattern(requestUrl.lowercase())
        if (blocked) {
            try {
                onBlocked?.invoke()
            } catch (_: Exception) {
            }
        }
        return blocked
    }

    private fun isBlockedHost(host: String): Boolean {
        var h = host
        while (true) {
            if (h in BUILTIN_HOSTS || h in extraHosts) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    private val AD_PATTERNS = listOf(
        "/ads/", "/adservice", "/pagead/", "/adsense", "/doubleclick",
        "/googlesyndication", "/adclick", "/banner_ads", "/popup.js",
        "/track.php?", "/pixel.gif?", "/beacon?", "/telemetry?"
    )

    private fun matchesAdPattern(url: String): Boolean =
        AD_PATTERNS.any { url.contains(it) }

    /** Well-known advertising and tracking domains (checked with subdomains). */
    private val BUILTIN_HOSTS: Set<String> = hashSetOf(
        // Google ads / analytics
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "adservice.google.com", "ads.google.com", "pagead2.googlesyndication.com",
        // Meta
        "connect.facebook.net", "graph.facebook.com", "an.facebook.com",
        // Amazon / Twitter / others ad networks
        "amazon-adsystem.com", "ads.amazon.com", "ads.twitter.com",
        "analytics.twitter.com", "ads.yahoo.com", "ad.yahoo.com",
        "advertising.yahoo.com", "ads.bing.com", "bat.bing.com",
        // Major ad networks
        "adnxs.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com",
        "openx.net", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "smartadserver.com", "adform.net", "advertising.com", "adcolony.com",
        "unityads.unity3d.com", "applovin.com", "vungle.com", "chartboost.com",
        "inmobi.com", "mopub.com", "ads.mopub.com", "startappservice.com",
        "ironsrc.com", "supersonicads.com", "admob.com", "adsafeprotected.com",
        "scorecardresearch.com", "quantserve.com", "quantcount.com",
        "mathtag.com", "casalemedia.com", "contextweb.com", "demdex.net",
        "everesttech.net", "krxd.net", "bluekai.com", "exelator.com",
        "turn.com", "adadvisor.net", "adsymptotic.com", "bidswitch.net",
        "sharethrough.com", "triplelift.com", "gumgum.com", "33across.com",
        "undertone.com", "teads.tv", "spotxchange.com", "spotx.tv",
        "springserve.com", "advertserve.com", "adzerk.net", "buysellads.com",
        "carbonads.net", "carbonads.com", "revcontent.com", "mgid.com",
        "content.ad", "a-ads.com", "adcash.com", "propellerads.com",
        "popads.net", "popcash.net", "adsterra.com", "exoclick.com",
        "juicyads.com", "trafficjunky.com", "hilltopads.net", "clickadu.com",
        "push.house", "pushground.com", "richpush.com", "evadav.com",
        "galaksion.com", "bidvertiser.com", "yllix.com", "ad-maven.com",
        // Trackers / analytics
        "hotjar.com", "static.hotjar.com", "mixpanel.com", "api.mixpanel.com",
        "segment.com", "api.segment.io", "amplitude.com", "api.amplitude.com",
        "fullstory.com", "rs.fullstory.com", "mouseflow.com", "crazyegg.com",
        "clicktale.net", "inspectlet.com", "luckyorange.com", "smartlook.com",
        "clarity.ms", "scripts.clarity.ms", "analytics.tiktok.com",
        "ads.tiktok.com", "snap.licdn.com", "px.ads.linkedin.com",
        "ads.pinterest.com", "log.pinterest.com", "trk.techtarget.com",
        "branch.io", "app.link", "appsflyer.com", "attr.appsflyer.com",
        "adjust.com", "app.adjust.com", "kochava.com", "singular.net",
        "count.ly", "matomo.cloud", "statcounter.com", "c.statcounter.com",
        "histats.com", "s10.histats.com", "clicky.com", "static.getclicky.com",
        "newrelic.com", "bam.nr-data.net", "sentry-cdn.com",
        "bugsnag.com", "sessions.bugsnag.com", "logrocket.com",
        "cdn.logrocket.io", "heapanalytics.com", "cdn.heapanalytics.com",
        "posthog.com", "app.posthog.com", "plausible.io",
        "mc.yandex.ru", "yandex.ru", "an.yandex.ru",
        "hm.baidu.com", "tongji.baidu.com", "cnzz.com", "umeng.com",
        "v1.cnzz.com", "s4.cnzz.com", "track.hubspot.com", "js.hs-analytics.net",
        "marketo.net", "munchkin.marketo.net", "pardot.com", "pi.pardot.com",
        "salesforceliveagent.com", "drift.com", "js.driftt.com",
        "intercom.io", "widget.intercom.io", "crisp.chat", "client.crisp.chat",
        "tawk.to", "embed.tawk.to", "zendesk.com", "static.zdassets.com",
        "ads.reddit.com", "events.reddit.com", "alb.reddit.com",
        "ads-api.twitter.com", "ads-api.x.com", "ads.x.com",
        "ad.doubleclick.net", "securepubads.g.doubleclick.net",
        "tpc.googlesyndication.com", "fundingchoicesmessages.google.com",
        "imasdk.googleapis.com", "www.googleadservices.com",
        "ssl.google-analytics.com", "www.google-analytics.com",
        "region1.google-analytics.com", "stats.g.doubleclick.net",
        "m.doubleclick.net", "cm.g.doubleclick.net", "bid.g.doubleclick.net"
    )
}

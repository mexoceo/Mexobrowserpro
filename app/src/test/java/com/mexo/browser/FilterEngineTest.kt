package com.mexo.browser

import com.mexo.browser.core.FilterEngine
import com.mexo.browser.core.FilterRequest
import com.mexo.browser.core.ResourceKind
import com.mexo.browser.core.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the EasyList-subset filter engine.
 * Run with: gradle testDebugUnitTest
 */
class FilterEngineTest {

    private fun engineWith(ads: List<String>, privacy: List<String> = emptyList()): FilterEngine {
        val e = FilterEngine()
        ads.forEach { e.adsList.addLine(it) }
        privacy.forEach { e.privacyList.addLine(it) }
        return e
    }

    private fun req(url: String, page: String?, kind: ResourceKind = ResourceKind.SCRIPT): FilterRequest {
        val host = androidHost(url)
        return FilterRequest(url, host, page, kind, isMainFrame = false)
    }

    private fun androidHost(url: String): String {
        val after = url.substringAfter("://", url)
        return after.substringBefore('/').substringBefore(':').substringBefore('?')
    }

    @Test
    fun domainRuleBlocksAdNetwork() {
        val e = engineWith(listOf("||doubleclick.net^"))
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://ads.doubleclick.net/banner.js", "news.com"))
        )
    }

    @Test
    fun subdomainOfBlockedDomainIsBlocked() {
        val e = engineWith(listOf("||googlesyndication.com^"))
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "blog.com"))
        )
    }

    @Test
    fun unrelatedSiteIsAllowed() {
        val e = engineWith(listOf("||doubleclick.net^"))
        assertEquals(
            Verdict.ALLOW,
            e.decide(req("https://cdn.example.com/app.js", "example.com"))
        )
    }

    @Test
    fun exceptionRuleAllows() {
        val e = engineWith(listOf("||doubleclick.net^", "@@||doubleclick.net/allowed/*"))
        assertEquals(
            Verdict.ALLOW,
            e.decide(req("https://doubleclick.net/allowed/pixel.js", "news.com"))
        )
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://doubleclick.net/other.js", "news.com"))
        )
    }

    @Test
    fun thirdPartyOnlyRuleDoesNotBlockFirstParty() {
        val e = engineWith(listOf("/ads/\$third-party"))
        // First-party: page host == request host
        assertEquals(
            Verdict.ALLOW,
            e.decide(req("https://example.com/ads/banner.js", "example.com"))
        )
        // Third-party
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://cdn.other.com/ads/banner.js", "example.com"))
        )
    }

    @Test
    fun domainOptionRestrictsRuleToListedSites() {
        val e = engineWith(listOf("||tracker-cdn.com^\$domain=news.com"))
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://tracker-cdn.com/t.js", "news.com"))
        )
        assertEquals(
            Verdict.ALLOW,
            e.decide(req("https://tracker-cdn.com/t.js", "other.com"))
        )
    }

    @Test
    fun typeOptionOnlyBlocksMatchingResourceKind() {
        val e = engineWith(listOf("||ads.example.com^\$image"))
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://ads.example.com/b.png", "site.com", ResourceKind.IMAGE))
        )
        assertEquals(
            Verdict.ALLOW,
            e.decide(req("https://ads.example.com/b.js", "site.com", ResourceKind.SCRIPT))
        )
    }

    @Test
    fun trackerListProducesTrackerVerdict() {
        val e = engineWith(emptyList(), listOf("||google-analytics.com^"))
        assertEquals(
            Verdict.BLOCK_TRACKER,
            e.decide(req("https://www.google-analytics.com/analytics.js", "shop.com"))
        )
    }

    @Test
    fun mainFrameIsNeverBlocked() {
        val e = engineWith(listOf("||doubleclick.net^"))
        val main = FilterRequest(
            "https://doubleclick.net/", "doubleclick.net", null,
            ResourceKind.DOCUMENT, isMainFrame = true
        )
        assertEquals(Verdict.ALLOW, e.decide(main))
    }

    @Test
    fun wildcardRuleMatches() {
        val e = engineWith(listOf("||connect.facebook.net/*/fbevents.js"))
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://connect.facebook.net/en_US/fbevents.js", "shop.com"))
        )
    }

    @Test
    fun malformedRulesAreIgnoredSafely() {
        val e = FilterEngine()
        val bad = listOf("", "   ", "||", "@@", "||^", "##.ad-banner", "! comment",
            "[Adblock Plus 2.0]", "||ok-ads.com^", "/broken\$unknownoption", "||x.com^\$redirect=noopjs")
        bad.forEach { e.adsList.addLine(it) }
        // The one valid rule still works; nothing crashed.
        assertEquals(
            Verdict.BLOCK_AD,
            e.decide(req("https://ok-ads.com/a.js", "site.com"))
        )
        assertTrue(e.adsList.cosmeticCount >= 1)
    }

    @Test
    fun disabledListsAllowEverything() {
        val e = engineWith(listOf("||doubleclick.net^"))
        e.adsEnabled = false
        assertEquals(
            Verdict.ALLOW,
            e.decide(req("https://ads.doubleclick.net/b.js", "news.com"))
        )
    }

    @Test
    fun versionHeaderIsCaptured() {
        val e = FilterEngine()
        e.adsList.load(listOf("! Version: 202612010000", "! Last modified: 01 Dec 2026", "||a.com^").asSequence())
        assertEquals("202612010000", e.adsList.version)
        assertEquals(1, e.adsList.ruleCount)
    }
}

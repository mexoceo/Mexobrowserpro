package com.mexo.browser.core

/**
 * A small EasyList-compatible filter engine (subset) for Android WebView.
 *
 * Supported rule syntax:
 *  - `||domain^` and `||domain/path` domain-anchored rules
 *  - plain substring rules (e.g. `/ads/banner.js`)
 *  - `*` wildcards, `^` separator placeholder, `|` start/end anchors
 *  - `@@` exception rules
 *  - options after `$`: `third-party`, `~third-party`, `domain=a.com|~b.com`,
 *    and resource types (`script`, `image`, `stylesheet`, `xmlhttprequest`,
 *    `font`, `media`, `subdocument`, `document`, `other`) incl. negations
 *  - comments (`! ...`), list headers, `! Version:` / `! Last modified:`
 *
 * Cosmetic rules (`##`, `#$#`) are counted but not applied: WebView cannot do
 * reliable element hiding without injecting page CSS, which Mexo does not do.
 * Rules using unsupported actions (`$redirect`, `$csp`, `$removeparam`, ...)
 * are skipped safely. Malformed lines are ignored, never crash the parser.
 *
 * This class is pure Kotlin (no Android imports) so it can be unit-tested
 * on the JVM.
 */

enum class ResourceKind {
    DOCUMENT, SCRIPT, IMAGE, STYLESHEET, XHR, FONT, MEDIA, SUBDOCUMENT, OTHER;

    companion object {
        internal fun mask(kind: ResourceKind): Int = 1 shl kind.ordinal
    }
}

data class FilterRequest(
    val url: String,
    val host: String,
    val pageHost: String?,
    val kind: ResourceKind,
    val isMainFrame: Boolean
) {
    /** Third-party = the request host is not the page host or its subdomain. */
    val thirdParty: Boolean
        get() {
            val page = pageHost ?: return false
            if (host == page) return false
            if (host.endsWith(".$page")) return false
            if (page.endsWith(".$host")) return false
            return true
        }
}

enum class Verdict { ALLOW, BLOCK_AD, BLOCK_TRACKER }

internal class FilterRule(
    val exception: Boolean,
    val hostKey: String?,
    val pathPrefix: String?,
    val substring: String?,
    val regex: Regex?,
    val typeIncludeMask: Int,
    val typeExcludeMask: Int,
    val thirdParty: Int, // 0 = any, 1 = third-party only, 2 = first-party only
    val domainInclude: Set<String>,
    val domainExclude: Set<String>
) {
    fun matches(req: FilterRequest, lowerUrl: String): Boolean {
        if (typeIncludeMask != 0 && (ResourceKind.mask(req.kind) and typeIncludeMask) == 0) return false
        if ((ResourceKind.mask(req.kind) and typeExcludeMask) != 0) return false
        if (thirdParty == 1 && !req.thirdParty) return false
        if (thirdParty == 2 && req.thirdParty) return false
        val page = req.pageHost
        if (domainInclude.isNotEmpty()) {
            if (page == null) return false
            if (domainInclude.none { page == it || page.endsWith(".$it") }) return false
        }
        if (page != null && domainExclude.any { page == it || page.endsWith(".$it") }) return false

        if (hostKey != null) {
            val h = req.host
            if (h != hostKey && !h.endsWith(".$hostKey")) return false
            if (pathPrefix != null) {
                // Rebuild "host + path" portion of the URL for the prefix check.
                val schemeEnd = lowerUrl.indexOf("://")
                if (schemeEnd < 0) return false
                val afterHost = lowerUrl.substring(schemeEnd + 3)
                val hostEnd = afterHost.indexOfAny(charArrayOf('/', ':', '?', '#'))
                val path = if (hostEnd >= 0) afterHost.substring(hostEnd) else ""
                if (!path.startsWith(pathPrefix)) return false
            }
            return true
        }
        if (substring != null) return lowerUrl.contains(substring)
        if (regex != null) return regex.containsMatchIn(lowerUrl)
        return false
    }
}

/** One parsed filter list (e.g. EasyList). Thread-safe for reads after load. */
class FilterList(val name: String) {

    @Volatile
    var version: String? = null
        private set

    @Volatile
    var lastModified: String? = null
        private set

    @Volatile
    var ruleCount: Int = 0
        private set

    @Volatile
    var cosmeticCount: Int = 0
        private set

    private val hostBlock = HashMap<String, MutableList<FilterRule>>()
    private val hostException = HashMap<String, MutableList<FilterRule>>()
    private val genericBlock = ArrayList<FilterRule>()
    private val genericException = ArrayList<FilterRule>()

    fun clear() {
        hostBlock.clear(); hostException.clear()
        genericBlock.clear(); genericException.clear()
        ruleCount = 0; cosmeticCount = 0; version = null; lastModified = null
    }

    fun load(lines: Sequence<String>) {
        clear()
        for (raw in lines) addLine(raw)
    }

    /** Adds one line. Returns true if it became an active network rule. */
    fun addLine(rawLine: String): Boolean {
        val line = rawLine.trim()
        if (line.isEmpty()) return false
        if (line.startsWith("!")) {
            when {
                line.startsWith("! Version:") -> version = line.substringAfter(':').trim()
                line.startsWith("! Last modified:") -> lastModified = line.substringAfter(':').trim()
            }
            return false
        }
        if (line.startsWith("[") && line.endsWith("]")) return false
        if (line.contains("##") || line.contains("#$#") || line.contains("#@#")) {
            cosmeticCount++
            return false
        }
        val rule = parseRule(line) ?: return false
        ruleCount++
        val hostMap = if (rule.exception) hostException else hostBlock
        val generic = if (rule.exception) genericException else genericBlock
        if (rule.hostKey != null) {
            hostMap.getOrPut(rule.hostKey) { ArrayList() }.add(rule)
        } else {
            if (generic.size < MAX_GENERIC_RULES) generic.add(rule)
        }
        return true
    }

    /** True when an exception rule in this list allows the request. */
    fun isExcepted(req: FilterRequest, lowerUrl: String): Boolean =
        matchesAny(hostException, genericException, req, lowerUrl)

    /** True when a block rule in this list matches the request. */
    fun isBlocked(req: FilterRequest, lowerUrl: String): Boolean =
        matchesAny(hostBlock, genericBlock, req, lowerUrl)

    private fun matchesAny(
        hostMap: Map<String, List<FilterRule>>,
        generic: List<FilterRule>,
        req: FilterRequest,
        lowerUrl: String
    ): Boolean {
        // Host-indexed rules: try the full host, then each parent domain.
        var h = req.host
        while (true) {
            val rules = hostMap[h]
            if (rules != null) {
                for (r in rules) if (r.matches(req, lowerUrl)) return true
            }
            val dot = h.indexOf('.')
            if (dot < 0) break
            h = h.substring(dot + 1)
        }
        for (r in generic) if (r.matches(req, lowerUrl)) return true
        return false
    }

    private fun parseRule(line: String): FilterRule? {
        var rest = line
        val exception = rest.startsWith("@@")
        if (exception) rest = rest.substring(2)
        if (rest.isEmpty()) return null

        // ---- options (after the last '$' when the tail parses as options)
        var pattern = rest
        var typeInclude = 0
        var typeExclude = 0
        var thirdParty = 0
        val domainInclude = HashSet<String>()
        val domainExclude = HashSet<String>()
        val dollar = rest.lastIndexOf('$')
        if (dollar > 0) {
            val tail = rest.substring(dollar + 1)
            val parsed = parseOptions(tail)
            if (parsed != null) {
                pattern = rest.substring(0, dollar)
                typeInclude = parsed.includeMask
                typeExclude = parsed.excludeMask
                thirdParty = parsed.thirdParty
                domainInclude.addAll(parsed.includeDomains)
                domainExclude.addAll(parsed.excludeDomains)
                if (parsed.unsupported) return null
            }
        }
        if (pattern.isEmpty()) return null
        val p = pattern.lowercase()

        // ---- domain-anchored rule: ||host[/path]
        if (p.startsWith("||")) {
            val body = p.substring(2)
            if (body.isEmpty()) return null
            val slash = body.indexOf('/')
            val caret = body.indexOf('^')
            val hostEnd = when {
                slash >= 0 && caret >= 0 -> minOf(slash, caret)
                slash >= 0 -> slash
                caret >= 0 -> caret
                else -> body.length
            }
            val host = body.substring(0, hostEnd).trim()
            if (host.isEmpty() || host.contains('*') || host.contains(' ')) return null
            var path: String? = null
            if (slash >= 0 && slash == hostEnd) {
                path = body.substring(slash).removeSuffix("^")
                if (path == "/") path = null
            }
            if (path != null && path.contains('*')) {
                // Wildcard in the path: fall back to a host-anchored regex rule.
                val hostRegex = host.replace(".", "\\.")
                val pathRegex = path.map { c ->
                    when (c) {
                        '*' -> ".*"
                        '.', '+', '?', '(', ')', '[', ']', '{', '}', '\\', '$' -> "\\" + c
                        else -> c.toString()
                    }
                }.joinToString("")
                val regex = try {
                    Regex("^https?://(?:[a-z0-9-]+\\.)*" + hostRegex + "(?::[0-9]+)?" + pathRegex)
                } catch (_: Exception) {
                    return null
                }
                return FilterRule(
                    exception, null, null, null, regex,
                    typeInclude, typeExclude, thirdParty, domainInclude, domainExclude
                )
            }
            return FilterRule(
                exception, host, path, null, null,
                typeInclude, typeExclude, thirdParty, domainInclude, domainExclude
            )
        }

        // ---- wildcard / anchored pattern -> regex
        val needsRegex = p.contains('*') || p.contains('^') ||
            p.startsWith("|") || (p.endsWith("|") && p.length > 1)
        if (needsRegex) {
            val regex = try {
                Regex(patternToRegex(p))
            } catch (_: Exception) {
                return null
            }
            return FilterRule(
                exception, null, null, null, regex,
                typeInclude, typeExclude, thirdParty, domainInclude, domainExclude
            )
        }

        // ---- plain substring rule
        return FilterRule(
            exception, null, null, p, null,
            typeInclude, typeExclude, thirdParty, domainInclude, domainExclude
        )
    }

    private class ParsedOptions(
        val includeMask: Int,
        val excludeMask: Int,
        val thirdParty: Int,
        val includeDomains: Set<String>,
        val excludeDomains: Set<String>,
        val unsupported: Boolean
    )

    private fun parseOptions(tail: String): ParsedOptions? {
        var includeMask = 0
        var excludeMask = 0
        var thirdParty = 0
        val includeDomains = HashSet<String>()
        val excludeDomains = HashSet<String>()
        var unsupported = false
        val typeNames = mapOf(
            "script" to ResourceKind.SCRIPT, "image" to ResourceKind.IMAGE,
            "stylesheet" to ResourceKind.STYLESHEET, "css" to ResourceKind.STYLESHEET,
            "xmlhttprequest" to ResourceKind.XHR, "font" to ResourceKind.FONT,
            "media" to ResourceKind.MEDIA, "subdocument" to ResourceKind.SUBDOCUMENT,
            "document" to ResourceKind.DOCUMENT, "other" to ResourceKind.OTHER,
            "websocket" to ResourceKind.OTHER, "ping" to ResourceKind.OTHER,
            "object" to ResourceKind.OTHER, "object-subrequest" to ResourceKind.OTHER
        )
        for (rawToken in tail.split(',')) {
            val token = rawToken.trim().lowercase()
            if (token.isEmpty()) return null
            when {
                token == "third-party" || token == "3p" -> thirdParty = 1
                token == "~third-party" || token == "~3p" || token == "first-party" || token == "1p" -> thirdParty = 2
                token == "important" || token == "match-case" -> Unit
                token.startsWith("domain=") -> {
                    for (d in token.removePrefix("domain=").split('|')) {
                        val dom = d.trim()
                        if (dom.startsWith("~")) excludeDomains.add(dom.substring(1))
                        else if (dom.isNotEmpty()) includeDomains.add(dom)
                    }
                }
                token.startsWith("redirect") || token.startsWith("csp") ||
                    token.startsWith("removeparam") || token.startsWith("denyallow") ||
                    token.startsWith("method") || token.startsWith("header") -> unsupported = true
                token.startsWith("~") && typeNames.containsKey(token.substring(1)) ->
                    excludeMask = excludeMask or ResourceKind.mask(typeNames.getValue(token.substring(1)))
                typeNames.containsKey(token) ->
                    includeMask = includeMask or ResourceKind.mask(typeNames.getValue(token))
                token.contains('=') -> {
                    // Unknown key=value option (e.g. `to=`, `from=`): treat `from=` like domain=.
                    if (token.startsWith("from=")) {
                        for (d in token.removePrefix("from=").split('|')) {
                            val dom = d.trim()
                            if (dom.startsWith("~")) excludeDomains.add(dom.substring(1))
                            else if (dom.isNotEmpty()) includeDomains.add(dom)
                        }
                    }
                    // Other unknown key=value options are ignored (rule stays usable).
                }
                else -> return null // not an option list at all; '$' was part of the pattern
            }
        }
        return ParsedOptions(includeMask, excludeMask, thirdParty, includeDomains, excludeDomains, unsupported)
    }

    private fun patternToRegex(p: String): String {
        val sb = StringBuilder()
        var i = 0
        if (p.startsWith("|")) {
            sb.append('^')
            i = 1
        }
        var end = p.length
        var anchoredEnd = false
        if (end > i && p[end - 1] == '|') {
            anchoredEnd = true
            end--
        }
        while (i < end) {
            when (val c = p[i]) {
                '*' -> sb.append(".*")
                '^' -> sb.append("(?:[^a-zA-Z0-9_\\-.%]|\$)")
                '.', '+', '?', '(', ')', '[', ']', '{', '}', '\\', '$' -> {
                    sb.append('\\'); sb.append(c)
                }
                else -> sb.append(c)
            }
            i++
        }
        if (anchoredEnd) sb.append('$')
        return sb.toString()
    }

    companion object {
        private const val MAX_GENERIC_RULES = 12_000
    }
}

/**
 * The multi-layer engine: an ads list + a privacy (tracker) list, each of
 * which can be enabled separately. Exceptions in either list win.
 */
class FilterEngine {

    val adsList = FilterList("EasyList")
    val privacyList = FilterList("EasyPrivacy")

    @Volatile
    var adsEnabled: Boolean = true

    @Volatile
    var privacyEnabled: Boolean = true

    fun decide(req: FilterRequest): Verdict {
        if (!adsEnabled && !privacyEnabled) return Verdict.ALLOW
        if (req.isMainFrame) return Verdict.ALLOW // never block page loads themselves
        val lowerUrl = req.url.lowercase()
        // Exceptions win over every block rule.
        if (adsEnabled && adsList.isExcepted(req, lowerUrl)) return Verdict.ALLOW
        if (privacyEnabled && privacyList.isExcepted(req, lowerUrl)) return Verdict.ALLOW
        if (privacyEnabled && privacyList.isBlocked(req, lowerUrl)) return Verdict.BLOCK_TRACKER
        if (adsEnabled && adsList.isBlocked(req, lowerUrl)) return Verdict.BLOCK_AD
        return Verdict.ALLOW
    }
}

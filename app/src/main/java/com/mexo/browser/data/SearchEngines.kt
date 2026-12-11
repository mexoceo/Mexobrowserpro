package com.mexo.browser.data

import android.net.Uri

enum class SearchEngine(
    val id: String,
    val label: String,
    val domain: String,
    private val queryTemplate: String,
    val suggestionUrl: String?
) {
    GOOGLE(
        "google", "Google", "google.com",
        "https://www.google.com/search?q=%s",
        "https://suggestqueries.google.com/complete/search?client=firefox&q="
    ),
    BING(
        "bing", "Microsoft Bing", "bing.com",
        "https://www.bing.com/search?q=%s",
        "https://api.bing.com/osjson.aspx?query="
    ),
    DUCKDUCKGO(
        "duckduckgo", "DuckDuckGo", "duckduckgo.com",
        "https://duckduckgo.com/?q=%s",
        "https://duckduckgo.com/ac/?type=list&q="
    ),
    BRAVE(
        "brave", "Brave", "search.brave.com",
        "https://search.brave.com/search?q=%s",
        "https://search.brave.com/api/suggest?q="
    ),
    STARTPAGE(
        "startpage", "Startpage", "startpage.com",
        "https://www.startpage.com/sp/search?query=%s",
        null
    ),
    ECOSIA(
        "ecosia", "Ecosia", "ecosia.org",
        "https://www.ecosia.org/search?q=%s",
        null
    ),
    CUSTOM(
        "custom", "Custom", "",
        "",
        null
    );

    fun searchUrl(query: String, customTemplate: String = ""): String {
        val encoded = Uri.encode(query)
        val template = if (this == CUSTOM) {
            customTemplate.ifBlank { GOOGLE.queryTemplate }
        } else {
            queryTemplate
        }
        // Templates use %s as the placeholder, like most browsers' custom engine format.
        return if (template.contains("%s")) template.replace("%s", encoded)
        else template + encoded
    }

    companion object {
        fun fromId(id: String?): SearchEngine =
            entries.firstOrNull { it.id == id } ?: GOOGLE
    }
}

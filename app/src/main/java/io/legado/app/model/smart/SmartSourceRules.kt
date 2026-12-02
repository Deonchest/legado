package io.legado.app.model.smart

import io.legado.app.model.smart.SmartPageAnalyzer.ContentMode
import io.legado.app.model.smart.SmartPageAnalyzer.ContentResult
import io.legado.app.model.smart.SmartPageAnalyzer.TocResult

/**
 * The rules of one automatic book source, as plain strings.
 * The file has no Android code, so plain JVM unit tests can run it.
 */
data class SmartSourceSpec(
    /** Chapter list page. It carries [SmartSourceRules.WEB_VIEW_OPTION] in web view mode. */
    val bookUrl: String,
    /** True when the site only answers a real browser, so every page loads in the hidden web view. */
    val useWebView: Boolean,
    val chapterList: String,
    val chapterName: String,
    val chapterUrl: String,
    val nextTocUrl: String?,
    val content: String,
    val nextContentUrl: String?,
    val infoName: String,
    val infoAuthor: String,
    val infoIntro: String,
    val infoCoverUrl: String,
    val infoKind: String,
    val infoLastChapter: String
)

object SmartSourceRules {

    /** URL option that tells the rule engine to load the page in the hidden web view. */
    const val WEB_VIEW_OPTION = ",{\"webView\":true}"

    /** Rule tail that adds [WEB_VIEW_OPTION] to the end of every URL a rule returns. */
    private const val WEB_VIEW_RULE_TAIL = "##\$##" + WEB_VIEW_OPTION

    fun build(
        tocUrl: String,
        toc: TocResult,
        content: ContentResult,
        useWebView: Boolean,
        reverse: Boolean = toc.reverse
    ): SmartSourceSpec {
        val urlTail = if (useWebView) WEB_VIEW_RULE_TAIL else ""
        val selector = content.selector
        val contentRule = when (content.mode) {
            ContentMode.TEXT_NODES -> "@css:$selector@textNodes||$selector>p@text"
            ContentMode.PARAGRAPHS -> "@css:$selector>p@text||$selector@textNodes"
        }
        return SmartSourceSpec(
            bookUrl = if (useWebView) tocUrl + WEB_VIEW_OPTION else tocUrl,
            useWebView = useWebView,
            chapterList = (if (reverse) "-" else "") + "@css:" + toc.listSelector,
            chapterName = "text",
            chapterUrl = "href$urlTail",
            nextTocUrl = toc.nextPageKeyword?.let { "text.$it@href$urlTail" },
            content = contentRule,
            nextContentUrl = content.nextPageKeyword?.let { "text.$it@href$urlTail" },
            infoName = metaRule("og:novel:book_name"),
            infoAuthor = metaRule("og:novel:author"),
            infoIntro = metaRule("og:description"),
            infoCoverUrl = metaRule("og:image"),
            infoKind = metaRule("og:novel:category"),
            infoLastChapter = "@css:meta[property=\"og:novel:latest_chapter_name\"]@content" +
                    "||meta[property=\"og:novel:lastest_chapter_name\"]@content"
        )
    }

    /** Removes [WEB_VIEW_OPTION] and any other URL option from a book or chapter URL. */
    fun plainUrl(url: String): String {
        val index = url.indexOf(",{")
        return (if (index > 0) url.substring(0, index) else url).trim()
    }

    private fun metaRule(property: String): String {
        return "@css:meta[property=\"$property\"]@content"
    }

}

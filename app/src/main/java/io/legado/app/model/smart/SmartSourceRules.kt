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
    val infoIntro: String?,
    val infoCoverUrl: String?,
    val infoKind: String,
    val infoLastChapter: String,
    /** Rule for the address of the full chapter list, when the list page shows a part only. */
    val infoTocUrl: String? = null
)

object SmartSourceRules {

    /**
     * Script for the hidden web view. It gives no result while the page is the "checking your
     * browser" page of Cloudflare, so the web view waits until the real page is there.
     * The text must not have a dollar sign, a backslash, a double quote or two number signs,
     * because it goes through a regex replace and through the rule splitter.
     * It must not have a slash, because the rule engine joins a relative link to the folder
     * of the page address, and the option is a part of that address.
     */
    private const val WAIT_JS = "document.documentElement.outerHTML.indexOf('_cf_chl_opt')==-1" +
            "?document.documentElement.outerHTML:null"

    /** The mark of a URL or a rule that loads in the hidden web view. */
    private const val WEB_VIEW_MARK = "\"webView\":true"

    /** URL option that tells the rule engine to load the page in the hidden web view. */
    const val WEB_VIEW_OPTION =
        ",{$WEB_VIEW_MARK,\"webViewDelayTime\":900,\"webJs\":\"$WAIT_JS\"}"

    /** Options of earlier versions. Books and sources with them still exist. */
    val OLD_WEB_VIEW_OPTIONS = listOf(
        ",{$WEB_VIEW_MARK}",
        ",{$WEB_VIEW_MARK,\"webViewDelayTime\":900,\"webJs\":\"/_cf_chl_opt/.test(" +
                "document.documentElement.outerHTML)?null:document.documentElement.outerHTML\"}"
    )

    /**
     * Request header of every automatic source. It gives the real user agent of the web view
     * of this phone, read at the time of the request.
     * The app default says "Chrome on Windows". A site check such as Cloudflare compares the
     * user agent with the real browser, sees that they do not agree, and blocks the page.
     * The in-app browser, the hidden web view and the plain requests must all say the same.
     */
    const val HEADER = "@js:JSON.stringify({\"User-Agent\":String(java.getWebViewUA())})"

    /**
     * The check that runs on every page that an automatic source loads. The work is in
     * [SmartSiteCheck]. Without it, a source stops when the pass of the site check gets old,
     * and the user cannot do the check again.
     */
    const val LOGIN_CHECK = "java.smartSiteCheck(result)"

    private const val OLD_CHECK_IF = "var b=String(result.body());" +
            "(b.indexOf('_cf_chl_opt')>-1||(result.code()==500&&b.indexOf('js执行超时')>-1))" +
            "?java.startBrowserAwait(result.url(),'网站验证'"

    /** The checks of an earlier build. They opened a browser for each request. */
    val OLD_LOGIN_CHECKS = listOf("$OLD_CHECK_IF):result", "$OLD_CHECK_IF,false):result")

    /**
     * True when a response is the Cloudflare check and not the page.
     * The hidden web view cannot show the check. It waits for the page and then gives an
     * error, so for a web view source that error counts too.
     */
    fun isBlockedResponse(code: Int, body: String?, webView: Boolean): Boolean {
        val text = body ?: return false
        if (text.contains("_cf_chl_opt")) return true
        return webView && code == 500 &&
                (text.contains("js执行超时") || text.contains("Timed out waiting"))
    }

    /** True when [rule] loads in the hidden web view with the option of this version. */
    fun usesCurrentWebView(rule: String?): Boolean = rule?.contains(WEB_VIEW_OPTION) == true

    /**
     * Rule tail that adds [WEB_VIEW_OPTION] to the end of every URL a rule returns.
     * "\z" is the end of the text. It matches one time only, also after a line break.
     */
    private const val WEB_VIEW_RULE_TAIL = "##\\z##" + WEB_VIEW_OPTION

    /**
     * @param novelMetaOnListPage true when the chapter list page has the og:novel tags of the
     * book. Without them, og:image and og:description belong to the site, not to the book.
     */
    fun build(
        tocUrl: String,
        toc: TocResult,
        content: ContentResult,
        useWebView: Boolean,
        reverse: Boolean = toc.reverse,
        novelMetaOnListPage: Boolean = false,
        fullListUrl: String? = null
    ): SmartSourceSpec {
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
            chapterUrl = "href" + urlTail(useWebView),
            nextTocUrl = toc.nextPageKeyword?.let { pageRule(it, useWebView) },
            content = contentRule,
            nextContentUrl = content.nextPageKeyword?.let { pageRule(it, useWebView) },
            infoName = metaRule("og:novel:book_name"),
            infoAuthor = metaRule("og:novel:author"),
            infoIntro = if (novelMetaOnListPage) metaRule("og:description") else null,
            infoCoverUrl = if (novelMetaOnListPage) metaRule("og:image") else null,
            infoKind = metaRule("og:novel:category"),
            infoLastChapter = "@css:meta[property=\"og:novel:latest_chapter_name\"]@content" +
                    "||meta[property=\"og:novel:lastest_chapter_name\"]@content",
            infoTocUrl = fullListUrl?.let { fullListRule(tocUrl, it, useWebView) }
        )
    }

    /**
     * Rule that makes the address of the full chapter list from the address of the list page.
     * Some sites show a part of the list and load the rest from a second address. That
     * address is the same for all books, with the number of the book in it.
     *
     * The rule takes the numbers in the path of the list page, and puts them into [fullUrl]
     * at the places of the same numbers. So the rule works for other books too.
     * Returns null when [fullUrl] has no number of [pageUrl], or has a sign that a rule
     * cannot hold.
     */
    fun fullListRule(pageUrl: String, fullUrl: String, useWebView: Boolean): String? {
        val pageNumbers = SmartPageAnalyzer.pathNumbers(pageUrl)
        val pathStart = fullUrl.indexOf('/', fullUrl.indexOf("://") + 3)
        if (pathStart < 0) return null
        // A site can have two numbers for one book, for example "/84/84230/".
        val address = StringBuilder()
        var from = 0
        var most = -1
        for (number in Regex("\\d+").findAll(fullUrl, pathStart)) {
            val index = pageNumbers.indexOf(number.value)
            if (number.value.length < 2 || index < 0) continue
            val text = fullUrl.substring(from, number.range.first)
            if (!isPlainForRule(text)) return null
            address.append('\'').append(text).append("'+m[").append(index).append("]+")
            from = number.range.last + 1
            if (index > most) most = index
        }
        if (most < 0) return null
        val rest = fullUrl.substring(from)
        if (!isPlainForRule(rest)) return null
        address.append('\'').append(rest).append('\'')
        val tail = if (useWebView) {
            "+\"" + WEB_VIEW_OPTION.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        } else {
            ""
        }
        // The address of the book can have a web view option after ",{". The numbers of the
        // host are not numbers of the book.
        return "@js:var m=String(baseUrl).split(',{')[0]" +
                ".replace(/^[a-z]+:\\/\\/[^\\/]+/i,'').match(/\\d+/g);" +
                "(m?m.length:0)>$most?$address$tail:''"
    }

    /** False when [text] has a sign that ends a script text or that the rule splitter uses. */
    private fun isPlainForRule(text: String): Boolean {
        return text.none { it in "'\"\\$#@{}<>" || it < ' ' }
    }

    fun urlTail(useWebView: Boolean): String = if (useWebView) WEB_VIEW_RULE_TAIL else ""

    /** True when [rule] sends its URLs to the hidden web view. */
    fun usesWebView(rule: String?): Boolean = rule?.contains(WEB_VIEW_MARK) == true

    /**
     * Moves a paging rule of an older source to the web view mode of a new source.
     * Returns null when [rule] is empty.
     */
    fun convertPageRule(rule: String?, useWebView: Boolean): String? {
        if (rule.isNullOrBlank()) return null
        return rule.substringBefore("##") + urlTail(useWebView)
    }

    /** Removes [WEB_VIEW_OPTION] and any other URL option from a book or chapter URL. */
    fun plainUrl(url: String): String {
        val index = url.indexOf(",{")
        return (if (index > 0) url.substring(0, index) else url).trim()
    }

    private fun pageRule(keyword: String, useWebView: Boolean): String {
        return "text.$keyword@href" + urlTail(useWebView)
    }

    private fun metaRule(property: String): String {
        return "@css:meta[property=\"$property\"]@content"
    }

}

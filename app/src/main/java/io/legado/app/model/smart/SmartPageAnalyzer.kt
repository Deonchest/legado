package io.legado.app.model.smart

import io.legado.app.model.analyzeRule.parseSourceHtml
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URL
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Looks at a novel web page and finds the chapter list, the chapter text and the book details
 * without a hand-written book source.
 *
 * The file has no Android code, so plain JVM unit tests can run it.
 */
object SmartPageAnalyzer {

    /** A page needs at least this many chapter links before it counts as a chapter list. */
    const val MIN_TOC_LINKS = 5

    /** A chapter list this long is accepted without looking for a better page. */
    const val GOOD_TOC_LINKS = 30

    /** A chapter text block needs at least this many characters. */
    const val MIN_CONTENT_LENGTH = 200

    enum class ContentMode {
        /** The text sits directly in the element, usually split by br tags. */
        TEXT_NODES,

        /** The text sits in p children of the element. */
        PARAGRAPHS
    }

    data class TocResult(
        /** CSS selector that returns every chapter link. */
        val listSelector: String,
        /** Absolute chapter URLs in page order, without repeats. */
        val chapterUrls: List<String>,
        val chapterTitles: List<String>,
        /** True when the page lists the newest chapter first. */
        val reverse: Boolean,
        /** Link text of the "next page" link when the list has more pages. */
        val nextPageKeyword: String?
    ) {
        val linkCount: Int get() = chapterUrls.size
    }

    data class ContentResult(
        /** CSS selector of the element that holds the chapter text. */
        val selector: String,
        val mode: ContentMode,
        val textLength: Int,
        /** Link text of the "next page" link when a chapter has more pages. */
        val nextPageKeyword: String?
    )

    data class BookMeta(
        val name: String = "",
        val author: String = "",
        val coverUrl: String = "",
        val intro: String = "",
        val kind: String = ""
    ) {
        /** Keeps the values of this object and fills the blanks from [other]. */
        fun merge(other: BookMeta): BookMeta = BookMeta(
            name = name.ifBlank { other.name },
            author = author.ifBlank { other.author },
            coverUrl = coverUrl.ifBlank { other.coverUrl },
            intro = intro.ifBlank { other.intro },
            kind = kind.ifBlank { other.kind }
        )
    }

    private const val CN_NUM = "0-9０-９零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟"

    private val chapterTitleRegex = Regex(
        "^\\s*(?:\\d+\\s*[.、．]\\s*)?(?:" +
                "第\\s*[$CN_NUM]+\\s*[章节節回卷集部话話篇幕]" +
                "|(?:chapter|chap|ch|episode|ep|volume|vol)\\s*[.:]?\\s*\\d+" +
                "|卷\\s*[$CN_NUM]+" +
                "|序章|序言|楔子|引子|尾声|尾聲|后记|後記|终章|終章|番外|prologue|epilogue" +
                ")",
        RegexOption.IGNORE_CASE
    )
    private val numberedTitleRegex = Regex("^\\s*\\d{1,5}\\s*[.、．:：\\s]\\s*\\S")

    private val chapterNumberRegexes = listOf(
        Regex("第\\s*([$CN_NUM]+)\\s*[章节節回话話篇幕]"),
        Regex("(?:chapter|chap|ch|episode|ep)\\s*[.:]?\\s*(\\d+)", RegexOption.IGNORE_CASE),
        Regex("^\\s*(\\d{1,5})\\s*[.、．:：\\s]")
    )

    private val nextPageKeywords = listOf("下一页", "下一頁", "下页", "下頁")
    private val prevPageKeywords = listOf("上一页", "上一頁", "上页", "上頁")
    private val firstPartRegex = Regex("^(.*[_-])1$")

    /** The address without the query, the fragment and the file ending. */
    private fun urlStem(url: String): String {
        val path = url.substringBefore('#').substringBefore('?').trimEnd('/')
        val slash = path.lastIndexOf('/')
        val dot = path.lastIndexOf('.')
        return if (dot > slash) path.substring(0, dot) else path
    }

    /** The rule engine must drop script links too, so the selector ends with this. */
    private const val LINK_FILTER = "[href]:not([href^=javascript]):not([href^=#])"
    private val nextPageEnglish = Regex("^next(\\s+page)?\\s*[>»›→]*$", RegexOption.IGNORE_CASE)

    /** Link texts that lead to the full chapter list, strongest first. */
    private val tocLinkPatterns = listOf(
        Regex("完整目录|完整目錄|全部章节|全部章節|查看全部|所有章节|所有章節|全部目录|全部目錄|章节目录|章節目錄|查看目录|查看目錄|返回目录|返回目錄|目录列表|章节列表|章節列表|更多章节|更多章節"),
        Regex("^目\\s*[录錄]$|^章\\s*[节節]$|table of contents|^contents$|^index$|^toc$|all chapters|chapter list", RegexOption.IGNORE_CASE),
        Regex("开始阅读|開始閱讀|立即阅读|立即閱讀|点击阅读|點擊閱讀|在线阅读|在線閱讀|免费阅读|免費閱讀|start reading|read now", RegexOption.IGNORE_CASE)
    )

    private val infoLinkRegex =
        Regex("^(书页|書頁|返回书页|返回書頁|书籍详情|書籍詳情|作品详情|小说详情|小說詳情|详情|詳情|简介|簡介)$")

    private val authorRegex =
        Regex("作[\\s\\u00A0]*者[\\s\\u00A0]*[:：][\\s\\u00A0]*([^\\s\\u00A0,，|/<>()（）\\[\\]【】:：]{1,20})")

    private val nameSuffixRegex = Regex(
        "(最新章节列表|最新章節列表|最新章节|最新章節|章节列表|章節列表|章节目录|章節目錄|全文免费阅读|全文免費閱讀|全文阅读|全文閱讀|" +
                "免费阅读|免費閱讀|在线阅读|在線閱讀|无弹窗广告|無彈窗廣告|无弹窗|無彈窗|txt全集下载|txt下载|全集下载|" +
                "目录|目錄|小说|小說)$",
        RegexOption.IGNORE_CASE
    )
    private val titleSplitRegex = Regex("[,，_|—–:：\\-]")

    private val stableNameRegex = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")
    private val longDigitsRegex = Regex("\\d{3,}")
    private val noiseClasses = hashSetOf(
        "active", "current", "cur", "on", "odd", "even", "first", "last", "hover", "selected",
        "visited", "read", "new", "hot", "vip", "clearfix", "cf", "fl", "fr", "left", "right",
        "hide", "show", "hidden", "visible"
    )

    private val contentSkipTags = hashSetOf(
        "script", "style", "noscript", "a", "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6",
        "select", "option", "textarea", "button", "nav", "header", "footer", "head", "title",
        "label", "form", "table", "tbody", "tr", "html"
    )

    private val challengeMarks = listOf(
        "challenges.cloudflare.com",
        "_cf_chl_opt",
        "cf-browser-verification",
        "cf-challenge",
        "<title>Just a moment",
        "Attention Required! | Cloudflare",
        // Cloudflare pages that say "too many requests" or "access denied".
        "error code: 10",
        "You are being rate limited",
        "<title>Access denied",
        "Checking your browser before accessing"
    )

    /** Parses HTML the same way the rule engine does, so selectors match on both sides. */
    fun parse(html: String): Document = parseSourceHtml(html)

    /**
     * True when the HTML has the marks of a "prove you are human" page.
     * A normal page can have the marks too, so also look for a chapter list or a chapter text.
     */
    fun isChallengePage(html: String?): Boolean {
        if (html.isNullOrBlank()) return true
        return challengeMarks.any { html.contains(it, ignoreCase = true) }
    }

    fun isChapterTitle(text: String): Boolean {
        return chapterTitleRegex.containsMatchIn(text) || numberedTitleRegex.containsMatchIn(text)
    }

    /**
     * Finds the chapter list of a page.
     * Returns null when the page has no list of at least [MIN_TOC_LINKS] chapter links.
     */
    fun detectToc(doc: Document, pageUrl: String): TocResult? {
        val body = doc.body()
        val chapterLinks = usableLinks(body).filter { isChapterTitle(it.text()) }
        if (chapterLinks.size < MIN_TOC_LINKS) return null
        // Links of one list share the same chain of tags from the body down.
        val group = chapterLinks.groupBy { tagPath(it) }.maxByOrNull { it.value.size }?.value
            ?: return null
        if (group.size < MIN_TOC_LINKS) return null
        val container = commonAncestor(group)
        val selector = buildListSelector(doc, container, group)
        val selected = kotlin.runCatching { doc.select(selector) }.getOrNull()
            ?.filter { isUsableLink(it) }
            ?: return null
        if (selected.size < MIN_TOC_LINKS) return null
        // The rule engine keeps the last copy of a repeated link, so do the same here.
        val seen = HashSet<String>()
        val urls = ArrayList<String>()
        val titles = ArrayList<String>()
        for (link in selected.asReversed()) {
            val url = absoluteUrl(pageUrl, link.attr("href")) ?: continue
            if (seen.add(url)) {
                urls.add(url)
                titles.add(link.text().trim())
            }
        }
        urls.reverse()
        titles.reverse()
        if (urls.size < MIN_TOC_LINKS) return null
        // Chapters of one book live in one folder. A "latest updates" list of many books does not.
        val largestFolder = urls.groupingBy { it.substringBeforeLast('/') }.eachCount()
            .values.maxOrNull() ?: 0
        if (largestFolder * 10 < urls.size * 6) return null
        return TocResult(
            listSelector = selector,
            chapterUrls = urls,
            chapterTitles = titles,
            reverse = isDescending(titles),
            nextPageKeyword = findPageLink(doc, pageUrl, seen, nextPageKeywords, true)?.first
        )
    }

    /**
     * Finds the element that holds the chapter text.
     * Returns null when no element has at least [MIN_CONTENT_LENGTH] characters of plain text.
     */
    fun detectContent(
        doc: Document,
        pageUrl: String,
        chapterUrls: Set<String> = emptySet()
    ): ContentResult? {
        val body = doc.body()
        var best: Element? = null
        var bestOwn = 0
        var bestParagraphs = 0
        for (el in body.select("*")) {
            if (el.normalName() in contentSkipTags) continue
            var own = 0
            for (node in el.textNodes()) {
                own += node.text().trim().length
            }
            var paragraphs = 0
            for (child in el.children()) {
                if (child.normalName() != "p") continue
                val length = child.text().trim().length
                if (length == 0) continue
                val linkLength = child.select("a").text().length
                if (linkLength * 2 > length) continue
                paragraphs += length
            }
            if (own + paragraphs > bestOwn + bestParagraphs) {
                best = el
                bestOwn = own
                bestParagraphs = paragraphs
            }
        }
        val element = best ?: return null
        val total = bestOwn + bestParagraphs
        if (total < MIN_CONTENT_LENGTH) return null
        return ContentResult(
            selector = uniqueSelector(doc, element),
            mode = if (bestOwn >= bestParagraphs) ContentMode.TEXT_NODES else ContentMode.PARAGRAPHS,
            textLength = total,
            // A link to the next chapter of the list is safe too. The rule engine stops
            // there. Another chapter of this site can have more parts behind the same link.
            nextPageKeyword = findPageLink(doc, pageUrl, emptySet(), nextPageKeywords, false)
                ?.takeIf { isNextPartUrl(pageUrl, it.second) || it.second in chapterUrls }
                ?.first
        )
    }

    /**
     * True when [nextUrl] is a later part of the chapter at [pageUrl], and not another chapter.
     * "5.html" then "5_2.html" is a part. "5.html" then "6.html" is another chapter.
     */
    fun isNextPartUrl(pageUrl: String, nextUrl: String): Boolean {
        val current = urlStem(pageUrl)
        val next = urlStem(nextUrl)
        if (next == current) {
            // Only the query is different, as in "?page=2".
            return stripFragment(nextUrl) != stripFragment(pageUrl)
        }
        if (next.startsWith(current)) {
            return !next[current.length].isLetterOrDigit()
        }
        // "5_1.html" then "5_2.html"
        val first = firstPartRegex.find(current) ?: return false
        return next == first.groupValues[1] + "2"
    }

    /** The folder that holds most of [urls], without the host. Null for an empty list. */
    fun chapterFolder(urls: List<String>): String? {
        return urls.groupingBy { folderPath(it) }.eachCount().maxByOrNull { it.value }?.key
    }

    /** The folder of [url], without the scheme and the host. */
    fun folderPath(url: String): String {
        return url.substringBefore('#').substringBefore('?')
            .substringAfter("://").substringAfter('/', "")
            .substringBeforeLast('/', "")
    }

    /** The address one folder above [pageUrl]. Null at the top of the site. */
    fun parentFolderUrl(pageUrl: String): String? = parentFolder(pageUrl)

    /** Returns the "next page" link of a chapter list that has more than one page. */
    fun findNextPageLink(doc: Document, pageUrl: String, chapterUrls: Set<String>): String? {
        return findPageLink(doc, pageUrl, chapterUrls, nextPageKeywords, true)?.second
    }

    /** Returns the "previous page" link of a chapter list that has more than one page. */
    fun findPrevPageLink(doc: Document, pageUrl: String, chapterUrls: Set<String>): String? {
        return findPageLink(doc, pageUrl, chapterUrls, prevPageKeywords, false)?.second
    }

    /** True when the page carries the og:novel tags of one book. */
    fun hasNovelMeta(doc: Document): Boolean {
        return metaContent(doc, "og:novel:book_name").isNotBlank() ||
                metaContent(doc, "og:novel:author").isNotBlank()
    }

    private val quotedAddress = Regex("[\"']((?:https?:)?/[^\"'\\s<>\\\\]{2,300})[\"']")
    private val fullListWords = Regex("chapter|catalog|mulu|zhangjie|toc|dir|list|volume|menu")
    private val strongListWords = Regex("chapter|catalog|mulu|zhangjie")
    private val otherActionWords = Regex(
        "bookcase|addbook|vote|rating|recommend|comment|review|login|logout|register|" +
                "pay|buy|report|search|download|delete|fav|collect|shelf|mark|like|sign|" +
                "subscri|ticket|reward"
    )
    private val staticFile =
        Regex("\\.(js|css|png|jpe?g|gif|ico|svg|webp|woff2?|ttf|txt|zip|rar|epub|apk)$")
    private val mediaFile = Regex("\\.(mp3|mp4|m4a|webm|ogg|wav|m3u8|ts|bmp|avif|eot|otf|map)$")
    private val visitParam = Regex(
        "_|_t|ts|time|timestamp|rand|random|rnd|cb|callback|token|sign|sig|signature|" +
                "nonce|uid|session|sessionid"
    )
    private val shortVisitParam = Regex("r|t")
    private val plainNumber = Regex("[0-9.]+")
    private val longNumber = Regex("\\d{10,}")
    private val visitWord = Regex("token|sign|auth|session|secret|passw|nonce")
    private val randomText = Regex("[A-Za-z0-9._~+-]{16,}")

    /** True for a time in milliseconds and for a long mix of letters and digits. */
    private fun looksRandom(value: String): Boolean {
        if (longNumber.matches(value)) return true
        return randomText.matches(value) && value.any { it.isDigit() } &&
                value.any { it.isLetter() }
    }
    private val digitRun = Regex("\\d+")

    /** The part of [url] after the host: the path and the query. */
    fun pathPart(url: String): String {
        return url.substringBefore('#').substringAfter("://").substringAfter('/', "")
    }

    /** The numbers in the path of [url], in order. One of them is the number of the book. */
    fun pathNumbers(url: String): List<String> {
        return digitRun.findAll(pathPart(url)).map { it.value }.toList()
    }

    /**
     * Finds addresses in the scripts and tags of a chapter list page that can give the full
     * chapter list. Some sites show a part of the list and load the rest with a button
     * ("展开全部章节"). The address of that load is in the page as a text.
     *
     * An address is a guess. It must have a word like "chapter" or "list", it must have the
     * book number of [pageUrl], and it must not be a chapter of the book.
     * @param known addresses that are not the full list: pages that are open, chapters
     */
    fun findFullListLinks(
        html: String,
        pageUrl: String,
        known: Set<String>,
        chapterFolder: String?
    ): List<String> {
        val numbers = pathNumbers(pageUrl).filter { it.length >= 2 }.toSet()
        if (numbers.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        for (match in quotedAddress.findAll(html)) {
            val url = absoluteUrl(pageUrl, match.groupValues[1])?.let { stripFragment(it) }
                ?: continue
            if (url in found) continue
            if (!fullListWords.containsMatchIn(pathPart(url).lowercase())) continue
            if (!canBeFullList(url, pageUrl, known, numbers, chapterFolder)) continue
            found.add(url)
            if (found.size >= 20) break
        }
        return found.sortedByDescending { strongListWords.containsMatchIn(pathPart(it).lowercase()) }
    }

    /**
     * Picks the addresses that can give the full chapter list from the addresses that the
     * page loaded in the browser. See [SmartLoadLog].
     *
     * The browser loaded these addresses, so they are not guesses from a text. They do not
     * need a word like "chapter". The other conditions of [findFullListLinks] apply.
     * @param loads the addresses, oldest first
     * @return newest first, and before that the addresses with a word like "chapter"
     */
    fun findFullListLoads(
        loads: List<String>,
        pageUrl: String,
        known: Set<String>,
        chapterFolder: String?
    ): List<String> {
        val numbers = pathNumbers(pageUrl).filter { it.length >= 2 }.toSet()
        if (numbers.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        for (load in loads.asReversed()) {
            if (!canBePageLoad(load)) continue
            val url = stableLoadAddress(load, numbers)
            if (url in found) continue
            if (!canBeFullList(url, pageUrl, known, numbers, chapterFolder)) continue
            found.add(url)
            if (found.size >= 20) break
        }
        return found.sortedByDescending { hasListWord(it) }
    }

    /** True when [url] has a word like "chapter" or "list" after its host name. */
    fun hasListWord(url: String): Boolean {
        return fullListWords.containsMatchIn(pathPart(url).lowercase())
    }

    /**
     * Makes an address that the browser loaded good for a book source: without the values
     * that are for one visit only. A time, a random value, a key of the user. A source
     * with such a value works today and fails tomorrow, and a key is private.
     *
     * A value that has a number of the page, for example the book number, stays. A value
     * that is a name stays too, for example "action=get_chapters" or "r=novel/chapters".
     * When the site needs a value that is gone, the address gives no list and the import
     * does not use it.
     * @param numbers the numbers in the address of the page
     */
    fun stableLoadAddress(url: String, numbers: Set<String>): String {
        val clean = stripFragment(url)
        val query = clean.substringAfter('?', "")
        if (query.isEmpty()) return clean
        val kept = query.split('&').filter { part ->
            if (part.isEmpty()) return@filter false
            val name = part.substringBefore('=').lowercase()
            val value = part.substringAfter('=', "")
            if (digitRun.findAll(value).any { it.value in numbers }) return@filter true
            // A time with no name, as in "?1700000000000".
            if (value.isEmpty()) return@filter !longNumber.matches(name)
            if (visitParam.matches(name) || visitWord.containsMatchIn(name)) return@filter false
            if (looksRandom(value)) return@filter false
            // "t=1" or "r=0.52" is a time or a random value. "r=novel/chapters" is not.
            !(shortVisitParam.matches(name) && plainNumber.matches(value))
        }
        val base = clean.substringBefore('?')
        return if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")
    }

    /** False for an address that is not a page: a picture, a script, a font. */
    fun canBePageLoad(url: String): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        val path = pathPart(url).substringBefore('?').lowercase()
        return !staticFile.containsMatchIn(path) && !mediaFile.containsMatchIn(path)
    }

    /**
     * The conditions that each address of a full chapter list must agree with.
     * @param numbers the numbers in the address of the page. One is the number of the book.
     */
    private fun canBeFullList(
        url: String,
        pageUrl: String,
        known: Set<String>,
        numbers: Set<String>,
        chapterFolder: String?
    ): Boolean {
        if (url == stripFragment(pageUrl) || url in known) return false
        // The same page under another host name or with "http" is not a second address.
        if (pathPart(url).trimEnd('/') == pathPart(pageUrl).trimEnd('/')) return false
        val path = pathPart(url).lowercase()
        if (otherActionWords.containsMatchIn(path)) return false
        if (staticFile.containsMatchIn(path.substringBefore('?'))) return false
        if (digitRun.findAll(path).none { it.value in numbers }) return false
        if (chapterFolder != null && folderPath(url) == chapterFolder) return false
        return true
    }

    /**
     * Returns links that probably lead to the full chapter list, best guess first.
     * The parent folder of [pageUrl] is the last guess.
     * [strongOnly] keeps only links that say "full list" in clear words.
     */
    fun findTocLinks(
        doc: Document,
        pageUrl: String,
        strongOnly: Boolean = false,
        withParentFolder: Boolean = true
    ): List<String> {
        val result = LinkedHashSet<String>()
        val links = usableLinks(doc.body()).filter { it.text().trim().length <= 24 }
        val patterns = if (strongOnly) tocLinkPatterns.take(1) else tocLinkPatterns
        for (pattern in patterns) {
            for (link in links) {
                if (!pattern.containsMatchIn(link.text().trim())) continue
                absoluteUrl(pageUrl, link.attr("href"))?.let { result.add(it) }
            }
        }
        if (!strongOnly && withParentFolder) {
            parentFolder(pageUrl)?.let { result.add(it) }
        }
        result.remove(stripFragment(pageUrl))
        return result.toList()
    }

    /** Returns links that probably lead to the book details page. */
    fun findInfoLinks(doc: Document, pageUrl: String, bookName: String): List<String> {
        val result = LinkedHashSet<String>()
        for (link in usableLinks(doc.body())) {
            val text = link.text().trim()
            val isInfo = (bookName.isNotBlank() && text == bookName) || infoLinkRegex.matches(text)
            if (!isInfo) continue
            absoluteUrl(pageUrl, link.attr("href"))?.let { result.add(it) }
        }
        result.remove(stripFragment(pageUrl))
        return result.toList()
    }

    /**
     * Reads the book details from a page.
     * [headingFallback] also takes the name from the h1 or the page title. Use it only on a
     * chapter list or a details page, because the h1 of a chapter page is the chapter title.
     */
    fun extractMeta(doc: Document, pageUrl: String, headingFallback: Boolean): BookMeta {
        var name = metaContent(doc, "og:novel:book_name").trim()
        if (name.length > 60) name = ""
        if (name.isBlank() && metaContent(doc, "og:type").equals("novel", true)) {
            name = cleanBookName(metaContent(doc, "og:title"))
        }
        var author = metaContent(doc, "og:novel:author")
        if (author.isBlank()) {
            author = authorRegex.find(doc.body().text())?.groupValues?.get(1).orEmpty()
        }
        val hasNovelMeta = hasNovelMeta(doc)
        val cover = if (hasNovelMeta) {
            absoluteUrl(pageUrl, metaContent(doc, "og:image")).orEmpty()
        } else ""
        val intro = if (hasNovelMeta) {
            metaContent(doc, "og:description").replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        } else ""
        if (name.isBlank() && headingFallback) {
            // A site can put its own name in an h1. The book name is the one the title starts with.
            val title = doc.title().trim()
            val headings = doc.select("h1").map { cleanBookName(it.text()) }.filter { it.isNotBlank() }
            name = headings.firstOrNull { title.startsWith(it) || title.contains("《$it》") }
                ?: cleanBookName(titleSplitRegex.split(title).firstOrNull().orEmpty())
            if (name.isBlank()) {
                name = headings.firstOrNull().orEmpty()
            }
        }
        return BookMeta(
            name = name,
            author = author.trim(),
            coverUrl = cover,
            intro = intro.trim(),
            kind = metaContent(doc, "og:novel:category")
        )
    }

    /** Removes site text like "最新章节" from the end of a book name. */
    fun cleanBookName(raw: String): String {
        var name = raw.trim().removePrefix("《").removeSuffix("》").trim()
        name = name.substringBefore("》").trim()
        while (true) {
            val next = nameSuffixRegex.replace(name, "").trim()
            if (next == name || next.isEmpty()) break
            name = next
        }
        return if (name.length > 60) "" else name
    }

    /** True when the chapter numbers in [titles] go down instead of up. */
    fun isDescending(titles: List<String>): Boolean {
        val numbers = titles.mapNotNull { chapterNumber(it) }
        if (numbers.size < 4) return false
        var up = 0
        var down = 0
        for (i in 1 until numbers.size) {
            if (numbers[i] > numbers[i - 1]) up++
            if (numbers[i] < numbers[i - 1]) down++
        }
        return down >= 3 && down > up * 2
    }

    fun chapterNumber(title: String): Int? {
        for (regex in chapterNumberRegexes) {
            val raw = regex.find(title)?.groupValues?.get(1) ?: continue
            parseNumber(raw)?.let { return it }
        }
        return null
    }

    /** Reads "123", "１２３", "一百二十三" or "一二三" as a number. */
    fun parseNumber(raw: String): Int? {
        if (raw.isEmpty() || raw.length > 12) return null
        val text = StringBuilder()
        for (c in raw) {
            text.append(
                when (c) {
                    in '０'..'９' -> '0' + (c - '０')
                    '〇' -> '零'
                    '两' -> '二'
                    '壹' -> '一'
                    '贰' -> '二'
                    '叁' -> '三'
                    '肆' -> '四'
                    '伍' -> '五'
                    '陆' -> '六'
                    '柒' -> '七'
                    '捌' -> '八'
                    '玖' -> '九'
                    '拾' -> '十'
                    '佰' -> '百'
                    '仟' -> '千'
                    else -> c
                }
            )
        }
        if (text.all { it in '0'..'9' }) return text.toString().toIntOrNull()
        val digits = "零一二三四五六七八九"
        if (text.all { it in digits }) {
            if (text.length > 9) return null
            var value = 0
            for (c in text) value = value * 10 + digits.indexOf(c)
            return value
        }
        var total = 0
        var section = 0
        var number = 0
        for (c in text) {
            val digit = digits.indexOf(c)
            when {
                digit >= 0 -> number = digit
                c == '十' -> {
                    section += (if (number == 0) 1 else number) * 10
                    number = 0
                }

                c == '百' -> {
                    section += number * 100
                    number = 0
                }

                c == '千' -> {
                    section += number * 1000
                    number = 0
                }

                c == '万' -> {
                    total += (section + number) * 10000
                    section = 0
                    number = 0
                }

                else -> return null
            }
        }
        return total + section + number
    }

    /** Makes [href] absolute against [baseUrl]. Returns null for script links and bad URLs. */
    fun absoluteUrl(baseUrl: String, href: String?): String? {
        val link = href?.trim().orEmpty()
        if (link.isEmpty() || link.startsWith("#")) return null
        if (link.startsWith("javascript", true) || link.startsWith("mailto:", true)) return null
        val absolute = kotlin.runCatching { URL(URL(baseUrl), link).toString() }.getOrNull()
            ?: return null
        if (!absolute.startsWith("http://", true) && !absolute.startsWith("https://", true)) {
            return null
        }
        return stripFragment(absolute)
    }

    fun stripFragment(url: String): String = url.substringBefore('#')

    private fun parentFolder(pageUrl: String): String? {
        val url = kotlin.runCatching { URL(stripFragment(pageUrl)) }.getOrNull() ?: return null
        val path = url.path.orEmpty()
        if (path.isEmpty() || path == "/") return null
        val trimmed = path.trimEnd('/')
        val parent = trimmed.substringBeforeLast('/', "")
        if (parent.isEmpty()) return null
        return "${url.protocol}://${url.authority}$parent/"
    }

    private fun metaContent(doc: Document, property: String): String {
        val element = doc.selectFirst("meta[property=\"$property\"]")
            ?: doc.selectFirst("meta[name=\"$property\"]")
        return element?.attr("content")?.trim().orEmpty()
    }

    private fun isUsableLink(link: Element): Boolean {
        val href = link.attr("href").trim()
        if (href.isEmpty() || href.startsWith("#")) return false
        if (href.startsWith("javascript", true) || href.startsWith("mailto:", true)) return false
        return link.text().trim().length in 1..80
    }

    private fun usableLinks(root: Element): List<Element> {
        return root.select("a[href]").filter { isUsableLink(it) }
    }

    private fun tagPath(element: Element): String {
        val names = ArrayList<String>()
        var current: Element? = element
        while (current != null && current.normalName() != "body") {
            names.add(current.normalName())
            current = current.parent()
        }
        return names.asReversed().joinToString(">")
    }

    private fun commonAncestor(elements: List<Element>): Element {
        var chain: List<Element> = elements.first().parents()
        for (element in elements) {
            val parents = Collections.newSetFromMap(IdentityHashMap<Element, Boolean>())
            parents.addAll(element.parents())
            if (chain.all { it in parents }) continue
            chain = chain.filter { it in parents }
        }
        return chain.first()
    }

    private fun stableClasses(element: Element): List<String> {
        return element.classNames().filter { isStableName(it) && it.lowercase() !in noiseClasses }
    }

    private fun isStableName(name: String): Boolean {
        return name.length in 1..40 && stableNameRegex.matches(name) &&
                !longDigitsRegex.containsMatchIn(name)
    }

    /** Builds "container>step>step>a" where every chapter link shares each step. */
    private fun buildListSelector(doc: Document, container: Element, group: List<Element>): String {
        var depth = 0
        var current: Element? = group.first()
        while (current != null && current !== container) {
            depth++
            current = current.parent()
        }
        val steps = ArrayList<String>()
        // level 0 is the link itself, level depth - 1 is the child of the container.
        for (level in depth - 1 downTo 0) {
            var tag = ""
            var classes: MutableSet<String>? = null
            for (link in group) {
                var element: Element = link
                repeat(level) { element = element.parent() ?: element }
                tag = element.normalName()
                val own = stableClasses(element)
                val shared = classes
                if (shared == null) {
                    classes = LinkedHashSet(own)
                } else {
                    shared.retainAll(own.toSet())
                }
                if (classes?.isEmpty() == true) break
            }
            steps.add(tag + classes.orEmpty().take(2).joinToString("") { ".$it" })
        }
        steps[steps.lastIndex] = steps.last() + LINK_FILTER
        return uniqueSelector(doc, container) + ">" + steps.joinToString(">")
    }

    /** Returns a short CSS selector for [element], unique in the page when possible. */
    private fun uniqueSelector(doc: Document, element: Element, depth: Int = 0): String {
        if (element.normalName() == "body" || element.parent() == null) return "body"
        val id = element.id()
        if (isStableName(id) && selectCount(doc, "#$id") == 1) return "#$id"
        val classes = stableClasses(element).take(2)
        val own = element.normalName() + classes.joinToString("") { ".$it" }
        if (classes.isNotEmpty() && selectCount(doc, own) == 1) return own
        if (depth >= 5) return own
        val parent = element.parent() ?: return own
        return uniqueSelector(doc, parent, depth + 1) + ">" + own
    }

    private fun selectCount(doc: Document, selector: String): Int {
        return kotlin.runCatching { doc.select(selector).size }.getOrDefault(0)
    }

    /**
     * Finds a paging link.
     * @return the keyword in the link text and the absolute link address
     */
    private fun findPageLink(
        doc: Document,
        pageUrl: String,
        chapterUrls: Set<String>,
        keywords: List<String>,
        allowEnglishNext: Boolean
    ): Pair<String, String>? {
        val current = stripFragment(pageUrl)
        for (link in doc.body().select("a[href]")) {
            val text = link.text().trim()
            if (text.isEmpty() || text.length > 12) continue
            val keyword = keywords.firstOrNull { text.startsWith(it) }
                ?: (if (allowEnglishNext && nextPageEnglish.matches(text)) "Next" else null)
                ?: continue
            val url = absoluteUrl(pageUrl, link.attr("href")) ?: continue
            if (url == current || url in chapterUrls) continue
            // The rule engine looks for the keyword in the own text of an element.
            if (!link.ownText().contains(keyword, ignoreCase = true)) continue
            return keyword to url
        }
        return null
    }

}

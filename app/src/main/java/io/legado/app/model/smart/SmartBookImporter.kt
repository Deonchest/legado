package io.legado.app.model.smart

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookSourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.replaceBookAfterSourceChange
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.update
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.smart.SmartPageAnalyzer.BookMeta
import io.legado.app.model.smart.SmartPageAnalyzer.ContentResult
import io.legado.app.model.smart.SmartPageAnalyzer.TocResult
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.main.bookshelf.mergeBookGroupForUrlAdd
import io.legado.app.ui.main.bookshelf.migrateBookForUrlAdd
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document

/**
 * Adds a book to the bookshelf from any novel web page.
 * It writes the book source for the site by itself, so the user needs no hand-written source.
 */
object SmartBookImporter {

    /** Group name of every automatic book source. */
    const val SMART_GROUP = "智能识别"

    /** Most pages to open while looking for the chapter list. */
    private const val MAX_HOPS = 4

    /** Most pages to go back to reach the first page of a chapter list. */
    private const val MAX_BACK_PAGES = 30

    class ImportResult(
        val book: Book,
        val chapterCount: Int,
        /** True when the book was on the bookshelf with this address before this call. */
        val alreadyOnShelf: Boolean,
        /** True when a book with the same name and author moved to this web page. */
        val movedExisting: Boolean = false
    )

    class SmartImportException(msg: String) : NoStackTraceException(msg)

    fun isSmartSource(source: BookSource): Boolean {
        return source.bookSourceGroup?.contains(SMART_GROUP) == true
    }

    /**
     * @param pageUrl address of a chapter list, a chapter or a book details page
     * @param pageHtml HTML of that page as the browser shows it, when the caller has it
     * @param groupId bookshelf group of the new book, 0 for none
     */
    suspend fun importFromPage(
        pageUrl: String,
        pageHtml: String? = null,
        groupId: Long = 0
    ): ImportResult = withContext(Dispatchers.IO) {
        val startUrl = cleanUrl(pageUrl)
        val startOrigin = NetworkUtils.getBaseUrl(startUrl)
            ?: throw SmartImportException("这不是一个网页地址：$pageUrl")
        val site = NetworkUtils.getSubDomain(startUrl)
        val session = Session(startOrigin)

        // Step 1: find the page with the chapter list. Stay on the site of the start page.
        var current: Page? = pageHtml
            ?.let { Page(startUrl, it) }
            ?.takeIf { !it.isBlocked() }
            ?: session.fetch(startUrl) { true }
        current ?: throw SmartImportException("打不开这个网页。请在浏览器里等网页显示完，再试一次。")
        val visited = HashSet<String>()
        val pages = ArrayList<Page>()
        var tocPage: Page? = null
        var toc: TocResult? = null
        var hops = 0
        while (current != null && hops++ < MAX_HOPS) {
            currentCoroutineContext().ensureActive()
            val page = current
            visited.add(page.url)
            visited.add(cleanUrl(page.requestUrl))
            pages.add(page)
            val found = SmartPageAnalyzer.detectToc(page.doc, page.url)
            if (found != null && isBetterToc(found, toc)) {
                toc = found
                tocPage = page
            }
            if (found != null &&
                (found.linkCount >= SmartPageAnalyzer.GOOD_TOC_LINKS || found.nextPageKeyword != null)
            ) break
            // With a list in hand, only a link that says "full list" can lead to a better one.
            val next = SmartPageAnalyzer.findTocLinks(page.doc, page.url, strongOnly = toc != null)
                .firstOrNull { it !in visited && NetworkUtils.getSubDomain(it) == site }
                ?: break
            visited.add(next)
            current = session.fetch(next) {
                SmartPageAnalyzer.detectToc(it.doc, it.url) != null ||
                        SmartPageAnalyzer.detectContent(it.doc, it.url) != null
            }
        }
        var finalTocPage = tocPage
        var finalToc = toc
        if (finalTocPage == null || finalToc == null) {
            throw SmartImportException("没有找到章节目录。请打开这本小说的目录页，再试一次。")
        }

        // Step 1b: a list with more pages must start at its first page.
        val backVisited = hashSetOf(finalTocPage.url)
        var back = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val prevUrl = SmartPageAnalyzer.findPrevPageLink(
                finalTocPage!!.doc, finalTocPage.url, finalToc!!.chapterUrls.toSet()
            ) ?: break
            if (!backVisited.add(prevUrl) || NetworkUtils.getSubDomain(prevUrl) != site) break
            if (back++ >= MAX_BACK_PAGES) {
                throw SmartImportException("这个目录的页数太多。请翻到目录的第一页，再试一次。")
            }
            val prevPage = session.fetch(prevUrl) {
                SmartPageAnalyzer.detectToc(it.doc, it.url) != null
            } ?: break
            val prevToc = SmartPageAnalyzer.detectToc(prevPage.doc, prevPage.url) ?: break
            if (prevToc.listSelector != finalToc.listSelector) break
            finalTocPage = prevPage
            finalToc = prevToc
        }
        val tocFirstPage: Page = finalTocPage!!
        val tocResult: TocResult = finalToc!!
        val tocUrl = tocFirstPage.url
        val origin = NetworkUtils.getBaseUrl(tocUrl)
            ?: throw SmartImportException("这不是一个网页地址：$tocUrl")
        (appDb.bookDao.getBook(tocUrl)
            ?: appDb.bookDao.getBook(tocUrl + SmartSourceRules.WEB_VIEW_OPTION))?.let {
            return@withContext existing(it, groupId)
        }

        // Step 2: open one chapter and find the text block.
        val content = findContent(session, tocResult, pages)
            ?: throw SmartImportException("找到了目录，但是没有找到正文。这个网站可能把正文做成了图片，或者需要登录。")

        // Step 3: collect the book name, the author and the cover.
        val meta = collectMeta(session, pages, tocFirstPage, site)
        if (meta.name.isBlank()) {
            throw SmartImportException("没有找到书名。请打开这本小说的目录页，再试一次。")
        }

        // Step 4: get a book source that works. Test it with the real rule engine.
        val handWritten = appDb.bookSourceDao.getBookSource(origin)
        val sourceKey = if (handWritten == null || isSmartSource(handWritten)) {
            origin
        } else {
            "$origin#smart"
        }
        val oldSource = appDb.bookSourceDao.getBookSource(sourceKey)?.takeIf { isSmartSource(it) }
        var verified: Verified? = null
        var lastError: Throwable? = null
        if (oldSource != null) {
            // The source of an earlier book of this site. Other books depend on it, so keep it
            // as it is when it also reads this book.
            try {
                verified = verifyOld(oldSource, tocUrl, tocResult, meta)
            } catch (e: Throwable) {
                currentCoroutineContext().ensureActive()
                lastError = e
            }
        }
        if (verified == null) {
            val novelMeta = SmartPageAnalyzer.hasNovelMeta(tocFirstPage.doc)
            val modes = if (session.needWebView) listOf(true) else listOf(false, true)
            for (useWebView in modes) {
                currentCoroutineContext().ensureActive()
                try {
                    verified = verifyNew(
                        sourceKey, origin, tocUrl, tocResult, content, meta,
                        useWebView, novelMeta, oldSource
                    )
                    break
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    lastError = e
                    AppLog.put(
                        "智能识别校验失败(webView=$useWebView) $tocUrl\n${e.localizedMessage}", e
                    )
                }
            }
        }
        val done = verified ?: throw SmartImportException(
            "识别出的规则读不到内容：${lastError?.localizedMessage ?: "未知错误"}"
        )

        // Step 5: save the source, the book and the chapters.
        val book = done.book
        // The bookshelf holds one book for each name and author. Saving a second one would
        // delete the first one with its reading position.
        val sameName = appDb.bookDao.getBook(book.name, book.author)
        if (sameName != null && sameName.bookUrl != book.bookUrl && sameName.isLocal) {
            throw SmartImportException("书架上已经有一本同名的本地书《${book.name}》。请先把它改名或者移出书架，再试一次。")
        }
        if (sameName != null && sameName.bookUrl != book.bookUrl &&
            sameName.origin == done.source.bookSourceUrl && book.author.isBlank()
        ) {
            throw SmartImportException(
                "书架上已经有一本从这个网站加入的《${book.name}》，而且这本书找不到作者，无法确认是不是同一本书。"
            )
        }
        if (done.sourceChanged) {
            appDb.bookSourceDao.insert(done.source)
        }
        if (sameName != null && sameName.bookUrl != book.bookUrl) {
            // The same book from another source. Move it here and keep the reading position.
            val moved = migrateBookForUrlAdd(sameName, book, done.chapters, groupId)
            replaceBookAfterSourceChange(sameName, moved, done.chapters, clearActiveReader = false)
            return@withContext ImportResult(moved, done.chapters.size, false, movedExisting = true)
        }
        book.order = appDb.bookDao.minOrder - 1
        book.group = mergeBookGroupForUrlAdd(book.group, groupId)
        book.save()
        appDb.bookChapterDao.delByBook(book.bookUrl)
        appDb.bookChapterDao.insert(*done.chapters.toTypedArray())
        ImportResult(book, done.chapters.size, false)
    }

    private fun existing(book: Book, groupId: Long): ImportResult {
        val group = mergeBookGroupForUrlAdd(book.group, groupId)
        if (group != book.group) {
            book.group = group
            book.update()
        }
        return ImportResult(book, book.totalChapterNum, true)
    }

    private fun cleanUrl(url: String): String {
        return SmartPageAnalyzer.stripFragment(SmartSourceRules.plainUrl(url))
    }

    /** A longer list only wins when it is the same book, so it must hold the list in hand. */
    private fun isBetterToc(found: TocResult, current: TocResult?): Boolean {
        if (current == null) return true
        if (found.linkCount <= current.linkCount) return false
        val urls = found.chapterUrls.toHashSet()
        val shared = current.chapterUrls.count { it in urls }
        return shared * 2 >= current.linkCount
    }

    private suspend fun findContent(
        session: Session,
        toc: TocResult,
        pages: List<Page>
    ): ContentResult? {
        val urls = toc.chapterUrls
        val picks = listOf(urls.size / 2, urls.size / 2 + 1, urls.size / 4, 0)
            .filter { it in urls.indices }
            .distinct()
        for (index in picks) {
            currentCoroutineContext().ensureActive()
            val page = session.fetch(urls[index]) {
                SmartPageAnalyzer.detectContent(it.doc, it.url) != null
            } ?: continue
            SmartPageAnalyzer.detectContent(page.doc, page.url)?.let { return it }
        }
        // The fetch failed, so use a chapter page that the user opened in the browser.
        for (page in pages) {
            if (SmartPageAnalyzer.detectToc(page.doc, page.url) != null) continue
            SmartPageAnalyzer.detectContent(page.doc, page.url)?.let { return it }
        }
        return null
    }

    private suspend fun collectMeta(
        session: Session,
        pages: List<Page>,
        tocPage: Page,
        site: String
    ): BookMeta {
        var meta = BookMeta()
        for (page in pages) {
            meta = meta.merge(SmartPageAnalyzer.extractMeta(page.doc, page.url, false))
        }
        meta = meta.merge(SmartPageAnalyzer.extractMeta(tocPage.doc, tocPage.url, true))
        if (meta.author.isNotBlank() && meta.coverUrl.isNotBlank()) return meta
        // The chapter list page often has no author. The book details page has it.
        val known = pages.map { it.url }.toSet()
        val infoUrl = SmartPageAnalyzer.findInfoLinks(tocPage.doc, tocPage.url, meta.name)
            .firstOrNull { it !in known && NetworkUtils.getSubDomain(it) == site }
            ?: return meta
        val infoPage = session.fetch(infoUrl) { true } ?: return meta
        val info = SmartPageAnalyzer.extractMeta(infoPage.doc, infoPage.url, false)
        // Only trust the details page when it is about the same book.
        if (info.name.isNotBlank() && meta.name.isNotBlank() && info.name != meta.name) return meta
        return meta.merge(info)
    }

    private class Verified(
        val source: BookSource,
        val book: Book,
        val chapters: List<BookChapter>,
        /** False when [source] is in the database as it is. */
        val sourceChanged: Boolean
    )

    private fun newBook(source: BookSource, bookUrl: String, meta: BookMeta): Book {
        return Book(
            bookUrl = bookUrl,
            origin = source.bookSourceUrl,
            originName = source.bookSourceName,
            name = meta.name,
            author = meta.author,
            coverUrl = meta.coverUrl.ifBlank { null },
            intro = meta.intro.ifBlank { null },
            kind = meta.kind.ifBlank { null }
        )
    }

    /** Reads the chapter list of [book] with [source]. Throws when most chapters are missing. */
    private suspend fun readChapters(source: BookSource, book: Book, toc: TocResult): List<BookChapter> {
        WebBook.getBookInfoAwait(source, book, canReName = false)
        val chapters = WebBook.getChapterListAwait(source, book).getOrThrow()
        if (chapters.size * 2 < toc.linkCount) {
            throw SmartImportException("目录只读到 ${chapters.size} 章，网页上有 ${toc.linkCount} 章")
        }
        return chapters
    }

    /** Reads one chapter in the middle of the book. Throws when it has no text. */
    private suspend fun checkContent(source: BookSource, book: Book, chapters: List<BookChapter>) {
        val index = chapters.size / 2
        val text = WebBook.getContentAwait(
            bookSource = source,
            book = book,
            bookChapter = chapters[index],
            nextChapterUrl = chapters.getOrNull(index + 1)?.url,
            needSave = false
        )
        if (text.trim().length < 20) {
            throw SmartImportException("正文是空的")
        }
    }

    /** Tests a source that is in the database. Throws when it does not read this book. */
    private suspend fun verifyOld(
        source: BookSource,
        tocUrl: String,
        toc: TocResult,
        meta: BookMeta
    ): Verified {
        val webView = SmartSourceRules.usesWebView(source.ruleToc?.chapterUrl)
        val bookUrl = if (webView) tocUrl + SmartSourceRules.WEB_VIEW_OPTION else tocUrl
        val book = newBook(source, bookUrl, meta)
        val chapters = readChapters(source, book, toc)
        if (SmartPageAnalyzer.isDescending(chapters.map { it.title })) {
            throw SmartImportException("目录的顺序反了")
        }
        checkContent(source, book, chapters)
        return Verified(source, book, chapters, sourceChanged = false)
    }

    /** Writes a new source and tests it. Throws when it does not read this book. */
    private suspend fun verifyNew(
        sourceKey: String,
        origin: String,
        tocUrl: String,
        toc: TocResult,
        content: ContentResult,
        meta: BookMeta,
        useWebView: Boolean,
        novelMetaOnListPage: Boolean,
        oldSource: BookSource?
    ): Verified {
        var reverse = toc.reverse
        var source: BookSource
        var book: Book
        var chapters: List<BookChapter>
        var round = 0
        while (true) {
            val spec = SmartSourceRules.build(
                tocUrl, toc, content, useWebView, reverse, novelMetaOnListPage
            )
            source = buildSource(sourceKey, origin, spec, oldSource)
            book = newBook(source, spec.bookUrl, meta)
            chapters = readChapters(source, book, toc)
            // The server can send the list in another order than the browser shows it.
            if (round++ == 0 && SmartPageAnalyzer.isDescending(chapters.map { it.title })) {
                reverse = !reverse
                continue
            }
            break
        }
        checkContent(source, book, chapters)
        return Verified(source, book, chapters, sourceChanged = true)
    }

    private fun buildSource(
        sourceKey: String,
        origin: String,
        spec: SmartSourceSpec,
        oldSource: BookSource?
    ): BookSource {
        val host = origin.substringAfter("://")
        // A short book has no "next page" link. Keep the paging of the older source, because
        // longer books of the same site need it.
        val nextTocUrl = spec.nextTocUrl
            ?: SmartSourceRules.convertPageRule(oldSource?.ruleToc?.nextTocUrl, spec.useWebView)
        val nextContentUrl = spec.nextContentUrl
            ?: SmartSourceRules.convertPageRule(
                oldSource?.ruleContent?.nextContentUrl, spec.useWebView
            )
        return BookSource(
            bookSourceUrl = sourceKey,
            bookSourceName = "智能·$host",
            bookSourceGroup = SMART_GROUP,
            bookSourceType = BookSourceType.default,
            customOrder = oldSource?.customOrder ?: (appDb.bookSourceDao.maxOrder + 1),
            enabled = true,
            enabledExplore = false,
            enabledCookieJar = true,
            bookSourceComment = "这个书源是“网页搜索”自动生成的。网站改版后，请在网页里再点一次“加入书架”。",
            lastUpdateTime = System.currentTimeMillis(),
            ruleBookInfo = BookInfoRule(
                name = spec.infoName,
                author = spec.infoAuthor,
                intro = spec.infoIntro,
                kind = spec.infoKind,
                lastChapter = spec.infoLastChapter,
                coverUrl = spec.infoCoverUrl
            ),
            ruleToc = TocRule(
                chapterList = spec.chapterList,
                chapterName = spec.chapterName,
                chapterUrl = spec.chapterUrl,
                nextTocUrl = nextTocUrl
            ),
            ruleContent = ContentRule(
                content = spec.content,
                nextContentUrl = nextContentUrl
            )
        )
    }

    /** One loaded web page. */
    private class Page(val requestUrl: String, val html: String, finalUrl: String = requestUrl) {
        /** Address after redirects, without the fragment and without URL options. */
        val url: String = SmartPageAnalyzer.stripFragment(SmartSourceRules.plainUrl(finalUrl))
        val doc: Document by lazy { SmartPageAnalyzer.parse(html) }

        /**
         * True for a "prove you are human" page. A normal page can load the same check script,
         * so a page with a chapter list or a chapter text is not blocked.
         */
        fun isBlocked(): Boolean {
            if (html.isBlank()) return true
            if (!SmartPageAnalyzer.isChallengePage(html)) return false
            return SmartPageAnalyzer.detectToc(doc, url) == null &&
                    SmartPageAnalyzer.detectContent(doc, url) == null
        }
    }

    /** Loads pages for one site and remembers whether the site needs the hidden web view. */
    private class Session(origin: String) {

        /** True after the plain request failed and the hidden web view worked. */
        var needWebView = false
            private set

        // Not saved. It only gives the requests the cookies and headers of the site.
        private val source = BookSource(
            bookSourceUrl = origin,
            bookSourceName = origin,
            enabledCookieJar = true
        )

        /**
         * Loads [url] with a plain request first and with the hidden web view second.
         * @param accept tells whether the page has what the caller needs
         * @return the page, or null when both ways failed
         */
        suspend fun fetch(url: String, accept: (Page) -> Boolean): Page? {
            var plain: Page? = null
            if (!needWebView) {
                plain = load(url, false)
                if (plain != null && accept(plain)) return plain
            }
            val rendered = load(url, true)
            if (rendered != null && accept(rendered)) {
                needWebView = true
                return rendered
            }
            return plain ?: rendered
        }

        private suspend fun load(url: String, webView: Boolean): Page? {
            currentCoroutineContext().ensureActive()
            return try {
                val response = AnalyzeUrl(
                    mUrl = if (webView) url + SmartSourceRules.WEB_VIEW_OPTION else url,
                    source = source,
                    coroutineContext = currentCoroutineContext()
                ).getStrResponseAwait()
                val body = response.body
                if (body == null) {
                    null
                } else {
                    Page(url, body, response.url).takeIf { !it.isBlocked() }
                }
            } catch (e: Throwable) {
                // A web view timeout is a cancel error of its own. Only stop when the user
                // cancelled the whole job.
                currentCoroutineContext().ensureActive()
                AppLog.put("智能识别打开网页失败(webView=$webView) $url\n${e.localizedMessage}", e)
                null
            }
        }
    }

}

package io.legado.app.model.smart

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookSourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.smart.SmartPageAnalyzer.BookMeta
import io.legado.app.model.smart.SmartPageAnalyzer.ContentResult
import io.legado.app.model.smart.SmartPageAnalyzer.TocResult
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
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

    private const val MAX_HOPS = 4

    class ImportResult(
        val book: Book,
        val chapterCount: Int,
        /** True when the book was on the bookshelf before this call. */
        val alreadyOnShelf: Boolean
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
        val startUrl = SmartPageAnalyzer.stripFragment(SmartSourceRules.plainUrl(pageUrl))
        val origin = NetworkUtils.getBaseUrl(startUrl)
            ?: throw SmartImportException("这不是一个网页地址：$pageUrl")
        val session = Session(origin)

        // Step 1: find the page with the chapter list.
        var current: Page? = pageHtml
            ?.takeIf { !SmartPageAnalyzer.isChallengePage(it) }
            ?.let { Page(startUrl, it) }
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
            visited.add(startUrlOf(page.requestUrl))
            pages.add(page)
            val found = SmartPageAnalyzer.detectToc(page.doc, page.url)
            if (found != null && (toc == null || found.linkCount > toc.linkCount)) {
                toc = found
                tocPage = page
            }
            if (found != null &&
                (found.linkCount >= SmartPageAnalyzer.GOOD_TOC_LINKS || found.nextPageKeyword != null)
            ) break
            val next = SmartPageAnalyzer.findTocLinks(page.doc, page.url)
                .firstOrNull { it !in visited }
                ?: break
            visited.add(next)
            current = session.fetch(next) {
                SmartPageAnalyzer.detectToc(it.doc, it.url) != null ||
                        SmartPageAnalyzer.detectContent(it.doc, it.url) != null
            }
        }
        val finalTocPage = tocPage
        val finalToc = toc
        if (finalTocPage == null || finalToc == null) {
            throw SmartImportException("没有找到章节目录。请打开这本小说的目录页，再试一次。")
        }
        val tocUrl = finalTocPage.url
        appDb.bookDao.getBook(tocUrl)?.let { return@withContext existing(it) }
        appDb.bookDao.getBook(tocUrl + SmartSourceRules.WEB_VIEW_OPTION)?.let {
            return@withContext existing(it)
        }

        // Step 2: open one chapter and find the text block.
        val content = findContent(session, finalToc, pages)
            ?: throw SmartImportException("找到了目录，但是没有找到正文。这个网站可能把正文做成了图片，或者需要登录。")

        // Step 3: collect the book name, the author and the cover.
        val meta = collectMeta(session, pages, finalTocPage)
        if (meta.name.isBlank()) {
            throw SmartImportException("没有找到书名。请打开这本小说的目录页，再试一次。")
        }

        // Step 4: write the book source and test it with the real rule engine.
        val existingSource = appDb.bookSourceDao.getBookSource(origin)
        val sourceKey = if (existingSource == null || isSmartSource(existingSource)) {
            origin
        } else {
            "$origin#smart"
        }
        val oldSmartSource = appDb.bookSourceDao.getBookSource(sourceKey)
        var verified: Verified? = null
        var lastError: Throwable? = null
        val modes = if (session.needWebView) listOf(true) else listOf(false, true)
        for (useWebView in modes) {
            currentCoroutineContext().ensureActive()
            try {
                verified = verify(
                    sourceKey, origin, tocUrl, finalToc, content, meta, useWebView, oldSmartSource
                )
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                AppLog.put("智能识别校验失败(webView=$useWebView) $tocUrl\n${e.localizedMessage}", e)
            }
        }
        val done = verified ?: throw SmartImportException(
            "识别出的规则读不到内容：${lastError?.localizedMessage ?: "未知错误"}"
        )

        // Step 5: save the source, the book and the chapters.
        val book = done.book
        appDb.bookSourceDao.insert(done.source)
        book.order = appDb.bookDao.minOrder - 1
        if (groupId > 0) {
            book.group = groupId
        }
        book.save()
        appDb.bookChapterDao.delByBook(book.bookUrl)
        appDb.bookChapterDao.insert(*done.chapters.toTypedArray())
        ImportResult(book, done.chapters.size, false)
    }

    private fun existing(book: Book): ImportResult {
        return ImportResult(book, book.totalChapterNum, true)
    }

    private fun startUrlOf(url: String): String {
        return SmartPageAnalyzer.stripFragment(SmartSourceRules.plainUrl(url))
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

    private suspend fun collectMeta(session: Session, pages: List<Page>, tocPage: Page): BookMeta {
        var meta = BookMeta()
        for (page in pages) {
            meta = meta.merge(SmartPageAnalyzer.extractMeta(page.doc, page.url, false))
        }
        val heading = SmartPageAnalyzer.extractMeta(tocPage.doc, tocPage.url, true)
        meta = meta.merge(heading)
        if (meta.author.isNotBlank() && meta.coverUrl.isNotBlank()) return meta
        // The chapter list page often has no author. The book details page has it.
        val known = pages.map { it.url }.toSet()
        val infoUrl = SmartPageAnalyzer.findInfoLinks(tocPage.doc, tocPage.url, meta.name)
            .firstOrNull { it !in known }
            ?: return meta
        val infoPage = kotlin.runCatching { session.fetch(infoUrl) { true } }.getOrNull()
            ?: return meta
        val info = SmartPageAnalyzer.extractMeta(infoPage.doc, infoPage.url, false)
        // Only trust the details page when it is about the same book.
        if (info.name.isNotBlank() && meta.name.isNotBlank() && info.name != meta.name) return meta
        return meta.merge(info)
    }

    private class Verified(
        val source: BookSource,
        val book: Book,
        val chapters: List<BookChapter>
    )

    private suspend fun verify(
        sourceKey: String,
        origin: String,
        tocUrl: String,
        toc: TocResult,
        content: ContentResult,
        meta: BookMeta,
        useWebView: Boolean,
        oldSource: BookSource?
    ): Verified {
        var reverse = toc.reverse
        var source: BookSource
        var book: Book
        var chapters: List<BookChapter>
        var round = 0
        while (true) {
            val spec = SmartSourceRules.build(tocUrl, toc, content, useWebView, reverse)
            source = buildSource(sourceKey, origin, spec, oldSource)
            book = Book(
                bookUrl = spec.bookUrl,
                origin = source.bookSourceUrl,
                originName = source.bookSourceName,
                name = meta.name,
                author = meta.author,
                coverUrl = meta.coverUrl.ifBlank { null },
                intro = meta.intro.ifBlank { null },
                kind = meta.kind.ifBlank { null }
            )
            WebBook.getBookInfoAwait(source, book, canReName = false)
            chapters = WebBook.getChapterListAwait(source, book).getOrThrow()
            if (chapters.size * 2 < toc.linkCount) {
                throw SmartImportException("目录只读到 ${chapters.size} 章，网页上有 ${toc.linkCount} 章")
            }
            // The server can send the list in another order than the browser shows it.
            if (round++ == 0 && SmartPageAnalyzer.isDescending(chapters.map { it.title })) {
                reverse = !reverse
                continue
            }
            break
        }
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
        return Verified(source, book, chapters)
    }

    private fun buildSource(
        sourceKey: String,
        origin: String,
        spec: SmartSourceSpec,
        oldSource: BookSource?
    ): BookSource {
        val host = origin.substringAfter("://")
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
                nextTocUrl = spec.nextTocUrl
            ),
            ruleContent = ContentRule(
                content = spec.content,
                nextContentUrl = spec.nextContentUrl
            )
        )
    }

    /** One loaded web page. */
    private class Page(val requestUrl: String, val html: String, finalUrl: String = requestUrl) {
        /** Address after redirects, without the fragment and without URL options. */
        val url: String = SmartPageAnalyzer.stripFragment(SmartSourceRules.plainUrl(finalUrl))
        val doc: Document by lazy { SmartPageAnalyzer.parse(html) }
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
                if (body == null || SmartPageAnalyzer.isChallengePage(body)) {
                    null
                } else {
                    Page(url, body, response.url)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.put("智能识别打开网页失败(webView=$webView) $url\n${e.localizedMessage}", e)
                null
            }
        }
    }

}

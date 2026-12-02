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
import io.legado.app.utils.ChineseUtils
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
    private const val MAX_HOPS = 6

    /** Most pages to open after a short list is in hand. A short book has no longer list. */
    private const val MAX_HOPS_WITH_LIST = 2

    /**
     * Most addresses to open while looking for the full list of a list with a button. The
     * limit is for the addresses from the text of the page, and one more time for the
     * addresses that the browser loaded.
     */
    private const val MAX_FULL_LIST_LOADS = 3

    /** Most pages to go back to reach the first page of a chapter list. */
    private const val MAX_BACK_PAGES = 30

    /** A site can have more than one page layout. Each layout gets its own source. */
    private val KEY_TAILS = listOf("", "#smart", "#smart2", "#smart3")

    class ImportResult(
        val book: Book,
        val chapterCount: Int,
        /** True when the book was on the bookshelf with this address before this call. */
        val alreadyOnShelf: Boolean,
        /** True when a book with the same name and author moved to this web page. */
        val movedExisting: Boolean = false,
        /** The source that reads [book]. Only set for a change of source. */
        val source: BookSource? = null,
        /** The chapters of [book]. Only set for a change of source. */
        val chapters: List<BookChapter>? = null,
        /** The book name as the web page gives it. It can be another book than the user wants. */
        val pageBookName: String = "",
        /**
         * True for a change of source. The book is not saved. The caller gives [source],
         * [book] and [chapters] to the normal change-source code of the app.
         */
        val pendingReplace: Boolean = false
    )

    /** The book that changes its source to a web page. */
    class ReplaceTarget(val bookUrl: String, val name: String, val author: String)

    /** One page can show "书名" and another one "书名小说", so a part of the name is enough. */
    fun isSameBookName(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return true
        val x = simpleName(a)
        val y = simpleName(b)
        return x == y || x.contains(y) || y.contains(x)
    }

    /** The name in simplified Chinese, without spaces. Sites write one name in two scripts. */
    private fun simpleName(name: String): String {
        val trimmed = name.filterNot { it.isWhitespace() }
        return kotlin.runCatching { ChineseUtils.t2s(trimmed) }.getOrDefault(trimmed)
    }

    class SmartImportException(msg: String) : NoStackTraceException(msg)

    fun isSmartSource(source: BookSource): Boolean {
        return source.bookSourceGroup?.contains(SMART_GROUP) == true
    }

    /**
     * Gives the automatic sources of earlier versions the request header and the site check
     * of this version.
     * Without the header they say that they are a desktop browser, and the site check that
     * the user passed in the in-app browser is not valid for them.
     * A header or a check that the user wrote stays as it is. Each change is one database
     * statement for one field, so an edit by the user at the same time is not lost.
     * The app calls this at its start. Do not call this on the main thread.
     */
    fun upgradeSources() {
        kotlin.runCatching {
            appDb.bookSourceDao.getByGroup(SMART_GROUP).forEach { source ->
                if (!isSmartSource(source)) return@forEach
                if (source.header.isNullOrBlank()) {
                    appDb.bookSourceDao.fillHeader(source.bookSourceUrl, SmartSourceRules.HEADER)
                }
                val check = source.loginCheckJs
                if (check.isNullOrBlank() || check in SmartSourceRules.OLD_LOGIN_CHECKS) {
                    appDb.bookSourceDao.fillLoginCheckJs(
                        source.bookSourceUrl,
                        SmartSourceRules.LOGIN_CHECK,
                        SmartSourceRules.OLD_LOGIN_CHECKS
                    )
                }
            }
        }
    }

    /** Saves a source that the import wrote. */
    private fun saveSource(source: BookSource) {
        // The tests of the import ran without this check, so that a blocked page made the
        // import try its next way and did not open a second browser.
        source.loginCheckJs = SmartSourceRules.LOGIN_CHECK
        appDb.bookSourceDao.insert(source)
    }

    /**
     * @param pageUrl address of a chapter list, a chapter or a book details page
     * @param pageHtml HTML of that page as the browser shows it, when the caller has it
     * @param groupId bookshelf group of the new book, 0 for none
     * @param replace set for a change of source. The book and the chapters come back in the
     * result and nothing is saved to the bookshelf.
     * @param pageLoads addresses that the page loaded in the browser, oldest first. One of
     * them can be the full chapter list of a page with a "show all chapters" button.
     */
    suspend fun importFromPage(
        pageUrl: String,
        pageHtml: String? = null,
        groupId: Long = 0,
        replace: ReplaceTarget? = null,
        pageLoads: List<String> = emptyList()
    ): ImportResult = withContext(Dispatchers.IO) {
        upgradeSources()
        val startUrl = cleanUrl(pageUrl)
        val startOrigin = NetworkUtils.getBaseUrl(startUrl)
            ?: throw SmartImportException("这不是一个网页地址：$pageUrl")
        val browserPage = pageHtml?.let { Page(startUrl, it) }?.takeIf { !it.isBlocked() }
        // With a page from the browser, the site is the site of that page. Without it, the
        // site is where the address leads to.
        val session = Session(
            startOrigin,
            if (browserPage != null) NetworkUtils.getSubDomain(startUrl) else null
        )
        val startPage = browserPage
            ?: session.fetch(startUrl) { true }
            ?: throw SmartImportException("打不开这个网页。请在浏览器里等网页显示完，再试一次。")
        val site = session.site ?: NetworkUtils.getSubDomain(startPage.url)

        // Step 1: find the page with the chapter list. Stay on the site of the start page.
        val visited = HashSet<String>()
        val pages = ArrayList<Page>()
        val queue = ArrayList<Candidate>()
        var queueHead = 0
        var loads = 0
        var loadsWithList = 0
        var tocPage: Page? = null
        var toc: TocResult? = null
        var tocWeak = false
        var current: Page? = startPage
        var currentWeak = false
        var currentGuess = false
        while (current != null) {
            currentCoroutineContext().ensureActive()
            val page: Page = current
            visited.add(page.url)
            visited.add(cleanUrl(page.requestUrl))
            pages.add(page)
            val found = SmartPageAnalyzer.detectToc(page.doc, page.url)
            // A page behind a guess can be about another book. Its list only wins by the
            // folder when the list in hand came the same way.
            val folderIsEnough = !currentGuess && (!currentWeak || tocWeak)
            if (found != null && isBetterToc(found, toc, folderIsEnough)) {
                toc = found
                tocPage = page
                tocWeak = currentWeak
                if (found.linkCount >= SmartPageAnalyzer.GOOD_TOC_LINKS ||
                    found.nextPageKeyword != null
                ) break
            }
            // Links with a text like "目录" come first. A page behind a guess is a guess too.
            val named = SmartPageAnalyzer.findTocLinks(page.doc, page.url, withParentFolder = false)
            for (link in named) {
                queue.add(Candidate(link, weak = currentWeak, guess = false))
            }
            // The folder above the page is a guess. No link text says that it is the list.
            val parent = SmartPageAnalyzer.parentFolderUrl(page.url)
            if (parent != null && parent !in named) {
                queue.add(Candidate(parent, weak = true, guess = true))
            }
            current = null
            while (current == null && queueHead < queue.size && loads < MAX_HOPS &&
                loadsWithList < MAX_HOPS_WITH_LIST
            ) {
                val candidate = queue[queueHead++]
                if (candidate.url in visited) continue
                if (NetworkUtils.getSubDomain(candidate.url) != site) continue
                // With a list in hand, a guess is no help. A link with a clear text still is.
                if (toc != null && candidate.guess) continue
                visited.add(candidate.url)
                loads++
                if (toc != null) loadsWithList++
                currentWeak = candidate.weak
                currentGuess = candidate.guess
                current = session.fetch(candidate.url) {
                    SmartPageAnalyzer.detectToc(it.doc, it.url) != null ||
                            SmartPageAnalyzer.detectContent(it.doc, it.url) != null
                }
            }
        }
        var listPage: Page = tocPage
            ?: throw SmartImportException("没有找到章节目录。请打开这本小说的目录页，再试一次。")
        var list: TocResult = toc
            ?: throw SmartImportException("没有找到章节目录。请打开这本小说的目录页，再试一次。")
        val folder = SmartPageAnalyzer.chapterFolder(list.chapterUrls)
        // No link text said that this page is the list of the book. Then the list must hold
        // the start page, or it can be the list of another book. A list on more pages can
        // have the start page on a later page, so the same folder is enough there.
        if (tocWeak && listPage !== startPage && startPage.url !in list.chapterUrls) {
            val laterPage = list.nextPageKeyword != null &&
                    SmartPageAnalyzer.folderPath(startPage.url) == folder
            if (!laterPage) {
                throw SmartImportException("没有找到这本小说的目录。请打开这本小说的目录页，再试一次。")
            }
        }

        // Step 1b: a list with more pages must start at its first page.
        val backVisited = hashSetOf(listPage.url)
        var back = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val prevUrl = SmartPageAnalyzer.findPrevPageLink(
                listPage.doc, listPage.url, list.chapterUrls.toSet()
            ) ?: break
            if (!backVisited.add(prevUrl) || NetworkUtils.getSubDomain(prevUrl) != site) break
            if (back++ >= MAX_BACK_PAGES) {
                throw SmartImportException("这个目录的页数太多。请翻到目录的第一页，再试一次。")
            }
            val prevPage = session.fetch(prevUrl) {
                SmartPageAnalyzer.detectToc(it.doc, it.url) != null
            } ?: throw SmartImportException("打不开目录的上一页。请翻到目录的第一页，再试一次。")
            // No list of this book on that page, so the link was not a page of the list.
            val prevToc = SmartPageAnalyzer.detectToc(prevPage.doc, prevPage.url) ?: break
            if (SmartPageAnalyzer.chapterFolder(prevToc.chapterUrls) != folder) break
            // The page before this one has a "next page" link that comes back here. The
            // details page of the book has not.
            val forward = SmartPageAnalyzer.findNextPageLink(
                prevPage.doc, prevPage.url, prevToc.chapterUrls.toSet()
            )
            val comesBack = forward != null && sameAddress(forward, listPage.url)
            val sameLayout = prevToc.listSelector == list.listSelector
            // A link can have another form than the address in the browser. A page with the
            // same list layout and its own "next page" link is a list page too.
            if (!comesBack && !(sameLayout && prevToc.nextPageKeyword != null)) break
            if (!sameLayout) {
                // The same book, but the page has another layout. A book that starts in the
                // middle is worse than no book.
                throw SmartImportException("目录的前几页和这一页的样子不同。请翻到目录的第一页，再试一次。")
            }
            listPage = prevPage
            list = prevToc
        }
        val tocFirstPage: Page = listPage
        // Step 1c: a page can show a part of the list and load the rest with a button.
        var fullListUrl: String? = null
        if (list.nextPageKeyword == null) {
            val fromBrowser = tocFirstPage === browserPage
            val full = findFullList(
                session, tocFirstPage, list, fromBrowser, site, visited,
                // The loads are those of the page of the browser, not of another page.
                if (fromBrowser) pageLoads else emptyList()
            )
            if (full != null) {
                fullListUrl = full.first
                list = full.second
            }
        }
        val tocResult: TocResult = list
        // A short list that starts at a high chapter number is the "latest chapters" block
        // of a long book. It is not the book. An error is better than a book with only the
        // newest chapters.
        // The last page of a list on more pages has a "previous page" link, so it is not here.
        if (tocResult.linkCount < SmartPageAnalyzer.GOOD_TOC_LINKS &&
            tocResult.nextPageKeyword == null &&
            SmartPageAnalyzer.findPrevPageLink(
                tocFirstPage.doc, tocFirstPage.url, tocResult.chapterUrls.toSet()
            ) == null
        ) {
            val firstNumber = tocResult.chapterTitles
                .mapNotNull { SmartPageAnalyzer.chapterNumber(it) }
                .minOrNull()
            if (firstNumber != null && firstNumber > 20 && firstNumber > tocResult.linkCount * 2) {
                throw SmartImportException("只找到了最新的几章，没有找到完整的目录。请打开这本小说的目录页，再试一次。")
            }
        }
        val tocUrl = tocFirstPage.url
        val origin = NetworkUtils.getBaseUrl(tocUrl)
            ?: throw SmartImportException("这不是一个网页地址：$tocUrl")
        val shelfBook = (listOf("", SmartSourceRules.WEB_VIEW_OPTION) +
                SmartSourceRules.OLD_WEB_VIEW_OPTIONS)
            .firstNotNullOfOrNull { appDb.bookDao.getBook(tocUrl + it) }
        if (replace != null) {
            // The new source of one book must not be the page of another bookshelf book.
            // The change would put the two books on one address and delete one of them.
            if (shelfBook != null && shelfBook.bookUrl != replace.bookUrl) {
                throw SmartImportException("这个网页已经在书架上了：《${shelfBook.name}》。")
            }
        } else if (shelfBook != null) {
            val itsSource = appDb.bookSourceDao.getBookSource(shelfBook.origin)
            if (shelfBook.isLocal || (itsSource != null && !isSmartSource(itsSource))) {
                // A hand-written source reads this book. Do not touch it.
                return@withContext existing(shelfBook, groupId)
            }
            // The book reads from an automatic source. Go on, so a tap on the button repairs
            // the book after the site changed.
        }

        // Step 2: open one chapter and find the text block.
        val content = findContent(session, tocResult, pages)
            ?: throw SmartImportException("找到了目录，但是没有找到正文。这个网站可能把正文做成了图片，或者需要登录。")

        // Step 3: collect the book name, the author and the cover.
        // Only the page of the user and the list page are sure to be about this book.
        var meta = collectMeta(session, listOf(startPage, tocFirstPage).distinct(), tocFirstPage, site)
        val pageBookName = meta.name
        if (replace != null) {
            // A change of source keeps the name and the author of the book.
            meta = meta.copy(name = replace.name, author = replace.author)
        } else if (shelfBook != null) {
            // The name and the author are the key of a bookshelf book. Keep them.
            meta = meta.copy(name = shelfBook.name, author = shelfBook.author)
        }
        if (meta.name.isBlank()) {
            throw SmartImportException("没有找到书名。请打开这本小说的目录页，再试一次。")
        }

        // Step 4: get a book source that works. Test it with the real rule engine.
        val smartSources = ArrayList<BookSource>()
        var freeKey: String? = null
        for (tail in KEY_TAILS) {
            val key = origin + tail
            val stored = appDb.bookSourceDao.getBookSource(key)
            if (stored == null) {
                if (freeKey == null) freeKey = key
            } else if (isSmartSource(stored)) {
                // A source of another group is hand-written or changed by the user. Skip it.
                smartSources.add(stored)
            }
        }
        // Try the source of the bookshelf book first.
        smartSources.sortByDescending { it.bookSourceUrl == shelfBook?.origin }
        var verified: Verified? = null
        var lastError: Throwable? = null
        for (source in smartSources) {
            currentCoroutineContext().ensureActive()
            // Other books depend on this source, so keep it as it is when it reads this book.
            try {
                verified = verifyOld(source, tocUrl, tocResult, meta, fullListUrl)
                break
            } catch (e: Throwable) {
                currentCoroutineContext().ensureActive()
                lastError = e
            }
        }
        if (verified == null) {
            // A source that other bookshelf books use stays as it is. They can have another
            // page layout, and a new source would break them.
            // In a change of source the book can stay on its old source: the user can say no,
            // or change one chapter only. So the old source of the book is in use too.
            val users = appDb.bookDao.all
                .filter { replace != null || it.bookUrl != shelfBook?.bookUrl }
                .map { it.origin }.toSet()
            val overwrite = smartSources.firstOrNull { it.bookSourceUrl !in users }
            val sourceKey = overwrite?.bookSourceUrl
                ?: freeKey
                ?: smartSources.lastOrNull()?.bookSourceUrl
                ?: throw SmartImportException("这个网站已经有手写的书源，自动书源没有地方保存。")
            val orderFrom = overwrite ?: smartSources.firstOrNull { it.bookSourceUrl == sourceKey }
            val pagingFrom = smartSources.firstOrNull {
                !it.ruleToc?.nextTocUrl.isNullOrBlank() ||
                        !it.ruleContent?.nextContentUrl.isNullOrBlank()
            }
            val novelMeta = SmartPageAnalyzer.hasNovelMeta(tocFirstPage.doc)
            val modes = if (session.needWebView) listOf(true) else listOf(false, true)
            // First with the paging rules of an older source, then without them. They can be
            // the reason why the older source failed.
            val pagingChoices = if (pagingFrom != null) listOf(pagingFrom, null) else listOf(null)
            attempts@ for (useWebView in modes) {
                for (paging in pagingChoices) {
                    currentCoroutineContext().ensureActive()
                    try {
                        verified = verifyNew(
                            sourceKey, origin, tocUrl, tocResult, content, meta,
                            useWebView, novelMeta, orderFrom, paging, fullListUrl
                        )
                        break@attempts
                    } catch (e: Throwable) {
                        currentCoroutineContext().ensureActive()
                        lastError = e
                        AppLog.put(
                            "智能识别校验失败(webView=$useWebView) $tocUrl\n${e.localizedMessage}", e
                        )
                    }
                }
            }
        }
        val done = verified ?: throw SmartImportException(
            "识别出的规则读不到内容：${lastError?.localizedMessage ?: "未知错误"}"
        )

        // Step 5: save the source, the book and the chapters.
        val book = done.book
        if (replace != null) {
            // The change-source code of the app saves the book. It also moves the reading
            // position and tells the open reader.
            // The rule engine fills an empty author from the page. The name and the author
            // are the key of a bookshelf book, so a new key could delete another book.
            book.name = replace.name
            book.author = replace.author
            if (done.sourceChanged) {
                saveSource(done.source)
            }
            return@withContext ImportResult(
                book, done.chapters.size,
                alreadyOnShelf = false,
                source = done.source,
                chapters = done.chapters,
                pageBookName = pageBookName,
                pendingReplace = true
            )
        }
        // The bookshelf holds one book for each name and author. Saving a second one would
        // delete the first one with its reading position.
        val sameName = if (shelfBook != null) null else appDb.bookDao.getBook(book.name, book.author)
        if (sameName != null) {
            if (sameName.isLocal) {
                throw SmartImportException("书架上已经有一本同名的本地书《${book.name}》。请先把它改名或者移出书架，再试一次。")
            }
            val sameSite = KEY_TAILS.any { origin + it == sameName.origin }
            if (sameSite && book.author.isBlank()) {
                throw SmartImportException(
                    "书架上已经有一本从这个网站加入的《${book.name}》，而且这本书找不到作者，无法确认是不是同一本书。"
                )
            }
        }
        if (done.sourceChanged) {
            saveSource(done.source)
        }
        val oldBook = shelfBook ?: sameName
        if (oldBook != null) {
            // The same book, from this page before or from another source. Put the new data
            // in its place and keep the reading position.
            val moved = migrateBookForUrlAdd(oldBook, book, done.chapters, groupId)
            replaceBookAfterSourceChange(oldBook, moved, done.chapters, clearActiveReader = true)
            return@withContext ImportResult(
                moved, done.chapters.size,
                alreadyOnShelf = shelfBook != null,
                movedExisting = shelfBook == null
            )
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

    /** A link that can lead to the chapter list. */
    private class Candidate(
        val url: String,
        /** True when the way to this link has a guess in it. */
        val weak: Boolean,
        /** True for the folder above a page. No link text says that it is the list. */
        val guess: Boolean
    )

    /** True for two forms of one address, as "http://www.a.com/b/" and "https://a.com/b". */
    private fun sameAddress(a: String, b: String): Boolean {
        return addressKey(a) == addressKey(b)
    }

    private fun addressKey(url: String): String {
        return url.substringAfter("://").removePrefix("www.").trimEnd('/').lowercase()
    }

    /**
     * A longer list only wins when it is a list of the same book.
     * @param folderIsEnough true when the same chapter folder shows that it is the same book
     */
    private fun isBetterToc(
        found: TocResult,
        current: TocResult?,
        folderIsEnough: Boolean
    ): Boolean {
        if (current == null) return true
        if (found.linkCount <= current.linkCount) return false
        // The first page of a long list does not hold the newest chapters, but all chapters
        // of one book are in one folder.
        if (folderIsEnough && SmartPageAnalyzer.chapterFolder(found.chapterUrls) ==
            SmartPageAnalyzer.chapterFolder(current.chapterUrls)
        ) return true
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
        // A "next page" link to the next chapter makes the last chapter walk into the list
        // page. With a list on one page that is one more page. With more pages it is all.
        val known: Set<String> = if (toc.nextPageKeyword == null) urls.toHashSet() else emptySet()
        val picks = listOf(urls.size / 2, urls.size / 2 + 1, urls.size / 4, 0)
            .filter { it in urls.indices }
            .distinct()
        for (index in picks) {
            currentCoroutineContext().ensureActive()
            val page = session.fetch(urls[index]) {
                SmartPageAnalyzer.detectContent(it.doc, it.url) != null
            } ?: continue
            SmartPageAnalyzer.detectContent(page.doc, page.url, known)?.let { return it }
        }
        // The fetch failed, so use a chapter page that the user opened in the browser.
        for (page in pages) {
            if (SmartPageAnalyzer.detectToc(page.doc, page.url) != null) continue
            SmartPageAnalyzer.detectContent(page.doc, page.url, known)?.let { return it }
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
        if (!isSameBookName(info.name, meta.name)) return meta
        return meta.merge(info)
    }

    /**
     * Looks for the address that gives the full chapter list, for a page that shows a part
     * of the list and loads the rest with a button.
     * @param fromBrowser true when [page] is the page of the browser. The user can have used
     * the button there, so the page can have more chapters than the site sends.
     * @param pageLoads addresses that [page] loaded in the browser, oldest first
     * @return the address and its list, or null when the page has the full list
     */
    private suspend fun findFullList(
        session: Session,
        page: Page,
        list: TocResult,
        fromBrowser: Boolean,
        site: String?,
        visited: Set<String>,
        pageLoads: List<String>
    ): Pair<String, TocResult>? {
        val folder = SmartPageAnalyzer.chapterFolder(list.chapterUrls)
        val known = list.chapterUrls.toSet()
        val usable: (String) -> Boolean = {
            it !in visited && !sameAddress(it, page.url) &&
                    NetworkUtils.getSubDomain(it) == site &&
                    SmartSourceRules.fullListRule(page.url, it, false) != null
        }
        val loads = SmartPageAnalyzer.findFullListLoads(pageLoads, page.url, known, folder)
            .filter(usable)
        val fromText = SmartPageAnalyzer.findFullListLinks(page.html, page.url, known, folder)
            .filter(usable).take(MAX_FULL_LIST_LOADS)
        if (loads.isEmpty() && fromText.isEmpty()) return null
        // A guessed address can fail in a way that says nothing about the site.
        val state = session.loadState()
        try {
            // The source gets the page as the site sends it, not as the browser shows it.
            val served: TocResult? = if (fromBrowser) {
                session.fetch(page.url) { true }
                    ?.let { SmartPageAnalyzer.detectToc(it.doc, it.url) }
            } else {
                list
            }
            val servedCount = served?.linkCount ?: 0
            // The browser shows more chapters than the site sends. So the page loaded the
            // rest, and each address that it loaded can be the one. In the other case only
            // an address with a word like "chapter" is worth a load.
            val grew = fromBrowser && list.linkCount > servedCount
            val fromLoads = loads.filter { grew || SmartPageAnalyzer.hasListWord(it) }
                .take(MAX_FULL_LIST_LOADS)
            // An address that the browser loaded is better than an address from a text.
            val links = (fromLoads + fromText).distinct()
            for (link in links) {
                currentCoroutineContext().ensureActive()
                // The page loaded such an address as data. It needs no browser to show it.
                val loaded = session.fetch(link, tryWebView = link !in fromLoads) {
                    SmartPageAnalyzer.detectToc(it.doc, it.url) != null
                } ?: continue
                val full = SmartPageAnalyzer.detectToc(loaded.doc, loaded.url) ?: continue
                if (full.nextPageKeyword != null) continue
                // It must give more than the page gives, and not less than the browser shows.
                if (full.linkCount <= servedCount) continue
                if (full.linkCount * 10 < list.linkCount * 9) continue
                // It must be the list of the same book.
                if (SmartPageAnalyzer.chapterFolder(full.chapterUrls) != folder) continue
                val fullUrls = full.chapterUrls.toSet()
                val base = served ?: list
                val covered = base.chapterUrls.count { it in fullUrls }
                if (covered * 10 < base.chapterUrls.size * 8) continue
                return link to full
            }
            return null
        } finally {
            session.restoreLoadState(state)
        }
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

    /**
     * Reads the chapter list of [book] with [source]. Throws when most chapters are missing.
     * @param fullListUrl the address that the source must take the list from, if there is one
     */
    private suspend fun readChapters(
        source: BookSource,
        book: Book,
        toc: TocResult,
        fullListUrl: String?
    ): List<BookChapter> {
        WebBook.getBookInfoAwait(source, book, canReName = false)
        if (fullListUrl != null && SmartSourceRules.plainUrl(book.tocUrl) != fullListUrl) {
            // The source reads the list page, and that page shows a part of the list only.
            throw SmartImportException("这个书源读不到完整的目录")
        }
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
        meta: BookMeta,
        fullListUrl: String?
    ): Verified {
        val chapterUrlRule = source.ruleToc?.chapterUrl
        val webView = SmartSourceRules.usesWebView(chapterUrlRule)
        if (webView && !SmartSourceRules.usesCurrentWebView(chapterUrlRule)) {
            // The web view of an earlier version does not wait for the browser check.
            throw SmartImportException("这个书源是旧版本生成的")
        }
        val bookUrl = if (webView) tocUrl + SmartSourceRules.WEB_VIEW_OPTION else tocUrl
        // The test must not open a second browser for a site check.
        val quiet = source.copy(loginCheckJs = null)
        val book = newBook(quiet, bookUrl, meta)
        val chapters = readChapters(quiet, book, toc, fullListUrl)
        if (SmartPageAnalyzer.isDescending(chapters.map { it.title })) {
            throw SmartImportException("目录的顺序反了")
        }
        checkContent(quiet, book, chapters)
        return Verified(source, book, chapters, sourceChanged = false)
    }

    /**
     * Writes a new source and tests it. Throws when it does not read this book.
     * @param orderFrom the source that the new one replaces, if there is one
     * @param pagingFrom a source of the same site that gives its "next page" rules
     */
    private suspend fun verifyNew(
        sourceKey: String,
        origin: String,
        tocUrl: String,
        toc: TocResult,
        content: ContentResult,
        meta: BookMeta,
        useWebView: Boolean,
        novelMetaOnListPage: Boolean,
        orderFrom: BookSource?,
        pagingFrom: BookSource?,
        fullListUrl: String?
    ): Verified {
        var reverse = toc.reverse
        var source: BookSource
        var book: Book
        var chapters: List<BookChapter>
        var round = 0
        while (true) {
            val spec = SmartSourceRules.build(
                tocUrl, toc, content, useWebView, reverse, novelMetaOnListPage, fullListUrl
            )
            source = buildSource(sourceKey, origin, spec, orderFrom, pagingFrom)
            book = newBook(source, spec.bookUrl, meta)
            chapters = readChapters(source, book, toc, fullListUrl)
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
        orderFrom: BookSource?,
        pagingFrom: BookSource?
    ): BookSource {
        val host = origin.substringAfter("://")
        // A short book has no "next page" link. Longer books of the same site need the rule,
        // so take it from an older source of the site.
        val nextTocUrl = spec.nextTocUrl
            ?: SmartSourceRules.convertPageRule(pagingFrom?.ruleToc?.nextTocUrl, spec.useWebView)
        val nextContentUrl = spec.nextContentUrl
            ?: SmartSourceRules.convertPageRule(
                pagingFrom?.ruleContent?.nextContentUrl, spec.useWebView
            )
        return BookSource(
            bookSourceUrl = sourceKey,
            bookSourceName = "智能·$host" + sourceKey.substringAfter('#', "").removePrefix("smart")
                .let { if (it.isEmpty()) "" else " $it" },
            bookSourceGroup = SMART_GROUP,
            bookSourceType = BookSourceType.default,
            customOrder = orderFrom?.customOrder ?: (appDb.bookSourceDao.maxOrder + 1),
            enabled = true,
            enabledExplore = false,
            enabledCookieJar = true,
            header = SmartSourceRules.HEADER,
            bookSourceComment = "这个书源是“网页搜索”自动生成的。网站改版后，请在网页里再点一次“加入书架”。",
            lastUpdateTime = System.currentTimeMillis(),
            ruleBookInfo = BookInfoRule(
                name = spec.infoName,
                author = spec.infoAuthor,
                intro = spec.infoIntro,
                kind = spec.infoKind,
                lastChapter = spec.infoLastChapter,
                coverUrl = spec.infoCoverUrl,
                tocUrl = spec.infoTocUrl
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
         * so a page with a chapter list, a chapter text, book tags or much text is not blocked.
         */
        fun isBlocked(): Boolean {
            if (html.isBlank()) return true
            if (!SmartPageAnalyzer.isChallengePage(html)) return false
            if (SmartPageAnalyzer.hasNovelMeta(doc)) return false
            if (doc.body().text().length > 1000) return false
            return SmartPageAnalyzer.detectToc(doc, url) == null &&
                    SmartPageAnalyzer.detectContent(doc, url) == null
        }
    }

    /**
     * Loads pages of one site and remembers whether the site needs the hidden web view.
     * @param site the site that all pages must be on. Null takes the site of the first page.
     */
    private class Session(origin: String, site: String?) {

        var site: String? = site
            private set

        /** True after a plain request got a "prove you are human" page. */
        private var plainBlocked = false

        /** Count of pages that only the hidden web view could read. */
        private var webViewWins = 0

        /** Count of failures of the hidden web view, one after the other. */
        private var webViewFails = 0

        /** What the session knows about the ways to load a page of this site. */
        fun loadState(): IntArray {
            return intArrayOf(if (plainBlocked) 1 else 0, webViewWins, webViewFails)
        }

        /** Puts back a state from [loadState]. Loads of guessed addresses must not change it. */
        fun restoreLoadState(state: IntArray) {
            plainBlocked = state[0] == 1
            webViewWins = state[1]
            webViewFails = state[2]
        }

        /** True when the plain request does not work for this site. One failure is not enough. */
        val needWebView: Boolean
            get() = plainBlocked || webViewWins >= 2

        // Not saved. It only gives the requests the cookies and headers of the site.
        private val source = BookSource(
            bookSourceUrl = origin,
            bookSourceName = origin,
            enabledCookieJar = true,
            // The same user agent as the in-app browser, so its site check stays valid.
            header = SmartSourceRules.HEADER
        )

        /**
         * Loads [url] with a plain request first and with the hidden web view second.
         * @param tryWebView false for an address that needs no browser to show its content.
         * Then the hidden web view loads it only when the site blocks plain requests.
         * @param accept tells whether the page has what the caller needs
         * @return the page, or null when both ways failed
         */
        suspend fun fetch(
            url: String,
            tryWebView: Boolean = true,
            accept: (Page) -> Boolean
        ): Page? {
            var plain: Page? = null
            if (!needWebView) {
                plain = load(url, false)
                if (plain != null && accept(plain)) return plain
                if (!tryWebView && !needWebView) return plain
            }
            // A site that wants a click from the user makes the web view wait a long time.
            if (webViewFails >= 2) return plain
            val rendered = load(url, true)
            if (rendered == null) webViewFails++ else webViewFails = 0
            if (rendered != null && accept(rendered)) {
                webViewWins++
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
                val body = response.body ?: return null
                val page = Page(url, body, response.url)
                if (page.isBlocked()) {
                    // An empty answer is an error of this one page, not a check of the site.
                    if (!webView && body.isNotBlank()) plainBlocked = true
                    return null
                }
                // A link can lead to another site. Pages of another site are not this book.
                val pageSite = NetworkUtils.getSubDomain(page.url)
                val wanted = site
                if (wanted == null) {
                    site = pageSite
                } else if (pageSite != wanted) {
                    return null
                }
                page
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

package io.legado.app.model.smart

import io.legado.app.model.analyzeRule.AnalyzeByJSoup
import io.legado.app.model.smart.SmartPageAnalyzer.ContentMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page layouts below copy the tag structure of real novel sites. The text is filler.
 */
class SmartPageAnalyzerTest {

    private val longLine = "这是一段用来测试的正文内容，它没有任何实际的意思，只是为了让正文足够长。"

    // ---------------------------------------------------------------- layout 1: #catalog ul li a

    private val catalogTocUrl = "https://www.example.com/book/87501/"

    private fun catalogTocHtml(count: Int = 727): String {
        val items = (1..count).joinToString("") {
            """<li data-num="$it"><a href="https://www.example.com/txt/87501/${39816204 + it}">第${it}章 标题$it</a></li>"""
        }
        return """
            <html><head><meta charset="gbk"><title>测试之书最新章节列表,测试之书无弹窗广告-某某书吧</title></head><body>
            <div id="pageheadermenu"><div class="menu2"><ul>
              <li><a href="https://www.example.com/">首页</a></li>
              <li><a href="/novels/hot">排行榜</a></li>
              <li><a href="/novels/full">完本小说</a></li>
            </ul></div></div>
            <div class="container"><div class="mybox">
              <h3 class="mytitle shuye"><div class="bread">
                <a href="https://www.example.com/">首页</a> &gt;
                <a href="https://www.example.com/book/87501.htm">测试之书</a> &gt;
                <a href="https://www.example.com/book/87501/">测试之书章节列表</a></div>
                <div class="titxt"><a href="https://www.example.com/book/87501.htm">书页</a></div>
                <div class="sorting"><a href="#">倒序</a><a href="#">正序</a></div></h3>
              <div class="catalog"><h3>书签</h3><ul><li data-num="7"><a id="bookcase" href="#"></a></li></ul></div>
              <div id="catalog" class="catalog">
                <h1 class="muluh1"><a href="https://www.example.com/book/87501.htm">测试之书最新章节</a></h1>
                <ul>$items</ul>
              </div>
            </div></div>
            <div id="pagefootermenu"><a href="/all.html">全部小说</a></div>
            </body></html>
        """.trimIndent()
    }

    private val catalogChapterUrl = "https://www.example.com/txt/87501/39816205"

    private fun catalogChapterHtml(): String {
        val text = (1..12).joinToString("") { "$longLine<br><br>" }
        return """
            <html><head><title>测试之书-第1章 标题1-某某书吧</title></head><body>
            <div class="container"><div class="mybox">
              <h3 class="mytitle hide720"><div class="bread"><a href="https://www.example.com/">首页</a>
                <a href="https://www.example.com/book/87501.htm">测试之书</a> &gt; 第1章 标题1</div></h3>
              <div class="tools"><ul>
                <li><a href="https://www.example.com/book/87501.htm"><span>书页</span></a></li>
                <li><a href="https://www.example.com/book/87501/"><i class="iconfont"></i><span>目录</span></a></li>
                <li><a class="setboxbtn" href="javascript:;"><span>设置</span></a></li>
              </ul></div>
              <div class="txtnav">
                <h1 class="hide720">第1章 标题1</h1>
                <div class="txtinfo hide720"><span>2025-01-01</span><span>作者： 某作者</span></div>
                <div id="txtright"></div>
                第1章 标题1<br>$text(本章完)<br>
                <div class="bottom-ad"><div id="pf-7118-1"></div></div>
              </div>
              <div class="page1">
                <a href="https://www.example.com/book/87501.htm">上一章</a>
                <a href="https://www.example.com/book/87501/">目录</a>
                <a href="https://www.example.com/txt/87501/39816206">下一章</a>
              </div>
            </div></div>
            <div class="yuedutuijian"><ul>
              <li><a href="https://www.example.com/book/90639.htm">别的书一</a><span>连载</span></li>
              <li><a href="https://www.example.com/book/89808.htm">别的书二</a><span>连载</span></li>
            </ul></div>
            </body></html>
        """.trimIndent()
    }

    private val catalogInfoUrl = "https://www.example.com/book/87501.htm"

    private fun catalogInfoHtml(): String = """
        <html><head><title>测试之书无弹窗,测试之书最新章节阅读-某某书吧</title>
        <meta property="og:type" content="novel">
        <meta property="og:title" content="测试之书">
        <meta property="og:description" content="第一行简介&lt;br /&gt;第二行简介">
        <meta property="og:image" content="https://cdn.example.com/files/87501s.jpg">
        <meta property="og:novel:category" content="玄幻魔法">
        <meta property="og:novel:author" content="某作者">
        <meta property="og:novel:book_name" content="测试之书">
        <meta property="og:novel:latest_chapter_name" content="新书预告">
        </head><body>
        <div class="booknav2"><h1><a href="https://www.example.com/book/87501.htm">测试之书</a></h1></div>
        <div class="addbtn"><a href="https://www.example.com/book/87501/">开始阅读</a></div>
        <div class="qustime"><ul>
          <li><a href="https://www.example.com/txt/87501/40873215">新书预告</a></li>
          <li><a href="https://www.example.com/txt/87501/40873214">第723章 标题</a></li>
          <li><a href="https://www.example.com/txt/87501/40873213">第722章 标题</a></li>
          <li><a href="https://www.example.com/txt/87501/40873212">第721章 标题</a></li>
          <li><a href="https://www.example.com/txt/87501/40873211">第720章 标题</a></li>
        </ul></div>
        <div class="mybox"><a href="https://www.example.com/book/87501/">完整目录</a></div>
        </body></html>
    """.trimIndent()

    @Test
    fun `chapter list in an id container gets a short exact selector`() {
        val html = catalogTocHtml()
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(html), catalogTocUrl)!!
        assertEquals("#catalog>ul>li>a[href]:not([href^=javascript]):not([href^=#])", toc.listSelector)
        assertEquals(727, toc.linkCount)
        assertEquals("https://www.example.com/txt/87501/39816205", toc.chapterUrls.first())
        assertEquals("第727章 标题727", toc.chapterTitles.last())
        assertFalse(toc.reverse)
        assertNull(toc.nextPageKeyword)
    }

    @Test
    fun `chapter list selector works in the rule engine`() {
        val html = catalogTocHtml(40)
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(html), catalogTocUrl)!!
        val content = SmartPageAnalyzer.detectContent(
            SmartPageAnalyzer.parse(catalogChapterHtml()), catalogChapterUrl
        )!!
        val spec = SmartSourceRules.build(catalogTocUrl, toc, content, useWebView = false)
        val elements = AnalyzeByJSoup(html).getElements(spec.chapterList)
        assertEquals(40, elements.size)
        assertEquals("第1章 标题1", AnalyzeByJSoup(elements.first()!!).getString(spec.chapterName))
        assertEquals(
            "https://www.example.com/txt/87501/39816205",
            AnalyzeByJSoup(elements.first()!!).getString(spec.chapterUrl)
        )
    }

    @Test
    fun `chapter text in direct text nodes is found without the heading and the ads`() {
        val html = catalogChapterHtml()
        val content = SmartPageAnalyzer.detectContent(SmartPageAnalyzer.parse(html), catalogChapterUrl)!!
        assertEquals("div.txtnav", content.selector)
        assertEquals(ContentMode.TEXT_NODES, content.mode)
        assertNull(content.nextPageKeyword)

        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(catalogTocHtml(40)), catalogTocUrl)!!
        val spec = SmartSourceRules.build(catalogTocUrl, toc, content, useWebView = false)
        val text = AnalyzeByJSoup(html).getString(spec.content)!!
        assertTrue(text.contains(longLine))
        assertTrue(text.contains("(本章完)"))
        assertFalse(text.contains("某作者"))
        assertEquals(14, text.lines().size)
    }

    @Test
    fun `chapter page is not a chapter list and points to the list`() {
        val doc = SmartPageAnalyzer.parse(catalogChapterHtml())
        assertNull(SmartPageAnalyzer.detectToc(doc, catalogChapterUrl))
        assertEquals(
            "https://www.example.com/book/87501/",
            SmartPageAnalyzer.findTocLinks(doc, catalogChapterUrl).first()
        )
        val meta = SmartPageAnalyzer.extractMeta(doc, catalogChapterUrl, false)
        assertEquals("", meta.name)
        assertEquals("某作者", meta.author)
    }

    @Test
    fun `details page gives the book data and points to the full list`() {
        val doc = SmartPageAnalyzer.parse(catalogInfoHtml())
        assertNull(SmartPageAnalyzer.detectToc(doc, catalogInfoUrl))
        assertEquals(
            "https://www.example.com/book/87501/",
            SmartPageAnalyzer.findTocLinks(doc, catalogInfoUrl).first()
        )
        val meta = SmartPageAnalyzer.extractMeta(doc, catalogInfoUrl, false)
        assertEquals("测试之书", meta.name)
        assertEquals("某作者", meta.author)
        assertEquals("玄幻魔法", meta.kind)
        assertEquals("https://cdn.example.com/files/87501s.jpg", meta.coverUrl)
        assertEquals("第一行简介\n第二行简介", meta.intro)
    }

    @Test
    fun `details page rules work in the rule engine`() {
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(catalogTocHtml(40)), catalogTocUrl)!!
        val content = SmartPageAnalyzer.detectContent(
            SmartPageAnalyzer.parse(catalogChapterHtml()), catalogChapterUrl
        )!!
        val spec = SmartSourceRules.build(
            catalogTocUrl, toc, content, useWebView = false, novelMetaOnListPage = true
        )
        val parser = AnalyzeByJSoup(catalogInfoHtml())
        assertEquals("测试之书", parser.getString(spec.infoName))
        assertEquals("某作者", parser.getString(spec.infoAuthor))
        assertEquals("玄幻魔法", parser.getString(spec.infoKind))
        assertEquals("新书预告", parser.getString(spec.infoLastChapter))
        assertEquals("https://cdn.example.com/files/87501s.jpg", parser.getString(spec.infoCoverUrl!!))
        // og:image of a page without og:novel tags is the site logo, so there is no rule for it.
        val plain = SmartSourceRules.build(catalogTocUrl, toc, content, useWebView = false)
        assertNull(plain.infoCoverUrl)
        assertNull(plain.infoIntro)
    }

    @Test
    fun `chapter list page gives the book name from its heading`() {
        val doc = SmartPageAnalyzer.parse(catalogTocHtml(40))
        assertEquals("", SmartPageAnalyzer.extractMeta(doc, catalogTocUrl, false).name)
        assertEquals("测试之书", SmartPageAnalyzer.extractMeta(doc, catalogTocUrl, true).name)
        assertEquals(
            listOf("https://www.example.com/book/87501.htm"),
            SmartPageAnalyzer.findInfoLinks(doc, catalogTocUrl, "测试之书")
        )
    }

    // ---------------------------------------------------------------- layout 2: #list dl dd a

    private val dlTocUrl = "https://www.biquge.example/12_12345/"

    private fun dlTocHtml(): String {
        val latest = (60 downTo 52).joinToString("") { """<dd><a href="/12_12345/${1000 + it}.html">第${it}章 名字</a></dd>""" }
        val all = (1..60).joinToString("") { """<dd><a href="/12_12345/${1000 + it}.html">第${it}章 名字</a></dd>""" }
        return """
            <html><head><title>另一本书最新章节_另一本书无弹窗_笔趣阁</title></head><body>
            <div class="nav"><ul><li><a href="/">首页</a></li><li><a href="/xuanhuan/">玄幻小说</a></li></ul></div>
            <div id="maininfo"><div id="info"><h1>另一本书</h1><p>作&nbsp;&nbsp;者：张三</p></div></div>
            <div id="list"><dl><dt>《另一本书》最新章节</dt>$latest<dt>《另一本书》正文</dt>$all</dl></div>
            </body></html>
        """.trimIndent()
    }

    @Test
    fun `definition list layout with a latest chapters block`() {
        val doc = SmartPageAnalyzer.parse(dlTocHtml())
        val toc = SmartPageAnalyzer.detectToc(doc, dlTocUrl)!!
        assertEquals("#list>dl>dd>a[href]:not([href^=javascript]):not([href^=#])", toc.listSelector)
        assertEquals(60, toc.linkCount)
        // The latest chapters block comes first on the page. The list must still start at 1.
        assertEquals("https://www.biquge.example/12_12345/1001.html", toc.chapterUrls.first())
        assertEquals("https://www.biquge.example/12_12345/1060.html", toc.chapterUrls.last())
        assertFalse(toc.reverse)
        assertTrue(toc.chapterUrls.all { it.startsWith("https://www.biquge.example/12_12345/") })
        val meta = SmartPageAnalyzer.extractMeta(doc, dlTocUrl, true)
        assertEquals("另一本书", meta.name)
        assertEquals("张三", meta.author)
    }

    @Test
    fun `chapter text in an id container with paragraphs`() {
        val paragraphs = (1..10).joinToString("") { "<p>$longLine</p>" }
        val html = """
            <html><body><div class="bookname"><h1>第5章 名字</h1>
            <div class="bottem1"><a href="1004.html">上一章</a> <a href="./">章节目录</a> <a href="1006.html">下一章</a></div></div>
            <div id="content" class="showtxt">$paragraphs<p><a href="/">笔趣阁</a></p></div>
            </body></html>
        """.trimIndent()
        val url = "https://www.biquge.example/12_12345/1005.html"
        val doc = SmartPageAnalyzer.parse(html)
        val content = SmartPageAnalyzer.detectContent(doc, url)!!
        assertEquals("#content", content.selector)
        assertEquals(ContentMode.PARAGRAPHS, content.mode)
        assertEquals("https://www.biquge.example/12_12345/", SmartPageAnalyzer.findTocLinks(doc, url).first())

        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(dlTocHtml()), dlTocUrl)!!
        val spec = SmartSourceRules.build(dlTocUrl, toc, content, useWebView = false)
        val text = AnalyzeByJSoup(html).getString(spec.content)!!
        assertEquals(11, text.lines().size)
    }

    // ---------------------------------------------------------------- layout 3: mobile pages

    @Test
    fun `mobile chapter list with more pages and newest first`() {
        val items = (500 downTo 481).joinToString("") { """<li><a href="/book/9/$it.html">第${it}章 名字</a></li>""" }
        val html = """
            <html><body><div class="header"><a href="/">首页</a><a href="/sort/">分类</a></div>
            <ul class="chapter">$items</ul>
            <div class="page"><a href="/book/9/index_1.html">上一页</a><a href="/book/9/index_3.html">下一页</a></div>
            </body></html>
        """.trimIndent()
        val url = "https://m.example.org/book/9/index_2.html"
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(html), url)!!
        assertEquals("ul.chapter>li>a[href]:not([href^=javascript]):not([href^=#])", toc.listSelector)
        assertEquals(20, toc.linkCount)
        assertEquals(
            "https://m.example.org/book/9/index_1.html",
            SmartPageAnalyzer.findPrevPageLink(
                SmartPageAnalyzer.parse(html), url, toc.chapterUrls.toSet()
            )
        )
        assertTrue(toc.reverse)
        assertEquals("下一页", toc.nextPageKeyword)
        assertEquals(
            "https://m.example.org/book/9/index_3.html",
            SmartPageAnalyzer.findNextPageLink(
                SmartPageAnalyzer.parse(html), url, toc.chapterUrls.toSet()
            )
        )

        val content = SmartPageAnalyzer.ContentResult("#nr", ContentMode.TEXT_NODES, 500, "下一页")
        val spec = SmartSourceRules.build(url, toc, content, useWebView = false)
        assertEquals("-@css:ul.chapter>li>a[href]:not([href^=javascript]):not([href^=#])", spec.chapterList)
        assertEquals("text.下一页@href", spec.nextTocUrl)
        assertEquals("text.下一页@href", spec.nextContentUrl)
        assertEquals(listOf("/book/9/index_3.html"), AnalyzeByJSoup(html).getStringList(spec.nextTocUrl!!))
    }

    @Test
    fun `web view mode adds the option to every url`() {
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(catalogTocHtml(40)), catalogTocUrl)!!
        val content = SmartPageAnalyzer.ContentResult("div.txtnav", ContentMode.TEXT_NODES, 500, "下一页")
        val spec = SmartSourceRules.build(catalogTocUrl, toc, content, useWebView = true)
        val option = SmartSourceRules.WEB_VIEW_OPTION
        assertTrue(option.startsWith(",{\"webView\":true,"))
        // The option goes through a regex replace and through the rule splitter.
        assertFalse(option.contains("$"))
        assertFalse(option.contains("\\"))
        assertFalse(option.contains("##"))
        assertFalse(option.contains("&&"))
        assertFalse(option.contains("||"))
        assertFalse(option.contains("@"))
        // Every automatic source asks for the real user agent of the web view.
        assertTrue(SmartSourceRules.HEADER.startsWith("@js:"))
        assertTrue(SmartSourceRules.HEADER.contains("\"User-Agent\":String(java.getWebViewUA())"))
        // A plain source loads the page again after the site check. A web view source uses
        // the page of the browser.
        assertEquals("java.smartSiteCheck(result)", SmartSourceRules.LOGIN_CHECK)
        assertFalse(SmartSourceRules.LOGIN_CHECK in SmartSourceRules.OLD_LOGIN_CHECKS)
        val check = "<script>window._cf_chl_opt={}</script>"
        assertTrue(SmartSourceRules.isBlockedResponse(403, check, false))
        assertTrue(SmartSourceRules.isBlockedResponse(200, check, true))
        assertFalse(SmartSourceRules.isBlockedResponse(200, "<p>第一章</p>", false))
        assertFalse(SmartSourceRules.isBlockedResponse(200, null, true))
        // The hidden web view cannot show the check. It gives an error after its wait.
        assertTrue(SmartSourceRules.isBlockedResponse(500, "NoStackTraceException: js执行超时", true))
        assertTrue(SmartSourceRules.isBlockedResponse(500, "Timed out waiting for 60000 ms", true))
        assertFalse(SmartSourceRules.isBlockedResponse(500, "NoStackTraceException: js执行超时", false))
        assertFalse(SmartSourceRules.isBlockedResponse(500, "UnknownHostException", true))
        // A slash would move the folder of a list page address into the option.
        assertFalse(option.contains("/"))
        assertEquals(
            "https://m.example.org/book/9/index_2.html",
            java.net.URL(java.net.URL("https://m.example.org/book/9/$option"), "index_2.html").toString()
        )
        assertEquals(",{\"webView\":true}", SmartSourceRules.OLD_WEB_VIEW_OPTIONS.first())
        assertFalse(SmartSourceRules.OLD_WEB_VIEW_OPTIONS.contains(option))
        for (old in SmartSourceRules.OLD_WEB_VIEW_OPTIONS) {
            assertTrue(SmartSourceRules.usesWebView("href##\\z##$old"))
            assertFalse(SmartSourceRules.usesCurrentWebView("href##\\z##$old"))
            assertEquals("https://a.b/c", SmartSourceRules.plainUrl("https://a.b/c$old"))
        }
        assertTrue(SmartSourceRules.usesWebView("href##\\z##,{\"webView\":true}"))
        assertFalse(SmartSourceRules.usesCurrentWebView("href##\\z##,{\"webView\":true}"))
        assertTrue(SmartSourceRules.usesCurrentWebView(spec.chapterUrl))
        assertEquals("https://www.example.com/book/87501/$option", spec.bookUrl)
        assertEquals("href##\\z##$option", spec.chapterUrl)
        assertEquals("text.下一页@href##\\z##$option", spec.nextContentUrl)
        assertTrue(SmartSourceRules.usesWebView(spec.chapterUrl))
        assertFalse(SmartSourceRules.usesWebView("href"))
        // The paging rule of an older source moves to the mode of the new source.
        assertEquals("text.下一页@href", SmartSourceRules.convertPageRule(spec.nextContentUrl, false))
        assertEquals(spec.nextContentUrl, SmartSourceRules.convertPageRule("text.下一页@href", true))
        assertNull(SmartSourceRules.convertPageRule(null, true))
        assertEquals("https://www.example.com/book/87501/", SmartSourceRules.plainUrl(spec.bookUrl))
        // The rule engine adds the tail with this regex replace.
        assertEquals("https://a.b/c$option", "https://a.b/c".replace(Regex("\\z"), option))
        assertEquals("https://a.b/c\n$option", "https://a.b/c\n".replace(Regex("\\z"), option))
    }

    @Test
    fun `a next page link must stay in the same chapter`() {
        val base = "https://www.example.com/b/1"
        assertTrue(SmartPageAnalyzer.isNextPartUrl("$base/5.html", "$base/5_2.html"))
        assertTrue(SmartPageAnalyzer.isNextPartUrl("$base/5", "$base/5/2"))
        assertTrue(SmartPageAnalyzer.isNextPartUrl("$base/5_1.html", "$base/5_2.html"))
        assertTrue(SmartPageAnalyzer.isNextPartUrl("$base/5.html", "$base/5.html?page=2"))
        assertFalse(SmartPageAnalyzer.isNextPartUrl("$base/5.html", "$base/6.html"))
        assertFalse(SmartPageAnalyzer.isNextPartUrl("$base/5.html", "$base/50.html"))
        assertFalse(SmartPageAnalyzer.isNextPartUrl("$base/5.html", "$base/5.html"))
        assertFalse(SmartPageAnalyzer.isNextPartUrl("$base/5.html", "https://www.example.com/read/6"))

        val text = (1..12).joinToString("") { "$longLine<br><br>" }
        fun page(next: String) = SmartPageAnalyzer.parse(
            "<html><body><div id=\"nr\">$text</div><a href=\"$next\">下一页</a></body></html>"
        )
        assertEquals(
            "下一页",
            SmartPageAnalyzer.detectContent(page("/b/1/5_2.html"), "$base/5.html")!!.nextPageKeyword
        )
        // This link goes to a page that is not a part and not a chapter of the list.
        assertNull(SmartPageAnalyzer.detectContent(page("/b/1/6.html"), "$base/5.html")!!.nextPageKeyword)
        // The next chapter of the list is safe. The rule engine stops there.
        assertEquals(
            "下一页",
            SmartPageAnalyzer.detectContent(
                page("/b/1/6.html"), "$base/5.html", setOf("$base/5.html", "$base/6.html")
            )!!.nextPageKeyword
        )
    }

    @Test
    fun `the chapter folder has no host`() {
        assertEquals(
            "txt/87501",
            SmartPageAnalyzer.chapterFolder(
                listOf(
                    "https://www.example.com/txt/87501/1",
                    "https://m.example.com/txt/87501/2?x=1",
                    "https://www.example.com/other/3"
                )
            )
        )
        assertEquals("", SmartPageAnalyzer.folderPath("https://www.example.com/123.html"))
        assertNull(SmartPageAnalyzer.chapterFolder(emptyList()))
        assertEquals("https://www.example.com/b/", SmartPageAnalyzer.parentFolderUrl("https://www.example.com/b/1/"))
        assertNull(SmartPageAnalyzer.parentFolderUrl("https://www.example.com/"))
    }

    @Test
    fun `the name in the novel tag stays as it is`() {
        val html = """
            <html><head><meta property="og:novel:book_name" content="重生之我写小说">
            <meta property="og:novel:author" content="某作者"></head><body></body></html>
        """.trimIndent()
        val meta = SmartPageAnalyzer.extractMeta(SmartPageAnalyzer.parse(html), "https://www.example.com/b/5/", false)
        assertEquals("重生之我写小说", meta.name)
    }

    @Test
    fun `script links stay out of the chapter list in the rule engine`() {
        val items = (1..8).joinToString("") { """<li><a href="/b/1/$it.html">第${it}章 名字</a></li>""" } +
                """<li><a href="#">第二卷 名字</a></li>""" +
                """<li><a href="javascript:vip(9)">第9章 名字</a></li>"""
        val html = "<html><body><ul id=\"chapters\">$items</ul></body></html>"
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(html), "https://www.example.com/b/1/")!!
        assertEquals(8, toc.linkCount)
        assertEquals(8, AnalyzeByJSoup(html).getElements("@css:" + toc.listSelector).size)
    }

    @Test
    fun `a small book with a latest chapters block keeps its order`() {
        val latest = (12 downTo 4).joinToString("") { """<dd><a href="/b/2/$it.html">第${it}章 名字</a></dd>""" }
        val all = (1..12).joinToString("") { """<dd><a href="/b/2/$it.html">第${it}章 名字</a></dd>""" }
        val html = "<html><body><div id=\"list\"><dl>$latest$all</dl></div></body></html>"
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(html), "https://www.example.com/b/2/")!!
        assertEquals(12, toc.linkCount)
        assertEquals("第1章 名字", toc.chapterTitles.first())
        assertEquals("第12章 名字", toc.chapterTitles.last())
        assertFalse(toc.reverse)
    }

    @Test
    fun `the book name is the heading that the page title starts with`() {
        val items = (1..8).joinToString("") { """<li><a href="/b/3/$it.html">第${it}章 名字</a></li>""" }
        val html = """
            <html><head><title>真正的书名最新章节_某某书吧</title></head><body>
            <h1>某某书吧</h1><h1>真正的书名</h1><ul id="chapters">$items</ul></body></html>
        """.trimIndent()
        val doc = SmartPageAnalyzer.parse(html)
        assertEquals("真正的书名", SmartPageAnalyzer.extractMeta(doc, "https://www.example.com/b/3/", true).name)

        val plain = "<html><head><title>书名-作者-某某书吧</title></head><body><h1>某某书吧</h1></body></html>"
        assertEquals(
            "书名",
            SmartPageAnalyzer.extractMeta(SmartPageAnalyzer.parse(plain), "https://www.example.com/b/4/", true).name
        )
    }

    @Test
    fun `only clear full list links count when a list is known`() {
        val doc = SmartPageAnalyzer.parse(catalogInfoHtml())
        assertEquals(
            listOf("https://www.example.com/book/87501/"),
            SmartPageAnalyzer.findTocLinks(doc, catalogInfoUrl, strongOnly = true)
        )
        val chapter = SmartPageAnalyzer.parse(catalogChapterHtml())
        assertTrue(SmartPageAnalyzer.findTocLinks(chapter, catalogChapterUrl, strongOnly = true).isEmpty())
        // The folder above the page is a guess, so the caller can leave it out.
        assertEquals(
            listOf("https://www.example.com/book/87501/"),
            SmartPageAnalyzer.findTocLinks(chapter, catalogChapterUrl, withParentFolder = false)
        )
        assertEquals(
            listOf("https://www.example.com/book/87501/", "https://www.example.com/txt/87501/"),
            SmartPageAnalyzer.findTocLinks(chapter, catalogChapterUrl)
        )
        assertTrue(SmartPageAnalyzer.hasNovelMeta(doc))
        assertFalse(SmartPageAnalyzer.hasNovelMeta(chapter))
    }

    // ---------------------------------------------------------------- pages that must not match

    @Test
    fun `latest updates of many books are not a chapter list`() {
        val items = (1..20).joinToString("") {
            """<li><a href="/book/$it/">书$it</a> <a href="/book/$it/${900 + it}.html">第${it + 100}章 名字</a></li>"""
        }
        val html = "<html><body><div id=\"newest\"><ul>$items</ul></div></body></html>"
        assertNull(SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(html), "https://www.example.com/"))
    }

    @Test
    fun `short pages have no chapter text`() {
        val html = "<html><body><div id=\"intro\">$longLine</div></body></html>"
        assertNull(SmartPageAnalyzer.detectContent(SmartPageAnalyzer.parse(html), "https://www.example.com/"))
    }

    @Test
    fun `human check pages are detected`() {
        assertTrue(SmartPageAnalyzer.isChallengePage("<html><head><title>Just a moment...</title></head></html>"))
        assertTrue(SmartPageAnalyzer.isChallengePage("error code: 1015"))
        assertFalse(SmartPageAnalyzer.isChallengePage("<div class=\"cf-error-details\">Error code 521</div>"))
        assertTrue(SmartPageAnalyzer.isChallengePage(""))
        assertTrue(SmartPageAnalyzer.isChallengePage(null))
        assertFalse(SmartPageAnalyzer.isChallengePage(catalogTocHtml(10)))
    }

    // ---------------------------------------------------------------- small helpers

    @Test
    fun `chapter numbers are read from several writings`() {
        assertEquals(123, SmartPageAnalyzer.parseNumber("123"))
        assertEquals(123, SmartPageAnalyzer.parseNumber("一百二十三"))
        assertEquals(105, SmartPageAnalyzer.parseNumber("一百零五"))
        assertEquals(15, SmartPageAnalyzer.parseNumber("十五"))
        assertEquals(20, SmartPageAnalyzer.parseNumber("二十"))
        assertEquals(1234, SmartPageAnalyzer.parseNumber("一千二百三十四"))
        assertEquals(12000, SmartPageAnalyzer.parseNumber("一万二千"))
        assertEquals(123, SmartPageAnalyzer.parseNumber("一二三"))
        assertEquals(7, SmartPageAnalyzer.chapterNumber("第七章 名字"))
        assertEquals(42, SmartPageAnalyzer.chapterNumber("Chapter 42: Name"))
        assertEquals(11, SmartPageAnalyzer.chapterNumber("11.第11章 名字"))
        assertNull(SmartPageAnalyzer.chapterNumber("新书预告"))
    }

    @Test
    fun `chapter titles are recognised`() {
        assertTrue(SmartPageAnalyzer.isChapterTitle("第1章 名字"))
        assertTrue(SmartPageAnalyzer.isChapterTitle("第一百二十三回 名字"))
        assertTrue(SmartPageAnalyzer.isChapterTitle("11.第11章 名字"))
        assertTrue(SmartPageAnalyzer.isChapterTitle("Chapter 12 - Name"))
        assertTrue(SmartPageAnalyzer.isChapterTitle("楔子"))
        assertTrue(SmartPageAnalyzer.isChapterTitle("001 名字"))
        assertFalse(SmartPageAnalyzer.isChapterTitle("首页"))
        assertFalse(SmartPageAnalyzer.isChapterTitle("排行榜"))
        assertFalse(SmartPageAnalyzer.isChapterTitle("2"))
    }

    @Test
    fun `book names lose the site text`() {
        assertEquals("测试之书", SmartPageAnalyzer.cleanBookName("测试之书最新章节"))
        assertEquals("测试之书", SmartPageAnalyzer.cleanBookName("《测试之书》最新章节列表"))
        assertEquals("测试之书", SmartPageAnalyzer.cleanBookName("测试之书全文阅读"))
        assertEquals("小说", SmartPageAnalyzer.cleanBookName("小说"))
    }

    @Test
    fun `urls are made absolute and script links are dropped`() {
        val base = "https://www.example.com/book/1/index.html"
        assertEquals("https://www.example.com/book/1/2.html", SmartPageAnalyzer.absoluteUrl(base, "2.html"))
        assertEquals("https://www.example.com/txt/2", SmartPageAnalyzer.absoluteUrl(base, "/txt/2#top"))
        assertNull(SmartPageAnalyzer.absoluteUrl(base, "javascript:;"))
        assertNull(SmartPageAnalyzer.absoluteUrl(base, "#"))
        assertNotNull(SmartPageAnalyzer.absoluteUrl(base, "//cdn.example.com/a.jpg"))
    }

    @Test
    fun `the address of a full chapter list is found in the page script`() {
        val page = "https://twkan.com/book/84230/index.html"
        val html = """
            <html><body>
            <div id="allchapter"><ul>
              <li><a href="https://twkan.com/txt/84230/49776737">第1章 亂世</a></li>
              <li><a href="https://twkan.com/txt/84230/49776738">第2章 老宅</a></li>
            </ul></div>
            <a id="loadmore" onclick="LoadMore()">點擊展開全部1053章節目錄</a>
            <script src="/static/js/chapterlist.js"></script>
            <script>
              function LoadMore(){ ${'$'}.ajax({type: 'GET', url: '/ajax_novels/chapterlist/84230.html'}); }
              function check(){ ${'$'}.ajax({url: '/modules/article/checkbookcase.php?bid=84230'}); }
              var other = '/ajax_novels/chapterlist/999.html';
            </script>
            </body></html>
        """.trimIndent()
        val known = setOf(
            "https://twkan.com/txt/84230/49776737", "https://twkan.com/txt/84230/49776738"
        )
        assertEquals(
            listOf("https://twkan.com/ajax_novels/chapterlist/84230.html"),
            SmartPageAnalyzer.findFullListLinks(html, page, known, "txt/84230")
        )
        // A chapter of the book is not the list of the book.
        val chapterHtml = "<a href=\"/chapter/84230/5.html\">next</a>"
        assertTrue(
            SmartPageAnalyzer.findFullListLinks(
                chapterHtml, "https://x.com/chapter/84230/", emptySet(), "chapter/84230"
            ).isEmpty()
        )
        // The same page under another host name is not a second address.
        assertTrue(
            SmartPageAnalyzer.findFullListLinks(
                "<link rel=\"canonical\" href=\"https://m.x.com/list/84230/\">",
                "https://www.x.com/list/84230/", emptySet(), null
            ).isEmpty()
        )
        // A page with no number in its address has no book number to look for.
        assertTrue(
            SmartPageAnalyzer.findFullListLinks(html, "https://twkan.com/", known, null).isEmpty()
        )
    }

    @Test
    fun `finds the full chapter list in the addresses that the browser loaded`() {
        val page = "https://x.com/book/84230/"
        val loads = listOf(
            "https://x.com/static/app.js?v=84230",
            "https://x.com/e/hits/84230",
            "https://x.com/ajax/chapterlist/84230.html",
            "https://x.com/addbookcase/84230",
            "https://x.com/txt/84230/7.html",
            "https://x.com/api/more?bid=84230&_=1700000000000&token=abcdef0123456789abcd",
            "https://x.com/api/more/99999",
            "https://x.com/book/84230",
            "data:text/html,84230"
        )
        // First the address with a list word, then the newest. The values of one visit
        // are gone.
        assertEquals(
            listOf(
                "https://x.com/ajax/chapterlist/84230.html",
                "https://x.com/api/more?bid=84230",
                "https://x.com/e/hits/84230"
            ),
            SmartPageAnalyzer.findFullListLoads(loads, page, emptySet(), "txt/84230")
        )
        // An address that is known is not the full list.
        assertEquals(
            listOf("https://x.com/api/more?bid=84230", "https://x.com/e/hits/84230"),
            SmartPageAnalyzer.findFullListLoads(
                loads, page, setOf("https://x.com/ajax/chapterlist/84230.html"), "txt/84230"
            )
        )
        // A page with no number in its address has no book number to look for.
        assertTrue(
            SmartPageAnalyzer.findFullListLoads(loads, "https://x.com/", emptySet(), null).isEmpty()
        )
        // The rule of the source can take the book number from the page.
        assertEquals(
            "@js:var m=String(baseUrl).split(',{')[0]" +
                    ".replace(/^[a-z]+:\\/\\/[^\\/]+/i,'').match(/\\d+/g);" +
                    "(m?m.length:0)>0?'https://x.com/api/more?bid='+m[0]+'':''",
            SmartSourceRules.fullListRule(page, "https://x.com/api/more?bid=84230", false)
        )
        assertTrue(SmartPageAnalyzer.hasListWord("https://x.com/ajax/chapterlist/84230.html"))
        assertFalse(SmartPageAnalyzer.hasListWord("https://list.x.com/e/hits/84230"))
    }

    @Test
    fun `an address from the browser loses the values of one visit`() {
        val numbers = setOf("84230")
        assertEquals(
            "https://x.com/a?id=84230",
            SmartPageAnalyzer.stableLoadAddress("https://x.com/a?id=84230&t=1&sign=abc#x", numbers)
        )
        assertEquals(
            "https://x.com/a/84230",
            SmartPageAnalyzer.stableLoadAddress("https://x.com/a/84230?_=1700000000000", numbers)
        )
        // A value that is the book number stays, also with a name like "key".
        assertEquals(
            "https://x.com/a?key=84230",
            SmartPageAnalyzer.stableLoadAddress("https://x.com/a?key=84230", numbers)
        )
        // Short values with other names stay.
        assertEquals(
            "https://x.com/a/84230?page=2&sort=asc",
            SmartPageAnalyzer.stableLoadAddress("https://x.com/a/84230?page=2&sort=asc", numbers)
        )
        assertEquals(
            "https://x.com/a/84230",
            SmartPageAnalyzer.stableLoadAddress("https://x.com/a/84230", numbers)
        )
        // A value that is a name stays, also when it is long or has a short name.
        for (address in listOf(
            "https://x.com/index.php?r=novel/chapters&id=84230",
            "https://x.com/wp-admin/admin-ajax.php?action=manga_get_chapters&manga=84230",
            "https://x.com/a?url=%2Fbook%2F84230%2Findex.html"
        )) {
            assertEquals(address, SmartPageAnalyzer.stableLoadAddress(address, numbers))
        }
        // A key of the user goes, also with a long name or with marks in its value.
        assertEquals(
            "https://x.com/a/84230",
            SmartPageAnalyzer.stableLoadAddress(
                "https://x.com/a/84230?access_token=abc&k=eyJhbGciOi.eyJzdWIi-1234_x", numbers
            )
        )
        // A time with no name, and a long mix of letters and digits.
        assertEquals(
            "https://x.com/a/84230",
            SmartPageAnalyzer.stableLoadAddress("https://x.com/a/84230?1700000000000", numbers)
        )
        assertEquals(
            "https://x.com/a/84230",
            SmartPageAnalyzer.stableLoadAddress(
                "https://x.com/a/84230?h=0123456789abcdef0123456789abcdef&r=0.52", numbers
            )
        )
    }

    @Test
    fun `the log of loads keeps the newest addresses that can be pages`() {
        val log = SmartLoadLog(3)
        log.clear("https://www.x.com/book/84230/")
        log.add("https://x.com/a84230.png")
        log.add("https://x.com/font84230.woff2?v=2")
        log.add("https://x.com/video84230.mp4")
        log.add("blob:https://x.com/1234")
        log.add("https://x.com/" + "1".repeat(SmartLoadLog.MAX_LENGTH))
        // An address with no number is not the list of a book.
        log.add("https://x.com/ajax/list")
        // Another site.
        log.add("https://ads.other.com/show/84230")
        assertTrue(log.snapshot().isEmpty())
        log.add("https://x.com/11")
        log.add("https://api.x.com/22")
        log.add("https://x.com/33")
        // An address that comes again becomes the newest.
        log.add("https://x.com/11")
        assertEquals(
            listOf("https://api.x.com/22", "https://x.com/33", "https://x.com/11"),
            log.snapshot()
        )
        // The oldest goes out when the log is full.
        log.add("https://x.com/44")
        assertEquals(
            listOf("https://x.com/33", "https://x.com/11", "https://x.com/44"), log.snapshot()
        )
        log.clear()
        assertTrue(log.snapshot().isEmpty())
        // When the page is not known, the log keeps the addresses of each site.
        log.add("https://ads.other.com/show/84230")
        assertEquals(listOf("https://ads.other.com/show/84230"), log.snapshot())
    }

    @Test
    fun `the rule of a full chapter list puts the book number into the address`() {
        val page = "https://twkan.com/book/84230/index.html"
        val full = "https://twkan.com/ajax_novels/chapterlist/84230.html"
        assertEquals(
            "@js:var m=String(baseUrl).split(',{')[0]" +
                    ".replace(/^[a-z]+:\\/\\/[^\\/]+/i,'').match(/\\d+/g);" +
                    "(m?m.length:0)>0?'https://twkan.com/ajax_novels/chapterlist/'+m[0]+'.html':''",
            SmartSourceRules.fullListRule(page, full, false)
        )
        // The second number of the page address is the number of the book.
        val second = SmartSourceRules.fullListRule(
            "https://x.com/12/84230/", "https://x.com/api/list?id=84230&all=1", false
        )
        assertNotNull(second)
        assertTrue(second!!.contains(">1?'https://x.com/api/list?id='+m[1]+'&all=1'"))
        // A site can have two numbers for one book. The rule takes both from the page.
        assertEquals(
            "@js:var m=String(baseUrl).split(',{')[0]" +
                    ".replace(/^[a-z]+:\\/\\/[^\\/]+/i,'').match(/\\d+/g);" +
                    "(m?m.length:0)>1?'https://x.com/ajax/chapterlist/'+m[0]+'/'+m[1]+'.html':''",
            SmartSourceRules.fullListRule(
                "https://x.com/book/84/84230/", "https://x.com/ajax/chapterlist/84/84230.html", false
            )
        )
        // In web view mode the address gets the web view option.
        val webView = SmartSourceRules.fullListRule(page, full, true)
        assertNotNull(webView)
        assertTrue(webView!!.contains("+m[0]+'.html'+\",{"))
        assertTrue(webView.endsWith("\":''"))
        // The number of the host is not the number of the book.
        assertNull(SmartSourceRules.fullListRule("https://www.69shuba.com/book/1/", "https://www.69shuba.com/list/69.html", false))
        // No number of the page, or a sign that a rule cannot hold.
        assertNull(SmartSourceRules.fullListRule(page, "https://twkan.com/ajax/list/1.html", false))
        assertNull(SmartSourceRules.fullListRule(page, "https://twkan.com/list/84230.html?a='b'", false))
        val spec = SmartSourceRules.build(
            page,
            SmartPageAnalyzer.TocResult("ul li a", listOf("a"), listOf("第1章"), false, null),
            SmartPageAnalyzer.ContentResult("#content", ContentMode.TEXT_NODES, 500, null),
            useWebView = false,
            fullListUrl = full
        )
        assertEquals(SmartSourceRules.fullListRule(page, full, false), spec.infoTocUrl)
    }

    @Test
    fun `search engines build an encoded url`() {
        assertEquals("https://www.google.com/", WebSearchEngines.buildUrl(null, "  "))
        assertEquals(
            "https://www.google.com/search?q=%E6%B5%8B%E8%AF%95+%E4%B9%A6",
            WebSearchEngines.buildUrl("Google", "测试 书")
        )
        assertEquals("https://www.bing.com/search?q=abc", WebSearchEngines.buildUrl("Bing", "abc"))
        assertEquals("Google", WebSearchEngines.find("nothing").name)
    }

}

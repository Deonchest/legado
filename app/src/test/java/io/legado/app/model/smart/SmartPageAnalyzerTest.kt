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
        assertEquals("#catalog>ul>li>a", toc.listSelector)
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
        val spec = SmartSourceRules.build(catalogTocUrl, toc, content, useWebView = false)
        val parser = AnalyzeByJSoup(catalogInfoHtml())
        assertEquals("测试之书", parser.getString(spec.infoName))
        assertEquals("某作者", parser.getString(spec.infoAuthor))
        assertEquals("玄幻魔法", parser.getString(spec.infoKind))
        assertEquals("新书预告", parser.getString(spec.infoLastChapter))
        assertEquals("https://cdn.example.com/files/87501s.jpg", parser.getString(spec.infoCoverUrl))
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
        assertEquals("#list>dl>dd>a", toc.listSelector)
        assertEquals(60, toc.linkCount)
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
        assertEquals("ul.chapter>li>a", toc.listSelector)
        assertEquals(20, toc.linkCount)
        assertTrue(toc.reverse)
        assertEquals("下一页", toc.nextPageKeyword)

        val content = SmartPageAnalyzer.ContentResult("#nr", ContentMode.TEXT_NODES, 500, "下一页")
        val spec = SmartSourceRules.build(url, toc, content, useWebView = false)
        assertEquals("-@css:ul.chapter>li>a", spec.chapterList)
        assertEquals("text.下一页@href", spec.nextTocUrl)
        assertEquals("text.下一页@href", spec.nextContentUrl)
        assertEquals(listOf("/book/9/index_3.html"), AnalyzeByJSoup(html).getStringList(spec.nextTocUrl!!))
    }

    @Test
    fun `web view mode adds the option to every url`() {
        val toc = SmartPageAnalyzer.detectToc(SmartPageAnalyzer.parse(catalogTocHtml(40)), catalogTocUrl)!!
        val content = SmartPageAnalyzer.ContentResult("div.txtnav", ContentMode.TEXT_NODES, 500, "下一页")
        val spec = SmartSourceRules.build(catalogTocUrl, toc, content, useWebView = true)
        assertEquals("https://www.example.com/book/87501/,{\"webView\":true}", spec.bookUrl)
        assertEquals("href##$##,{\"webView\":true}", spec.chapterUrl)
        assertEquals("text.下一页@href##$##,{\"webView\":true}", spec.nextContentUrl)
        assertEquals("https://www.example.com/book/87501/", SmartSourceRules.plainUrl(spec.bookUrl))
        // The rule engine adds the tail with this regex replace.
        assertEquals(
            "https://a.b/c,{\"webView\":true}",
            "https://a.b/c".replace(Regex("$"), ",{\"webView\":true}")
        )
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

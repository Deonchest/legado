package io.legado.app.model.smart

import java.net.URLEncoder

/**
 * Search engines for the "Web search" button of the book search screen.
 */
object WebSearchEngines {

    /** Preference key of the engine name that the user picked. */
    const val PREF_KEY = "webSearchEngine"

    /** Preference key: true when a search goes to the web, false when it uses book sources. */
    const val PREF_DEFAULT = "webSearchDefault"

    class Engine(val name: String, val home: String, val search: String)

    val all = listOf(
        Engine("Google", "https://www.google.com/", "https://www.google.com/search?q="),
        Engine("Bing", "https://www.bing.com/", "https://www.bing.com/search?q="),
        Engine("DuckDuckGo", "https://duckduckgo.com/", "https://duckduckgo.com/?q="),
        Engine("百度", "https://www.baidu.com/", "https://www.baidu.com/s?wd="),
        Engine("搜狗", "https://www.sogou.com/", "https://www.sogou.com/web?query=")
    )

    fun find(name: String?): Engine = all.firstOrNull { it.name == name } ?: all.first()

    /** Returns the result page for [key], or the engine home page when [key] is blank. */
    fun buildUrl(engineName: String?, key: String): String {
        val engine = find(engineName)
        val word = key.trim()
        if (word.isEmpty()) return engine.home
        return engine.search + URLEncoder.encode(word, "UTF-8")
    }

}

package io.legado.app.model.smart

/**
 * The addresses that the page of the browser loaded after it opened. A page can show a part
 * of its chapter list and load the rest when the user presses a button. The address of that
 * load is here, also when the page does not have it as a text.
 *
 * The browser adds addresses from a background thread.
 */
class SmartLoadLog(private val max: Int = MAX_SIZE) {

    private val urls = LinkedHashSet<String>()

    /** The site of the page, or null when it is not known. */
    private var site: String? = null

    /**
     * Adds an address that the page loaded. The newest address is the last one.
     * The log is small, so it keeps only an address that can be a chapter list of the page:
     * an address of the site of the page, that has a number in it.
     */
    @Synchronized
    fun add(url: String) {
        if (url.length > MAX_LENGTH || !SmartPageAnalyzer.canBePageLoad(url)) return
        if (!number.containsMatchIn(SmartPageAnalyzer.pathPart(url))) return
        val wanted = site
        if (wanted != null && siteKey(url) != wanted) return
        urls.remove(url)
        urls.add(url)
        if (urls.size > max) {
            val oldest = urls.iterator()
            oldest.next()
            oldest.remove()
        }
    }

    /**
     * The browser opens a new page. The loads of the old page are of no use.
     * @param pageUrl address of the new page
     */
    @Synchronized
    fun clear(pageUrl: String? = null) {
        urls.clear()
        site = pageUrl?.takeIf { it.startsWith("http", true) }?.let { siteKey(it) }
    }

    /** The addresses, oldest first. */
    @Synchronized
    fun snapshot(): List<String> {
        return urls.toList()
    }

    /**
     * The last two parts of the host name. This is not exact for a host like "x.com.cn".
     * Then the log keeps some addresses of other sites, and the import drops them.
     */
    private fun siteKey(url: String): String {
        val host = url.substringAfter("://").substringBefore('/').substringBefore('?')
            .substringAfterLast('@').substringBefore(':').lowercase()
        val parts = host.split('.')
        return if (parts.size <= 2) host else parts.takeLast(2).joinToString(".")
    }

    companion object {
        const val MAX_SIZE = 200
        const val MAX_LENGTH = 500

        /** The number of a book has two digits or more. */
        private val number = Regex("\\d{2,}")
    }

}

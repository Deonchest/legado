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

    /** Adds an address that the page loaded. The newest address is the last one. */
    @Synchronized
    fun add(url: String) {
        if (url.length > MAX_LENGTH || !SmartPageAnalyzer.canBePageLoad(url)) return
        urls.remove(url)
        urls.add(url)
        if (urls.size > max) {
            val oldest = urls.iterator()
            oldest.next()
            oldest.remove()
        }
    }

    /** The browser opens a new page. The loads of the old page are of no use. */
    @Synchronized
    fun clear() {
        urls.clear()
    }

    /** The addresses, oldest first. */
    @Synchronized
    fun snapshot(): List<String> {
        return urls.toList()
    }

    companion object {
        const val MAX_SIZE = 200
        const val MAX_LENGTH = 500
    }

}

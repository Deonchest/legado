package io.legado.app.model.smart

import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.help.JsExtensions
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.http.StrResponse
import io.legado.app.help.source.SourceVerificationHelp
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * The site check of the automatic sources.
 *
 * A site with Cloudflare gives a pass to the browser that did its check. The pass gets old.
 * Then the site sends the check again and not the page. This object shows that check to the
 * user in the in-app browser, and then loads the page again.
 */
object SmartSiteCheck {

    /** Title of the browser that shows the check. */
    const val TITLE = "网站验证"

    /** What that browser gives back. The source loads its page again by itself. */
    const val DONE = "smart-site-check-done"

    /** Mark in the intent of the browser that shows the check of this object. */
    const val EXTRA = "smartSiteCheck"

    /**
     * True when a browser with [title] for [source] shows the check of this object.
     * A script of the user or of an earlier build can open a browser with the same title.
     * It wants the page as its result, so it gets the normal browser.
     */
    fun isCheckOf(source: BaseSource?, title: String): Boolean {
        return title == TITLE && source is BookSource &&
                SmartBookImporter.isSmartSource(source) &&
                source.loginCheckJs == SmartSourceRules.LOGIN_CHECK
    }

    /** The longest time that a request waits for the user. */
    private const val MAX_WAIT = 5 * 60 * 1000L

    /** A pass is good for a much longer time than this. */
    private const val PASS_TIME = 10 * 60 * 1000L

    /** The requests that did the check one time. A request does it one time only. */
    private val checked = Collections.newSetFromMap(
        Collections.synchronizedMap(WeakHashMap<AnalyzeUrl, Boolean>())
    )

    /** Host of a site, and the time when its check ended well. */
    private val lastPass = ConcurrentHashMap<String, Long>()

    private val timerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /**
     * @param js the request that got [result]
     * @param canOpenUi false when the user does not let sources open screens
     * @return the page after the check, or [result] when the check was not possible
     */
    fun run(
        js: JsExtensions,
        result: StrResponse,
        context: CoroutineContext,
        canOpenUi: () -> Boolean
    ): StrResponse {
        val analyzeUrl = js as? AnalyzeUrl ?: return result
        val source = js.getSource() as? BookSource ?: return result
        val webView = SmartSourceRules.usesWebView(source.ruleToc?.chapterUrl)
        if (!SmartSourceRules.isBlockedResponse(result.code(), result.body(), webView)) {
            return result
        }
        if (!checked.add(analyzeUrl)) return result
        // The host, when this request trusts a pass from a short time before.
        var trustedHost: String? = null
        return try {
            val url = result.url()
            val host = url.toHttpUrlOrNull()?.host
            // A request that started before the end of a check comes here after it. A site
            // that lets the browser in but not a plain request comes here each time. A new
            // browser has nothing to show for them.
            val passed = host?.let { lastPass[it] }
            val recent = passed != null && System.currentTimeMillis() - passed < PASS_TIME
            if (recent) {
                trustedHost = host
            } else {
                // A download or a refresh can run when no screen of the app shows. Android
                // does not open a browser then, and nobody can do the check.
                if (!isAppVisible() || !canOpenUi()) return result
                showCheck(source, url, context)
                if (host != null) lastPass[host] = System.currentTimeMillis()
            }
            var again: StrResponse? = null
            if (webView || !recent) {
                // The request has the cookies from before the check. Use the new ones.
                analyzeUrl.headerMap.remove("Cookie")
                analyzeUrl.headerMap.remove("cookie")
                again = analyzeUrl.getStrResponse()
            }
            if (!webView && (again == null ||
                        SmartSourceRules.isBlockedResponse(again.code(), again.body(), false))
            ) {
                // The site lets the browser in but not a plain request. Use the hidden web
                // view for this page.
                again = AnalyzeUrl(
                    url + SmartSourceRules.WEB_VIEW_OPTION,
                    source = source,
                    coroutineContext = context
                ).getStrResponse()
            }
            if (again != null &&
                SmartSourceRules.isBlockedResponse(again.code(), again.body(), true)
            ) {
                // The pass is not good any more, for example after a change of network.
                // The next request shows the check again.
                trustedHost?.let { lastPass.remove(it) }
            }
            again ?: result
        } catch (e: Throwable) {
            trustedHost?.let { lastPass.remove(it) }
            // The time limit of the check and the timeout of the hidden web view are
            // cancellations in name only. The request itself goes on and gets its old result.
            if (e is CancellationException && context[Job]?.isActive == false) throw e
            result
        }
    }

    /**
     * Shows the check in the browser and waits for its end. All requests to one site that
     * wait at the same time share one browser.
     * Throws when the user closed the browser before the end, or after [MAX_WAIT].
     */
    private fun showCheck(source: BookSource, url: String, context: CoroutineContext) {
        // The wait has no end of its own. The browser can go away with no result, for
        // example when Android does not open it.
        val limit = Job(context[Job])
        val timer = timerScope.launch {
            delay(MAX_WAIT)
            limit.cancel()
        }
        try {
            SourceVerificationHelp.getVerificationResult(
                source, url, TITLE, true, true, null, context + limit
            )
        } finally {
            timer.cancel()
            limit.cancel()
        }
    }

    private fun isAppVisible(): Boolean {
        if (LifecycleHelp.getTopActivity() != null) return true
        // Between two screens there is a short time with no screen in front.
        try {
            Thread.sleep(600)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        return LifecycleHelp.getTopActivity() != null
    }

}

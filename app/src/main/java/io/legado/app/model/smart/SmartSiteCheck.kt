package io.legado.app.model.smart

import io.legado.app.data.entities.BookSource
import io.legado.app.help.JsExtensions
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.http.StrResponse
import io.legado.app.help.source.SourceVerificationHelp
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import java.util.Collections
import java.util.WeakHashMap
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

    /** The requests that did the check one time. A request does it one time only. */
    private val checked = Collections.newSetFromMap(
        Collections.synchronizedMap(WeakHashMap<AnalyzeUrl, Boolean>())
    )

    /**
     * @param java the request that got [result]
     * @param canOpenUi false when the user does not let sources open screens
     * @return the page after the check, or [result] when the check was not possible
     */
    fun run(
        java: JsExtensions,
        result: StrResponse,
        context: CoroutineContext,
        canOpenUi: () -> Boolean
    ): StrResponse {
        val analyzeUrl = java as? AnalyzeUrl ?: return result
        val source = java.getSource() as? BookSource ?: return result
        val webView = SmartSourceRules.usesWebView(source.ruleToc?.chapterUrl)
        if (!SmartSourceRules.isBlockedResponse(result.code(), result.body(), webView)) {
            return result
        }
        // A download or a refresh can run when no screen of the app shows. Android does not
        // open a browser then, and the request would wait for a check that nobody can do.
        if (!isAppVisible() || !canOpenUi()) return result
        if (!checked.add(analyzeUrl)) return result
        return try {
            val url = result.url()
            // All requests to one site that wait at the same time share one browser.
            SourceVerificationHelp.getVerificationResult(
                source, url, TITLE, true, true, null, context
            )
            var again = analyzeUrl.getStrResponse()
            if (!webView && SmartSourceRules.isBlockedResponse(again.code(), again.body(), false)) {
                // The site lets the browser in but not a plain request. Use the hidden web
                // view for this page.
                again = AnalyzeUrl(
                    url + SmartSourceRules.WEB_VIEW_OPTION,
                    source = source,
                    coroutineContext = context
                ).getStrResponse()
            }
            again
        } catch (e: Throwable) {
            // A timeout of the hidden web view is a cancellation in name only.
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            result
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

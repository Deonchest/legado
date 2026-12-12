package io.legado.app.model.smart

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Watches the page of a site check for the small window of the check.
 *
 * The window asks the page for one line of text with [PAGE_JS], again and again, and gives
 * each line to [read]. The answer says what the window does now: show a loading sign, show
 * the part of the page that the user must tap, open the full browser, or close.
 * The file has no Android code, so plain JVM unit tests can run it.
 */
class SmartCheckWatch(private val clock: () -> Long = { System.currentTimeMillis() }) {

    /** A part of the page, in the units of the page. */
    data class Box(val left: Double, val top: Double, val width: Double, val height: Double)

    /** A part of the web view, in pixels. The small window shows this part and nothing more. */
    data class Frame(val left: Int, val top: Int, val width: Int, val height: Int)

    class State(
        /** True when the page is the check of a site. */
        val check: Boolean,
        /** True when the check ended and the site shows a page. */
        val done: Boolean,
        /** True when the small window had nothing for the user for too long. */
        val needFull: Boolean,
        /** The part of the page that the user can tap. Null when a loading sign must show. */
        val box: Box?,
        /** Width of the page in its own units. */
        val pageWidth: Double
    )

    private class Page(
        val check: Boolean,
        val loading: Boolean,
        val complete: Boolean,
        val web: Boolean,
        val blank: Boolean,
        val doc: String,
        val pageWidth: Double,
        val box: Box?
    )

    /** The time of the first line, or of the last line with something for the user. */
    private var waitSince: Long? = null

    /** The time when the page of [cleanDoc] was first seen with no check. */
    private var cleanSince: Long? = null
    private var cleanDoc: String? = null

    /**
     * @param raw what the web view gives for [PAGE_JS]
     */
    fun read(raw: String?): State {
        val now = clock()
        val page = parse(raw)
        var done = false
        var box: Box? = null
        if (page == null || page.blank) {
            // The first page did not come yet, or the page gave no answer.
            cleanSince = null
        } else if (page.check || page.loading) {
            cleanSince = null
            if (page.check) box = page.box
        } else {
            if (cleanSince == null || cleanDoc != page.doc) {
                // A page can go to the check by script. Wait and look at it again.
                cleanSince = now
                cleanDoc = page.doc
            }
            // A page with many adverts can load for a long time after its text is there.
            // A check page has its text before its script, so the long wait is for it too.
            val wait = if (page.web && page.complete) COMPLETE_WAIT else OPEN_WAIT
            done = now - (cleanSince ?: now) >= wait
        }
        val since = waitSince
        if (since == null || box != null) waitSince = now
        // A page with no check closes the window soon. The full browser must not open
        // for that short time.
        val needFull = !done && box == null && cleanSince == null &&
                since != null && now - since >= FULL_AFTER
        return State(page?.check == true, done, needFull, box, page?.pageWidth ?: 0.0)
    }

    private fun parse(raw: String?): Page? {
        val text = raw?.trim()?.removeSurrounding("\"") ?: return null
        val parts = text.split('|')
        if (parts.size < 5) return null
        val pageWidth = parts[4].toDoubleOrNull() ?: return null
        val scheme = parts[2].lowercase()
        var box: Box? = null
        if (parts.size >= 9) {
            val numbers = (5..8).map { parts[it].toDoubleOrNull() }
            if (numbers.none { it == null || it.isNaN() || it.isInfinite() }) {
                box = cut(
                    Box(numbers[0]!!, numbers[1]!!, numbers[2]!!, numbers[3]!!),
                    rightToLeft = parts.getOrNull(9) == "1"
                )
            }
        }
        return Page(
            check = parts[0] == "1",
            loading = parts[1] == "loading",
            complete = parts[1] == "complete",
            web = scheme == "http:" || scheme == "https:",
            blank = scheme == "about:",
            doc = parts[3],
            pageWidth = pageWidth,
            box = box
        )
    }

    /**
     * The page cannot see into the check. It knows the place that the site made for it. That
     * place can be as wide as the page. The check box is at the start of it.
     */
    private fun cut(box: Box, rightToLeft: Boolean): Box? {
        if (box.width < MIN_WIDTH || box.height < MIN_HEIGHT) return null
        if (box.width <= MAX_WIDTH) return box
        val left = if (rightToLeft) box.left + box.width - MAX_WIDTH else box.left
        return box.copy(left = left, width = MAX_WIDTH)
    }

    companion object {

        /** The time to look at a page that is all there, before the check counts as done. */
        const val COMPLETE_WAIT = 1000L

        /** The same for a page that shows but still loads pictures and scripts. */
        const val OPEN_WAIT = 3000L

        /** The longest time with a loading sign only. After it the full browser opens. */
        const val FULL_AFTER = 20_000L

        private const val MIN_WIDTH = 120.0
        private const val MIN_HEIGHT = 40.0
        /** A little more than the width of the check box, so it fits a small phone. */
        private const val MAX_WIDTH = 302.0

        /**
         * Gives one line about the page: check or not, load state, kind of address, a number
         * of this page load, page width, and the place of the check box when there is one.
         * The load state is "loading" while the page has no text. A script that does not
         * come can hold a page in that state of the browser for a long time, with all the
         * text there, so such a page counts as "interactive".
         * The script writes nothing to the page.
         */
        const val PAGE_JS = """(function(){
var w=window,d=document,best=null,rtl=0;
function shown(e){
var s=w.getComputedStyle(e);
return s&&s.display!='none'&&s.visibility!='hidden'&&s.opacity!='0';
}
function take(e,b){
if(!best||b.width*b.height>best.width*best.height){
best=b;rtl=w.getComputedStyle(e).direction=='rtl'?1:0;
}
}
var i,n,e,b;
var list=d.querySelectorAll('[name=cf-turnstile-response],[name=h-captcha-response],[name=g-recaptcha-response]');
for(i=0;i<list.length;i++){
e=list[i].parentElement;
for(n=0;e&&n<3;n++,e=e.parentElement){
if(!shown(e))break;
b=e.getBoundingClientRect();
if(b.height>220)break;
if(b.width>=120&&b.height>=40){take(e,b);break;}
}
}
list=d.querySelectorAll('iframe');
for(i=0;i<list.length;i++){
e=list[i];
if(!/challenges\.cloudflare\.com|captcha|turnstile/i.test(e.src||''))continue;
if(!shown(e))continue;
b=e.getBoundingClientRect();
if(b.width>=120&&b.height>=40)take(e,b);
}
var p=w.performance,t=p?(p.timeOrigin||(p.timing?p.timing.navigationStart:0)):0;
var r=d.readyState;
if(r=='loading'&&d.body&&d.body.childElementCount)r='interactive';
var out=[w._cf_chl_opt?1:0,r,w.location.protocol,t,w.innerWidth||0];
if(best)out.push(best.left,best.top,best.width,best.height,rtl);
return out.join('|');
})()"""

        /**
         * The part of the web view that shows [box].
         * @param pageWidth width of the page in its own units
         * @param viewWidth width of the web view in pixels
         * @param viewHeight height of the web view in pixels
         * @return null when the box is not all in the web view, or is larger than the window
         * can be. The full browser is the right place for it then.
         */
        fun frame(
            box: Box,
            pageWidth: Double,
            viewWidth: Int,
            viewHeight: Int,
            maxWidth: Int,
            maxHeight: Int
        ): Frame? {
            if (pageWidth <= 0 || viewWidth <= 0) return null
            val scale = viewWidth / pageWidth
            val left = floor(box.left * scale).toInt()
            val top = floor(box.top * scale).toInt()
            val right = ceil((box.left + box.width) * scale).toInt()
            val bottom = ceil((box.top + box.height) * scale).toInt()
            if (left < 0 || top < 0 || right > viewWidth || bottom > viewHeight) return null
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight) return null
            return Frame(left, top, width, height)
        }

    }

}

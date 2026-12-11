package io.legado.app.model.smart

import io.legado.app.model.smart.SmartCheckWatch.Box
import io.legado.app.model.smart.SmartCheckWatch.Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lines below have the form that the script of [SmartCheckWatch.PAGE_JS] gives. The web
 * view puts quotation marks around a text result.
 */
class SmartCheckWatchTest {

    private var now = 1_000_000L
    private val watch = SmartCheckWatch { now }

    private fun line(
        check: Boolean,
        ready: String = "complete",
        scheme: String = "https:",
        doc: String = "1700000000000.5",
        box: String = ""
    ): String {
        val head = "${if (check) 1 else 0}|$ready|$scheme|$doc|360"
        return "\"" + (if (box.isEmpty()) head else "$head|$box") + "\""
    }

    @Test
    fun aCheckPageIsNotDone() {
        repeat(5) {
            val state = watch.read(line(check = true))
            assertTrue(state.check)
            assertFalse(state.done)
            now += 1000
        }
    }

    @Test
    fun aLoadedPageIsDoneAfterAShortLook() {
        assertFalse(watch.read(line(check = false)).done)
        now += SmartCheckWatch.COMPLETE_WAIT - 1
        assertFalse(watch.read(line(check = false)).done)
        now += 1
        val state = watch.read(line(check = false))
        assertTrue(state.done)
        assertFalse(state.check)
        assertFalse(state.needFull)
    }

    @Test
    fun aPageThatStillLoadsItsPicturesIsDoneLater() {
        // A page with many adverts stays in this state for a long time.
        assertFalse(watch.read(line(check = false, ready = "interactive")).done)
        now += SmartCheckWatch.COMPLETE_WAIT
        assertFalse(watch.read(line(check = false, ready = "interactive")).done)
        now += SmartCheckWatch.OPEN_WAIT - SmartCheckWatch.COMPLETE_WAIT
        assertTrue(watch.read(line(check = false, ready = "interactive")).done)
    }

    @Test
    fun aPageWithNoTextYetIsNotDone() {
        repeat(10) {
            assertFalse(watch.read(line(check = false, ready = "loading")).done)
            now += 1000
        }
    }

    @Test
    fun aNewPageStartsTheLookAgain() {
        assertFalse(watch.read(line(check = false, doc = "1")).done)
        now += SmartCheckWatch.COMPLETE_WAIT - 100
        // The first page went to a second page by script.
        assertFalse(watch.read(line(check = false, doc = "2")).done)
        now += 200
        assertFalse(watch.read(line(check = false, doc = "2")).done)
        now += SmartCheckWatch.COMPLETE_WAIT
        assertTrue(watch.read(line(check = false, doc = "2")).done)
    }

    @Test
    fun aCheckAfterAPageStartsTheLookAgain() {
        assertFalse(watch.read(line(check = false, doc = "1")).done)
        now += 500
        assertFalse(watch.read(line(check = true, doc = "2")).done)
        now += 5000
        assertFalse(watch.read(line(check = false, doc = "3")).done)
        now += SmartCheckWatch.COMPLETE_WAIT
        assertTrue(watch.read(line(check = false, doc = "3")).done)
    }

    @Test
    fun theEmptyFirstPageIsNotDone() {
        repeat(5) {
            assertFalse(watch.read(line(check = false, scheme = "about:")).done)
            now += 1000
        }
    }

    @Test
    fun anErrorPageIsDone() {
        // The source loads the page again by itself and gives the error of the site.
        assertFalse(watch.read(line(check = false, scheme = "chrome-error:")).done)
        now += SmartCheckWatch.OPEN_WAIT
        assertTrue(watch.read(line(check = false, scheme = "chrome-error:")).done)
    }

    @Test
    fun noAnswerIsNotDone() {
        assertFalse(watch.read(null).done)
        assertFalse(watch.read("null").done)
        assertFalse(watch.read("\"\"").done)
        assertFalse(watch.read("\"1|complete\"").done)
    }

    @Test
    fun theBoxOfACheckIsGiven() {
        val state = watch.read(line(check = true, box = "30|200.5|300|65|0"))
        assertEquals(Box(30.0, 200.5, 300.0, 65.0), state.box)
        assertEquals(360.0, state.pageWidth, 0.0)
        assertFalse(state.needFull)
    }

    @Test
    fun aBoxOfAPageThatIsNotACheckIsNotGiven() {
        // A site can have a check box in its page for a comment form.
        assertNull(watch.read(line(check = false, box = "30|200|300|65|0")).box)
    }

    @Test
    fun aSmallBoxIsNotGiven() {
        assertNull(watch.read(line(check = true, box = "30|200|100|65|0")).box)
        assertNull(watch.read(line(check = true, box = "30|200|300|10|0")).box)
        assertNull(watch.read(line(check = true, box = "30|200|x|65|0")).box)
    }

    @Test
    fun aWideBoxIsCutAtItsStart() {
        val left = watch.read(line(check = true, box = "20|200|700|65|0")).box
        assertEquals(Box(20.0, 200.0, 304.0, 65.0), left)
        val right = watch.read(line(check = true, box = "20|200|700|65|1")).box
        assertEquals(Box(416.0, 200.0, 304.0, 65.0), right)
    }

    @Test
    fun theFullBrowserOpensAfterALongLoadingSign() {
        assertFalse(watch.read(line(check = true)).needFull)
        now += SmartCheckWatch.FULL_AFTER - 1
        assertFalse(watch.read(line(check = true)).needFull)
        now += 1
        assertTrue(watch.read(line(check = true)).needFull)
    }

    @Test
    fun theFullBrowserOpensWhenThePageGivesNoAnswer() {
        assertFalse(watch.read(null).needFull)
        now += SmartCheckWatch.FULL_AFTER
        assertTrue(watch.read(null).needFull)
    }

    @Test
    fun aBoxStartsTheLoadingTimeAgain() {
        assertFalse(watch.read(line(check = true)).needFull)
        now += SmartCheckWatch.FULL_AFTER - 1000
        assertFalse(watch.read(line(check = true, box = "30|200|300|65|0")).needFull)
        // The user did the check. The box went away and the page loads.
        now += SmartCheckWatch.FULL_AFTER - 1000
        assertFalse(watch.read(line(check = true)).needFull)
        now += 1000
        assertTrue(watch.read(line(check = true)).needFull)
    }

    @Test
    fun aPageThatClosesSoonDoesNotOpenTheFullBrowser() {
        watch.read(line(check = true))
        now += SmartCheckWatch.FULL_AFTER - 500
        // The check ended a short time before the limit. The page still loads pictures.
        assertFalse(watch.read(line(check = false, ready = "interactive")).needFull)
        now += 1000
        val waiting = watch.read(line(check = false, ready = "interactive"))
        assertFalse(waiting.done)
        assertFalse(waiting.needFull)
        now += SmartCheckWatch.OPEN_WAIT
        assertTrue(watch.read(line(check = false, ready = "interactive")).done)
    }

    @Test
    fun aDonePageDoesNotOpenTheFullBrowser() {
        watch.read(line(check = true))
        now += SmartCheckWatch.FULL_AFTER - 500
        watch.read(line(check = false))
        now += SmartCheckWatch.COMPLETE_WAIT
        val state = watch.read(line(check = false))
        assertTrue(state.done)
        assertFalse(state.needFull)
    }

    @Test
    fun theFrameUsesTheScaleOfThePage() {
        // A web view of 1080 pixels shows a page of 360 units.
        val frame = SmartCheckWatch.frame(
            Box(30.0, 200.5, 300.0, 65.0),
            pageWidth = 360.0, viewWidth = 1080, viewHeight = 2000,
            maxWidth = 1000, maxHeight = 1000
        )
        assertEquals(Frame(90, 601, 900, 196), frame)
    }

    @Test
    fun aBoxThatDoesNotFitHasNoFrame() {
        val box = Box(30.0, 200.0, 300.0, 65.0)
        assertNotNull(SmartCheckWatch.frame(box, 360.0, 1080, 2000, 900, 195))
        // Too wide or too high for the small window.
        assertNull(SmartCheckWatch.frame(box, 360.0, 1080, 2000, 899, 1000))
        assertNull(SmartCheckWatch.frame(box, 360.0, 1080, 2000, 1000, 194))
        // Not all in the web view.
        assertNull(SmartCheckWatch.frame(box, 360.0, 1080, 700, 1000, 1000))
        assertNull(SmartCheckWatch.frame(box.copy(left = -10.0), 360.0, 1080, 2000, 1000, 1000))
        assertNull(SmartCheckWatch.frame(box.copy(left = 100.0), 360.0, 1080, 2000, 1000, 1000))
        assertNull(SmartCheckWatch.frame(box, 0.0, 1080, 2000, 1000, 1000))
    }

}

package io.legado.app.ui.browser

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.http.CookieStore
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.model.smart.SmartCheckWatch
import io.legado.app.utils.dpToPx
import io.legado.app.utils.fullScreen
import io.legado.app.utils.gone
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.toggleSystemBar
import io.legado.app.utils.visible
import splitties.views.bottomPadding

/**
 * The site check of an automatic source, in a small window.
 *
 * This screen is see-through. The screen below it stays in view, for example the reader. A
 * small card at the top right shows a loading sign while the site does its check by itself.
 * When the site wants a tap from the user, the card shows the check box of the page and
 * nothing more. The screen closes by itself when the site shows a page with no check.
 *
 * The web view has the size of a full screen, so the site sees a normal browser. The card is
 * a small opening over it.
 *
 * The full browser of [WebViewActivity] opens in this same screen when the user taps the
 * button below the card, when the check does not fit the card, or when the card had a
 * loading sign for too long. The back key in the small window stops the check.
 */
class SmartCheckActivity : WebViewActivity() {

    /** The same clock as the looks at the page. It stops while the phone sleeps. */
    private val watch = SmartCheckWatch { SystemClock.uptimeMillis() }

    /** False when this screen shows the full browser. */
    private var small = true
    private var done = false
    private var topInset = 0
    private var rightInset = 0

    /** The part of the web view that the card shows. Null when it shows the loading sign. */
    private var frame: SmartCheckWatch.Frame? = null

    /** The number of looks at the page since its last answer. */
    private var unanswered = 0

    /** Cutout mode of the window before the small window changed it. */
    private var cutoutMode: Int? = null

    private val cardMargin = 8.dpToPx()
    private val loadingSize = 44.dpToPx()

    private val stopCheck = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            finish()
        }
    }

    private val look = object : Runnable {
        override fun run() {
            if (done || isFinishing || isDestroyed) return
            val webView = currentWebView
            webView.evaluateJavascript(SmartCheckWatch.PAGE_JS) { onPage(it) }
            webView.postDelayed(this, LOOK_TIME)
            // Looks, not time. The time goes on while the phone sleeps.
            if (small && ++unanswered > SmartCheckWatch.FULL_AFTER / LOOK_TIME) {
                // The page does not answer. The user can load it again in the full browser.
                showFull()
            }
        }
    }

    /** The screen below must show through this one. */
    override fun shouldShowWindowBackground(): Boolean = false

    override fun upBackgroundImage() {
        // No picture. It would hide the screen below.
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        if (isFinishing) return
        noAnimation()
        onBackPressedDispatcher.addCallback(this, stopCheck)
        binding.root.setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
            val bars = WindowInsetsCompat.Type.systemBars()
            view.bottomPadding = if (small) {
                0
            } else {
                windowInsets.getInsets(bars or WindowInsetsCompat.Type.ime()).bottom
            }
            // The card must not be below a system bar or the camera of the phone.
            val edges = windowInsets
                .getInsets(bars or WindowInsetsCompat.Type.displayCutout())
            topInset = edges.top
            rightInset = edges.right
            if (small) placeCard()
            windowInsets
        }
        binding.ivSmartCheckFull.setOnClickListener { showFull() }
        showSmall()
        currentWebView.postDelayed(look, LOOK_TIME)
    }

    private fun showSmall() {
        val background = backgroundColor
        binding.titleBar.gone()
        binding.progressBar.alpha = 0f
        binding.llView.setBackgroundColor(background)
        binding.llView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 8f.dpToPx())
            }
        }
        binding.llView.clipToOutline = true
        binding.llView.elevation = 4f.dpToPx()
        binding.smartCheckCover.setBackgroundColor(background)
        binding.smartCheckProgress.indeterminateTintList = ColorStateList.valueOf(accentColor)
        binding.ivSmartCheckFull.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x66000000)
        }
        binding.ivSmartCheckFull.visible()
        upStage()
        placeCard()
    }

    /**
     * Gives the web view the size of the screen. The card is smaller than the web view and
     * shows a part of it.
     */
    @SuppressLint("RtlHardcoded")
    private fun upStage() {
        val metrics = resources.displayMetrics
        val width = binding.root.width.takeIf { it > 0 } ?: metrics.widthPixels
        val height = binding.root.height.takeIf { it > 0 } ?: metrics.heightPixels
        val params = currentWebView.layoutParams
        if (params == null || params.width != width || params.height != height) {
            // The left side is fixed, also in a language that goes from right to left. The
            // places in the page count from the left.
            currentWebView.layoutParams =
                FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT)
        }
    }

    /** Puts the card at the top right, with the size of the loading sign or of [frame]. */
    @SuppressLint("RtlHardcoded")
    private fun placeCard() {
        val part = frame
        val cardWidth = part?.width ?: loadingSize
        val cardHeight = part?.height ?: loadingSize
        binding.llView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = cardWidth
            height = cardHeight
            gravity = Gravity.TOP or Gravity.RIGHT
            topMargin = topInset + cardMargin
            rightMargin = rightInset + cardMargin
        }
        binding.ivSmartCheckFull.updateLayoutParams<FrameLayout.LayoutParams> {
            gravity = Gravity.TOP or Gravity.RIGHT
            topMargin = topInset + cardMargin + cardHeight + cardMargin
            rightMargin = rightInset + cardMargin
        }
        binding.webViewContainer.scrollTo(part?.left ?: 0, part?.top ?: 0)
        binding.smartCheckCover.isVisible = part == null
    }

    /** Makes this screen the full browser, as it was before the small window. */
    private fun showFull() {
        if (!small || isFinishing || isDestroyed) return
        small = false
        frame = null
        stopCheck.isEnabled = false
        binding.smartCheckCover.gone()
        binding.ivSmartCheckFull.gone()
        // The window too, for the places that the page does not cover.
        window.setBackgroundDrawable(ColorDrawable(backgroundColor))
        binding.root.setBackgroundColor(backgroundColor)
        binding.llView.background = null
        binding.llView.clipToOutline = false
        binding.llView.outlineProvider = ViewOutlineProvider.BACKGROUND
        binding.llView.elevation = 0f
        binding.llView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.MATCH_PARENT
            gravity = Gravity.NO_GRAVITY
            topMargin = 0
            rightMargin = 0
        }
        binding.webViewContainer.scrollTo(0, 0)
        currentWebView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        binding.titleBar.visible()
        binding.progressBar.alpha = 1f
        cutoutMode?.let { mode ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
            }
        }
        toggleSystemBar(true)
        setupSystemBar()
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun onPage(raw: String?) {
        if (done || isFinishing || isDestroyed) return
        unanswered = 0
        val state = watch.read(raw)
        if (state.check) isCloudflareChallenge = true
        if (state.done) {
            finishCheck()
            return
        }
        if (!small) return
        if (state.needFull) {
            showFull()
            return
        }
        val webView = currentWebView
        upStage()
        if (binding.root.width <= 0 || webView.width <= 0 || webView.isLayoutRequested) {
            // The screen has no size yet. The next look comes soon.
            return
        }
        val box = state.box
        var part: SmartCheckWatch.Frame? = null
        if (box != null) {
            part = SmartCheckWatch.frame(
                box,
                state.pageWidth,
                webView.width,
                webView.height,
                maxWidth = binding.root.width - rightInset - 2 * cardMargin,
                maxHeight = binding.root.height / 2
            )
            if (part == null) {
                // The check is larger than a card, or the user must move the page to it.
                showFull()
                return
            }
        }
        if (part != frame) {
            frame = part
            placeCard()
        }
    }

    /** The site shows a page with no check. The source loads its page again by itself. */
    private fun finishCheck() {
        done = true
        val webView = currentWebView
        webView.url?.let { pageUrl ->
            CookieStore.setCookie(pageUrl, CookieManager.getInstance().getCookie(pageUrl))
        }
        viewModel.saveVerificationResult(webView) {
            finish()
        }
    }

    /**
     * The small window keeps the system bars as the screen below has them. The reader hides
     * them. Without this they come back for the time of the check and the text moves.
     */
    @Suppress("DEPRECATION")
    override fun setupSystemBar() {
        if (!small) {
            super.setupSystemBar()
            return
        }
        fullScreen()
        kotlin.runCatching {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            val below = LifecycleHelp.getActivityBelow(this)?.window ?: return
            val insets = ViewCompat.getRootWindowInsets(below.decorView) ?: return
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (!insets.isVisible(WindowInsetsCompat.Type.statusBars())) {
                bars.hide(WindowInsetsCompat.Type.statusBars())
            }
            if (!insets.isVisible(WindowInsetsCompat.Type.navigationBars())) {
                bars.hide(WindowInsetsCompat.Type.navigationBars())
            }
            val belowBars = WindowCompat.getInsetsController(below, below.decorView)
            bars.isAppearanceLightStatusBars = belowBars.isAppearanceLightStatusBars
            bars.isAppearanceLightNavigationBars = belowBars.isAppearanceLightNavigationBars
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val mode = below.attributes.layoutInDisplayCutoutMode
                if (cutoutMode == null) cutoutMode = window.attributes.layoutInDisplayCutoutMode
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!small) return
        // The screen turned. The card shows the loading sign until the next look at the
        // page. That look gives the web view the new size of the screen.
        frame = null
        placeCard()
    }

    /** Android 8.0 does not let a see-through screen ask for a turn of the screen. */
    override fun setRequestedOrientation(requestedOrientation: Int) {
        kotlin.runCatching { super.setRequestedOrientation(requestedOrientation) }
    }

    override fun finish() {
        super.finish()
        noAnimation()
    }

    override fun onDestroy() {
        currentWebView.removeCallbacks(look)
        binding.webViewContainer.scrollTo(0, 0)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun noAnimation() {
        overridePendingTransition(0, 0)
    }

    companion object {
        /** The time between two looks at the page. */
        private const val LOOK_TIME = 500L
    }

}

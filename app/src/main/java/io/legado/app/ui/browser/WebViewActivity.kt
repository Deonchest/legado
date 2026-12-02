package io.legado.app.ui.browser

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.size
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppConst.imagePathKey
import io.legado.app.databinding.ActivityWebViewBinding
import io.legado.app.help.http.CookieStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.SourceVerificationHelp
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.utils.ACache
import io.legado.app.utils.gone
import io.legado.app.utils.invisible
import io.legado.app.utils.keepScreenOn
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.openUrl
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.startActivity
import io.legado.app.utils.toggleSystemBar
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import io.legado.app.constant.AppLog
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.basicJs
import io.legado.app.help.webView.WebJsExtensions.Companion.nameBasic
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.http.CookieManager as AppCookieManager
import androidx.core.net.toUri
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.WebViewPool
import io.legado.app.help.webView.WebViewPool.BLANK_HTML
import io.legado.app.help.webView.WebViewPool.DATA_HTML
import io.legado.app.help.webView.toWebViewRequestConfig
import io.legado.app.model.Download
import splitties.systemservices.powerManager
import splitties.views.bottomPadding
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import androidx.core.graphics.createBitmap
import io.legado.app.help.WebCacheManager
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.toastOnUi
import org.apache.commons.text.StringEscapeUtils
import android.content.Intent
import io.legado.app.help.IntentData
import io.legado.app.model.smart.SmartBookImporter
import io.legado.app.model.smart.SmartLoadLog

class WebViewActivity : VMBaseActivity<ActivityWebViewBinding, WebViewModel>() {
    companion object {
        // 是否输出日志
        var sessionShowWebLog = false
    }

    private lateinit var pooledWebView: PooledWebView
    private lateinit var currentWebView: WebView

    override val binding by viewBinding(ActivityWebViewBinding::inflate)
    override val viewModel by viewModels<WebViewModel>()
    private var customWebViewCallback: WebChromeClient.CustomViewCallback? = null
    private var webPic: String? = null
    private var isCloudflareChallenge = false
    private var smartCheckDone = false

    /** True when this browser has the menu item that adds the book of the page. */
    private val canSmartAdd by lazy { intent.getStringExtra("verificationResultKey") == null }

    /** What the page loaded after it opened. The import looks there for the full list. */
    private val smartLoads = SmartLoadLog()
    private var isFullScreen = false
    private var isWebFullscreen = false
    private var orientationBeforeWebFullscreen: Int? = null
    private var pendingWebOrientation: Int? = null
    private var wasScreenOff = false
    private var needClearHistory = true
    private val saveImage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ACache.get().put(imagePathKey, uri.toString())
            viewModel.saveImage(webPic, uri.toString())
        }
    }

    private fun refresh() {
        currentWebView.reload()
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.root.setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
            val typeMask = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            view.bottomPadding = windowInsets.getInsets(typeMask).bottom
            windowInsets
        }
        pooledWebView = WebViewPool.acquire(this)
        currentWebView = pooledWebView.realWebView
        binding.webViewContainer.addView(currentWebView)
        if (!SourceVerificationHelp.attachVerificationUi(
                intent.getStringExtra("verificationResultKey"),
                ::finishVerificationUi,
            )
        ) {
            finish()
            return
        }
        currentWebView.post {
            currentWebView.clearHistory()
        }
        binding.titleBar.title = intent.getStringExtra("title") ?: getString(R.string.loading)
        if (intent.getBooleanExtra("smartSearch", false)) {
            binding.tvSmartAdd.visible()
            if (smartReplace != null) {
                binding.tvSmartAdd.setText(R.string.smart_change_source)
            }
            binding.tvSmartAdd.setOnClickListener { smartAddToShelf() }
        }
        binding.titleBar.subtitle = intent.getStringExtra("sourceName")
        viewModel.initData(intent) {
            val url = viewModel.baseUrl
            val headerMap = viewModel.headerMap
            // The web search shows sites as the real browser of this phone. A site check
            // such as Cloudflare blocks a browser that says it is another one.
            val defaultUserAgent = if (intent.getBooleanExtra("smartSearch", false)) {
                kotlin.runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: AppConfig.userAgent
            } else {
                AppConfig.userAgent
            }
            val requestConfig = headerMap.toWebViewRequestConfig(defaultUserAgent)
            initWebView(url, requestConfig.userAgent)
            val html = viewModel.html
            if (html.isNullOrEmpty()) {
                currentWebView.loadUrl(url, requestConfig.additionalHeaders)
            } else {
                if (viewModel.localHtml) {
                    viewModel.source?.let {
                        val webJsExtensions = WebJsExtensions(it, this, currentWebView)
                        currentWebView.addJavascriptInterface(webJsExtensions, nameJava)
                    }
                    currentWebView.addJavascriptInterface(WebCacheManager, nameCache)
                }
                currentWebView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
            }
        }
        currentWebView.clearHistory()
        onBackPressedDispatcher.addCallback(this) {
            if (binding.customWebView.size > 0) { //网页全屏
                hideCustomView()
                return@addCallback
            }
            if (isFullScreen) { //按钮全屏
                toggleFullScreen()
                return@addCallback
            }
            if (currentWebView.canGoBack()) {
                val list = currentWebView.copyBackForwardList()
                val size = list.size
                if (size == 1) {
                    finish()
                    return@addCallback
                }
                val currentIndex = list.currentIndex
                val currentItem = list.currentItem
                val currentUrl = currentItem?.originalUrl ?: BLANK_HTML
                val currentTitle = currentItem?.title
                var steps = 1
                for (i in currentIndex - 1 downTo 0) {
                    val item = list.getItemAtIndex(i)
                    val itemUrl = item.originalUrl
                    if (itemUrl == BLANK_HTML) {
                        finish()
                        return@addCallback
                    }
                    if (itemUrl != currentUrl || currentTitle != item.title) {
                        break
                    }
                    if (currentUrl == DATA_HTML) {
                        break
                    }
                    steps++
                }
                if (steps == size) {
                    finish()
                    return@addCallback
                }
                currentWebView.goBackOrForward(-steps)
                return@addCallback
            }
            finish()
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.web_view, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        if (viewModel.sourceOrigin.isNotEmpty()) {
            menu.findItem(R.id.menu_disable_source)?.isVisible = true
            menu.findItem(R.id.menu_delete_source)?.isVisible = true
        }
        menu.findItem(R.id.menu_show_web_log)?.isChecked = sessionShowWebLog
        // The verification browser of a book source has another job.
        menu.findItem(R.id.menu_smart_add)?.let {
            it.isVisible = intent.getStringExtra("verificationResultKey") == null
            if (smartReplace != null) {
                it.setTitle(R.string.smart_change_source)
            }
        }
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_web_refresh -> refresh()
            R.id.menu_smart_add -> smartAddToShelf()
            R.id.menu_open_in_browser -> openUrl(viewModel.baseUrl)
            R.id.menu_copy_url -> sendToClip(viewModel.baseUrl)
            R.id.menu_ok -> {
                if (viewModel.sourceVerificationEnable) {
                    viewModel.saveVerificationResult(currentWebView) {
                        finish()
                    }
                } else {
                    finish()
                }
            }

            R.id.menu_full_screen -> toggleFullScreen()
            R.id.menu_show_web_log -> {
                sessionShowWebLog = !sessionShowWebLog
                item.isChecked = sessionShowWebLog
            }
            R.id.menu_disable_source -> {
                viewModel.disableSource {
                    finish()
                }
            }

            R.id.menu_delete_source -> {
                alert(R.string.draw) {
                    setMessage(getString(R.string.sure_del) + "\n" + viewModel.sourceName)
                    noButton()
                    yesButton {
                        viewModel.deleteSource {
                            finish()
                        }
                    }
                }
            }
        }
        return super.onCompatOptionsItemSelected(item)
    }

    /**
     * Reads the page on screen, finds the book in it and adds the book to the bookshelf.
     */
    /** Set when the change-source screen of a book opened this browser. */
    private val smartReplace: SmartBookImporter.ReplaceTarget? by lazy {
        val bookUrl = intent.getStringExtra("smartReplaceUrl") ?: return@lazy null
        SmartBookImporter.ReplaceTarget(
            bookUrl,
            intent.getStringExtra("smartReplaceName").orEmpty(),
            intent.getStringExtra("smartReplaceAuthor").orEmpty()
        )
    }

    /** Gives the new source back to the change-source screen and closes the browser. */
    private fun finishSmartReplace(result: SmartBookImporter.ImportResult) {
        val key = IntentData.put(result)
        setResult(RESULT_OK, Intent().putExtra("smartResultKey", key))
        finish()
    }

    private fun onSmartReplaceReady(
        target: SmartBookImporter.ReplaceTarget,
        result: SmartBookImporter.ImportResult
    ) {
        val pageName = result.pageBookName
        if (pageName.isBlank() || SmartBookImporter.isSameBookName(pageName, target.name)) {
            finishSmartReplace(result)
            return
        }
        // The page is about a book with another name. Ask before the book changes.
        alert(
            title = getString(R.string.smart_change_source),
            message = getString(R.string.smart_change_name_differs, pageName, target.name)
        ) {
            okButton { finishSmartReplace(result) }
            cancelButton()
        }
    }

    private fun smartAddToShelf() {
        val url = currentWebView.url
        if (url.isNullOrBlank() || !url.startsWith("http", true)) {
            toastOnUi(R.string.smart_add_no_page)
            return
        }
        // The import needs the cookies that the site gave after the last page load, such as
        // the pass of a site check.
        CookieStore.setCookie(url, CookieManager.getInstance().getCookie(url))
        val pageLoads = smartLoads.snapshot()
        currentWebView.evaluateJavascript("document.documentElement.outerHTML") { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val html = kotlin.runCatching {
                StringEscapeUtils.unescapeJson(raw).removeSurrounding("\"")
            }.getOrNull()
            val waitDialog = WaitDialog(this).setText(R.string.smart_add_working)
            val job = viewModel.smartAddToShelf(
                url = url,
                html = html,
                pageLoads = pageLoads,
                replace = smartReplace,
                success = { result ->
                    val target = smartReplace
                    if (isFinishing || isDestroyed) {
                        // The browser is closed. Nothing to show.
                    } else if (target != null && result.pendingReplace) {
                        onSmartReplaceReady(target, result)
                    } else {
                        val message = getString(
                            when {
                                result.alreadyOnShelf -> R.string.smart_add_exists
                                result.movedExisting -> R.string.smart_add_moved
                                else -> R.string.smart_add_success
                            },
                            result.chapterCount
                        )
                        alert(title = result.book.name, message = message) {
                            positiveButton(getString(R.string.smart_add_read)) {
                                startActivityForBook(result.book)
                            }
                            negativeButton(getString(R.string.smart_add_stay))
                        }
                    }
                },
                error = { message ->
                    if (!isFinishing && !isDestroyed) {
                        alert(title = getString(R.string.smart_add_failed), message = message) {
                            okButton()
                        }
                    }
                },
                onDone = {
                    kotlin.runCatching { waitDialog.dismiss() }
                }
            )
            waitDialog.setOnCancelListener { job.cancel() }
            waitDialog.show()
        }
    }

    //实现starBrowser调起页面全屏
    private fun toggleFullScreen() {
        isFullScreen = !isFullScreen
        toggleSystemBar(!isFullScreen)
        if (isFullScreen) {
            supportActionBar?.hide()
        } else {
            supportActionBar?.show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebView(url: String, userAgent: String) {
        binding.progressBar.fontColor = accentColor
        currentWebView.webChromeClient = CustomWebChromeClient()
        // 添加 JavaScript 接口
        currentWebView.addJavascriptInterface(JSInterface(this), nameBasic)
        currentWebView.webViewClient = CustomWebViewClient()
        currentWebView.settings.apply {
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = userAgent
        }
        // The check box of a site check runs in a frame of another site and needs cookies.
        // The web view pool sets this back when the web view goes back to the pool.
        CookieManager.getInstance().setAcceptThirdPartyCookies(currentWebView, true)
        AppCookieManager.applyToWebView(url)
        currentWebView.setOnLongClickListener {
            val hitTestResult = currentWebView.hitTestResult
            if (hitTestResult.type == WebView.HitTestResult.IMAGE_TYPE ||
                hitTestResult.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                hitTestResult.extra?.let { webPic ->
                    selector(
                        arrayListOf(
                            SelectItem(getString(R.string.action_save), "save"),
                            SelectItem(getString(R.string.select_folder), "selectFolder")
                        )
                    ) { _, charSequence, _ ->
                        when (charSequence.value) {
                            "save" -> saveImage(webPic)
                            "selectFolder" -> selectSaveFolder()
                        }
                    }
                    return@setOnLongClickListener true
                }
            }
            return@setOnLongClickListener false
        }
        currentWebView.setDownloadListener { url, _, contentDisposition, _, _ ->
            var fileName = URLUtil.guessFileName(url, contentDisposition, null)
            fileName = URLDecoder.decode(fileName, "UTF-8")
            currentWebView.longSnackbar(fileName, getString(R.string.action_download)) {
                Download.start(this, url, fileName)
            }
        }
    }

    private fun saveImage(webPic: String) {
        this.webPic = webPic
        val path = ACache.get().getAsString(imagePathKey)
        if (path.isNullOrEmpty()) {
            selectSaveFolder()
        } else {
            viewModel.saveImage(webPic, path)
        }
    }

    private fun selectSaveFolder() {
        val default = arrayListOf<SelectItem<Int>>()
        val path = ACache.get().getAsString(imagePathKey)
        if (!path.isNullOrEmpty()) {
            default.add(SelectItem(path, -1))
        }
        saveImage.launch {
            otherActions = default
        }
    }

    override fun finish() {
        SourceVerificationHelp.checkResult(intent.getStringExtra("verificationResultKey"))
        super.finish()
    }

    private fun finishVerificationUi() {
        val finished = CountDownLatch(1)
        runOnUiThread {
            try {
                finish()
            } finally {
                finished.countDown()
            }
        }
        finished.await(5, SECONDS)
    }

    /**
     * Closes the browser of a site check when the page stays without a check for a short
     * time. A site can send a page that goes to the check by script.
     */
    private fun closeAfterSmartCheck(tries: Int = 0) {
        val webView = currentWebView
        webView.postDelayed({
            if (smartCheckDone || isFinishing || isDestroyed || webView !== currentWebView) {
                return@postDelayed
            }
            if (webView.progress < 100 && tries < 10) {
                // The page goes to another page. Look again when that one is there.
                closeAfterSmartCheck(tries + 1)
                return@postDelayed
            }
            webView.evaluateJavascript("!!window._cf_chl_opt") {
                if (it == "true") {
                    isCloudflareChallenge = true
                } else if (!smartCheckDone && !isFinishing && !isDestroyed) {
                    smartCheckDone = true
                    webView.url?.let { pageUrl ->
                        CookieStore.setCookie(pageUrl, CookieManager.getInstance().getCookie(pageUrl))
                    }
                    viewModel.saveVerificationResult(webView) {
                        finish()
                    }
                }
            }
        }, 1000)
    }

    private fun close() {
        if (!isCloudflareChallenge) {
            if (viewModel.sourceVerificationEnable) {
                viewModel.saveVerificationResult(currentWebView) {
                    finish()
                }
            }
            else {
                finish()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (powerManager.isInteractive) {
            wasScreenOff = false
            currentWebView.onPause()
        } else {
            wasScreenOff = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (!wasScreenOff) {
            currentWebView.onResume()
        }
    }

    override fun onDestroy() {
        hideCustomView()
        WebViewPool.release(pooledWebView)
        super.onDestroy()
    }

    private fun lockWebOrientation(orientation: String) {
        if (orientation == "unlock") {
            pendingWebOrientation = null
            if (isWebFullscreen) {
                orientationBeforeWebFullscreen?.let { requestedOrientation = it }
            }
            return
        }
        val requested = when (orientation) {
            "portrait", "portrait-primary" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "portrait-secondary" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "landscape-primary" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "landscape-secondary" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            "any", "unspecified" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            else -> return
        }
        if (isWebFullscreen) {
            requestedOrientation = requested
        } else {
            // The JavascriptInterface thread can receive a lock before onShowCustomView.
            pendingWebOrientation = requested
        }
    }

    private fun hideCustomView() {
        if (!isWebFullscreen) return
        isWebFullscreen = false
        val callback = customWebViewCallback
        customWebViewCallback = null
        binding.customWebView.removeAllViews()
        binding.llView.visible()
        orientationBeforeWebFullscreen?.let { requestedOrientation = it }
        orientationBeforeWebFullscreen = null
        pendingWebOrientation = null
        keepScreenOn(false)
        toggleSystemBar(!isFullScreen)
        // Clear the state first: Chromium may re-enter onHideCustomView here.
        callback?.onCustomViewHidden()
    }

    @Suppress("unused")
    private class JSInterface(activity: WebViewActivity) {
        private val activityRef: WeakReference<WebViewActivity> = WeakReference(activity)
        @JavascriptInterface
        fun lockOrientation(orientation: String) {
            val ctx = activityRef.get() ?: return
            ctx.runOnUiThread {
                if (!ctx.isFinishing && !ctx.isDestroyed) {
                    ctx.lockWebOrientation(orientation)
                }
            }
        }

        @JavascriptInterface
        fun onCloseRequested() {
            val ctx = activityRef.get()
            if (ctx != null && !ctx.isFinishing && !ctx.isDestroyed) {
                ctx.runOnUiThread {
                    ctx.close()
                }
            }
        }
    }

    inner class CustomWebChromeClient : WebChromeClient() {
        override fun getDefaultVideoPoster(): Bitmap {
            return super.getDefaultVideoPoster() ?: createBitmap(100, 100)
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            super.onProgressChanged(view, newProgress)
            binding.progressBar.setDurProgress(newProgress)
            binding.progressBar.gone(newProgress == 100)
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null || isWebFullscreen) {
                if (callback !== customWebViewCallback) callback?.onCustomViewHidden()
                return
            }
            orientationBeforeWebFullscreen = requestedOrientation
            isWebFullscreen = true
            binding.llView.invisible()
            binding.customWebView.addView(view)
            customWebViewCallback = callback
            keepScreenOn(true)
            toggleSystemBar(false)
            requestedOrientation = pendingWebOrientation
                ?: ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            pendingWebOrientation = null
        }

        override fun onHideCustomView() {
            hideCustomView()
        }

        /* 覆盖window.close() */
        override fun onCloseWindow(window: WebView?) {
            close()
        }

        /* 监听网页日志 */
        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            viewModel.source?.let { source ->
                if (sessionShowWebLog) {
                    val messageLevel = consoleMessage.messageLevel().name
                    val message = consoleMessage.message()
                    AppLog.put("${source.getTag()}${messageLevel}: $message",
                        NoStackTraceException("\n${message}\n- Line ${consoleMessage.lineNumber()} of ${consoleMessage.sourceId()}"))
                    return true
                }
            }
            return false
        }
        
    }

    inner class CustomWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
        ): Boolean {
            request?.let {
                return shouldOverrideUrlLoading(it.url)
            }
            return true
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION", "KotlinRedundantDiagnosticSuppress")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            url?.let {
                return shouldOverrideUrlLoading(it.toUri())
            }
            return true
        }

        /**
         * Android calls this for each thing that the page loads, on a background thread.
         * Nothing changes for the load. The address is put in a log for the import.
         */
        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            if (request != null && canSmartAdd) {
                kotlin.runCatching {
                    if (request.isForMainFrame) {
                        // A new page. The loads of the old page are not its loads.
                        smartLoads.clear(request.url.toString())
                    } else if (request.method.equals("GET", true)) {
                        smartLoads.add(request.url.toString())
                    }
                }
            }
            return super.shouldInterceptRequest(view, request)
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            hideCustomView()
            pendingWebOrientation = null
            if (needClearHistory) {
                needClearHistory = false
                currentWebView.clearHistory() //清除历史
            }
            super.onPageStarted(view, url, favicon)
            currentWebView.evaluateJavascript(basicJs, null)
        }
        
        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            // The document created after onPageStarted may replace its injected globals.
            view?.evaluateJavascript(basicJs, null)
            val cookieManager = CookieManager.getInstance()
            url?.let {
                CookieStore.setCookie(it, cookieManager.getCookie(it))
            }
            view?.title?.let { title ->
                if (title != url && title != view.url && title.isNotBlank()) {
                    binding.titleBar.title = title
                } else {
                    binding.titleBar.title = intent.getStringExtra("title")
                }
                view.evaluateJavascript("!!window._cf_chl_opt") {
                    if (it == "true") {
                        isCloudflareChallenge = true
                    } else if (viewModel.isSmartVerification) {
                        // An automatic source opens this browser when its page was blocked.
                        // When a page shows with no check, there is nothing more for the user
                        // to do, so the browser closes. The source then loads its page again.
                        if (!smartCheckDone && url?.startsWith("http", true) == true) {
                            closeAfterSmartCheck()
                        }
                    } else if (isCloudflareChallenge && viewModel.sourceVerificationEnable) {
                        viewModel.saveVerificationResult(currentWebView) {
                            finish()
                        }
                    }
                }
            }
            if (view != null && view.title == null && !smartCheckDone &&
                url?.startsWith("http", true) == true && viewModel.isSmartVerification
            ) {
                // A page with no title does not come to the test above.
                closeAfterSmartCheck()
            }
        }

        private fun shouldOverrideUrlLoading(url: Uri): Boolean {
            return when (url.scheme) {
                "http", "https" -> false
                "legado", "yuedu" -> {
                    startActivity<OnLineImportActivity> {
                        data = url
                    }
                    true
                }

                else -> {
                    binding.root.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                        openUrl(url)
                    }
                    true
                }
            }
        }

        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?
        ) {
            handler?.proceed()
        }

    }

}

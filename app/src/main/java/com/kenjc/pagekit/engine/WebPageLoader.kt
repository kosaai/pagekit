package com.kenjc.pagekit.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.kenjc.pagekit.api.dto.PendingDownload
import com.kenjc.pagekit.download.pendingDownloadOf
import com.kenjc.pagekit.engine.adblock.AdBlocker
import com.kenjc.pagekit.engine.adblock.NoopAdBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.io.ByteArrayInputStream
import java.util.ArrayDeque

/** 页面加载状态 */
sealed interface LoadState {
    data object Idle : LoadState
    data class Loading(val url: String) : LoadState
    data class Ready(val url: String, val title: String, val elapsedMs: Long) : LoadState
    data class Failed(val url: String, val message: String) : LoadState
}

/**
 * 单个浏览器 Session 的 WebView 加载与提取控制（PLAN.md：M2）。
 *
 * - WebView 由本类在主线程创建并配置；default Session 的实例由「网页」Tab 展示
 * - 空闲判定：progress==100 + document.readyState=="complete" + 静默 800ms
 * - Navigation timeout: 30s; main-frame load errors also fail navigation.
 * - 请求级广告拦截挂点：shouldInterceptRequest → [adBlocker]
 */
class WebPageLoader(
    context: Context,
    private val adBlocker: AdBlocker = NoopAdBlocker,
) {
    companion object {
        private const val QUIET_AFTER_COMPLETE_MS = 800L
        private const val READINESS_DEBOUNCE_MS = 200L
        private const val READINESS_MAX_RETRIES = 5  // 5×200ms=1s，超过后 onPageFinished 已触发即视为就绪
        private const val DEFAULT_VIEWPORT_WIDTH = 1080
        private const val DEFAULT_VIEWPORT_HEIGHT = 1920
        private const val MAX_PENDING_DOWNLOADS = 8
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var loadStartAt = 0L
    private var readinessRetryCount = 0
    private var readinessRunnable: Runnable? = null
    private var timeoutRunnable: Runnable? = null
    private var activeNavigation: Any? = null
    private var readinessGeneration = 0L
    private val freshness = NavigationFreshness()

    val state = MutableStateFlow<LoadState>(LoadState.Idle)
    val canGoBack = MutableStateFlow(false)

    /**
     * 浏览器操作（click 等）触发的下载回调队列：DownloadListener 收到后入队，
     * file_download 工具不传 URL 时取最新一条执行。上限 8 条，最旧的静默丢弃。
     */
    val pendingDownloads = ArrayDeque<PendingDownload>()

    /** Session 专属 WebView，主线程创建，随 Session 生命周期销毁。 */
    val webView: WebView = createWebView(context.applicationContext)

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(appContext: Context): WebView {
        CookieManager.getInstance().setAcceptCookie(true)
        return WebView(appContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                allowFileAccess = true
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = LoaderClient()
            setDownloadListener(DownloadListener { url, _, contentDisposition, mimeType, contentLength ->
                synchronized(pendingDownloads) {
                    pendingDownloads.addLast(pendingDownloadOf(url, contentDisposition, mimeType, contentLength))
                    while (pendingDownloads.size > MAX_PENDING_DOWNLOADS) pendingDownloads.removeFirst()
                }
            })
            webChromeClient = WebChromeClient()
            // 离屏 Session 也需要稳定 viewport；挂到 UI 后 Compose 会按实际尺寸重新布局。
            measure(
                View.MeasureSpec.makeMeasureSpec(DEFAULT_VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(DEFAULT_VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, DEFAULT_VIEWPORT_WIDTH, DEFAULT_VIEWPORT_HEIGHT)
        }
    }

    private inner class LoaderClient : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? =
            if (adBlocker.shouldBlock(request)) emptyResponse() else null

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            // 拦截非 http(s) 深链（baiduboxapp://、intent:// 等），防止 App 唤起劫持导航
            val scheme = request.url.scheme ?: return false
            return !scheme.equals("http", true) && !scheme.equals("https", true) &&
                !scheme.equals("file", true) && !scheme.equals("about", true) &&
                !scheme.equals("data", true) && !scheme.equals("javascript", true)
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            // Redirects share the existing deadline instead of extending it.
            if (state.value !is LoadState.Loading || timeoutRunnable == null) {
                activeNavigation = Any()
                loadStartAt = SystemClock.elapsedRealtime()
                cancelTimers()
                scheduleTimeout()
            } else {
                cancelReadiness()
            }
            freshness.started(url)
            readinessRetryCount = 0
            state.value = LoadState.Loading(url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            canGoBack.value = view.canGoBack()
            if (state.value is LoadState.Loading && freshness.finished(url, view.url)) {
                scheduleReadinessCheck()
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            val failedUrl = request.url.toString()
            if (request.isForMainFrame && state.value is LoadState.Loading &&
                (freshness.matchesStarted(failedUrl) ||
                    (!freshness.hasStarted() && (state.value as? LoadState.Loading)?.url == failedUrl))
            ) {
                cancelTimers()
                state.value = LoadState.Failed(
                    url = request.url.toString(),
                    message = error.description?.toString() ?: "فشل تحميل الصفحة",
                )
            }
        }
    }

    /**
     * 就绪判定（PLAN.md：readyState=="complete" + 静默期）。
     * 不依赖 onProgressChanged（file:// 等场景 progress 不可靠）；
     * onPageFinished 后轮询 readyState，complete 后静默 800ms → Ready。
     */
    private fun scheduleReadinessCheck() {
        if (state.value !is LoadState.Loading) return
        readinessRunnable?.let { mainHandler.removeCallbacks(it) }
        val generation = ++readinessGeneration
        val documentRevision = freshness.revision
        fun stillCurrent() = generation == readinessGeneration &&
            state.value is LoadState.Loading && freshness.accepts(documentRevision, webView.url)
        readinessRunnable = Runnable {
            readinessRunnable = null
            if (!stillCurrent()) return@Runnable
            webView.evaluateJavascript("document.readyState") callback@{ result ->
                if (!stillCurrent()) return@callback
                if (result == "\"complete\"") {
                    mainHandler.postDelayed(
                        { if (stillCurrent()) markReady() },
                        QUIET_AFTER_COMPLETE_MS,
                    )
                } else {
                    readinessRetryCount++
                    if (readinessRetryCount >= READINESS_MAX_RETRIES) {
                        markReady()
                    } else {
                        mainHandler.postDelayed(
                            { if (stillCurrent()) scheduleReadinessCheck() },
                            READINESS_DEBOUNCE_MS,
                        )
                    }
                }
            }
        }.also { mainHandler.postDelayed(it, READINESS_DEBOUNCE_MS) }
    }

    private fun scheduleTimeout(timeoutMs: Long = NAVIGATION_TIMEOUT_MS) {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        val attempt = activeNavigation
        timeoutRunnable = Runnable {
            if (activeNavigation === attempt) abortNavigation(attempt, "Navigation timed out")
        }.also { mainHandler.postDelayed(it, timeoutMs) }
    }

    private fun abortNavigation(attempt: Any?, message: String) {
        if (activeNavigation !== attempt) return
        val loading = state.value as? LoadState.Loading ?: return
        cancelTimers()
        freshness.reset()
        state.value = LoadState.Failed(loading.url, message)
        webView.stopLoading()
    }

    private fun markReady() {
        cancelTimers()
        val s = state.value
        if (s is LoadState.Loading) {
            state.value = LoadState.Ready(
                url = s.url,
                title = webView.title ?: "",
                elapsedMs = SystemClock.elapsedRealtime() - loadStartAt,
            )
        }
        canGoBack.value = webView.canGoBack()
    }

    private fun cancelReadiness() {
        readinessGeneration++
        readinessRunnable?.let { mainHandler.removeCallbacks(it) }
        readinessRunnable = null
    }

    private fun cancelTimers() {
        cancelReadiness()
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    fun currentUrl(): String = webView.url ?: ""

    /** Never expose the previous DOM while a new main-frame load is pending. */
    internal fun readyDocumentStamp(): DocumentStamp? {
        val ready = state.value as? LoadState.Ready ?: return null
        val url = webView.url ?: return null
        // SPA history changes can update the URL without a main-frame reload.
        // Keep the completed document revision, but include the live URL in the
        // stamp so a route change invalidates snapshots and cached extraction.
        if (!freshness.accepts(freshness.revision, ready.url)) return null
        return DocumentStamp(freshness.revision, url)
    }

    /** 加载 URL（主线程调用；自动补全 https://，放行 file:///about:） */
    fun loadUrl(rawUrl: String) = startNavigation(rawUrl, Any(), NAVIGATION_TIMEOUT_MS)

    private fun startNavigation(rawUrl: String, attempt: Any, timeoutMs: Long) {
        val t = rawUrl.trim()
        val url = when {
            t.startsWith("http", ignoreCase = true) ||
                t.startsWith("file://") ||
                t.startsWith("about:") ||
                t.startsWith("data:") -> t
            else -> "https://$t"
        }
        cancelTimers()
        activeNavigation = attempt
        freshness.reset()
        loadStartAt = SystemClock.elapsedRealtime()
        readinessRetryCount = 0
        state.value = LoadState.Loading(url)
        scheduleTimeout(timeoutMs)
        webView.loadUrl(url)
    }

    /** The same 30s deadline applies to direct navigation, fetch and search. */
    suspend fun navigateAwait(rawUrl: String, timeoutMs: Long = NAVIGATION_TIMEOUT_MS): Pair<Boolean, String> {
        val attempt = Any()
        val terminal = awaitNavigationDeadline(
            timeoutMs = timeoutMs,
            start = {
                withContext(Dispatchers.Main.immediate) {
                    startNavigation(rawUrl, attempt, timeoutMs)
                }
            },
            awaitTerminal = {
                withContext(Dispatchers.Main.immediate) {
                    state.first {
                        check(activeNavigation === attempt) { "Navigation was superseded" }
                        it is LoadState.Ready || it is LoadState.Failed
                    }
                }
            },
            onAborted = {
                // Do not wait on a stalled Android main thread to release the caller.
                // The identity check prevents delayed cleanup from stopping a newer load.
                mainHandler.post { abortNavigation(attempt, "Navigation timed out or cancelled") }
            },
        )
        return when (terminal) {
            is LoadState.Ready -> true to terminal.url
            is LoadState.Failed -> false to terminal.url
            else -> false to rawUrl
        }
    }

    private fun emptyResponse() = WebResourceResponse(
        "text/plain",
        "utf-8",
        ByteArrayInputStream(ByteArray(0)),
    )

    fun goBack() {
        if (!webView.canGoBack()) return
        val history = webView.copyBackForwardList()
        val target = history.getItemAtIndex(history.currentIndex - 1)?.url ?: currentUrl()
        cancelTimers()
        activeNavigation = Any()
        freshness.reset()
        loadStartAt = SystemClock.elapsedRealtime()
        readinessRetryCount = 0
        state.value = LoadState.Loading(target)
        scheduleTimeout()
        webView.goBack()
    }

    fun destroy() {
        cancelTimers()
        webView.stopLoading()
        webView.destroy()
    }
}

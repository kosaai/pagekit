package com.kenjc.pagekit.runtime

import android.content.Context
import com.kenjc.pagekit.api.dto.CompressedPage
import com.kenjc.pagekit.api.dto.FileDownloadResult
import com.kenjc.pagekit.api.dto.FetchRequest
import com.kenjc.pagekit.api.dto.ExpandedSection
import com.kenjc.pagekit.api.dto.FileInfo
import com.kenjc.pagekit.compress.Compressor
import com.kenjc.pagekit.compress.FilePageExpansionCache
import com.kenjc.pagekit.compress.NoopCompressor
import com.kenjc.pagekit.compress.PageExpansionCache
import com.kenjc.pagekit.compress.PageContext
import com.kenjc.pagekit.download.FileDownloader
import com.kenjc.pagekit.net.ProxyConfig
import com.kenjc.pagekit.net.SharedPreferencesProxySettings
import com.kenjc.pagekit.engine.BrowserController
import com.kenjc.pagekit.engine.ContentExtractor
import com.kenjc.pagekit.engine.DocumentStamp
import com.kenjc.pagekit.engine.HtmlToMarkdown
import com.kenjc.pagekit.engine.LoadState
import com.kenjc.pagekit.engine.SearchHit
import com.kenjc.pagekit.engine.SearchResultExtractor
import com.kenjc.pagekit.engine.StructuredAssembler
import com.kenjc.pagekit.engine.WebPageLoader
import com.kenjc.pagekit.engine.adblock.AdBlocker
import com.kenjc.pagekit.engine.adblock.NoopAdBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File

/** History back retains its separate 15-second deadline. */
private const val NAV_BACK_TIMEOUT_MS = 15_000L

/** 一次完整提取的内部结果；UI 与 MCP 复用同一份页面产物。 */
@Serializable
data class RuntimePageResult(
    val page: CompressedPage,
    val markdown: String,
    val byline: String,
    val extractionMode: String,
    val durationMs: Long,
)

/**
 * PageKit 的有状态浏览器运行时边界。
 *
 * 接口不暴露 WebView，便于 PageKitApi 做纯 JVM 契约测试；Android 实现负责所有主线程切换。
 */
interface PageKitRuntime {
    suspend fun fetch(request: FetchRequest): RuntimePageResult
    suspend fun search(url: String, engine: String, limit: Int): List<SearchHit>
    suspend fun extractCurrent(request: FetchRequest): RuntimePageResult
    suspend fun expand(pageId: String?, section: String): ExpandedSection
    suspend fun listInteractiveElements(): List<String>
    suspend fun click(elementId: String): String
    suspend fun type(elementId: String, text: String): String
    suspend fun select(elementId: String, value: String): String
    suspend fun scroll(dx: Int, dy: Int): String
    suspend fun annotate(on: Boolean): String
    suspend fun title(): String
    suspend fun inspect(elementId: String): String
    suspend fun armSubmitHook(): String
    suspend fun currentUrl(): String

    /** 导航到 URL 并等待终态；返回 (是否 Ready, 最终 URL——含重定向)。 */
    suspend fun navigate(url: String): Pair<Boolean, String>

    /** 历史后退一页并等待终态；无历史时返回 (false, 当前 URL)。 */
    suspend fun goBack(): Pair<Boolean, String>

    /** 显式 URL 下载文件（复用 WebView Cookie 与代理配置），落盘后返回元数据。 */
    suspend fun downloadFile(url: String, suggestedFileName: String = ""): FileDownloadResult

    /** 取最近一条浏览器触发的 pending 下载并执行；队列为空返回 null。 */
    suspend fun downloadPendingFile(): FileDownloadResult?

    /** 列举本会话下载目录中的文件。 */
    suspend fun listDownloadedFiles(): List<FileInfo>

    /** 删除本会话下载目录中的指定文件；返回是否删除。 */
    suspend fun deleteDownloadedFile(fileName: String): Boolean
}

/** WebView 驱动的 Android 运行时。 */
class AndroidPageKitRuntime(
    context: Context,
    private val adBlocker: AdBlocker = NoopAdBlocker,
    private val compressor: Compressor = NoopCompressor(),
    private val pageCache: PageExpansionCache = FilePageExpansionCache(context),
    /** 下载目录命名空间（如 p1_<profile>_<session>）；与页面缓存同构隔离。 */
    private val downloadNamespace: String = "default",
) : PageKitRuntime {

    private val appContext = context.applicationContext
    val loader = WebPageLoader(context, adBlocker)
    private val fileDownloader = FileDownloader(appContext)

    /** 本 session 的下载目录（相对 filesDir）；与页面缓存一样按 namespace 隔离。 */
    private val downloadDir: File =
        File(appContext.filesDir, "downloads/$downloadNamespace").apply { mkdirs() }

    private val extractor = ContentExtractor(context)
    private val assembler = StructuredAssembler()
    private val searchResultExtractor = SearchResultExtractor()
    private val controller = BrowserController()

    /** 提取结果 LRU：重复 URL 直接命中，交互操作后整体失效（详见 ExtractionResultCache）。 */
    private val resultCache = ExtractionResultCache()
    private var cachedDocument: DocumentStamp? = null

    private suspend fun readyDocument(): DocumentStamp = withContext(Dispatchers.Main.immediate) {
        checkNotNull(loader.readyDocumentStamp()) { "Page is not ready; wait for navigation before reading the DOM" }
    }

    private suspend fun <T> readCurrentDocument(block: suspend (DocumentStamp) -> T): T {
        val before = readyDocument()
        val result = block(before)
        check(readyDocument() == before) { "Page changed during extraction; take a new snapshot" }
        return result
    }

    override suspend fun fetch(request: FetchRequest): RuntimePageResult {
        val current = withContext(Dispatchers.Main.immediate) { loader.readyDocumentStamp() }
        if (current != null && current == cachedDocument) {
            resultCache.get(request)?.let { return it }
        }
        invalidateResultCache()
        loadAndAwait(request.url)
        val stamp = readyDocument()
        val result = extractCurrent(request)
        check(readyDocument() == stamp) { "Page changed during fetch" }
        resultCache.put(request, result)
        cachedDocument = stamp
        return result
    }

    override suspend fun search(url: String, engine: String, limit: Int): List<SearchHit> {
        invalidateResultCache()
        loadAndAwait(url)
        return readCurrentDocument { searchResultExtractor.extract(loader.webView, engine, limit) }
    }

    override suspend fun extractCurrent(request: FetchRequest): RuntimePageResult =
        readCurrentDocument { stamp -> extractDocument(request, stamp) }

    private suspend fun extractDocument(request: FetchRequest, stamp: DocumentStamp): RuntimePageResult {
        val startedAt = System.currentTimeMillis()
        val pageUrl = stamp.url
        val elementHidingRules = adBlocker.elementHidingRules(pageUrl)
        val extracted = withContext(Dispatchers.Main.immediate) {
            extractor.extract(loader.webView, elementHidingRules)
        }

        // JS 提取失败时（沙盒页面如 raw.githubusercontent.com 的 text/plain 内容，
        // evaluateJavascript 返回 null），用原生 HTTP 请求获取原始内容作为回退。
        if (!extracted.ok) {
            val rawContent = fetchRawContent(pageUrl.ifBlank { request.url })
            if (rawContent != null) {
                val markdown = rawContent
                val title = pageUrl.substringAfterLast('/').ifBlank { pageUrl }
                val cached = withContext(Dispatchers.IO) {
                    pageCache.store(pageUrl.ifBlank { request.url }, title, markdown)
                }
                val page = withContext(Dispatchers.Default) {
                    compressor.compress(
                        request,
                        PageContext(
                            title = title,
                            markdown = markdown,
                            structured = CompressedPage(
                                page_id = cached.pageId,
                                title = title,
                                url = pageUrl.ifBlank { request.url },
                            ),
                            pageId = cached.pageId,
                            sections = cached.sections,
                        ),
                    )
                }
                return RuntimePageResult(
                    page = page,
                    markdown = markdown,
                    byline = "",
                    extractionMode = "raw",
                    durationMs = System.currentTimeMillis() - startedAt,
                )
            }
        }
        check(extracted.ok) { "فشل استخراج المحتوى الرئيسي للصفحة" }

        val markdown = withContext(Dispatchers.Default) {
            HtmlToMarkdown.convert(extracted.contentHtml)
        }
        val structured = assembler.assemble(loader.webView, elementHidingRules)
        val cached = withContext(Dispatchers.IO) {
            pageCache.store(structured.url.ifBlank { request.url }, extracted.title, markdown)
        }
        val page = withContext(Dispatchers.Default) {
            compressor.compress(
                request,
                PageContext(
                    title = extracted.title,
                    markdown = markdown,
                    structured = structured,
                    pageId = cached.pageId,
                    sections = cached.sections,
                ),
            )
        }
        return RuntimePageResult(
            page = page,
            markdown = markdown,
            byline = extracted.byline,
            extractionMode = extracted.mode,
            durationMs = System.currentTimeMillis() - startedAt,
        )
    }

    override suspend fun expand(pageId: String?, section: String): ExpandedSection =
        withContext(Dispatchers.IO) { pageCache.expand(pageId, section) }

    private suspend fun loadAndAwait(url: String) {
        val (ok, finalUrl) = loader.navigateAwait(url)
        if (!ok) {
            val failed = loader.state.value as? LoadState.Failed
            error("${failed?.message ?: "Navigation timed out or failed"}: $finalUrl")
        }
    }

    override suspend fun listInteractiveElements(): List<String> =
        readCurrentDocument { controller.snapshot(loader.webView) }

    private fun invalidateResultCache() {
        cachedDocument = null
        resultCache.invalidateAll()
    }
    override suspend fun click(elementId: String): String {
        invalidateResultCache()
        return controller.click(loader.webView, elementId)
    }
    override suspend fun type(elementId: String, text: String): String {
        invalidateResultCache()
        return controller.type(loader.webView, elementId, text)
    }
    override suspend fun select(elementId: String, value: String): String {
        invalidateResultCache()
        return controller.select(loader.webView, elementId, value)
    }
    override suspend fun scroll(dx: Int, dy: Int): String {
        invalidateResultCache()
        return controller.scroll(loader.webView, dx, dy)
    }
    override suspend fun annotate(on: Boolean): String = controller.annotate(loader.webView, on)
    override suspend fun title(): String =
        readCurrentDocument { controller.title(loader.webView) }
    override suspend fun inspect(elementId: String): String =
        readCurrentDocument { controller.inspect(loader.webView, elementId) }
    override suspend fun armSubmitHook(): String {
        invalidateResultCache()
        return controller.armSubmitHook(loader.webView)
    }
    override suspend fun currentUrl(): String = withContext(Dispatchers.Main.immediate) { loader.currentUrl() }

    override suspend fun navigate(url: String): Pair<Boolean, String> {
        invalidateResultCache()
        return loader.navigateAwait(url)
    }

    override suspend fun goBack(): Pair<Boolean, String> {
        invalidateResultCache()
        val initial = withContext(Dispatchers.Main.immediate) {
            if (!loader.webView.canGoBack()) return@withContext false to loader.currentUrl()
            loader.goBack()
            true to loader.currentUrl()
        }
        if (!initial.first) return initial
        val terminal = withTimeoutOrNull(NAV_BACK_TIMEOUT_MS) {
            loader.state.first { it is LoadState.Ready || it is LoadState.Failed }
        }
        return when (terminal) {
            is LoadState.Ready -> true to terminal.url
            is LoadState.Failed -> false to terminal.url
            else -> false to initial.second
        }
    }

    fun destroy() = loader.destroy()

    override suspend fun downloadFile(url: String, suggestedFileName: String): FileDownloadResult {
        require(url.startsWith("http", ignoreCase = true)) { "only http/https URLs can be downloaded" }
        return fileDownloader.download(url, downloadDir, suggestedFileName)
    }

    override suspend fun downloadPendingFile(): FileDownloadResult? {
        val pending = synchronized(loader.pendingDownloads) { loader.pendingDownloads.pollFirst() }
            ?: return null
        return fileDownloader.download(pending.url, downloadDir, pending.suggestedFileName)
    }

    override suspend fun listDownloadedFiles(): List<FileInfo> = withContext(Dispatchers.IO) {
        downloadDir.listFiles { file -> file.isFile }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .map {
                FileInfo(
                    fileName = it.name,
                    path = it.relativeTo(appContext.filesDir).path,
                    sizeBytes = it.length(),
                    lastModifiedEpochMs = it.lastModified(),
                )
            }
    }

    override suspend fun deleteDownloadedFile(fileName: String): Boolean = withContext(Dispatchers.IO) {
        val safe = FileDownloader.sanitizeFileName(fileName)
        require(safe == fileName) { "invalid file name: $fileName" }
        File(downloadDir, safe).takeIf { it.isFile }?.delete() ?: false
    }

    /**
     * 原生 HTTP 获取原始内容（回退方案）。
     * 用于沙盒页面（如 raw.githubusercontent.com 的 text/plain），WebView 的 evaluateJavascript 无法执行。
     * 使用与 WebView 相同的代理配置。
     */
    private fun fetchRawContent(url: String): String? = try {
        val config = SharedPreferencesProxySettings(appContext).load()
        val urlObj = java.net.URL(url)
        val (host, port) = if (config.enabled) config.host to config.port else null to 0
        val connection = if (config.enabled && host != null) {
            val proxy = java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress(host, port))
            urlObj.openConnection(proxy) as java.net.HttpURLConnection
        } else {
            urlObj.openConnection() as java.net.HttpURLConnection
        }
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PageKit/1.0")
        try {
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        null
    }
}

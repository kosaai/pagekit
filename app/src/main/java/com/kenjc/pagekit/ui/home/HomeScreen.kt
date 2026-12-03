package com.kenjc.pagekit.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kenjc.pagekit.PageKitApp
import com.kenjc.pagekit.compress.PromptBuilder
import com.kenjc.pagekit.engine.LoadState
import com.kenjc.pagekit.ui.arabicErrorMessage
import com.kenjc.pagekit.mcp.McpTokenStore

/** 顶部视图 Tab，顺序与 PLAN.md 一致：网页 / Markdown / JSON / Prompt */
private val VIEW_TABS = listOf("صفحة الويب", "Markdown", "JSON", "Prompt")

/** Preserve the character order and cursor behaviour of technical values in RTL fields. */
@Composable
private fun technicalInputStyle() = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(
    textDirection = TextDirection.Ltr,
    textAlign = TextAlign.Left,
)

/** Isolate displayed technical fragments without altering clipboard or protocol values. */
private fun ltrDisplay(value: String): String = "\u2066$value\u2069"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    initialUrl: String? = null,
    autoExtract: Boolean = false,
    onEnterScreensaver: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 进程级单例 ViewModel：UI / ResultTunnelReceiver 共享同一 WebView 与提取状态
    val vm: HomeViewModel = (LocalContext.current.applicationContext as PageKitApp).homeViewModel

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var fullBrowser by rememberSaveable { mutableStateOf(false) }
    var urlInput by rememberSaveable {
        mutableStateOf(initialUrl.orEmpty())
    }

    val loadState by vm.loadState.collectAsStateWithLifecycle()
    val canGoBack by vm.canGoBack.collectAsStateWithLifecycle()
    val extractState by vm.extractState.collectAsStateWithLifecycle()
    val compressionMode by vm.compressionMode.collectAsStateWithLifecycle()
    val focusIntent by vm.focusIntent.collectAsStateWithLifecycle()
    val proxyConfig by vm.proxyConfig.collectAsStateWithLifecycle()
    val mcpToken by vm.mcpToken.collectAsStateWithLifecycle()
    val screensaverTimeoutMs by vm.screensaverTimeoutMs.collectAsStateWithLifecycle()
    val maxSessions by vm.maxSessions.collectAsStateWithLifecycle()
    val adBlockEnabled by vm.adBlockEnabled.collectAsStateWithLifecycle()
    val adBlockError by vm.adBlockError.collectAsStateWithLifecycle()
    val activeWebView by vm.activeWebView.collectAsStateWithLifecycle()
    val activeSessionId by vm.activeSessionId.collectAsStateWithLifecycle()

    var showProxyDialog by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val currentWebView = activeWebView ?: vm.loader.webView
    val browserState = rememberFullBrowserState(currentWebView, fullBrowser)

    fun openBrowser() {
        focusManager.clearFocus()
        selectedTab = 0
        fullBrowser = true
    }

    fun openDashboard() {
        focusManager.clearFocus()
        currentWebView.url?.takeIf { it.isNotBlank() }?.let { urlInput = it }
        fullBrowser = false
        selectedTab = 0
    }

    fun loadFromDashboard() {
        if (urlInput.isBlank()) return
        vm.loadUrl(urlInput)
        openBrowser()
    }

    // intent 驱动：初始 URL + 就绪后自动提取（adb/MCP 验证入口；提取在 VM 侧自动触发）
    LaunchedEffect(initialUrl, autoExtract) {
        if (!initialUrl.isNullOrBlank()) vm.loadUrl(initialUrl)
        if (autoExtract) vm.armAutoExtract()
    }

    // 网页 Tab 内按返回键优先走 WebView 后退
    BackHandler(enabled = fullBrowser || (selectedTab == 0 && canGoBack)) {
        if (fullBrowser) {
            if (currentWebView.canGoBack()) currentWebView.goBack() else openDashboard()
        } else {
            vm.goBack()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            if (fullBrowser) {
                FullBrowserTopBar(
                    webView = currentWebView,
                    state = browserState,
                    onClose = ::openDashboard,
                    onNavigate = { url ->
                        if (currentWebView === vm.loader.webView) vm.loadUrl(url)
                        else currentWebView.loadUrl(url)
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(activeSessionId?.let { "PageKit · ${ltrDisplay(it)}" } ?: "PageKit") },
                    actions = {
                        IconButton(onClick = onEnterScreensaver) {
                            Icon(Icons.Default.Lock, contentDescription = "تشغيل شاشة التوقف الآن")
                        }
                        IconButton(onClick = { showProxyDialog = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "الإعدادات")
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (fullBrowser) {
                FullBrowserBottomBar(
                    state = browserState,
                    onBack = { if (currentWebView.canGoBack()) currentWebView.goBack() },
                    onForward = { if (currentWebView.canGoForward()) currentWebView.goForward() },
                    onReload = { if (!currentWebView.url.isNullOrBlank()) currentWebView.reload() },
                    onClose = ::openDashboard,
                )
            } else {
                NavigationBar {
                    NavigationBarItem(
                        selected = true,
                        onClick = {},
                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                        label = { Text("التحكم") },
                    )
                    NavigationBarItem(
                        selected = false,
                        onClick = ::openBrowser,
                        icon = { Icon(Icons.Default.Menu, contentDescription = null) },
                        label = { Text("المتصفح") },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            if (!fullBrowser) {
                // URL 输入栏 + 加载 + 提取
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        textStyle = technicalInputStyle(),
                        onValueChange = { urlInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("URL") },
                        placeholder = { Text("https://…") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { loadFromDashboard() }),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = ::loadFromDashboard,
                        enabled = urlInput.isNotBlank(),
                    ) {
                        Text("تحميل")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = vm::extract,
                        enabled = loadState is LoadState.Ready &&
                            !extractState.running &&
                            (compressionMode != "focus" || focusIntent.isNotBlank()),
                    ) {
                        Text("استخراج")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("raw", "compact", "focus").forEach { mode ->
                        OutlinedButton(
                            onClick = { vm.setCompressionMode(mode) },
                            enabled = compressionMode != mode,
                            modifier = Modifier.padding(end = 6.dp),
                        ) { Text(when (mode) { "raw" -> "خام"; "compact" -> "مختصر"; "focus" -> "مركّز"; else -> mode }) }
                    }
                    if (compressionMode == "focus") {
                        OutlinedTextField(
                            value = focusIntent,
                            textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.ContentOrRtl, textAlign = TextAlign.Start),
                            onValueChange = vm::setFocusIntent,
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("هدف الاستخراج") },
                        )
                    }
                }

                // 顶部 Tab：网页 / Markdown / JSON
                TabRow(selectedTabIndex = selectedTab) {
                    VIEW_TABS.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = { Text(title) },
                        )
                    }
                }

                // 状态行
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = when (val s = loadState) {
                            is LoadState.Idle -> "أدخل URL ثم اضغط على تحميل"
                            is LoadState.Loading -> "جارٍ التحميل… ${ltrDisplay(s.url)}"
                            is LoadState.Ready -> "جاهزة · ${ltrDisplay("${s.elapsedMs}ms")} · ${s.title.ifBlank { ltrDisplay(s.url) }}"
                            is LoadState.Failed -> "فشل التحميل: ${arabicErrorMessage(s.message)}"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = ::openBrowser) { Text("عرض كامل") }
                }
            }

            // One WebView host for both layouts. Keep its composition identity when
            // expanding or collapsing the browser; never create a second browser.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (fullBrowser || selectedTab == 0) {
                    if (fullBrowser || activeWebView != null || loadState !is LoadState.Idle) {
                        WebViewTab(webView = currentWebView)
                    } else {
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                "بانتظار المهام…\nستظهر الصفحة هنا عند وصول طلب من Agent",
                                modifier = Modifier.align(Alignment.Center),
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!fullBrowser && loadState is LoadState.Loading) {
                        // 不叠加旋转指示器：Compose 的无限动画会每帧重绘整个窗口（含 WebView），
                        // 在页面长时间停在 Loading 时实测把整机 CPU 打到 170%+（约 1.7 核）。
                        // 加载进度由上方状态栏文本（「加载中… <url>」）承载，静态绘制不产生逐帧重绘。
                        Text(
                            "جارٍ التحميل…",
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp),
                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!fullBrowser) ElementsPanel(vm)
                } else {
                    when (selectedTab) {
                        1 -> MarkdownTab(extractState)
                        2 -> JsonTab(extractState)
                        else -> PromptTab(vm, extractState)
                    }
                }
            }
        }
    }

    if (showProxyDialog) {
        ProxySettingsDialog(
            config = proxyConfig,
            mcpToken = mcpToken,
            screensaverTimeoutMs = screensaverTimeoutMs,
            maxSessions = maxSessions,
            onSaveScreensaverTimeout = { vm.saveScreensaverTimeout(it) },
            onSaveMaxSessions = { vm.saveMaxSessions(it) },
            adBlockEnabled = adBlockEnabled,
            adBlockError = adBlockError,
            onSaveAdBlockEnabled = vm::saveAdBlockEnabled,
            onResetToken = { vm.resetMcpToken() },
            onSetToken = { vm.setMcpToken(it) },
            onDismiss = { showProxyDialog = false },
            onSave = { enabled, host, port, bypass ->
                vm.saveProxyConfig(enabled, host, port, bypass)
                showProxyDialog = false
            },
        )
    }
}

@Composable
private fun MarkdownTab(state: ExtractUiState, modifier: Modifier = Modifier) {
    ResultPane(
        state = state,
        emptyHint = "حمّل الصفحة من تبويب الويب ثم اضغط على استخراج",
        text = { it.markdown },
        modifier = modifier,
    )
}

@Composable
private fun JsonTab(state: ExtractUiState, modifier: Modifier = Modifier) {
    ResultPane(
        state = state,
        emptyHint = "تظهر بيانات JSON بعد الاستخراج؛ يملأ الوضع المختصر والمركّز الحقول الدلالية",
        text = { it.json.ifBlank { "(لم يكتمل إعداد البيانات)" } },
        forceLtr = state.json.isNotBlank(),
        modifier = modifier,
    )
}

/** M6：完整 Prompt（复制贴给任意 LLM 验证输出） */
@Composable
private fun PromptTab(vm: HomeViewModel, state: ExtractUiState, modifier: Modifier = Modifier) {
    val intent by vm.focusIntent.collectAsStateWithLifecycle()
    val mode by vm.compressionMode.collectAsStateWithLifecycle()
    val llmStatus by vm.llmStatus.collectAsStateWithLifecycle()
    val llmConfigMessage by vm.llmConfigMessage.collectAsStateWithLifecycle()
    var endpoint by rememberSaveable { mutableStateOf(llmStatus.endpoint) }
    var model by rememberSaveable { mutableStateOf(llmStatus.model) }
    var apiKey by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
    val prompt = if (state.ok) {
        PromptBuilder.buildFullPrompt(
            url = state.url,
            title = state.title,
            intent = intent,
            markdown = state.markdown,
            mode = mode,
        )
    } else {
        ""
    }

    fun copy() {
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("PageKit Prompt", prompt))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = intent,
                textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.ContentOrRtl, textAlign = TextAlign.Start),
                onValueChange = vm::setFocusIntent,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("هدف المستخدم (اختياري في وضع Focus)") },
            )
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(onClick = ::copy, enabled = state.ok) { Text("نسخ Prompt كامل") }
        }
        Text("ضغط المحتوى المتوافق مع OpenAI", modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(
            value = endpoint,
            textStyle = technicalInputStyle(),
            onValueChange = { endpoint = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("عنوان Endpoint (base URL)") },
        )
        OutlinedTextField(
            value = model,
            textStyle = technicalInputStyle(),
            onValueChange = { model = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("النموذج") },
        )
        OutlinedTextField(
            value = apiKey,
            textStyle = technicalInputStyle(),
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text(if (llmStatus.hasApiKey) "API Key (محفوظ؛ اتركه فارغًا للاحتفاظ به)" else "API Key (اختياري للنموذج المحلي)") },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                vm.saveLlmConfig(endpoint, model, apiKey)
                apiKey = ""
            }) { Text("حفظ إعدادات LLM") }
            Text(
                llmConfigMessage.ifBlank {
                    if (llmStatus.configured) "تم الإعداد" else "غير مُعدّ (الوضع الخام لا يتأثر)"
                },
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(
            prompt.ifBlank { "بعد الاستخراج يمكنك تصدير Prompt الكامل بأقسامه الثلاثة" },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            fontFamily = FontFamily.Monospace,
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                textDirection = TextDirection.ContentOrRtl,
                textAlign = TextAlign.Start,
            ),
        )
    }
}

@Composable
private fun ResultPane(
    state: ExtractUiState,
    emptyHint: String,
    text: (ExtractUiState) -> String,
    modifier: Modifier = Modifier,
    forceLtr: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)

    fun content() = text(state)

    fun copy() {
        clipboard?.setPrimaryClip(
            android.content.ClipData.newPlainText("PageKit", content()),
        )
    }

    fun share() {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, content())
            }.let { android.content.Intent.createChooser(it, "مشاركة") },
        )
    }

    when {
        state.running -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // 同上：静止文本代替无限旋转动画，避免提取期间逐帧重绘整个窗口。
            Text(
                "جارٍ الاستخراج…",
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        !state.ok -> Placeholder(emptyHint)

        else -> Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${state.title} · ${ltrDisplay(state.mode)} · ${ltrDisplay("${state.durationMs}ms")}",
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = ::copy) { Text("نسخ") }
                TextButton(onClick = ::share) { Text("مشاركة") }
            }
            Text(
                content(),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                fontFamily = FontFamily.Monospace,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                    textDirection = if (forceLtr) TextDirection.Ltr else TextDirection.ContentOrRtl,
                    textAlign = if (forceLtr) TextAlign.Left else TextAlign.Start,
                ),
            )
        }
    }
}

@Composable
private fun Placeholder(hint: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(hint, modifier = Modifier.padding(16.dp))
    }
}

/** M5 元素标注面板：右下角可展开，快照列表 + 点击触发 + 标注开关 */
@Composable
private fun BoxScope.ElementsPanel(vm: HomeViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val elements by vm.elements.collectAsStateWithLifecycle()
    val annotateOn by vm.annotateOn.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(12.dp),
        horizontalAlignment = Alignment.End,
    ) {
        if (expanded) {
            androidx.compose.material3.Surface(
                tonalElevation = 3.dp,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .padding(12.dp)
                        .heightIn(max = 260.dp)
                        .widthIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Row {
                        TextButton(onClick = vm::snapshotElements) { Text("لقطة العناصر") }
                        TextButton(onClick = vm::toggleAnnotate) {
                            Text(if (annotateOn) "تمييز العناصر: تشغيل" else "تمييز العناصر: إيقاف")
                        }
                    }
                    elements.forEach { line ->
                        val eid = line.substringAfter('[').substringBefore(']').ifBlank { null }
                        TextButton(
                            onClick = { eid?.let(vm::clickElement) },
                            enabled = eid != null,
                        ) {
                            Text(
                                line,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                                    textDirection = TextDirection.Ltr,
                                    textAlign = TextAlign.Left,
                                ),
                            )
                        }
                    }
                    if (elements.isEmpty()) {
                        Text("اضغط على لقطة العناصر لعرض عناصر الصفحة", style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        androidx.compose.material3.FloatingActionButton(
            onClick = { expanded = !expanded },
        ) { Text(if (expanded) "×" else "[e]") }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ProxySettingsDialog(
    config: com.kenjc.pagekit.net.ProxyConfig,
    mcpToken: String,
    screensaverTimeoutMs: Long,
    maxSessions: Int,
    onSaveScreensaverTimeout: (Long) -> Unit,
    onSaveMaxSessions: (Int) -> Unit,
    adBlockEnabled: Boolean,
    adBlockError: Boolean,
    onSaveAdBlockEnabled: (Boolean) -> Unit,
    onResetToken: () -> Unit,
    onSetToken: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (enabled: Boolean, host: String, port: Int, bypass: String) -> Unit,
) {
    var enabled by rememberSaveable { mutableStateOf(config.enabled) }
    var host by rememberSaveable { mutableStateOf(config.host) }
    var port by rememberSaveable { mutableStateOf(if (config.port > 0) config.port.toString() else "") }
    var bypass by rememberSaveable { mutableStateOf(config.bypass) }
    var portError by remember { mutableStateOf(false) }
    var tokenCopied by remember { mutableStateOf(false) }
    var confirmResetToken by remember { mutableStateOf(false) }
    var settingsTab by rememberSaveable { mutableIntStateOf(0) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = {
                    val portNum = port.toIntOrNull() ?: 0
                    onSave(enabled, host.trim(), portNum, bypass.trim())
                },
                enabled = !enabled || (host.isNotBlank() && portNumValid(port, portError)),
            ) { Text("حفظ") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
        title = { Text("الإعدادات") },
        text = {
            // 分页 + 可滚动：小屏（内容高度受限）也不会把操作按钮挤出可视区
            Column {
                androidx.compose.material3.ScrollableTabRow(
                    selectedTabIndex = settingsTab,
                    edgePadding = 0.dp,
                ) {
                    listOf("الوكيل", "شاشة التوقف", "التزامن", "Token", "حجب الإعلانات").forEachIndexed { index, label ->
                        Tab(
                            selected = settingsTab == index,
                            onClick = { settingsTab = index },
                            text = { Text(label, maxLines = 1) },
                        )
                    }
                }
                androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(androidx.compose.foundation.rememberScrollState())
                        .padding(top = 12.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    when (settingsTab) {
                        0 -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = enabled, onCheckedChange = { enabled = it })
                                Text("تفعيل الوكيل (WebView فقط)")
                            }
                            OutlinedTextField(
                                value = host,
                                textStyle = technicalInputStyle(),
                                onValueChange = { host = it },
                                label = { Text("عنوان الوكيل") },
                                placeholder = { Text("مثل 127.0.0.1") },
                                singleLine = true,
                                enabled = enabled,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = port,
                                textStyle = technicalInputStyle(),
                                onValueChange = {
                                    port = it.filter { c -> c.isDigit() }
                                    portError = port.isNotBlank() && (port.toIntOrNull()?.let { p -> p !in 1..65535 } ?: true)
                                },
                                label = { Text("المنفذ") },
                                placeholder = { Text("مثل 7890") },
                                singleLine = true,
                                isError = portError,
                                supportingText = if (portError) ({ Text("نطاق المنفذ: 1–65535") }) else null,
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                                enabled = enabled,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = bypass,
                                textStyle = technicalInputStyle(),
                                onValueChange = { bypass = it },
                                label = { Text("العناوين المستثناة من الوكيل") },
                                placeholder = { Text("مثل localhost;10.0.0.0/8;*.local") },
                                supportingText = { Text("افصل بفاصلة منقوطة؛ اتركه فارغًا لتمرير الكل عبر الوكيل") },
                                singleLine = true,
                                enabled = enabled,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        1 -> {
                            Text(
                                "مدة الخمول قبل تشغيل شاشة التوقف",
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                            )
                            // FlowRow：窄屏自动换行，不会溢出
                            androidx.compose.foundation.layout.FlowRow(
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(30_000L to "30 ثانية", 60_000L to "دقيقة", 120_000L to "دقيقتان", 300_000L to "5 دقائق", 0L to "إيقاف")
                                    .forEach { (value, label) ->
                                        androidx.compose.material3.FilterChip(
                                            selected = screensaverTimeoutMs == value,
                                            onClick = { onSaveScreensaverTimeout(value) },
                                            label = { Text(label) },
                                        )
                                    }
                            }
                            Text(
                                "يمكن تشغيل شاشة التوقف فورًا من رمز القفل بالأعلى، وتعمل أيضًا عند بدء التطبيق.",
                                fontSize = 12.sp,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        2 -> {
                            Text(
                                "الحد الأقصى للجلسات المتزامنة لكل ملف تعريف",
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                            )
                            var concurrencyExpanded by remember { mutableStateOf(false) }
                            androidx.compose.material3.ExposedDropdownMenuBox(
                                expanded = concurrencyExpanded,
                                onExpandedChange = { concurrencyExpanded = it },
                            ) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = "$maxSessions",
                                    textStyle = technicalInputStyle(),
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("عدد الجلسات المتزامنة") },
                                    trailingIcon = {
                                        androidx.compose.material3.ExposedDropdownMenuDefaults.TrailingIcon(expanded = concurrencyExpanded)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(androidx.compose.material3.MenuAnchorType.PrimaryNotEditable),
                                )
                                androidx.compose.material3.DropdownMenu(
                                    expanded = concurrencyExpanded,
                                    onDismissRequest = { concurrencyExpanded = false },
                                ) {
                                    (1..8).forEach { value ->
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("عدد الجلسات: $value" + if (value == 4) " (افتراضي)" else "") },
                                            onClick = {
                                                onSaveMaxSessions(value)
                                                concurrencyExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                            Text(
                                "الحد الأقصى للجلسات التلقائية عند عدم تحديد session_id؛ يُطبّق التخفيض فورًا، وعلى العمليات الفرعية عند إعادة إنشائها.",
                                fontSize = 12.sp,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        4 -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("حجب الإعلانات", modifier = Modifier.weight(1f))
                                androidx.compose.material3.Switch(
                                    checked = adBlockEnabled,
                                    onCheckedChange = onSaveAdBlockEnabled,
                                )
                            }
                            Text(
                                if (adBlockEnabled) "الحجب مفعّل" else "الحجب متوقف",
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                "يسري الخيار على جميع الجلسات ويُحفظ تلقائيًا. بعد تغييره، حدّث الموقع لتحميل موارده من جديد. لا يتم حذف Cookie أو بيانات تسجيل الدخول.",
                                fontSize = 12.sp,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (adBlockError) {
                                Text("تعذّر حفظ الإعداد. حاول مجددًا.", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                            }
                        }
                        else -> {
                            Text(
                                "Token الوصول إلى MCP",
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                            )
                            // 单行等宽截断：任何屏宽都不撑破布局
                            Text(
                                mcpToken,
                                style = technicalInputStyle(),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row {
                                TextButton(
                                    onClick = {
                                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(mcpToken))
                                        tokenCopied = true
                                    },
                                ) { Text(if (tokenCopied) "تم النسخ" else "نسخ") }
                                TextButton(onClick = { confirmResetToken = true }) { Text("إعادة تعيين") }
                            }
                            androidx.compose.material3.HorizontalDivider()
                            Text(
                                "تعيين Token محدد لاستعادة القيمة السابقة بعد تغيير الجهاز أو إعادة التثبيت، دون تعديل إعدادات العميل.",
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                            )
                            var customToken by rememberSaveable { mutableStateOf("") }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = customToken,
                                    textStyle = technicalInputStyle(),
                                    onValueChange = { customToken = it },
                                    label = { Text("Token مخصص") },
                                    placeholder = { Text("الصق Token السابق") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = {
                                        if (McpTokenStore.TOKEN_PATTERN.matches(customToken.trim())) {
                                            onSetToken(customToken.trim())
                                            customToken = ""
                                        }
                                    },
                                    enabled = McpTokenStore.TOKEN_PATTERN.matches(customToken.trim()),
                                ) { Text("حفظ") }
                            }
                            Text(
                                "يبقى Token ثابتًا بعد إعادة التشغيل والتحديث. يسري الجديد فورًا عند إعادة التعيين، ويُلغى القديم.",
                                fontSize = 12.sp,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    )

    if (confirmResetToken) {
        AlertDialog(
            onDismissRequest = { confirmResetToken = false },
            title = { Text("إعادة تعيين MCP Token؟") },
            text = { Text("سيُنشأ Token جديد يسري فورًا. ستفقد جميع العملاء الذين يستخدمون Token القديم إمكانية الاتصال، ويجب إعادة إعدادهم.") },
            confirmButton = {
                TextButton(onClick = {
                    onResetToken()
                    confirmResetToken = false
                }) { Text("إعادة تعيين") }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetToken = false }) { Text("إلغاء") }
            },
        )
    }
}

private fun portNumValid(port: String, hasError: Boolean): Boolean =
    !hasError && port.toIntOrNull()?.let { it in 1..65535 } ?: false

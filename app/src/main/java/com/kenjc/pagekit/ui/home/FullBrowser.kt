package com.kenjc.pagekit.ui.home

import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

internal data class FullBrowserState(
    val url: String = "",
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
)

private fun WebView.browserState() = FullBrowserState(
    url = url.orEmpty(),
    canGoBack = canGoBack(),
    canGoForward = canGoForward(),
)

/** Read native history/URL only while the full browser is visible and started.
 * This also handles redirects and single-page routes without injecting scripts.
 */
@Composable
internal fun rememberFullBrowserState(webView: WebView, visible: Boolean): FullBrowserState {
    var state by remember(webView, visible) {
        mutableStateOf(if (visible) webView.browserState() else FullBrowserState())
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(webView, visible, lifecycle) {
        if (visible) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                state = webView.browserState()
                delay(500)
            }
        }
    }
    return state
}

@Composable
internal fun FullBrowserTopBar(
    webView: WebView,
    state: FullBrowserState,
    onClose: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    var address by remember(webView) { mutableStateOf(webView.url.orEmpty()) }
    var editing by remember(webView) { mutableStateOf(false) }
    var dirty by remember(webView) { mutableStateOf(false) }
    var invalid by remember(webView) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(webView, state.url, editing, dirty) {
        if (!editing && !dirty) address = state.url
    }

    fun navigate() {
        val raw = address.trim()
        val normalized = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            raw
        } else {
            "https://$raw"
        }
        val uri = Uri.parse(normalized)
        if (raw.isBlank() || raw.any { it.isWhitespace() || Character.getType(it) == Character.FORMAT.toInt() } ||
            (raw.contains("://") && !raw.startsWith("http://", true) && !raw.startsWith("https://", true)) ||
            uri.host.isNullOrBlank()
        ) {
            invalid = true
            return
        }
        invalid = false
        dirty = false
        focusManager.clearFocus()
        onNavigate(normalized)
    }

    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "العودة إلى التحكم")
            }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it; dirty = true; invalid = false },
                modifier = Modifier.weight(1f).onFocusChanged { editing = it.isFocused },
                singleLine = true,
                label = { androidx.compose.material3.Text("URL") },
                placeholder = { androidx.compose.material3.Text("https://…") },
                isError = invalid,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    textDirection = TextDirection.Ltr,
                    textAlign = TextAlign.Left,
                ),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate() }),
            )
            IconButton(onClick = { navigate() }, enabled = address.isNotBlank()) {
                Icon(Icons.Default.ArrowBack, contentDescription = "فتح الرابط")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullBrowserBottomBar(
    state: FullBrowserState,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onClose: () -> Unit,
) {
    BottomAppBar {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, enabled = state.canGoBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "رجوع")
                }
                IconButton(onClick = onForward, enabled = state.canGoForward) {
                    Icon(Icons.Default.ArrowForward, contentDescription = "تقدم")
                }
                IconButton(onClick = onReload, enabled = state.url.isNotBlank()) {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Home, contentDescription = "التحكم")
                }
            }
        }
    }
}

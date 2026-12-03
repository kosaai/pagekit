package com.kenjc.pagekit.ui.home

import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 「网页」Tab：承载 default Session 的 WebView 实例。
 * 实例生命周期由 HomeViewModel/WebPageLoader 管理，切 Tab 仅做 attach/detach。
 */
@Composable
fun WebViewTab(webView: WebView, modifier: Modifier = Modifier) {
    // Do not mirror website rendering or browser coordinates with the app chrome.
    // The page itself keeps its own HTML/CSS text direction.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        // AndroidView's factory runs once per composition identity, not on updates.
        // Reattach the correct instance when the active browser session changes.
        key(webView) {
            AndroidView(
                modifier = modifier.fillMaxSize(),
                factory = { webView },
            )
        }
    }
}

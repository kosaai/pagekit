package com.kenjc.pagekit.engine.adblock

import android.webkit.WebResourceRequest
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SwitchableAdBlockerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun defaultsToEnabledAndPersistsAcrossInstances() {
        val root = folder.newFolder()
        val first = AdBlockSettings(root)
        val second = AdBlockSettings(root)
        assertTrue(first.isEnabled())
        first.setEnabled(false)
        assertFalse(second.isEnabled())
        assertFalse(AdBlockSettings(root).isEnabled())
        second.setEnabled(true)
        assertTrue(first.isEnabled())
        assertTrue(AdBlockSettings(root).isEnabled())
    }

    @Test fun switchDisablesBothPathsForExistingBlocker() {
        val root = folder.newFolder()
        val settings = AdBlockSettings(root)
        val request = Proxy.newProxyInstance(
            WebResourceRequest::class.java.classLoader,
            arrayOf(WebResourceRequest::class.java),
        ) { _, _, _ -> error("Request must not be inspected") } as WebResourceRequest
        var requestCalls = 0
        var ruleCalls = 0
        val delegate = object : AdBlocker {
            override fun shouldBlock(request: WebResourceRequest): Boolean {
                requestCalls++
                return true
            }
            override fun elementHidingRules(pageUrl: String): List<String> {
                ruleCalls++
                return listOf(".ad")
            }
        }
        val blocker = SwitchableAdBlocker(settings, delegate)
        assertTrue(blocker.shouldBlock(request))
        assertEquals(listOf(".ad"), blocker.elementHidingRules("https://example.com"))
        AdBlockSettings(root).setEnabled(false)
        assertFalse(blocker.shouldBlock(request))
        assertTrue(blocker.elementHidingRules("https://example.com").isEmpty())
        assertEquals(1, requestCalls)
        assertEquals(1, ruleCalls)
        settings.setEnabled(true)
        assertTrue(blocker.shouldBlock(request))
        assertEquals(listOf(".ad"), blocker.elementHidingRules("https://example.com"))
    }
}

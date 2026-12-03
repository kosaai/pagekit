package com.kenjc.pagekit.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationFreshnessTest {
    @Test
    fun oldPageFinishBeforeNewStartIsRejected() {
        val freshness = NavigationFreshness()
        freshness.started("https://old.example/")
        assertTrue(freshness.finished("https://old.example/", "https://old.example/"))
        val old = freshness.revision
        freshness.reset()
        assertFalse(freshness.accepts(old, "https://old.example/"))
        assertFalse(freshness.finished("https://old.example/", "https://old.example/"))
        freshness.started("https://new.example/")
        assertFalse(freshness.finished("https://old.example/", "https://old.example/"))
        assertFalse(freshness.accepts(freshness.revision, "https://old.example/"))
        assertTrue(freshness.finished("https://new.example/", "https://new.example/"))
        assertTrue(freshness.accepts(freshness.revision, "https://new.example/"))
    }

    @Test
    fun redirectInvalidatesEarlierReadinessCallback() {
        val freshness = NavigationFreshness()
        freshness.started("https://initial.example/")
        assertTrue(freshness.finished("https://initial.example/", "https://initial.example/"))
        val earlier = freshness.revision
        freshness.started("https://final.example/")
        assertFalse(freshness.accepts(earlier, "https://initial.example/"))
        assertFalse(freshness.finished("https://final.example/", "https://initial.example/"))
        assertTrue(freshness.finished("https://final.example/", "https://final.example/"))
        assertTrue(freshness.accepts(freshness.revision, "https://final.example/"))
    }

    @Test
    fun reloadOfSameUrlInvalidatesOldDocumentStamp() {
        val freshness = NavigationFreshness()
        val url = "https://example.com/"
        freshness.started(url)
        assertTrue(freshness.finished(url, url))
        val earlier = freshness.revision
        freshness.reset()
        freshness.started(url)
        assertFalse(freshness.accepts(earlier, url))
        assertFalse(freshness.accepts(freshness.revision, url))
        assertTrue(freshness.finished(url, url))
        assertFalse(freshness.accepts(earlier, url))
        assertTrue(freshness.accepts(freshness.revision, url))
    }
}

package com.kenjc.pagekit.engine

/** Main-thread document identity; each explicit load and main-frame start invalidates old observations. */
internal class NavigationFreshness {
    var revision: Long = 0
        private set
    private var startedUrl: String? = null
    private var finishedUrl: String? = null

    fun reset() {
        revision++
        startedUrl = null
        finishedUrl = null
    }

    fun started(url: String) {
        revision++
        startedUrl = url
        finishedUrl = null
    }

    fun finished(url: String, currentUrl: String?): Boolean {
        if (url != startedUrl || url != currentUrl) return false
        finishedUrl = url
        return true
    }

    fun accepts(revision: Long, currentUrl: String?): Boolean =
        this.revision == revision && finishedUrl != null && finishedUrl == currentUrl

    fun matchesStarted(url: String): Boolean = startedUrl == url

    fun hasStarted(): Boolean = startedUrl != null
}

internal data class DocumentStamp(val revision: Long, val url: String)

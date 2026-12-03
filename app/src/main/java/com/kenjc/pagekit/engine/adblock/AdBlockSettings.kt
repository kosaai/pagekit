package com.kenjc.pagekit.engine.adblock

import android.webkit.WebResourceRequest
import java.io.File

/**
 * A private marker file is shared by the main process and all profile workers.
 * Unlike a process-cached SharedPreferences value, its presence reflects the
 * current setting on each request. Absence preserves the existing enabled default.
 */
class AdBlockSettings(filesDir: File) {
    private val disabledMarker = filesDir.resolve("adblock-disabled")

    fun isEnabled(): Boolean = !disabledMarker.exists()

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        if (enabled) {
            check(!disabledMarker.exists() || disabledMarker.delete() || !disabledMarker.exists()) {
                "Unable to enable ad blocking"
            }
        } else {
            check(disabledMarker.createNewFile() || disabledMarker.isFile) {
                "Unable to disable ad blocking"
            }
        }
        check(isEnabled() == enabled) { "Unable to persist ad blocking setting" }
    }
}

/** Disable both the request filter and the external extraction hiding rules. */
class SwitchableAdBlocker(
    private val settings: AdBlockSettings,
    private val delegate: AdBlocker,
) : AdBlocker {
    override fun shouldBlock(request: WebResourceRequest): Boolean =
        settings.isEnabled() && delegate.shouldBlock(request)

    override fun elementHidingRules(pageUrl: String): List<String> =
        if (settings.isEnabled()) delegate.elementHidingRules(pageUrl) else emptyList()
}

package com.visionforgex.ads.internal

import android.webkit.JavascriptInterface

/**
 * Shared pacing between the app's full-screen ads and those of the web pages it shows (PROTOCOL.md, "web"; SDK 1.4.0).
 * Off unless the platform's settings carry `"web": {"pace": true}`. A page running the VisionForgeX tag with In-app
 * shared pacing on asks `window.VisionForgeXApp.mayShowFullScreen(kind)` before its interstitial and calls
 * `didShowFullScreen(kind)` once it was seen; the SDK answers from the same gap, the same "never two full-screen ads at
 * once" and the same ad-free pass as the app's own ads, and the page's ad counts as the app's last full-screen ad.
 */
internal object WebPaceRules {
    private val KIND = Regex("^[a-z_]{1,20}$")
    fun kind(k: String?): String = k?.takeIf { KIND.matches(it) } ?: "interstitial"

    /** Null when the page may show its full-screen ad now; otherwise why not ("showing", "pass", "gap"). */
    fun why(on: Boolean, showing: Boolean, passBlocks: Boolean, pacer: Pacer, fullGapSec: Int): String? = when {
        !on -> null
        showing -> "showing"
        passBlocks -> "pass"
        !pacer.webMay(fullGapSec) -> "gap"
        else -> null
    }
}

/** What the page sees as window.VisionForgeXApp. Called on the WebView's own thread; the SDK's work is posted to the main one. */
internal class WebBridge(private val sdk: Sdk) {
    @JavascriptInterface fun mayShowFullScreen(kind: String?): Boolean = sdk.webMay(WebPaceRules.kind(kind))
    @JavascriptInterface fun didShowFullScreen(kind: String?) { sdk.webDid(WebPaceRules.kind(kind)) }
    @JavascriptInterface fun store(): String = sdk.app.packageName
    @JavascriptInterface fun version(): String = com.visionforgex.ads.BuildConfig.VFX_VERSION

    companion object { const val NAME = "VisionForgeXApp" }
}

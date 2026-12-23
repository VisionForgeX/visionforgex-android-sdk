package com.visionforgex.ads.internal

import android.app.Activity
import android.app.AlertDialog

/**
 * The offer, as a plain system dialog in the app's own theme: the platform's title and words, "watch" (when a video is
 * ready), "buy" (when the platform offers it) and "later". Nothing here decides anything: the settings say what it says.
 */
internal object PassDialog {
    fun show(act: Activity, s: PassSettings, canWatch: Boolean, videosLeft: Int, onWatch: () -> Unit, onBuy: () -> Unit, onLater: () -> Unit) {
        var chosen = false
        val body = if (canWatch && s.watch != null && videosLeft > 1) s.prompt.body + "\n\n" + videosLeft + " videos to go." else s.prompt.body
        val b = AlertDialog.Builder(act).setTitle(s.prompt.title).setMessage(body)
        if (canWatch && s.watch != null) b.setPositiveButton(s.prompt.watchLabel) { _, _ -> chosen = true; onWatch() }
        if (s.buy != null) b.setNeutralButton(s.prompt.buyLabel) { _, _ -> chosen = true; onBuy() }
        b.setNegativeButton(s.prompt.laterLabel) { _, _ -> chosen = true; onLater() }
        b.setOnDismissListener { if (!chosen) { chosen = true; onLater() } }   // back button or a tap outside: later
        try { b.show() } catch (t: Throwable) { VLog.w("Pass: the offer could not be shown (${t.message})") }
    }
}

package com.visionforgex.ads.tv

import android.net.Uri
import android.util.Base64
import com.google.ads.interactivemedia.v3.api.AdErrorEvent
import com.google.ads.interactivemedia.v3.api.AdEvent
import com.google.ads.interactivemedia.v3.api.ImaSdkFactory
import com.google.ads.interactivemedia.v3.api.ImaSdkSettings
import com.visionforgex.ads.VisionForgeX
import com.visionforgex.ads.engine.TvAccess
import com.visionforgex.ads.engine.TvHost
import java.util.Locale

/** Google's IMA SDK as both TV views use it. */
internal object Ima {
    /** The player name and version Google sees with every request. */
    fun settings(): ImaSdkSettings = ImaSdkFactory.getInstance().createImaSdkSettings().apply {
        setPlayerType("visionforgex-tv")
        setPlayerVersion(VisionForgeX.VERSION)
        setLanguage(Locale.getDefault().language)
    }

    /** A VMAP we wrote, as an address Media3 gives Google's SDK as the ads response itself (no request for it). */
    fun dataUri(vmap: String): Uri = Uri.parse("data:text/xml;charset=utf-8;base64," + Base64.encodeToString(vmap.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))

    /** The video's position of a break, from Google's pod info: `pre`, `mid` or `post`. */
    fun position(timeOffset: Double?): String = when {
        timeOffset == null -> ""
        timeOffset < 0 -> "post"
        timeOffset == 0.0 -> "pre"
        else -> "mid"
    }
}

/**
 * Google's ad events turned into the platform's (PROTOCOL.md section 2) and the app's listener. One per player.
 * `req` goes with each answer (`fill` or `nofill`): Google's SDK does not say when each request leaves.
 */
internal class TvAdEvents(
    private val placement: () -> String,
    private val listener: () -> VfxTvListener?,
    private val onStarted: () -> Unit = {},
    private val host: () -> TvHost? = { TvAccess.host() },
    /** The ad became skippable: the player gives IMA's skip button the remote's focus. */
    private val onSkippable: () -> Unit = {},
) {
    var played: Int = 0; private set
    var started: Boolean = false; private set
    /** A break is on: IMA also says "resume" at the start of a video with no pre-roll, which is no break's end. */
    private var inBreak = false

    private fun send(type: String, fields: Map<String, Any?> = emptyMap()) { host()?.event(placement(), type, fields) }

    fun reset() { played = 0; started = false; inBreak = false }

    fun onAdEvent(e: AdEvent) {
        val ad = e.ad
        val pos = Ima.position(ad?.adPodInfo?.timeOffset)
        when (e.type) {
            AdEvent.AdEventType.CONTENT_PAUSE_REQUESTED -> {
                played = 0; inBreak = true
                send("brk", mapOf("r" to "start", "pos" to pos)); listener()?.onBreakStarted(pos)
            }
            AdEvent.AdEventType.CONTENT_RESUME_REQUESTED -> {
                if (!inBreak) return
                inBreak = false
                send("brk", mapOf("r" to "end", "n" to played)); listener()?.onBreakEnded(played)
            }
            AdEvent.AdEventType.LOADED -> { send("req"); send("fill", mapOf("src" to (ad?.adSystem ?: "").take(60), "dur" to ((ad?.duration ?: 0.0) * 1000).toLong())) }
            AdEvent.AdEventType.STARTED -> {
                played++
                if (!started) { started = true; onStarted() }
                send("show", mapOf("pos" to pos, "ppos" to (ad?.adPodInfo?.adPosition ?: 0)))
                listener()?.onAdStarted()
            }
            AdEvent.AdEventType.COMPLETED -> { send("close", mapOf("done" to 1)); listener()?.onAdCompleted() }
            AdEvent.AdEventType.SKIPPED -> { send("close", mapOf("done" to 0)); listener()?.onAdSkipped() }
            AdEvent.AdEventType.SKIPPABLE_STATE_CHANGED -> onSkippable()
            AdEvent.AdEventType.CLICKED -> send("click")
            AdEvent.AdEventType.AD_BREAK_FETCH_ERROR -> { send("req"); send("nofill", mapOf("err" to "fetch")) }
            AdEvent.AdEventType.LOG -> {
                // a non-fatal error: one ad of a break did not load or play (the break goes on)
                val data = e.adData ?: return
                val code = data["errorCode"] ?: return
                send("req"); send("nofill", mapOf("err" to code.take(10), "msg" to (data["errorMessage"] ?: "").take(100)))
                listener()?.onAdError(code.toIntOrNull() ?: 0, data["errorMessage"] ?: "")
            }
            else -> {}
        }
    }

    fun onAdError(e: AdErrorEvent) {
        val err = e.error
        send("req"); send("nofill", mapOf("err" to err.errorCodeNumber.toString(), "msg" to (err.message ?: "").take(100)))
        listener()?.onAdError(err.errorCodeNumber, err.message ?: "")
    }
}

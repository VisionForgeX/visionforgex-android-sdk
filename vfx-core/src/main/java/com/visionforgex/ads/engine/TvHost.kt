package com.visionforgex.ads.engine

import android.os.Handler
import android.os.Looper
import com.visionforgex.ads.VisionForgeX

/**
 * What VisionForgeX's TV module (vfx-tv) asks the SDK for (SDK 1.9.0). Not for apps: apps use `VfxTvPlayerView` and
 * `VfxAdBreak` from vfx-tv. Its shape may change in any version, together with vfx-tv.
 */
public interface TvHost {
    /**
     * The ads for one play of a video in [placement]: a VMAP of the breaks the platform planned, or the address of Ad
     * Manager's ad rules, or neither (no ads now: [TvAnswer.reason] says why). [contentMs] 0 when the length is unknown;
     * [cuePointsMs] the app's own places for mid-rolls (empty: the platform's spacing); [videoId] the app's ID of the video.
     */
    public fun instream(placement: String, contentMs: Long, cuePointsMs: LongArray, videoId: String, live: Boolean): TvAnswer

    /** The ads of a break on its own in [placement], or none with the reason (off, capped, not now). */
    public fun standalone(placement: String): TvAnswer

    /** A break on its own was shown: it counts for its pacing and the app's gap between full-screen ads. */
    public fun breakShown(placement: String)

    /** An ad event for the platform (PROTOCOL.md section 2), in [placement]. */
    public fun event(placement: String, type: String, fields: Map<String, Any?>)

    /** The most a VAST answer may take, in milliseconds. */
    public val vastTimeoutMs: Int

    /** True while the app muted the SDK's ads (`VisionForgeX.setMuted`). */
    public val muted: Boolean
}

/** One answer of [TvHost]. */
public class TvAnswer(
    /** The VMAP we wrote (breaks we plan), or null. */
    public val vmap: String?,
    /** Ad Manager's ad rules address (breaks Ad Manager plans), or null. */
    public val url: String?,
    /** Why there are no ads now, or "". */
    public val reason: String,
    /** `tv_instream` or `tv_break`. */
    public val format: String,
    /** Ads asked for per break we plan (0 under Ad Manager's ad rules). */
    public val ads: Int,
) {
    public val hasAds: Boolean get() = vmap != null || url != null
}

/** Where vfx-tv finds the SDK. Not for apps. */
public object TvAccess {
    private val main = Handler(Looper.getMainLooper())

    /** The SDK's TV side, once [VisionForgeX.initialize] ran; null before. */
    @JvmStatic public fun host(): TvHost? = VisionForgeX.sdk?.tv

    /** [done] on the main thread, once: true when the SDK is ready, false after [timeoutMs] without it. */
    @JvmStatic public fun whenReady(timeoutMs: Long, done: (Boolean) -> Unit) {
        var answered = false
        val timeout = Runnable { if (!answered) { answered = true; done(false) } }
        main.postDelayed(timeout, timeoutMs)
        VisionForgeX.whenReady { if (!answered) { answered = true; main.removeCallbacks(timeout); done(true) } }
    }
}

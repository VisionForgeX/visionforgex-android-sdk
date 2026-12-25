package com.visionforgex.ads.tv

import androidx.media3.common.MediaItem

/**
 * One video to play in a [VfxTvPlayerView]. Only [mediaItem] is needed; the rest makes the breaks better.
 *
 * @param cuePointsMs where mid-rolls may go (scene changes, chapter ends), in milliseconds; empty: the platform's spacing
 *   decides. The platform's spacing is kept either way: a break goes at the first cue point after each spacing.
 * @param videoId the app's own ID of the video (letters, digits, `_ . : -`), for video targeting in Ad Manager.
 * @param durationMs the video's length when the app knows it (no mid-roll in its last 30 seconds); 0: unknown.
 * @param live a live stream: a pre-roll only.
 */
public class VfxTvContent @JvmOverloads constructor(
    public val mediaItem: MediaItem,
    public val cuePointsMs: LongArray = LongArray(0),
    public val videoId: String = "",
    public val durationMs: Long = 0,
    public val live: Boolean = false,
)

/** What a [VfxTvPlayerView] tells the app (every method is optional). Called on the main thread. */
public interface VfxTvListener {
    /** This video plays without ads: why (off, not ready, consent, background…). */
    public fun onNoAds(reason: String) {}
    /** A break starts: the video is paused. [position] is `pre`, `mid` or `post`. */
    public fun onBreakStarted(position: String) {}
    /** The break ended after [adsPlayed] ads: the video plays on. */
    public fun onBreakEnded(adsPlayed: Int) {}
    public fun onAdStarted() {}
    /** The ad played to its end. */
    public fun onAdCompleted() {}
    /** The viewer skipped the ad (a skippable ad: IMA's skip button has the remote's focus). */
    public fun onAdSkipped() {}
    /** An ad could not load or play (Google's IMA error code); the break or the video goes on. */
    public fun onAdError(code: Int, message: String) {}
}

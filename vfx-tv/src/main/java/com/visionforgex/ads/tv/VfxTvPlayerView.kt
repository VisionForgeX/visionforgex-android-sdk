package com.visionforgex.ads.tv

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.SystemClock
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ima.ImaAdsLoader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ads.AdsLoader
import androidx.media3.ui.PlayerView
import com.visionforgex.ads.VisionForgeX
import com.visionforgex.ads.engine.TvAccess

/**
 * The VisionForgeX TV player: the app plays its videos in it, and the ad breaks the platform planned play inside them
 * (pre-roll, mid-rolls, post-roll) through Google's IMA SDK. Being the player is what lets VisionForgeX sell the video's
 * ads, so the app plays its video here rather than in a player of its own.
 *
 * ```
 * playerView.play("movies", VfxTvContent(MediaItem.fromUri(url), videoId = "ep-104", durationMs = 2_640_000))
 * ```
 *
 * The placement (`"movies"`) is set on apps.visionforgex.com, with its breaks. Without settings, consent or the app in front
 * the video plays without ads ([VfxTvListener.onNoAds] says why). The player pauses when the app leaves the screen and is
 * released when its screen is destroyed; [release] does it sooner.
 */
@OptIn(UnstableApi::class)
public class VfxTvPlayerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0) :
    FrameLayout(context, attrs, defStyleAttr) {

    /** Media3's view under it (its controller, subtitles, D-pad handling). */
    public val playerView: PlayerView = PlayerView(context).also { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

    /** The player while a video is loaded (null before [play] and after [release]): the app's controls use it. */
    public var player: ExoPlayer? = null
        private set

    /** What the player tells the app. */
    public var listener: VfxTvListener? = null

    private var adsLoader: ImaAdsLoader? = null
    private var placement = ""
    private var playId = 0
    private var wasPlaying = false
    private var lifecycle: Application.ActivityLifecycleCallbacks? = null
    private val events = TvAdEvents(placement = { placement }, listener = { listener }, onSkippable = { adsLoader?.focusSkipButton() })

    /** Plays [content] in [placement], with its breaks. Call on the main thread; calling again plays the new video. */
    public fun play(placement: String, content: VfxTvContent) {
        val id = ++playId
        this.placement = placement
        events.reset()
        if (TvAccess.host() != null && VisionForgeX.isReady()) start(id, content)
        else TvAccess.whenReady(WAIT_FOR_SETTINGS_MS) { start(id, content) }
    }

    /** Plays the video at [uri] in [placement]. */
    public fun play(placement: String, uri: String) { play(placement, VfxTvContent(MediaItem.fromUri(uri))) }

    public fun pause() { player?.pause() }
    public fun resume() { player?.play() }

    /** Stops and frees the player (and Google's SDK's resources). Called by itself when the screen is destroyed. */
    public fun release() {
        playId++
        adsLoader?.setPlayer(null)
        playerView.player = null
        player?.release()
        player = null
        adsLoader?.release()
        adsLoader = null
        keepScreenOn = false
        lifecycle?.let { (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(it) }
        lifecycle = null
    }

    private fun start(id: Int, content: VfxTvContent) {
        if (id != playId) return   // a newer play() or release() came first
        // The breaks are planned with the video's length (no mid-roll after its end or in its last 30 seconds, Ad Manager's
        // vid_d): when the app did not give it and there are ads to plan, it is read from the video first.
        if (content.durationMs <= 0 && !content.live &&
            TvAccess.host()?.instream(placement, 0, content.cuePointsMs, content.videoId, false)?.hasAds == true) {
            player?.stop()   // the video playing until now stops at once
            VideoLength.read(context, content.mediaItem, LENGTH_TIMEOUT_MS) { ms -> if (id == playId) begin(content, ms) }
            return
        }
        begin(content, content.durationMs)
    }

    private fun begin(content: VfxTvContent, lengthMs: Long) {
        val id = playId
        val answer = TvAccess.host()?.instream(placement, lengthMs, content.cuePointsMs, content.videoId, content.live)
        val p = ensurePlayer()
        var item = content.mediaItem
        if (answer != null && answer.hasAds) {
            val tag = answer.url?.let(android.net.Uri::parse) ?: Ima.dataUri(answer.vmap!!)
            item = item.buildUpon().setAdsConfiguration(
                MediaItem.AdsConfiguration.Builder(tag).setAdsId("vfx-$placement-$id-${SystemClock.elapsedRealtime()}").build()
            ).build()
        } else {
            listener?.onNoAds(answer?.reason ?: "not ready")
        }
        p.setMediaItem(item)
        p.prepare()
        p.playWhenReady = true
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val loader = ImaAdsLoader.Builder(context)
            .setAdEventListener(events::onAdEvent)
            .setAdErrorListener(events::onAdError)
            .setFocusSkipButtonWhenAvailable(true)
            .setVastLoadTimeoutMs(TvAccess.host()?.vastTimeoutMs ?: 8000)
            .setMediaLoadTimeoutMs(AD_START_TIMEOUT_MS)
            .setImaSdkSettings(Ima.settings())
            .build()
        val sources = DefaultMediaSourceFactory(context).setLocalAdInsertionComponents(AdsLoader.Provider { loader }, playerView)
        val exo = ExoPlayer.Builder(context).setMediaSourceFactory(sources).build()
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                listener?.onVideoError(error.errorCode, error.errorCodeName + (error.message?.let { ": $it" } ?: ""))
            }
        })
        loader.setPlayer(exo)
        playerView.player = exo
        adsLoader = loader
        player = exo
        keepScreenOn = true
        followActivity()
        return exo
    }

    /** Pauses when the app's screen stops, plays on when it comes back, frees everything when it is destroyed. */
    private fun followActivity() {
        val act = activity() ?: return
        val app = act.application ?: return
        val cb = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStopped(a: Activity) { if (a === act) { wasPlaying = player?.isPlaying == true; player?.pause() } }
            override fun onActivityStarted(a: Activity) { if (a === act && wasPlaying) { wasPlaying = false; player?.play() } }
            override fun onActivityDestroyed(a: Activity) { if (a === act) release() }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        }
        app.registerActivityLifecycleCallbacks(cb)
        lifecycle = cb
    }

    private fun activity(): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    private companion object {
        /** At the first launch the settings may still be on their way: the video waits this long for them, then plays. */
        const val WAIT_FOR_SETTINGS_MS = 1500L
        /** Reading the video's length waits at most this long; then the breaks are planned without it. */
        const val LENGTH_TIMEOUT_MS = 2500L
        /** An ad that has not started within this long is skipped and the video plays on (the websites platform's rule). */
        const val AD_START_TIMEOUT_MS = 9000
    }
}

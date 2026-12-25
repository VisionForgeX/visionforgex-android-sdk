package com.visionforgex.ads.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ima.ImaAdsLoader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.ads.AdsMediaSource
import androidx.media3.ui.PlayerView
import com.visionforgex.ads.VfxShowListener
import com.visionforgex.ads.engine.TvAccess
import com.visionforgex.ads.engine.TvAnswer

/**
 * A break on its own, for TV apps with no video of their own (games, music, utilities): Google's video ads full screen,
 * then back to the app. Its pacing is the platform's.
 *
 * ```
 * VfxAdBreak.show(activity, "between_levels", object : VfxShowListener {
 *     override fun onDismissed() { startNextLevel() }
 *     override fun onNotShown(reason: String) { startNextLevel() }
 * })
 * ```
 *
 * Google counts these as "non-in-stream" ads, which fewer buyers bid for than ads inside the app's videos.
 */
public object VfxAdBreak {
    internal class Pending(val placement: String, val answer: TvAnswer, val listener: VfxShowListener?)

    private val pending = HashMap<Int, Pending>()
    private var next = 0
    internal var showing: Boolean = false

    /** Shows a break in [placement] now, when the platform's pacing allows; [listener] hears how it went (main thread). */
    @JvmStatic @JvmOverloads
    public fun show(activity: Activity, placement: String, listener: VfxShowListener? = null) {
        val host = TvAccess.host() ?: run { listener?.onNotShown("not initialized"); return }
        if (showing) { listener?.onNotShown("showing"); return }
        val a = host.standalone(placement)
        if (!a.hasAds) { listener?.onNotShown(a.reason); return }
        val token = ++next
        pending[token] = Pending(placement, a, listener)
        showing = true
        activity.startActivity(Intent(activity, VfxBreakActivity::class.java).putExtra(VfxBreakActivity.EXTRA_TOKEN, token))
        @Suppress("DEPRECATION") activity.overridePendingTransition(0, 0)
    }

    internal fun take(token: Int): Pending? = pending.remove(token)
}

/** The full-screen break: Media3 plays the break's ads before a second of silence, then the screen closes. */
@OptIn(UnstableApi::class)
internal class VfxBreakActivity : Activity() {
    private var job: VfxAdBreak.Pending? = null
    private var player: ExoPlayer? = null
    private var loader: ImaAdsLoader? = null
    private var ended = false
    private val main = Handler(Looper.getMainLooper())
    private val startTimeout: Runnable = Runnable { if (!events.started) end("timeout") }
    private val events: TvAdEvents = TvAdEvents(placement = { job?.placement ?: "" }, listener = { null }, onStarted = {
        main.removeCallbacks(startTimeout)
        job?.let { TvAccess.host()?.breakShown(it.placement); it.listener?.onShown() }
    }, onSkippable = { loader?.focusSkipButton() })

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val j = VfxAdBreak.take(intent.getIntExtra(EXTRA_TOKEN, -1))
        val vmap = j?.answer?.vmap
        if (j == null || vmap == null) { VfxAdBreak.showing = false; finish(); return }
        job = j
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val view = PlayerView(this).apply { useController = false; setShutterBackgroundColor(Color.BLACK) }
        setContentView(view)
        val l = ImaAdsLoader.Builder(this)
            .setAdEventListener { e ->
                events.onAdEvent(e)
                if (e.type == com.google.ads.interactivemedia.v3.api.AdEvent.AdEventType.ALL_ADS_COMPLETED) end(if (events.started) "" else "no fill")
            }
            .setAdErrorListener { e -> events.onAdError(e) }
            .setFocusSkipButtonWhenAvailable(true)
            .setVastLoadTimeoutMs(TvAccess.host()?.vastTimeoutMs ?: 8000)
            .setMediaLoadTimeoutMs(AD_START_TIMEOUT_MS.toInt())
            .setImaSdkSettings(Ima.settings())
            .build()
        val exo = ExoPlayer.Builder(this).build()
        l.setPlayer(exo)
        view.player = exo
        val source = AdsMediaSource(SilenceMediaSource(SILENCE_US), DataSpec(Ima.dataUri(vmap)), "vfx-break-${j.placement}-${System.nanoTime()}",
            DefaultMediaSourceFactory(this), l, view)
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) end(if (events.started) "" else "no fill") }
        })
        exo.setMediaSource(source)
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        loader = l
        main.postDelayed(startTimeout, AD_START_TIMEOUT_MS + BREAK_WAIT_EXTRA_MS)
    }

    /** Back during a break closes it (the user always gets out of an ad on a TV). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) { end(if (events.started) "" else "closed"); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) end(if (events.started) "" else "background")
    }

    /** Closes the break once: [notShown] "" means it was shown (the app hears onDismissed), else why it was not. */
    private fun end(notShown: String) {
        if (ended) return
        ended = true
        main.removeCallbacks(startTimeout)
        val j = job
        loader?.setPlayer(null); player?.release(); loader?.release()
        player = null; loader = null
        VfxAdBreak.showing = false
        if (j != null) {
            if (notShown.isEmpty()) j.listener?.onDismissed()
            else {
                // an answer that never came counts as no fill (Google's own errors were counted as they came)
                if (notShown == "timeout") { TvAccess.host()?.event(j.placement, "req", emptyMap()); TvAccess.host()?.event(j.placement, "nofill", mapOf("err" to "timeout")) }
                j.listener?.onNotShown(notShown)
            }
        }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun onDestroy() { if (!ended) end(if (events.started) "" else "closed"); super.onDestroy() }

    internal companion object {
        const val EXTRA_TOKEN = "vfx_break_token"
        /** The silence the break's ads play before: a second. */
        const val SILENCE_US = 1_000_000L
        const val AD_START_TIMEOUT_MS = 9000L
        /** The break's first answer may take Google's VAST time too. */
        const val BREAK_WAIT_EXTRA_MS = 8000L
    }
}

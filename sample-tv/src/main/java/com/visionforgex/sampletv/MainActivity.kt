package com.visionforgex.sampletv

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.MediaItem
import com.visionforgex.ads.VfxOptions
import com.visionforgex.ads.VfxShowListener
import com.visionforgex.ads.VisionForgeX
import com.visionforgex.ads.tv.VfxAdBreak
import com.visionforgex.ads.tv.VfxTvContent
import com.visionforgex.ads.tv.VfxTvListener
import com.visionforgex.ads.tv.VfxTvPlayerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The TV demo's one screen, for the remote: a video with the platform's breaks inside it (or Ad Manager's ad rules), a
 * break on its own, and every ad event as it happens. With the placeholder key it plays Google's sample ad tags.
 * Debug builds also take settings from the launch (extra "vfx_settings", for the emulator tests) and a full-screen
 * "showcase" layout (extra "showcase", for the preview recording).
 */
class MainActivity : Activity() {
    lateinit var player: VfxTvPlayerView
        private set
    private lateinit var log: TextView
    private lateinit var badge: TextView
    private var showcase = false
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        events.clear()
        val key = BuildConfig.VFX_APP_KEY
        val demo = key.removePrefix("vfx_").all { it == '0' }
        val given = if (BuildConfig.DEBUG) intent.getStringExtra("vfx_settings") else null
        showcase = BuildConfig.DEBUG && intent.getBooleanExtra("showcase", false)
        VisionForgeX.initialize(this, key, VfxOptions.Builder().baseUrl(BuildConfig.VFX_BASE_URL).apply {
            when { given != null -> settingsForTesting(given); demo -> googleDemoAds() }
        }.build())

        player = VfxTvPlayerView(this).apply { setBackgroundColor(Color.BLACK) }
        player.listener = object : VfxTvListener {
            override fun onNoAds(reason: String) { record("no ads: $reason") }
            override fun onBreakStarted(position: String) { record("break started: $position @" + (player.player?.contentPosition ?: 0) + "ms"); showBadge(position) }
            override fun onBreakEnded(adsPlayed: Int) { record("break ended: $adsPlayed ads"); badge.visibility = View.GONE }
            override fun onAdStarted() { record("ad started") }
            override fun onAdCompleted() { record("ad completed") }
            override fun onAdSkipped() { record("ad skipped") }
            override fun onAdError(code: Int, message: String) { record("ad error $code: $message") }
            override fun onVideoError(code: Int, message: String) { record("video error $code: $message") }
        }
        badge = TextView(this).apply {
            textSize = 15f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD); visibility = View.GONE
            background = GradientDrawable().apply { setColor(Color.parseColor("#CC8D5DD9")); cornerRadius = dp(10).toFloat() }
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val stage = FrameLayout(this).apply {
            addView(player, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(badge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(24), dp(20), 0, 0) })
        }
        log = TextView(this).apply { textSize = 12f; setTextColor(Color.parseColor("#D4D4D8")); typeface = Typeface.MONOSPACE }
        if (showcase) { player.playerView.useController = false; setContentView(stage); return }

        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#0B0B12")); setPadding(dp(32), dp(24), dp(32), dp(24)) }
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        side.addView(TextView(this).apply { text = "VisionForgeX TV"; textSize = 22f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD) })
        side.addView(TextView(this).apply {
            text = (if (demo || given != null) "Google's sample ads" else "Settings from apps.visionforgex.com") + " · SDK " + VisionForgeX.VERSION
            textSize = 13f; setTextColor(Color.parseColor("#A1A1AA")); setPadding(0, dp(4), 0, dp(16))
        })
        side.addView(button("Movie · our breaks") { playMovie("tv_movie") })
        side.addView(button("Movie · Ad Manager's ad rules") { playMovie("tv_rules") })
        side.addView(button("A break on its own") { showBreak("tv_break") })
        side.addView(ScrollView(this).apply { addView(log); setPadding(0, dp(16), 0, 0) }, LinearLayout.LayoutParams(dp(300), 0, 1f))
        root.addView(side, LinearLayout.LayoutParams(dp(320), LinearLayout.LayoutParams.MATCH_PARENT))
        root.addView(stage, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(24) })
        setContentView(root)
        side.getChildAt(2).requestFocus()
    }

    /** The label over the player while a break plays (not in the preview recording: its captions say it). */
    private fun showBadge(position: String) {
        if (showcase) return
        badge.text = when (position) { "pre" -> "Pre-roll"; "mid" -> "Mid-roll"; "post" -> "Post-roll"; else -> "Ad break" }
        badge.visibility = View.VISIBLE
    }

    /** A focusable button that shows where the remote is. */
    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f; gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(Color.WHITE); isFocusable = true; isFocusableInTouchMode = false
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setColor(Color.parseColor("#8D5DD9")); cornerRadius = dp(14).toFloat() })
            addState(intArrayOf(), GradientDrawable().apply { setColor(Color.parseColor("#1F1F2E")); cornerRadius = dp(14).toFloat() })
        }
        setPadding(dp(18), dp(12), dp(18), dp(12))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    @JvmOverloads
    fun playMovie(placement: String, url: String = SAMPLE_VIDEO, cuePointsMs: LongArray = LongArray(0), videoId: String = "") {
        record("play $placement")
        player.play(placement, VfxTvContent(MediaItem.fromUri(url), cuePointsMs = cuePointsMs, videoId = videoId))
    }

    fun showBreak(placement: String) {
        record("break $placement")
        player.pause()
        VfxAdBreak.show(this, placement, object : VfxShowListener {
            override fun onShown() { record("break shown") }
            override fun onDismissed() { record("break closed") }
            override fun onNotShown(reason: String) { record("break not shown: $reason") }
        })
    }

    /** For the tests: the video's position and length, a seek (not during a break), and how far into its ad a break is. */
    fun contentPosition(): Long = player.player?.contentPosition ?: 0L
    fun contentDuration(): Long = player.player?.contentDuration ?: 0L
    fun seekContent(ms: Long) { player.player?.seekTo(ms) }
    fun adPosition(): Long = player.player?.let { if (it.isPlayingAd) it.currentPosition else -1L } ?: -1L

    private fun record(s: String) {
        events.add(s)
        timeline.add((SystemClock.elapsedRealtime() - started) to s)
        android.util.Log.i("VfxTvDemo", s)   // the emulator tests' proof in CI's log
        runOnUiThread { log.text = time.format(Date()) + "  " + s + "\n" + log.text }
    }

    companion object {
        /** The video Google's own IMA SDK samples play (1:55), public, for its sample ad tags. */
        const val SAMPLE_VIDEO = "https://storage.googleapis.com/gvabox/media/samples/android.mp4"
        /** Everything the screen heard, for the emulator tests. */
        val events: CopyOnWriteArrayList<String> = CopyOnWriteArrayList()
        /** The same, with when (ms since [started]), for the preview's captions. */
        val timeline: CopyOnWriteArrayList<Pair<Long, String>> = CopyOnWriteArrayList()
        @Volatile var started: Long = SystemClock.elapsedRealtime()
    }
}

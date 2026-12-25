package com.visionforgex.sampletv

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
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
 */
class MainActivity : Activity() {
    lateinit var player: VfxTvPlayerView
        private set
    private lateinit var log: TextView
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        events.clear()
        val key = BuildConfig.VFX_APP_KEY
        val demo = key.removePrefix("vfx_").all { it == '0' }
        VisionForgeX.initialize(this, key, VfxOptions.Builder().baseUrl(BuildConfig.VFX_BASE_URL).apply { if (demo) googleDemoAds() }.build())

        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#0B0B12")); setPadding(dp(32), dp(24), dp(32), dp(24)) }
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        side.addView(TextView(this).apply {
            text = "VisionForgeX TV"; textSize = 22f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
        })
        side.addView(TextView(this).apply {
            text = (if (demo) "Google's sample ads" else "Settings from apps.visionforgex.com") + " · SDK " + VisionForgeX.VERSION
            textSize = 13f; setTextColor(Color.parseColor("#A1A1AA")); setPadding(0, dp(4), 0, dp(16))
        })
        side.addView(button("Movie · our breaks") { playMovie("tv_movie") })
        side.addView(button("Movie · Ad Manager's ad rules") { playMovie("tv_rules") })
        side.addView(button("A break on its own") { showBreak("tv_break") })
        log = TextView(this).apply { textSize = 12f; setTextColor(Color.parseColor("#D4D4D8")); typeface = Typeface.MONOSPACE }
        side.addView(ScrollView(this).apply { addView(log); setPadding(0, dp(16), 0, 0) }, LinearLayout.LayoutParams(dp(300), 0, 1f))
        root.addView(side, LinearLayout.LayoutParams(dp(320), LinearLayout.LayoutParams.MATCH_PARENT))

        player = VfxTvPlayerView(this).apply { setBackgroundColor(Color.BLACK) }
        player.listener = object : VfxTvListener {
            override fun onNoAds(reason: String) { record("no ads: $reason") }
            override fun onBreakStarted(position: String) { record("break started: $position") }
            override fun onBreakEnded(adsPlayed: Int) { record("break ended: $adsPlayed ads") }
            override fun onAdStarted() { record("ad started") }
            override fun onAdCompleted() { record("ad completed") }
            override fun onAdError(code: Int, message: String) { record("ad error $code: $message") }
        }
        root.addView(player, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(24) })
        setContentView(root)
        side.getChildAt(2).requestFocus()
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

    fun playMovie(placement: String) {
        record("play $placement")
        player.play(placement, VfxTvContent(MediaItem.fromUri(SAMPLE_VIDEO), videoId = "demo-video"))
        player.visibility = View.VISIBLE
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

    private fun record(s: String) {
        events.add(s)
        android.util.Log.i("VfxTvDemo", s)   // the emulator test's proof in CI's log
        runOnUiThread { log.text = time.format(Date()) + "  " + s + "\n" + log.text }
    }

    companion object {
        /** Google's public sample video, the one Google's own IMA samples play. */
        const val SAMPLE_VIDEO = "https://storage.googleapis.com/gvabox/media/samples/stock.mp4"
        /** Everything the screen heard, for the emulator test. */
        val events: CopyOnWriteArrayList<String> = CopyOnWriteArrayList()
    }
}

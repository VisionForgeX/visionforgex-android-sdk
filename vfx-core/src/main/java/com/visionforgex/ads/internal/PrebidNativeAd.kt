package com.visionforgex.ads.internal

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.visionforgex.ads.engine.EngineCustomNativeAd
import com.visionforgex.ads.engine.EngineNativeAd
import com.visionforgex.ads.engine.NativeListener
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * A Prebid native win (1.8.0): Ad Manager picked the Prebid native line item over Ad Exchange and returned the Prebid custom
 * format, so the SDK draws the winning bid itself, in the same two layouts as Google's native ads ("small", "medium").
 *
 * The impression is counted once at least half the ad has been on screen for one second (the IAB's display rule): then the
 * bidder's impression trackers are called and Ad Manager is told (recordImpression), so both count the same moment. A tap
 * opens the bid's link (the web or a store listing only), calls the bidder's click trackers and tells Ad Manager (performClick).
 * Images load in the background; a missing icon just leaves its place out.
 */
internal class PrebidNativeAd(
    private val bid: NativeBid,
    private val custom: EngineCustomNativeAd,
    private val priceMicros: Long,
    private val bidder: String,
    val expiresAt: Long,
    /** For tests: where trackers go, how images load, and what counts as seen (null: half on screen). */
    private val fire: (String) -> Unit = Pixels::fire,
    private val image: (String, Int, (Bitmap?) -> Unit) -> Unit = Pixels::image,
    private val seen: ((View) -> Boolean)? = null,
) : EngineNativeAd {
    override val source: String get() = if (bidder.isNotEmpty()) "Prebid ($bidder)" else "Prebid"
    private var view: PrebidNativeView? = null
    private var destroyed = false

    override fun render(context: Context, template: String, listener: NativeListener): View {
        view?.stop()
        return PrebidNativeView(context, bid, template, image, seen, object : PrebidNativeView.Events {
            var counted = false
            override fun impression() {
                if (counted || destroyed) return
                counted = true
                bid.impTrackers.forEach(fire)
                try { custom.recordImpression() } catch (t: Throwable) { VLog.e("Ad Manager refused the impression", t) }
                listener.onImpression()
                // the price Ad Manager was given for this line item, per impression (the bid is a CPM)
                if (priceMicros > 0) listener.onPaid(priceMicros / 1000, "USD", "ESTIMATED")
            }
            override fun click() {
                if (destroyed) return
                bid.clickTrackers.forEach(fire)
                try { custom.performClick(PREBID_TEXT_ASSET) } catch (t: Throwable) { VLog.e("Ad Manager refused the click", t) }
                listener.onClicked()
            }
        }).also { view = it }
    }

    override fun destroy() {
        destroyed = true
        view?.stop(); view = null
        try { custom.destroy() } catch (_: Throwable) {}
    }

    companion object {
        /** The text variable of the Prebid native format; "1" means the ad is Prebid's (the platform's line items set it). */
        const val PREBID_TEXT_ASSET = "isPrebid"

        /** How long a native bid is kept when the bidder says nothing: 30 minutes (Prebid Cache keeps bids longer). */
        private const val DEFAULT_LIFE_SEC = 1800L

        /** The Prebid ad for this custom native ad, or null when it is not one (another format, no flag, no usable bid). */
        fun from(custom: EngineCustomNativeAd, formatId: String, win: Prebid.Result?, now: Long): PrebidNativeAd? {
            if (win == null || custom.formatId != formatId || custom.text(PREBID_TEXT_ASSET)?.trim() != "1") return null
            val bid = NativeBid.parse(win.adm) ?: return null
            val life = if (win.expSec > 0) minOf(win.expSec, 3600L) else DEFAULT_LIFE_SEC
            return PrebidNativeAd(bid, custom, win.valueMicros, win.keys["hb_bidder"].orEmpty(), now + life * 1000L)
        }
    }
}

/** Trackers and images, off the main thread, with short timeouts; a failure is only logged. */
internal object Pixels {
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "visionforgex-native").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    fun fire(url: String) = pool.execute {
        var c: HttpURLConnection? = null
        try {
            c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 5000; readTimeout = 5000; instanceFollowRedirects = true; setRequestProperty("User-Agent", Http.userAgent) }
            c.responseCode
        } catch (e: Exception) { VLog.d("Tracker $url failed: ${e.message}") } finally { c?.disconnect() }
    }

    /** Loads [url] scaled down to about [maxPx] wide and hands it to [done] on the main thread (null on failure). */
    fun image(url: String, maxPx: Int, done: (Bitmap?) -> Unit) = pool.execute {
        var c: HttpURLConnection? = null
        val bmp = try {
            c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 10000; instanceFollowRedirects = true; setRequestProperty("User-Agent", Http.userAgent) }
            if (c.responseCode !in 200..299) null else {
                val bytes = c.inputStream.use { s -> s.readBytes().takeIf { it.size <= 8 * 1024 * 1024 } }
                bytes?.let { b ->
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(b, 0, b.size, o)
                    var sample = 1
                    while (o.outWidth / (sample * 2) >= maxPx) sample *= 2
                    BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }
        } catch (e: Exception) { VLog.d("Image $url failed: ${e.message}"); null } finally { c?.disconnect() }
        main.post { done(bmp) }
    }
}

/** The drawn ad: the same look as the SDK's Google native layouts. */
@SuppressLint("SetTextI18n", "ViewConstructor")
internal class PrebidNativeView(
    ctx: Context,
    private val bid: NativeBid,
    template: String,
    image: (String, Int, (Bitmap?) -> Unit) -> Unit,
    private val seenTest: ((View) -> Boolean)?,
    private val events: Events,
) : FrameLayout(ctx) {
    interface Events { fun impression(); fun click() }

    private val handlerMain = Handler(Looper.getMainLooper())
    private var visibleSince = 0L
    private var counted = false
    private var stopped = false
    private val rect = Rect()
    private val check = object : Runnable {
        override fun run() {
            if (stopped || counted || !isAttachedToWindow) return
            val seen = seenTest?.invoke(this@PrebidNativeView) ?: halfOnScreen()
            val now = android.os.SystemClock.elapsedRealtime()
            if (!seen) visibleSince = 0L
            else if (visibleSince == 0L) visibleSince = now
            else if (now - visibleSince >= 1000) { counted = true; events.impression(); return }
            handlerMain.postDelayed(this, 200)
        }
    }

    init {
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val fg = if (night) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
        val fg2 = if (night) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
        val accent = Color.parseColor("#7C3AED")
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(if (night) Color.parseColor("#1F2937") else Color.WHITE); setStroke(dp(1), if (night) Color.parseColor("#374151") else Color.parseColor("#E5E7EB")) }
        }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (bid.icon.isNotEmpty()) {
            val icon = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
            top.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
            image(bid.icon, dp(88)) { b -> if (b != null && !stopped) { icon.setImageBitmap(b); icon.visibility = View.VISIBLE } }
        }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val headRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        headRow.addView(TextView(ctx).apply {
            text = "Ad"; textSize = 10f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(6), dp(1), dp(6), dp(1))
            background = GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(Color.parseColor("#F59E0B")) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        headRow.addView(TextView(ctx).apply { text = bid.title; textSize = 15f; setTypeface(typeface, Typeface.BOLD); setTextColor(fg); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (bid.privacy.isNotEmpty()) headRow.addView(TextView(ctx).apply {
            text = "\u24D8"; textSize = 14f; setTextColor(fg2); setPadding(dp(8), 0, 0, 0); contentDescription = "Ad choices"
            setOnClickListener { open(bid.privacy) }
        })
        texts.addView(headRow)
        if (bid.sponsor.isNotEmpty()) texts.addView(TextView(ctx).apply { text = bid.sponsor; textSize = 12f; setTextColor(fg2); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        top.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top)
        if (template != "small") {
            val media = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(if (night) Color.parseColor("#111827") else Color.parseColor("#F3F4F6")) }
            root.addView(media, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(180)).apply { topMargin = dp(10) })
            image(bid.image, minOf(resources.displayMetrics.widthPixels, 1200)) { b -> if (b != null && !stopped) media.setImageBitmap(b) }
            if (bid.body.isNotEmpty()) root.addView(TextView(ctx).apply { text = bid.body; textSize = 13f; setTextColor(fg2); maxLines = 3; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        if (bid.cta.isNotEmpty()) root.addView(TextView(ctx).apply {
            text = bid.cta; setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(accent) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(10) })
        addView(root)
        if (bid.click.isNotEmpty()) root.setOnClickListener { events.click(); open(bid.click) }
    }

    private fun halfOnScreen(): Boolean {
        val area = width.toLong() * height
        return isShown && area > 0 && getGlobalVisibleRect(rect) && rect.width().toLong() * rect.height() * 2 >= area
    }

    private fun open(url: String) {
        if (!NativeBid.openable(url)) return
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (t: Throwable) { VLog.w("Nothing on this device opens $url") }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!counted && !stopped) { handlerMain.removeCallbacks(check); handlerMain.postDelayed(check, 200) } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); handlerMain.removeCallbacks(check); visibleSince = 0L }

    fun stop() { stopped = true; handlerMain.removeCallbacks(check) }
}

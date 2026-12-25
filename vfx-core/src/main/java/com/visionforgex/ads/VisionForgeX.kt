package com.visionforgex.ads

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.visionforgex.ads.debug.VfxDebugActivity
import com.visionforgex.ads.engine.AdEngine
import com.visionforgex.ads.internal.Sdk
import com.visionforgex.ads.internal.VLog

/**
 * The VisionForgeX SDK. Start it once, as early as you can (Application.onCreate):
 *
 * ```
 * VisionForgeX.initialize(this, "vfx_…your app key…")
 * ```
 *
 * Then show ads by placement name, as set on apps.visionforgex.com:
 *
 * ```
 * VisionForgeX.interstitial("level_complete").show(activity)
 * VisionForgeX.rewarded("extra_life").show(activity) { type, amount -> giveReward() }
 * ```
 *
 * Everything else — what each placement requests, how often, when it may show, its floors, consent,
 * experiments — is decided by the platform and arrives as the app's settings.
 */
public object VisionForgeX {
    /** This SDK's version. */
    @JvmField public val VERSION: String = BuildConfig.VFX_VERSION

    @Volatile internal var sdk: Sdk? = null
        private set
    private val main = Handler(Looper.getMainLooper())
    private val waiting = ArrayList<() -> Unit>()
    private var ready = false

    /**
     * Starts the SDK: its settings are fetched (and the last ones used meanwhile), consent asked where
     * the law needs it (Google's form, on the first screen), and the placements that preload begin
     * loading. Call it once; calling it again does nothing. Call on the main thread.
     */
    @JvmStatic @JvmOverloads
    public fun initialize(context: Context, appKey: String, options: VfxOptions = VfxOptions.defaults(), listener: VfxInitListener? = null) {
        if (sdk != null) { listener?.let { l -> whenSettled(l) }; return }
        val engine = findEngine()
        if (engine == null) {
            VLog.e("No ad engine: add com.github.VisionForgeX.visionforgex-android-sdk:vfx-ads to the app (or vfx-tv for a TV app), not vfx-core alone.")
            listener?.onReady(VfxStatus(false, "no ad engine", false))
            return
        }
        val app = context.applicationContext as Application
        val s = Sdk(app, appKey.trim(), options, engine)
        sdk = s
        takePendingWeb(s)
        pendingRewardUser?.let { (u, c) -> s.setRewardUser(u, c); pendingRewardUser = null }
        pendingTrafficSource?.let { (u, c) -> s.setTrafficSource(u, c); pendingTrafficSource = null }
        s.addListener { st ->
            if (st.ready) markReady()
            listener?.onReady(st)
        }
        s.start(context as? Activity)
    }

    /** True once the SDK has settings that allow ads and consent allows requests. */
    @JvmStatic public fun isReady(): Boolean = sdk?.canRequest() == true

    /** An interstitial placement. */
    @JvmStatic public fun interstitial(placement: String): VfxFullScreen = VfxFullScreen(placement, VfxFormat.INTERSTITIAL)
    /** A rewarded placement. */
    @JvmStatic public fun rewarded(placement: String): VfxFullScreen = VfxFullScreen(placement, VfxFormat.REWARDED)
    /** A rewarded interstitial placement. */
    @JvmStatic public fun rewardedInterstitial(placement: String): VfxFullScreen = VfxFullScreen(placement, VfxFormat.REWARDED_INTERSTITIAL)
    /** An app open placement (shown by itself when the platform turns that on; or call show()). */
    @JvmStatic public fun appOpen(placement: String): VfxFullScreen = VfxFullScreen(placement, VfxFormat.APP_OPEN)

    /** Loads every placement that preloads (only needed with VfxOptions.autoPreload(false)). */
    @JvmStatic public fun preloadAll() { sdk?.preloadAll() }

    /**
     * A key-value of the app's own added to every request (e.g. "level" → "12"), for targeting and
     * reports in Ad Manager. Keys: lowercase letters, digits and _, at most 20; "vfx_" is ours. Null removes it.
     */
    @JvmStatic public fun setKeyValue(key: String, value: String?) {
        if (!Regex("^[a-z0-9_]{1,20}$").matches(key) || key.startsWith("vfx_")) { VLog.w("Key-value \"$key\" not used: lowercase letters, digits and _, at most 20, not starting with vfx_."); return }
        sdk?.setAppKeyValue(key, value?.take(40))
    }

    /**
     * Rewarded ad verification: the app's own name for the player (and, optionally, its own data, up to 256 characters),
     * which Google sends back with every verified reward so the game's server knows whom to reward. Used only when the
     * platform has rewarded ad verification on for this app; call it when the player signs in, and again with null on
     * sign-out. Never put an email address or anything personal in it: an ID of your own.
     */
    @JvmStatic @JvmOverloads public fun setRewardUser(userId: String?, customData: String? = null) {
        val (u, c) = com.visionforgex.ads.internal.RewardCheck.clean(userId, customData)
        val s = sdk ?: run { pendingRewardUser = u to c; return }
        s.setRewardUser(u, c)
    }
    @Volatile private var pendingRewardUser: Pair<String, String>? = null

    /**
     * Lifetime value: where this install came from, when the app knows it (e.g. "meta" and the campaign's name, from its
     * AppsFlyer or Adjust attribution). Kept on the device; sent only when the platform has lifetime value on for the
     * app. Without it, on Android, Google Play's install referrer is used (if the app has Google's Install Referrer
     * library). Null removes it.
     */
    @JvmStatic @JvmOverloads public fun setTrafficSource(source: String?, campaign: String? = null) {
        val s = sdk ?: run { pendingTrafficSource = source to campaign; return }
        s.setTrafficSource(source, campaign)
    }
    @Volatile private var pendingTrafficSource: Pair<String?, String?>? = null

    /** Whether the app must offer a "Privacy options" button (users in the EEA, UK, Switzerland, some US states). */
    @JvmStatic public fun isPrivacyOptionsRequired(): Boolean { val s = sdk ?: return false; return s.engine.consent?.privacyOptionsRequired(s.app) == true }

    /** Opens Google's privacy options form, from the app's "Privacy options" button. */
    @JvmStatic @JvmOverloads public fun showPrivacyOptions(activity: Activity, listener: VfxConsentListener? = null) {
        val c = sdk?.engine?.consent ?: run { listener?.onDone("no consent engine"); return }
        c.showPrivacyOptions(activity) { err -> main.post { listener?.onDone(err) } }
    }

    /** Mutes video ads (the app's own sound setting). */
    @JvmStatic public fun setMuted(muted: Boolean) { sdk?.let { it.muted = muted; it.engine.setMuted(muted) } }

    /** The SDK's own screen: settings, placements, pacing, recent events, with load and show buttons. For debug builds. */
    @JvmStatic public fun openDebugPanel(context: Context) {
        context.startActivity(Intent(context, VfxDebugActivity::class.java).addFlags(if (context is Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Google's ad inspector, for checking a live build. */
    @JvmStatic public fun openAdInspector(context: Context) { sdk?.engine?.openInspector(context) }

    /** Every ad event as it happens (null stops it). Called on the main thread. */
    @JvmStatic public fun setEventListener(listener: VfxEventListener?) { eventListener = listener }
    @Volatile internal var eventListener: VfxEventListener? = null
    @Volatile internal var revenueListener: VfxRevenueListener? = null

    /** What each impression earned, for the app's own analytics (null stops it). Called on the main thread. */
    @JvmStatic public fun setRevenueListener(listener: VfxRevenueListener?) { revenueListener = listener }

    /** Where the settings came from: "platform", "cache", "testing", or "none". */
    @JvmStatic public fun settingsSource(): String = sdk?.configFrom ?: "none"

    // ---------------------------------------------------------------- the ad-free pass (SDK 1.4.0)

    /**
     * True while the user has an ad-free pass: the formats the platform chose stop (rewarded never). Use it to hide the
     * app's own "Remove ads" button, for example.
     */
    @JvmStatic public fun isAdFree(): Boolean = sdk?.pass?.active() == true

    /** When the pass ends (ms since 1970): Long.MAX_VALUE for good, 0 when there is none. */
    @JvmStatic public fun adFreeUntil(): Long = sdk?.pass?.let { if (it.active()) it.until() else 0L } ?: 0L

    /**
     * Starts the pass, or makes it longer: call it when the app's own purchase of the pass succeeded (the product
     * [VfxPassListener.onPurchaseRequested] named), with its [hours]; 0 = for good. The app may also give a pass itself.
     */
    @JvmStatic public fun grantAdFree(hours: Int) { val s = sdk ?: run { VLog.w("grantAdFree: initialize the SDK first."); return }; main.post { s.grantAdFree(hours) } }

    /** Ends the pass now (a refunded purchase, for example). */
    @JvmStatic public fun clearAdFree() { val s = sdk ?: return; main.post { s.clearAdFree() } }

    /** True when the platform offers a pass in this app now and the user has none. */
    @JvmStatic public fun hasPassOffer(): Boolean = sdk?.configSnapshot()?.pass != null && !isAdFree()

    /**
     * Shows the platform's offer now, from the app's own "Remove ads" button (it also appears by itself, when the
     * platform's timing says). False when there is nothing to offer: no offer, a pass already, or no video ready and
     * nothing to buy. Call on the main thread.
     */
    @JvmStatic public fun showPassOffer(activity: Activity): Boolean = sdk?.showOffer(activity, counted = false) == true

    /** Where the pass tells the app things: buying requested, the pass started or ended (null stops it). */
    @JvmStatic public fun setPassListener(listener: VfxPassListener?) { passListener = listener }
    @Volatile internal var passListener: VfxPassListener? = null

    /** Sends the events waiting now (they are sent by themselves too). */
    @JvmStatic public fun flush() { sdk?.flushNow() }

    /**
     * Shared pacing with the web pages this WebView shows (SDK 1.4.0; off unless the platform switches it on for the
     * app). Pages running the VisionForgeX tag with In-app shared pacing on then wait for the app's gap between
     * full-screen ads, never show one over the app's, and stop during an ad-free pass, and their interstitials count as
     * the app's last full-screen ad. Call it once per WebView, before it loads its first page, from the main thread;
     * before [initialize] is fine. The page sees `window.VisionForgeXApp`, which only answers pacing questions.
     */
    @JvmStatic public fun attachWebView(webView: android.webkit.WebView) {
        main.post { val s = sdk; if (s != null) s.attachWeb(webView) else pendingWeb.add(java.lang.ref.WeakReference(webView)) }
    }
    /** Stops sharing pacing with this WebView (from the next page it loads). */
    @JvmStatic public fun detachWebView(webView: android.webkit.WebView) {
        main.post { pendingWeb.removeAll { it.get() == null || it.get() === webView }; sdk?.detachWeb(webView) }
    }
    private val pendingWeb = ArrayList<java.lang.ref.WeakReference<android.webkit.WebView>>()
    internal fun takePendingWeb(s: Sdk) { main.post { val l = pendingWeb.mapNotNull { it.get() }; pendingWeb.clear(); l.forEach { s.attachWeb(it) } } }

    // ---------------------------------------------------------------- inside

    internal fun whenReady(f: () -> Unit) { main.post { if (ready) f() else waiting.add(f) } }
    private fun markReady() { main.post { ready = true; val w = ArrayList(waiting); waiting.clear(); w.forEach { it() } } }
    private fun whenSettled(l: VfxInitListener) { sdk?.addListener(l) }

    private fun findEngine(): AdEngine? {
        for (n in ENGINES) try { return Class.forName(n).getDeclaredConstructor().newInstance() as AdEngine } catch (_: Throwable) {}
        return null
    }

    /** Tests only: forget everything. */
    internal fun resetForTests() { sdk = null; pendingRewardUser = null; pendingTrafficSource = null; ready = false; waiting.clear(); pendingWeb.clear() }
    internal fun startForTests(s: Sdk, current: Activity?) { sdk = s; takePendingWeb(s); pendingRewardUser?.let { (u, c) -> s.setRewardUser(u, c); pendingRewardUser = null }; pendingTrafficSource?.let { (u, c) -> s.setTrafficSource(u, c); pendingTrafficSource = null }; s.addListener { if (it.ready) markReady() }; s.start(current) }

    // an app has one of the two (vfx-ads-nextgen or vfx-ads): Google's two SDKs cannot sit in one app. A TV-only app has
    // vfx-tv alone (1.9.0), whose engine serves no phone format; an app for phones and TVs has vfx-ads and vfx-tv.
    private val ENGINES = listOf("com.visionforgex.ads.nextgen.NextGenEngine", "com.visionforgex.ads.gma.GmaEngine", "com.visionforgex.ads.tv.TvEngine")
}

/** One full-screen placement: `VisionForgeX.interstitial("level_complete")`. */
public class VfxFullScreen internal constructor(public val placement: String, public val format: VfxFormat) {
    /** An ad is loaded and fresh, so show() will show it (if the pacing allows). */
    public fun isReady(): Boolean = VisionForgeX.sdk?.slot(placement)?.isReady() == true

    /** Loads one if none is waiting (placements that preload do this by themselves). */
    public fun load() { VisionForgeX.sdk?.slot(placement)?.load(fresh = true) }

    /**
     * Shows it if one is ready and the pacing allows; otherwise [listener]'s onNotShown says why, and
     * the app carries on. Safe to call at every opportunity: the platform's pacing decides.
     */
    @JvmOverloads public fun show(activity: Activity, listener: VfxShowListener? = null) {
        val s = VisionForgeX.sdk ?: run { listener?.onNotShown("not_ready"); return }
        val p = s.configSnapshot()?.placements?.get(placement)
        if (p != null && p.format != format) VLog.w("\"$placement\" is a ${p.format.wire} placement on the platform, not ${format.wire}.")
        s.slot(placement).show(activity, listener)
    }

    /** Rewarded formats, Kotlin: `show(activity) { type, amount -> }`. */
    public fun show(activity: Activity, onReward: VfxRewardListener) {
        show(activity, object : VfxShowListener { override fun onReward(type: String, amount: Int) = onReward.onReward(type, amount) })
    }
}

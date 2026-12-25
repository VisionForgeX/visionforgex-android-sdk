package com.visionforgex.ads.internal

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.visionforgex.ads.BuildConfig
import com.visionforgex.ads.VfxFormat
import com.visionforgex.ads.VfxInitListener
import com.visionforgex.ads.VfxLogLevel
import com.visionforgex.ads.VfxOptions
import com.visionforgex.ads.VfxStatus
import com.visionforgex.ads.engine.AdEngine
import com.visionforgex.ads.engine.ConsentDebug
import com.visionforgex.ads.engine.EngineSettings
import java.io.File
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

internal class PrefsStore(private val p: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = p.getString(key, null)
    override fun putString(key: String, value: String?) { p.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
}

/**
 * The SDK's state, on the main thread: the settings (cached, refreshed when the app comes back
 * after their time is up), consent, the session, the slots, the events.
 */
internal class Sdk(
    val app: Application,
    val key: String,
    val options: VfxOptions,
    override val engine: AdEngine,
    private val store: KeyValueStore = PrefsStore(app.getSharedPreferences("visionforgex", Context.MODE_PRIVATE)),
    private val clock: () -> Long = System::currentTimeMillis,
) : SlotEnv, TvEnv {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "visionforgex-io").apply { isDaemon = true } }
    override val pacer = Pacer(store, clock)
    /** The ad-free pass on this device (Pass.kt). */
    val pass = PassState(store, clock)
    private var fullThisSession = 0
    private var offeredThisSession = false
    private var pendingBuyAt = 0L
    private var passEndToken: Any? = null
    private val passViews = java.util.WeakHashMap<com.visionforgex.ads.PassAware, Boolean>()
    val slots = HashMap<String, FullScreenSlot>()
    val nativeCache = NativeCache(this)
    val events: EventLog
    val installId: String
    var sessionId: String = ""; private set
    var sessionNumber: Int = 0; private set
    private var config: Config? = null
    private val revenueForwarder = RevenueForwarder(context = { app })
    @Volatile private var adid = ""
    var configFrom: String = "none"; private set
    var configAt: Long = 0; private set
    private var engineStarted = false
    private var engineReady = false
    private var consentDone = false
    private var consentAsked = false
    var consentError: String? = null; private set
    private var started = 0
    private var backgroundAt = 0L
    private var resumed: WeakReference<Activity>? = null
    private var listeners = ArrayList<VfxInitListener>()
    private var readyAnnounced = false
    private var flushToken: Any? = null
    private var skipNextAppOpen = false
    private var coldStartAt = clock()
    private val appKv = LinkedHashMap<String, String>()
    override var fullScreenShowing = false
    /** The TV side (vfx-tv, SDK 1.9.0). */
    val tv: SdkTv by lazy { SdkTv(this) }
    /** The app muted the SDK's ads (`VisionForgeX.setMuted`). */
    @Volatile var muted = false
    @Volatile private var tvId: TvDeviceId? = null

    init {
        VLog.level = options.logLevel ?: VfxLogLevel.WARN
        Http.userAgent = "VisionForgeX-Android/${BuildConfig.VFX_VERSION} (Android ${Build.VERSION.RELEASE}; ${app.packageName})"
        installId = store.getString(INSTALL) ?: UUID.randomUUID().toString().also { store.putString(INSTALL, it) }
        events = EventLog(File(app.noBackupFilesDir, "visionforgex"), clock, { r -> io.execute(r) })
        events.inSample = true
        if (options.settingsForTesting == null) store.getString(CONFIG)?.let { ConfigParser.parse(it) }?.let { config = it; configFrom = "cache"; configAt = store.getLong(CONFIG_AT, 0) }
        config?.let(::applyLog)
        app.registerActivityLifecycleCallbacks(Tracker())
    }

    fun addListener(l: VfxInitListener?) {
        if (l == null) return
        if (readyAnnounced) l.onReady(status()) else listeners.add(l)
    }

    // ---------------------------------------------------------------- the settings

    private var fetching = false
    fun fetchConfig(reason: String) {
        if (fetching || options.settingsForTesting != null) return
        fetching = true
        val av = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        val url = options.baseUrl + "/sdk/v1/config.php?k=" + enc(key) + "&i=" + enc(installId) + "&sv=" + enc(BuildConfig.VFX_VERSION) + "&p=android&b=" + enc(app.packageName) + "&av=" + enc(av)
        val etag = store.getString(CONFIG_ETAG).takeIf { config != null }
        VLog.d("Settings: asking ($reason)")
        io.execute {
            val r = Http.get(url, etag)
            main.post {
                fetching = false
                when {
                    r.code == 304 -> { configAt = clock(); store.putLong(CONFIG_AT, configAt); configFrom = "platform (unchanged)" }
                    r.code == 200 -> {
                        val c = ConfigParser.parse(r.body)
                        if (c == null) VLog.w("Settings: not understood (is the SDK out of date?)")
                        else {
                            store.putString(CONFIG, r.body); store.putString(CONFIG_ETAG, r.etag); configAt = clock(); store.putLong(CONFIG_AT, configAt)
                            setConfig(c, "platform")
                        }
                    }
                    r.code == 404 -> VLog.e("Settings: the platform does not know the key \"$key\" (VisionForgeX SDK panel on the app's page).")
                    else -> VLog.w("Settings: the platform could not be reached (${r.code}); ${if (config != null) "using the last ones" else "no ads until it can"}.")
                }
                proceed()
            }
        }
    }

    private fun setConfig(c: Config, from: String) {
        val old = config
        config = c
        configFrom = from
        applyLog(c)
        pass.follow(c.pass)
        events.inSample = (fnv1a(installId) % 10000) < (c.sample * 10000).toLong()
        // a placement whose unit or floors changed starts again
        for ((n, s) in slots) { val a = old?.placements?.get(n); val b = c.placements[n]; if (a == null || b == null || a.unit != b.unit || a.floors != b.floors || !b.on) s.reset() }
        if (engineStarted) engine.apply(engineSettings(c))
        if (sessionId.isNotEmpty() && !sesSent) sendSession()   // the first settings of an install arrive after its session began
        syncWeb()
        refreshAdId()
        if (c.tv != null && tvId == null) refreshTvId()
        if (c.ltvOn) try { TrafficSource.readReferrerOnce(app, store) } catch (_: Throwable) {}
        scheduleFlush()
    }

    /** The advertising ID, read again (off the main thread) when the platform asks for it; "" whenever it may not be sent. */
    private fun refreshAdId() {
        val c = config
        if (c?.adidSend != true) { adid = ""; return }
        io.execute {
            val r = AdIdReader.read(app)
            val all = try { app.getSharedPreferences(app.packageName + "_preferences", Context.MODE_PRIVATE).all } catch (t: Throwable) { emptyMap<String, Any?>() }
            val gdpr = (all["IABTCF_gdprApplies"] as? Number)?.toInt() ?: (all["IABTCF_gdprApplies"] as? String)?.toIntOrNull()
            adid = AdIdRules.allowed(true, c.child, c.underAge, gdpr?.let { it == 1 }, (all["IABTCF_PurposeConsents"] as? String) ?: "", r?.second ?: true, r?.first)
        }
    }

    /**
     * The advertising ID TV ad requests carry (Google's rdid, idtype, is_lat), read once off the main thread: Fire TV's
     * own (Amazon's settings, `afai`), else Google's through Google Play services (`adid`). Whether it may be sent is
     * decided per request (never for a child or an under-age user; the limit-ad-tracking choice always goes with it).
     */
    private fun refreshTvId() {
        io.execute {
            tvId = try {
                if (app.packageManager.hasSystemFeature("amazon.hardware.fire_tv")) {
                    val cr = app.contentResolver
                    val id = android.provider.Settings.Secure.getString(cr, "advertising_id") ?: ""
                    val lat = android.provider.Settings.Secure.getInt(cr, "limit_ad_tracking", 0) != 0
                    if (TV_UUID.matches(id) && id.any { it != '0' && it != '-' }) TvDeviceId(id.lowercase(), "afai", lat) else null
                } else AdIdReader.read(app)?.let { (id, lat) -> if (TV_UUID.matches(id) && id.any { it != '0' && it != '-' }) TvDeviceId(id.lowercase(), "adid", lat) else null }
            } catch (t: Throwable) { null }
        }
    }
    override fun inForeground(): Boolean = started > 0
    override fun baseKeyValues(): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m.putAll(appKv)
        config?.kv?.let(m::putAll)
        config?.ab?.takeIf { it.isNotEmpty() }?.let { m["vfx_ab"] = it.replace(':', '_') }
        return m
    }
    override fun tvEvent(type: String, placement: String, format: String, fields: Map<String, Any?>) {
        val c = config ?: return
        if (!c.eventsOn) return
        events.add(type, mapOf("pl" to placement, "f" to format) + fields)
        if (events.size() >= c.batch) flushNow()
    }
    override fun deviceId(): TvDeviceId? = tvId
    override fun muted(): Boolean = muted
    override fun packageName(): String = app.packageName
    override fun random(): Long = java.util.concurrent.ThreadLocalRandom.current().nextLong()

    private fun applyLog(c: Config) {
        if (options.logLevel != null) return
        VLog.level = when (c.log) { "debug" -> VfxLogLevel.DEBUG; "info" -> VfxLogLevel.INFO; "error" -> VfxLogLevel.ERROR; "none" -> VfxLogLevel.NONE; else -> VfxLogLevel.WARN }
    }

    private fun engineSettings(c: Config?) = EngineSettings(c?.child ?: false, c?.underAge ?: false, c?.rating ?: "", options.testDeviceIds)

    /** After settings (or none): start the engine, ask for consent, preload, tell the app. */
    private fun proceed() {
        val c = config
        if (c == null) { announce(); return }
        if (!c.enabled) { VLog.w("Ads are off for this app on the platform: ${c.reason}"); announce(); return }
        if (!consentDone) { askConsent(); if (!consentDone) return }
        if (!engineStarted) {
            engineStarted = true
            engine.initialize(app, engineSettings(c)) { main.post { engineReady = true; VLog.i("Engine ${engine.name} ready"); afterReady() } }
            return
        }
        if (engineReady) afterReady()
    }

    private fun afterReady() {
        announce()
        if (options.autoPreload) preloadAll()
    }

    fun preloadAll() {
        val c = config ?: return
        for ((n, p) in c.placements) {
            if (!p.on || !p.preload) continue
            when {
                p.format.isFullScreen -> slot(n).load()
                p.format == VfxFormat.NATIVE -> nativeCache.prefetch(p)
                else -> {}
            }
        }
    }

    private fun askConsent() {
        val c = config ?: return
        val ce = engine.consent
        if (!c.ump || ce == null) { consentDone = true; return }
        val act = resumed?.get()
        if (act == null || consentAsked) return   // asked when the first screen shows
        consentAsked = true
        val debug = if (options.consentDebugEea) ConsentDebug("EEA", options.consentTestDeviceHashedIds) else null
        ce.gather(act, c.underAge, debug) { can, err ->
            main.post {
                consentDone = true
                consentError = err
                if (err != null) VLog.w("Consent: $err")
                VLog.i("Consent: ads ${if (can) "may" else "may not"} be requested")
                proceed()
            }
        }
    }

    private fun status(): VfxStatus {
        val c = config
        val ready = c != null && c.enabled && engineReady && canRequest()
        val why = when {
            c == null -> "no settings yet"
            !c.enabled -> c.reason.ifBlank { "off on the platform" }
            !consentDone -> "waiting for consent"
            !canRequest() -> "consent does not allow ads"
            !engineReady -> "starting"
            else -> ""
        }
        return VfxStatus(ready, why, configFrom == "cache")
    }

    /** Tells the app once: ready, or why not (it never waits forever). */
    private fun announce() {
        if (readyAnnounced) return
        readyAnnounced = true
        val st = status()
        val l = listeners; listeners = ArrayList(); l.forEach { it.onReady(st) }
    }

    // ---------------------------------------------------------------- SlotEnv

    override fun now(): Long = clock()
    override fun post(delayMs: Long, r: Runnable): Any { main.postDelayed(r, delayMs); return r }
    override fun cancel(token: Any) { (token as? Runnable)?.let(main::removeCallbacks) }
    override fun context(): Context = resumed?.get() ?: app
    override fun config(): Config? = config
    override fun canRequest(): Boolean {
        val c = config ?: return false
        if (!c.enabled || !engineReady) return false
        val ce = engine.consent
        return !c.ump || ce == null || ce.canRequestAds(app)
    }
    override fun keyValues(placement: Placement): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m.putAll(appKv)
        config?.kv?.let(m::putAll)
        m["vfx_pl"] = placement.name
        config?.ab?.takeIf { it.isNotEmpty() }?.let { m["vfx_ab"] = it.replace(':', '_') }
        return m
    }
    private val prebidRunner by lazy {
        PrebidRunner(post = { d, r -> post(d, r) }, cancel = { cancel(it) }, now = { clock() }, io = { r -> io.execute(r) },
            send = { url, body, tmo -> Http.postJsonFast(url, body, tmo) }, device = ::prebidDevice, signals = ::prebidSignals,
            appVersion = { try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" } catch (e: Exception) { "" } },
            sdkVersion = BuildConfig.VFX_VERSION, event = { p, r, why ->
                event("pb", p, mapOf("r" to r.result, "ms" to r.ms) + (if (r.result == "bid") mapOf("v" to r.valueMicros) else emptyMap()) + (if (why.isNotEmpty()) mapOf("why" to why) else emptyMap()))
            })
    }
    override fun prebid(placement: Placement, done: (Map<String, String>) -> Unit) {
        val c = config
        if (c == null) done(emptyMap()) else prebidRunner.run(c, placement, done)
    }
    override fun prebidFull(placement: Placement, done: (Prebid.Result?) -> Unit) {
        val c = config
        if (c == null) done(null) else prebidRunner.runFull(c, placement, done)
    }
    private fun prebidDevice(): Prebid.Device {
        val m = app.resources.displayMetrics
        return Prebid.Device("android", Build.VERSION.RELEASE ?: "", Build.MANUFACTURER ?: "", Build.MODEL ?: "", app.resources.configuration.smallestScreenWidthDp >= 600,
            Locale.getDefault().language, m.widthPixels, m.heightPixels, m.density.toDouble(), System.getProperty("http.agent") ?: "")
    }
    /** What Google's consent form (or any IAB-compliant one) left in the app's preferences. */
    private fun prebidSignals(): Prebid.Signals {
        val all = try { app.getSharedPreferences(app.packageName + "_preferences", Context.MODE_PRIVATE).all } catch (e: Exception) { emptyMap<String, Any?>() }
        fun str(k: String) = (all[k] as? String) ?: ""
        val gdpr = (all["IABTCF_gdprApplies"] as? Number)?.toInt() ?: (all["IABTCF_gdprApplies"] as? String)?.toIntOrNull()
        return Prebid.Signals(gdpr?.let { it == 1 }, str("IABTCF_TCString"), str("IABUSPrivacy_String"), str("IABGPP_HDR_GppString"), str("IABGPP_GppSID"))
    }

    override fun event(type: String, p: Placement, fields: Map<String, Any?>) {
        try {
            com.visionforgex.ads.VisionForgeX.eventListener?.onEvent(com.visionforgex.ads.VfxEvent(type, p.name, p.format, fields, clock()))
            if (type == "paid") com.visionforgex.ads.VisionForgeX.revenueListener?.onRevenue(p.name, p.format, (fields["v"] as? Number)?.toLong() ?: 0L, fields["cur"] as? String ?: "", fields["prec"] as? String ?: "", fields["src"] as? String)
        } catch (t: Throwable) { VLog.e("The app's event listener failed", t) }   // the app's own code never stops ours
        val c = config ?: return
        if (type == "paid" && c.mmp.any && !c.test) revenueForwarder.forward(c.mmp, p.name, p.format, p.unit, (fields["v"] as? Number)?.toLong() ?: 0L, fields["cur"] as? String ?: "", fields["src"] as? String)
        if (!c.eventsOn) return
        events.add(type, mapOf("pl" to p.name, "f" to p.format.wire) + fields)
        if (events.size() >= c.batch) flushNow()
    }
    override fun onFullScreenClosed(format: VfxFormat) {
        skipNextAppOpen = false
        if (!format.isRewarded) { fullThisSession++; post(450, Runnable { maybeOffer() }) }
    }
    override fun passBlocks(format: VfxFormat): Boolean = pass.removes(format, config?.pass)
    override fun rewardCheck(p: Placement): Pair<String, String>? = RewardCheck.options(config?.ssvTag ?: "", p.name, rewardUser, rewardData)

    // ---------------------------------------------------------------- the ad-free pass (PROTOCOL.md, "pass")

    /** After a full-screen ad: the offer, if the platform's timing says so. */
    private fun maybeOffer() {
        val s = config?.pass ?: return
        val act = resumed?.get() ?: return
        if (fullScreenShowing || act.isFinishing) return
        val canWatch = s.watch?.let { slot(it.placement).isReady() } == true
        val why = pass.shouldOffer(s, sessionNumber, fullThisSession, offeredThisSession, canWatch)
        if (why != null) { if (why == "no_way") s.watch?.let { slot(it.placement).load() }; VLog.d("Pass offer: not now ($why)"); return }
        showOffer(act, counted = true)
    }

    /** Shows the offer now (the app's own "Remove ads" button, or after a video when more are needed). False: none to show. */
    fun showOffer(act: Activity, counted: Boolean): Boolean {
        val s = config?.pass ?: return false
        if (pass.active() || fullScreenShowing || act.isFinishing) return false
        val w = s.watch
        val canWatch = w != null && slot(w.placement).isReady()
        if (!canWatch && s.buy == null) { w?.let { slot(it.placement).load() }; return false }
        if (counted) { pass.recordOffer(); offeredThisSession = true }
        appEvent("offer", mapOf("r" to "shown", "id" to s.id))
        val left = if (w != null) (w.ads - pass.watched()).coerceAtLeast(1) else 0
        PassDialog.show(act, s, canWatch, left,
            onWatch = { appEvent("offer", mapOf("r" to "watch", "id" to s.id)); watchForPass(act, s) },
            onBuy = {
                appEvent("offer", mapOf("r" to "buy", "id" to s.id))
                pendingBuyAt = clock()
                val l = com.visionforgex.ads.VisionForgeX.passListener
                if (l == null) VLog.w("Pass: the user chose to buy, but the app set no pass listener (VisionForgeX.setPassListener) to sell \"${s.buy?.product}\".")
                else try { l.onPurchaseRequested(s.buy!!.product, s.buy.hours) } catch (t: Throwable) { VLog.e("The app's pass listener failed", t) }
            },
            onLater = { appEvent("offer", mapOf("r" to "later", "id" to s.id)) })
        return true
    }

    private fun watchForPass(act: Activity, s: PassSettings) {
        val w = s.watch ?: return
        slot(w.placement).show(act, object : com.visionforgex.ads.VfxShowListener {
            override fun onReward(type: String, amount: Int) {
                if (pass.addWatched() >= w.ads) grantFrom("watch", w.hours)
                else post(700, Runnable { resumed?.get()?.let { a -> showOffer(a, counted = false) } })   // one more to go
            }
            override fun onNotShown(reason: String) { VLog.w("Pass: the video could not be shown ($reason)") }
        })
    }

    private fun grantFrom(via: String, hours: Int) {
        val end = pass.grant(hours, config?.pass)
        appEvent("pass", mapOf("r" to "granted", "via" to via, "h" to hours))
        passChanged(true, end)
    }

    /** The app's purchase of the pass succeeded (or the app gives one): [hours] 0 = for good. */
    fun grantAdFree(hours: Int) {
        val via = if (pendingBuyAt > 0 && clock() - pendingBuyAt < 30 * 60_000L) "buy" else "app"
        pendingBuyAt = 0L
        grantFrom(via, hours.coerceIn(0, 87600))
    }
    fun clearAdFree() {
        if (!pass.active()) return
        pass.clear()
        appEvent("pass", mapOf("r" to "ended"))
        passChanged(false, 0L)
    }
    /** The pass seen over: "ended", once; the app and the views told. */
    private fun checkPassEnded() { if (pass.takeEnded()) { appEvent("pass", mapOf("r" to "ended")); passChanged(false, 0L) } }

    private fun passChanged(active: Boolean, until: Long) {
        try { com.visionforgex.ads.VisionForgeX.passListener?.onPassChanged(active, until) } catch (t: Throwable) { VLog.e("The app's pass listener failed", t) }
        ArrayList(passViews.keys).forEach { v -> try { v.onPassChanged() } catch (t: Throwable) { VLog.e("pass", t) } }
        schedulePassEnd()
    }
    private fun schedulePassEnd() {
        passEndToken?.let(::cancel); passEndToken = null
        val u = pass.until(); val left = u - clock()
        if (u != PassState.FOREVER && left > 0 && left < 86_400_000L) passEndToken = post(left + 500, Runnable { passEndToken = null; checkPassEnded() })
    }
    fun watchPass(v: com.visionforgex.ads.PassAware, on: Boolean) { if (on) passViews[v] = true else passViews.remove(v) }

    // ---------------------------------------------------------------- shared pacing with web pages (PROTOCOL.md, "web")

    private val webViews = java.util.WeakHashMap<android.webkit.WebView, Boolean>()   // true: the bridge was added

    /** The app's WebView (main thread). The bridge is added only once the settings switch shared pacing on. */
    fun attachWeb(v: android.webkit.WebView) { if (!webViews.containsKey(v)) webViews[v] = false; syncWeb() }
    fun detachWeb(v: android.webkit.WebView) {
        if (webViews.remove(v) == true) try { v.removeJavascriptInterface(WebBridge.NAME) } catch (t: Throwable) { /* gone already */ }
    }
    private fun syncWeb() {
        if (config?.webPace != true) return
        for (v in webViews.keys.toList()) if (webViews[v] == false) {
            try { v.addJavascriptInterface(WebBridge(this), WebBridge.NAME); webViews[v] = true; VLog.d("Shared pacing: the bridge is on the WebView (from the next page it loads)") }
            catch (t: Throwable) { VLog.w("Shared pacing: the bridge could not be added to the WebView") }
        }
    }
    /** The page asks before its full-screen ad (any thread). True: it may; false: it waits, counted as "held". */
    fun webMay(kind: String): Boolean {
        val c = config ?: return true
        val why = WebPaceRules.why(c.webPace, fullScreenShowing, passBlocks(VfxFormat.INTERSTITIAL), pacer, c.fullGapSec) ?: return true
        VLog.d("Shared pacing: the page's $kind waits ($why)")
        main.post { appEvent("web", mapOf("r" to "held", "k" to kind, "why" to why)) }
        return false
    }
    /** The page's full-screen ad was seen (any thread): it is the app's last full-screen ad. */
    fun webDid(kind: String) {
        val c = config ?: return
        if (!c.webPace) return
        pacer.recordWeb()
        main.post { appEvent("web", mapOf("r" to "shown", "k" to kind)) }
    }

    /** An event of the app's own (offer, pass): no placement (PROTOCOL.md section 2). */
    private fun appEvent(type: String, fields: Map<String, Any?>) {
        val c = config ?: return
        if (!c.eventsOn) return
        events.add(type, fields)
        if (events.size() >= c.batch) flushNow()
    }

    fun slot(name: String): FullScreenSlot = slots.getOrPut(name) { FullScreenSlot(name, this) }

    @Volatile private var rewardUser = ""
    @Volatile private var rewardData = ""
    fun setRewardUser(userId: String, customData: String) { rewardUser = userId; rewardData = customData }
    fun setTrafficSource(source: String?, campaign: String?) = TrafficSource.setApp(store, source, campaign)
    fun setAppKeyValue(k: String, v: String?) { if (v == null) appKv.remove(k) else appKv[k] = v }

    // ---------------------------------------------------------------- events

    private fun header(): EventLog.Header {
        val av = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        val ltv = config?.ltvOn == true
        val installed = if (ltv) try { app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime } catch (e: Exception) { 0L } else 0L
        val (src, cmp) = if (ltv) TrafficSource.current(store) else ("" to "")
        return EventLog.Header(key, installId, sessionId, BuildConfig.VFX_VERSION, av, Build.VERSION.RELEASE ?: "", (Build.MANUFACTURER + " " + Build.MODEL).trim().take(60),
            Locale.getDefault().country.take(2), config?.ab ?: "", config?.sample ?: 1.0, engine.name, if (config?.adidSend == true) adid else "", installed, src, cmp)
    }

    fun flushNow() {
        val c = config ?: return
        if (!c.eventsOn) return
        events.flush(c.eventsUrl, header())
    }

    private fun scheduleFlush() {
        flushToken?.let(::cancel)
        val c = config ?: return
        if (!c.eventsOn) return
        flushToken = post(c.flushSec * 1000L, Runnable { flushToken = null; flushNow(); scheduleFlush() })
    }

    // ---------------------------------------------------------------- the app in front, or not

    private fun onForeground() {
        val now = clock()
        val timeout = (config?.sessionTimeoutSec ?: 1800) * 1000L
        if (sessionId.isEmpty() || (backgroundAt > 0 && now - backgroundAt > timeout)) startSession()
        val c = config
        if (options.settingsForTesting == null && (c == null || now - configAt > c.ttlSec * 1000L)) fetchConfig("foreground")
        // after a while away, give up on giving up: load again
        slots.values.forEach { it.load(fresh = it.state == "gave up") }
        checkPassEnded(); schedulePassEnd()
        if (backgroundAt > 0) maybeAppOpen(cold = false)
        scheduleFlush()
    }

    private fun onBackground() {
        backgroundAt = clock()
        if (fullScreenShowing) skipNextAppOpen = true   // the user left from an ad (a click): no app open ad on the way back
        flushNow()
        flushToken?.let(::cancel); flushToken = null
    }

    private fun startSession() {
        sessionNumber = (store.getLong(SESSIONS, 0) + 1).toInt()
        store.putLong(SESSIONS, sessionNumber.toLong())
        sessionId = UUID.randomUUID().toString()
        pacer.startSession(sessionNumber, clock())
        fullThisSession = 0; offeredThisSession = false
        sesSent = false
        refreshAdId()   // the user may have reset the ID, limited tracking or changed consent since
        if (config?.eventsOn == true) sendSession()
    }
    private var sesSent = false
    private fun sendSession() { sesSent = true; events.add("ses", mapOf("n" to sessionNumber, "first" to (sessionNumber == 1))) }

    /** App open ads: on a return to the app, or at a cold start when one is ready soon enough. */
    fun maybeAppOpen(cold: Boolean) {
        val c = config ?: return
        if (skipNextAppOpen) { skipNextAppOpen = false; return }
        val p = c.placements.values.firstOrNull { it.format == VfxFormat.APP_OPEN && it.on && it.autoShow } ?: return
        val act = resumed?.get() ?: return
        if (fullScreenShowing) return
        val s = slot(p.name)
        if (s.isReady()) s.show(act, null)
        else if (cold && clock() - coldStartAt < 4000) post(800, Runnable { if (clock() - coldStartAt < 4000) maybeAppOpen(cold = true) })
        else s.load()
    }

    inner class Tracker : Application.ActivityLifecycleCallbacks {
        private fun ours(a: Activity) = !a.javaClass.name.startsWith("com.google.android.gms.ads") && !a.javaClass.name.startsWith("com.google.android.ump")
        override fun onActivityStarted(a: Activity) {
            if (!ours(a)) return
            if (started++ == 0) onForeground()
        }
        override fun onActivityStopped(a: Activity) {
            if (!ours(a)) return
            if (--started <= 0) { started = 0; onBackground() }
        }
        override fun onActivityResumed(a: Activity) {
            if (!ours(a)) return
            val first = resumed == null
            resumed = WeakReference(a)
            if (!consentDone && config != null) proceed()
            if (first) maybeAppOpen(cold = true)
        }
        override fun onActivityPaused(a: Activity) {}
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) { if (resumed?.get() === a) resumed = null }
    }

    fun currentActivity(): Activity? = resumed?.get()

    /** [current]: the screen in front when the app initializes late (from an Activity). */
    fun start(current: Activity?) {
        if (current != null && started == 0) {   // the first screen started before us: count it
            started = 1
            resumed = WeakReference(current)
            onForeground()
        }
        val testing = options.settingsForTesting
        if (testing != null) {   // a demo or a test: these settings, nothing fetched, nothing kept
            val c = ConfigParser.parse(testing)
            if (c == null) { VLog.e("settingsForTesting: not settings this SDK understands."); announce(); return }
            VLog.w("Using settings given by the app (testing only), not the platform's.")
            configAt = clock()
            setConfig(c, "testing")
            proceed()
            return
        }
        if (config != null) proceed()
        if (configFrom != "platform") fetchConfig("start")
    }

    fun resetConsent() { engine.consent?.reset(app); consentDone = false; consentAsked = false }
    fun configSnapshot(): Config? = config
    fun isEngineReady(): Boolean = engineReady

    companion object {
        const val INSTALL = "vfx.install"
        const val CONFIG = "vfx.config"
        const val CONFIG_ETAG = "vfx.config.etag"
        const val CONFIG_AT = "vfx.config.at"
        const val SESSIONS = "vfx.sessions"
        private val TV_UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}

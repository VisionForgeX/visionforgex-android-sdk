package com.visionforgex.ads.internal

import com.visionforgex.ads.engine.EngineCustomNativeAd
import com.visionforgex.ads.engine.EngineNativeAd
import com.visionforgex.ads.engine.EngineRequest
import com.visionforgex.ads.engine.NativeLoadCallback

/**
 * One native ad waiting per placement (when the platform says preload), handed to the first view that asks.
 *
 * Prebid (1.8.0): when the settings give a native placement a stored imp and name the Prebid native format, partners are
 * asked first and the winner's keys go on the Google request, which then also accepts that custom format. If Ad Manager
 * picks the Prebid line item, the custom ad comes back and the SDK draws the winning bid ([PrebidNativeAd]); otherwise
 * Google's own native ad is drawn as before. Without the Prebid block nothing here changes.
 */
internal class NativeCache(private val env: SlotEnv) {
    private class Entry(val ad: EngineNativeAd, val at: Long)
    private val ready = HashMap<String, Entry>()
    private val loading = HashSet<String>()

    fun prefetch(p: Placement) {
        if (!p.on || p.unit.isBlank() || !env.canRequest() || p.name in loading) return
        take(p, peek = true)?.let { return }
        load(p) { ad -> if (ad != null) ready[p.name] = Entry(ad, env.now()) }
    }

    /** A fresh one if waiting (and [peek] false: taken, and the next one asked for). */
    fun take(p: Placement, peek: Boolean = false): EngineNativeAd? {
        val e = ready[p.name] ?: return null
        if (env.now() - e.at > p.expiryMin * 60_000L || (e.ad is PrebidNativeAd && env.now() >= e.ad.expiresAt)) { e.ad.destroy(); ready.remove(p.name); return null }
        if (peek) return e.ad
        ready.remove(p.name)
        if (p.preload) env.post(0, Runnable { prefetch(p) })
        return e.ad
    }

    fun load(p: Placement, done: (EngineNativeAd?) -> Unit) {
        loading.add(p.name)
        val format = env.config()?.prebid?.nativeFormat.orEmpty()
        if (p.prebidImp.isEmpty() || format.isEmpty()) { loadGoogle(p, null, "", done); return }
        env.prebidFull(p) { win -> loadGoogle(p, win, format, done) }
    }

    private fun loadGoogle(p: Placement, win: Prebid.Result?, format: String, done: (EngineNativeAd?) -> Unit) {
        val started = env.now()
        env.event("req", p, mapOf("tier" to 0))
        val fail = { code: String -> env.post(0, Runnable { loading.remove(p.name); env.event("nofill", p, mapOf("tier" to 0, "ms" to env.now() - started, "err" to code)); done(null) }) }
        val kv = if (win != null) env.keyValues(p) + win.keys else env.keyValues(p)
        env.engine.loadNative(env.context(), p.unit, EngineRequest(kv, customFormatId = if (win != null) format else ""), object : NativeLoadCallback {
            override fun onLoaded(ad: EngineNativeAd) { env.post(0, Runnable { loading.remove(p.name); env.event("fill", p, mapOf("tier" to 0, "ms" to env.now() - started, "src" to ad.source)); done(ad) }) }
            override fun onFailed(code: Int, message: String) { fail(code.toString()) }
            override fun onCustomLoaded(ad: EngineCustomNativeAd) {
                env.post(0, Runnable {
                    val pa = PrebidNativeAd.from(ad, format, win, env.now())
                    if (pa == null) { ad.destroy(); loading.remove(p.name); env.event("nofill", p, mapOf("tier" to 0, "ms" to env.now() - started, "err" to "prebid-native")); done(null); return@Runnable }
                    loading.remove(p.name); env.event("fill", p, mapOf("tier" to 0, "ms" to env.now() - started, "src" to pa.source)); done(pa)
                })
            }
        })
    }

    fun describe(name: String): String = when { ready.containsKey(name) -> "ready"; name in loading -> "loading"; else -> "idle" }
}

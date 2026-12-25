package com.visionforgex.ads.internal

import com.visionforgex.ads.engine.TvAnswer
import com.visionforgex.ads.engine.TvHost

/** What the TV side needs from the SDK (the SDK itself in the app, a fake in tests). */
internal interface TvEnv {
    fun config(): Config?
    /** Settings arrived, the app enabled, consent allows requests. */
    fun canRequest(): Boolean
    /** One of the app's screens is in front. */
    fun inForeground(): Boolean
    /** The key-values of every request: the app's own, the platform's, the experiment. */
    fun baseKeyValues(): Map<String, String>
    val pacer: Pacer
    fun tvEvent(type: String, placement: String, format: String, fields: Map<String, Any?>)
    /** The advertising ID and its kind, once known (read off the main thread by the SDK). */
    fun deviceId(): TvDeviceId?
    fun muted(): Boolean
    fun packageName(): String
    fun random(): Long
}

internal class TvDeviceId(val id: String, val type: String, val limited: Boolean)

/** The SDK's TV side (PROTOCOL.md, "tv"): what to play, checked against the settings, the consent and the pacing. */
internal class SdkTv(private val env: TvEnv) : TvHost {
    override val vastTimeoutMs: Int get() = 8000
    override val muted: Boolean get() = env.muted()

    private fun refuse(reason: String, format: String) = TvAnswer(null, null, reason, format, 0)

    /** The placement, or why there are no ads now. */
    private fun find(name: String, type: String): Pair<TvPlacement?, String> {
        val c = env.config() ?: return null to "no settings"
        if (!c.enabled) return null to "disabled"
        if (!env.canRequest()) return null to "consent"
        val p = c.tv?.placements?.get(name) ?: return null to "unknown placement"
        if (p.type != type) return null to "a ${p.type} placement"
        if (!p.on) return null to "off"
        return p to ""
    }

    private fun request(c: Config, p: TvPlacement, videoId: String, contentMs: Long = 0, cuesMs: List<Long> = emptyList()): TvRequest {
        val d = env.deviceId()
        val kv = LinkedHashMap(env.baseKeyValues())
        kv["vfx_pl"] = p.name
        return TvRequest(kv = kv, correlator = (env.random() and 0x7fffffffffffL).coerceAtLeast(1L),
            ifa = d?.id ?: "", ifaType = d?.type ?: "", lat = d?.limited ?: false,
            child = c.child, underAge = c.underAge, muted = env.muted(), videoId = TvParser.cleanVideoId(videoId), pkg = env.packageName(),
            contentMs = contentMs, cuesMs = cuesMs)
    }

    /** The app's cue points as Ad Manager takes them: inside the video, in order, once each, at most 50. */
    private fun cues(cuePointsMs: LongArray, contentMs: Long): List<Long> =
        cuePointsMs.filter { it > 0 && (contentMs <= 0 || it < contentMs) }.sorted().distinct().take(50)

    override fun instream(placement: String, contentMs: Long, cuePointsMs: LongArray, videoId: String, live: Boolean): TvAnswer {
        val (p, why) = find(placement, TvPlacement.TYPE_INSTREAM)
        if (p == null) return refuse(why, "tv_instream")
        if (!env.inForeground()) return refuse("background", p.wire)
        val c = env.config()!!
        val s = c.tv!!
        val length = if (live) 0L else contentMs.coerceAtLeast(0)
        val r = request(c, p, videoId, length, if (live || !p.rules) emptyList() else cues(cuePointsMs, length))
        if (p.rules) return TvAnswer(null, TvVast.rules(s, p, r), "", p.wire, 0)
        val vmap = TvVmap.forVideo(s, p, r, contentMs.coerceAtLeast(0), cuePointsMs, live) ?: return refuse("no breaks", p.wire)
        return TvAnswer(vmap, null, "", p.wire, p.ads)
    }

    override fun standalone(placement: String): TvAnswer {
        val (p, why) = find(placement, TvPlacement.TYPE_BREAK)
        if (p == null) return refuse(why, "tv_break")
        if (!env.inForeground()) return refuse("background", p.wire)
        val c = env.config()!!
        env.pacer.check(p.asPlacement(), c.fullGapSec)?.let { capped ->
            env.tvEvent("capped", p.name, p.wire, mapOf("why" to capped))
            return refuse("capped: $capped", p.wire)
        }
        return TvAnswer(TvVmap.forBreak(c.tv!!, p, request(c, p, "")), null, "", p.wire, p.ads)
    }

    override fun breakShown(placement: String) {
        val p = env.config()?.tv?.placements?.get(placement) ?: return
        env.pacer.recordShow(p.asPlacement())
    }

    override fun event(placement: String, type: String, fields: Map<String, Any?>) {
        val p = env.config()?.tv?.placements?.get(placement) ?: return
        env.tvEvent(type, p.name, p.wire, fields)
    }
}

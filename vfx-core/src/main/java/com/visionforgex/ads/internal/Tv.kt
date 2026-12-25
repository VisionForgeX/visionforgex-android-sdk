package com.visionforgex.ads.internal

import com.visionforgex.ads.VfxFormat
import org.json.JSONObject
import java.net.URLEncoder

/**
 * TV (PROTOCOL.md, "tv"; SDK 1.9.0): video ad breaks on Android TV and Fire TV, played by the vfx-tv module through
 * Google's IMA SDK. Everything here is decided by the platform; this file only checks it and writes it out as Google
 * expects it (VAST ad tag parameters, a VMAP for the breaks).
 */
internal data class TvSettings(
    /** Ad Manager's VAST address. */
    val vast: String,
    /** The app as Ad Manager knows it: its store ID (`msid`), its name (`an`), its store page (`description_url`). */
    val msid: String,
    val an: String,
    val storeUrl: String,
    val placements: Map<String, TvPlacement>,
)

internal data class TvPlacement(
    val name: String,
    /** `instream` (breaks inside the app's video) or `break` (a break on its own, between screens). */
    val type: String,
    val on: Boolean,
    val unit: String,
    /** The VAST size, without Google's "v": `640x480`. */
    val size: String,
    /** In-stream: Ad Manager's ad rules decide the breaks (a VMAP from Ad Manager) instead of the breaks below. */
    val rules: Boolean,
    val preroll: Boolean,
    /** In-stream: a mid-roll at most this often (seconds); 0 = no mid-rolls. */
    val midEverySec: Int,
    val postroll: Boolean,
    /** Ads asked for per break (already within the most a break may last). */
    val ads: Int,
    /** The longest one ad may be (seconds). */
    val adMaxSec: Int,
    /** A break on its own: its pacing (it also counts as a full-screen ad for the app's gap between them). */
    val cap: Cap,
    /** Key-values of this placement only. */
    val kv: Map<String, String>,
    /** Ad Manager's content source and video (video content targeting); the app may give the video per play. */
    val cmsid: String,
    val vid: String,
) {
    val isBreak: Boolean get() = type == TYPE_BREAK
    /** The format named in events. */
    val wire: String get() = if (isBreak) "tv_break" else "tv_instream"
    /** The same placement for the pacer the phone formats use. */
    fun asPlacement(): Placement = Placement(name, VfxFormat.INTERSTITIAL, on, unit, preload = false, expiryMin = 59, refreshSec = 0, cap = cap,
        retry = Retry(), floors = Floors(), collapsible = "", template = "medium", autoShow = false)

    companion object {
        const val TYPE_INSTREAM = "instream"
        const val TYPE_BREAK = "break"
    }
}

/** Where one ad sits in a break. */
internal data class TvSlot(val vpos: String, val pod: Int, val ppos: Int, val last: Boolean, val mridx: Int)

/** What the device and the moment add to a request. */
internal data class TvRequest(
    val kv: Map<String, String>,
    /** One per video played (or per break on its own): Google ties the requests of one "page view" together with it. */
    val correlator: Long,
    /** The device's advertising ID, its type (`afai` Fire TV, `adid` Google), and its limit-ad-tracking setting; "" when unknown. */
    val ifa: String = "",
    val ifaType: String = "",
    val lat: Boolean = false,
    val child: Boolean = false,
    val underAge: Boolean = false,
    val muted: Boolean = false,
    /** The video being played, as the app named it (Ad Manager's `vid`), or "". */
    val videoId: String = "",
    /** The app's package, for Google's app URL. */
    val pkg: String = "",
    /** The video's length (Ad Manager's `vid_d`, in seconds), 0 when unknown or live. */
    val contentMs: Long = 0,
    /** The app's cue points for Ad Manager's ad rules (`allcues`, in milliseconds), empty when none. */
    val cuesMs: List<Long> = emptyList(),
)

internal object TvParser {
    private val NAME = Regex("^[a-z0-9_]{1,40}$")
    private val KV = Regex("^[a-z0-9_]{1,20}$")
    private val SIZE = Regex("^[0-9]{2,4}x[0-9]{2,4}$")
    private val CMSID = Regex("^[0-9]{1,20}$")
    private val VID = Regex("^[A-Za-z0-9_.:-]{1,100}$")
    /** The most seconds of ads one break may hold (Roku's limit for a pod, kept everywhere). */
    const val BREAK_MAX_SEC = 120

    /** The TV block, or null when there is none or nothing in it is usable. */
    fun parse(b: JSONObject?): TvSettings? {
        b ?: return null
        val vast = b.optString("vast")
        if (!vast.startsWith("https://") || vast.length > 200 || vast.any { it.isWhitespace() || it == '?' || it == '#' }) return null
        val pls = LinkedHashMap<String, TvPlacement>()
        val pj = b.optJSONObject("placements") ?: return null
        pj.keys().forEach { name ->
            val p = pj.optJSONObject(name) ?: return@forEach
            if (!NAME.matches(name)) return@forEach
            placement(name, p)?.let { pls[name] = it }
        }
        if (pls.isEmpty()) return null
        return TvSettings(vast, b.optString("msid").take(100).trim(), b.optString("an").take(80).trim(),
            b.optString("url").takeIf { it.startsWith("https://") && it.length <= 300 && it.none(Char::isWhitespace) } ?: "", pls)
    }

    private fun placement(name: String, p: JSONObject): TvPlacement? {
        val type = p.optString("type")
        if (type != TvPlacement.TYPE_INSTREAM && type != TvPlacement.TYPE_BREAK) return null
        val unit = p.optString("unit")
        if (!unit.startsWith("/") || unit.length > 250 || unit.any { it.isWhitespace() || it == '&' || it == '?' || it == '#' }) return null
        val adMax = p.optInt("adMaxSec", 30).coerceIn(5, 60)
        val ads = p.optInt("ads", 1).coerceIn(1, 10).coerceAtMost((BREAK_MAX_SEC / adMax).coerceAtLeast(1))
        val mid = p.optInt("midEverySec", 0).let { if (it <= 0) 0 else it.coerceIn(30, 7200) }
        val c = p.optJSONObject("cap") ?: JSONObject()
        val kv = LinkedHashMap<String, String>()
        p.optJSONObject("kv")?.let { k -> k.keys().forEach { key -> if (KV.matches(key) && kv.size < 20) kv[key] = k.optString(key).take(40) } }
        val instream = type == TvPlacement.TYPE_INSTREAM
        return TvPlacement(
            name = name, type = type, on = p.optBoolean("on", false), unit = unit,
            size = p.optString("size").takeIf { SIZE.matches(it) } ?: "640x480",
            rules = instream && p.optBoolean("rules", false),
            preroll = instream && p.optBoolean("preroll", true),
            midEverySec = if (instream) mid else 0,
            postroll = instream && p.optBoolean("postroll", false),
            ads = ads, adMaxSec = adMax,
            cap = Cap(
                minIntervalSec = c.optInt("minIntervalSec", 0).coerceIn(0, 86400),
                maxPerSession = c.optInt("maxPerSession", 0).coerceIn(0, 1000),
                maxPerHour = c.optInt("maxPerHour", 0).coerceIn(0, 1000),
                maxPerDay = c.optInt("maxPerDay", 0).coerceIn(0, 10000),
                graceSec = c.optInt("graceSec", 0).coerceIn(0, 3600),
                graceSessions = c.optInt("graceSessions", 0).coerceIn(0, 100),
            ),
            kv = kv,
            cmsid = p.optString("cmsid").takeIf { CMSID.matches(it) } ?: "",
            vid = p.optString("vid").takeIf { VID.matches(it) } ?: "",
        )
    }

    /** A video ID the app gave, or "" when it is not one Ad Manager takes. */
    fun cleanVideoId(v: String): String = v.trim().takeIf { VID.matches(it) } ?: ""
}

/** Ad Manager's VAST ad tag addresses (Google's "VAST ad tag URL parameters", connected TV list). */
internal object TvVast {
    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun custParams(kv: Map<String, String>): String = kv.entries.joinToString("&") { (k, v) -> k + "=" + enc(v) }

    /** What every request carries: the unit, the size, the device, the app, the user's choices, the key-values. */
    private fun common(s: TvSettings, p: TvPlacement, r: TvRequest): LinkedHashMap<String, String> {
        val q = LinkedHashMap<String, String>()
        q["iu"] = p.unit
        q["sz"] = p.size
        q["gdfp_req"] = "1"
        q["env"] = "vp"
        q["unviewed_position_start"] = "1"
        q["correlator"] = r.correlator.toString()
        q["plcmt"] = if (p.isBreak) "2" else "1"   // in-stream, or "accompanying content" for a break on its own
        q["dth"] = "5"                             // connected TV
        q["vpa"] = "auto"
        q["vpmute"] = if (r.muted) "1" else "0"
        q["max_ad_duration"] = (p.adMaxSec * 1000).toString()
        val msid = s.msid.ifEmpty { r.pkg }
        if (msid.isNotEmpty()) q["msid"] = msid
        if (s.an.isNotEmpty()) q["an"] = s.an
        if (r.pkg.isNotEmpty()) q["url"] = "https://" + r.pkg + ".adsenseformobileapps.com/"
        if (s.storeUrl.isNotEmpty()) q["description_url"] = s.storeUrl
        // the user's choices: an app directed at children or an under-age user carries no device ID at all
        when {
            r.child -> q["tfat"] = "1"
            r.underAge -> q["tfat"] = "2"
            r.ifa.isNotEmpty() && r.ifaType.isNotEmpty() -> { q["rdid"] = r.ifa; q["idtype"] = r.ifaType; q["is_lat"] = if (r.lat) "1" else "0" }
        }
        val vid = r.videoId.ifEmpty { p.vid }
        if (p.cmsid.isNotEmpty() && vid.isNotEmpty()) { q["cmsid"] = p.cmsid; q["vid"] = vid }
        // the video's length: Ad Manager's ad rules need it for mid-rolls (content not ingested), programmatic buyers use it
        if (r.contentMs >= 1000) q["vid_d"] = ((r.contentMs + 500) / 1000).toString()
        val kv = LinkedHashMap(r.kv).apply { putAll(p.kv) }
        if (kv.isNotEmpty()) q["cust_params"] = custParams(kv)
        return q
    }

    private fun url(s: TvSettings, q: Map<String, String>): String = s.vast + "?" + q.entries.joinToString("&") { (k, v) -> k + "=" + enc(v) }

    /** One ad of a break we plan ourselves: a single VAST ad, never Ad Manager's ad rules. */
    fun ad(s: TvSettings, p: TvPlacement, r: TvRequest, slot: TvSlot?): String {
        val q = common(s, p, r)
        q["ad_rule"] = "0"
        q["output"] = "xml_vast4"
        if (slot != null) {
            if (slot.vpos.isNotEmpty()) q["vpos"] = slot.vpos
            q["pod"] = slot.pod.toString()
            if (p.ads > 1) { q["ppos"] = slot.ppos.toString(); if (slot.last) q["lip"] = "1" }
            if (slot.mridx > 0) q["mridx"] = slot.mridx.toString()
        }
        return url(s, q)
    }

    /** Ad Manager's ad rules for one video: Ad Manager answers with the VMAP (its rules decide the breaks and pods). */
    fun rules(s: TvSettings, p: TvPlacement, r: TvRequest): String {
        val q = common(s, p, r)
        q.remove("max_ad_duration")   // the rules say how long
        q["ad_rule"] = "1"
        q["output"] = "xml_vmap1"
        // the app's cue points, for rules that place mid-rolls at cue points (time-based rules ignore them)
        if (r.cuesMs.isNotEmpty()) q["allcues"] = r.cuesMs.joinToString(",")
        return url(s, q)
    }
}

/** The VMAP for the breaks we plan ourselves (IAB VMAP 1.0, as Google's IMA SDK reads it). */
internal object TvVmap {
    /** No mid-roll in a video's last seconds (the post-roll's place) or its first. */
    private const val EDGE_MS = 30_000L
    /** When the video's length is unknown, mid-rolls are planned for this long. */
    private const val UNKNOWN_LENGTH_MS = 6 * 3_600_000L
    private const val MAX_MIDROLLS = 50

    /** Where the mid-rolls go: at the platform's spacing, or at the first of the app's cue points after each spacing. */
    fun midrolls(p: TvPlacement, contentMs: Long, cuePointsMs: LongArray, live: Boolean): List<Long> {
        if (p.midEverySec <= 0 || live) return emptyList()
        val every = p.midEverySec * 1000L
        val end = if (contentMs > 0) contentMs - EDGE_MS else UNKNOWN_LENGTH_MS
        val out = ArrayList<Long>()
        if (cuePointsMs.isNotEmpty()) {
            var last = 0L
            for (c in cuePointsMs.filter { it >= EDGE_MS && it <= end }.sorted().distinct()) {
                if (c - last >= every) { out.add(c); last = c }
                if (out.size >= MAX_MIDROLLS) break
            }
        } else {
            var t = every
            while (t <= end && out.size < MAX_MIDROLLS) { out.add(t); t += every }
        }
        return out
    }

    fun offset(ms: Long): String {
        val h = ms / 3_600_000; val m = (ms / 60_000) % 60; val s = (ms / 1000) % 60; val milli = ms % 1000
        return String.format(java.util.Locale.US, "%02d:%02d:%02d.%03d", h, m, s, milli)
    }

    private fun cdata(s: String) = "<![CDATA[" + s.replace("]]>", "]]]]><![CDATA[>") + "]]>"

    /** One break's ads: a single ad tag, or a pod of wrappers (one Ad Manager request per position). */
    private fun source(s: TvSettings, p: TvPlacement, r: TvRequest, id: String, vpos: String, pod: Int, mridx: Int): String {
        val sb = StringBuilder()
        sb.append("<vmap:AdSource id=\"").append(id).append("-ads\" allowMultipleAds=\"true\" followRedirects=\"true\">")
        if (p.ads == 1) {
            sb.append("<vmap:AdTagURI templateType=\"vast3\">").append(cdata(TvVast.ad(s, p, r, TvSlot(vpos, pod, 1, true, mridx)))).append("</vmap:AdTagURI>")
        } else {
            sb.append("<vmap:VASTAdData><VAST version=\"3.0\">")
            for (i in 1..p.ads) {
                sb.append("<Ad id=\"").append(id).append('-').append(i).append("\" sequence=\"").append(i).append("\">")
                    .append("<Wrapper followAdditionalWrappers=\"true\" allowMultipleAds=\"false\" fallbackOnNoAd=\"true\">")
                    .append("<AdSystem>VisionForgeX</AdSystem>")
                    .append("<VASTAdTagURI>").append(cdata(TvVast.ad(s, p, r, TvSlot(vpos, pod, i, i == p.ads, mridx)))).append("</VASTAdTagURI>")
                    .append("</Wrapper></Ad>")
            }
            sb.append("</VAST></vmap:VASTAdData>")
        }
        return sb.append("</vmap:AdSource>").toString()
    }

    private fun adBreak(offset: String, id: String, source: String) =
        "<vmap:AdBreak timeOffset=\"$offset\" breakType=\"linear\" breakId=\"$id\">$source</vmap:AdBreak>"

    /** The breaks of one video, or null when the placement plans none. */
    fun forVideo(s: TvSettings, p: TvPlacement, r: TvRequest, contentMs: Long, cuePointsMs: LongArray, live: Boolean): String? {
        val breaks = ArrayList<String>()
        var pod = 0
        if (p.preroll) { pod++; breaks.add(adBreak("start", "preroll", source(s, p, r, "preroll", "preroll", pod, 0))) }
        midrolls(p, contentMs, cuePointsMs, live).forEachIndexed { i, at ->
            pod++
            breaks.add(adBreak(offset(at), "midroll-${i + 1}", source(s, p, r, "midroll-${i + 1}", "midroll", pod, i + 1)))
        }
        if (p.postroll && !live) { pod++; breaks.add(adBreak("end", "postroll", source(s, p, r, "postroll", "postroll", pod, 0))) }
        if (breaks.isEmpty()) return null
        return wrap(breaks)
    }

    /** A break on its own: one break at the start of a silent moment. */
    fun forBreak(s: TvSettings, p: TvPlacement, r: TvRequest): String =
        wrap(listOf(adBreak("start", "break", source(s, p, r, "break", "", 1, 0))))

    private fun wrap(breaks: List<String>) =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><vmap:VMAP xmlns:vmap=\"http://www.iab.net/videosuite/vmap\" version=\"1.0\">" +
            breaks.joinToString("") + "</vmap:VMAP>"
}

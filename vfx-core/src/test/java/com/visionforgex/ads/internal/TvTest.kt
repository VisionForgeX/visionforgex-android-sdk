package com.visionforgex.ads.internal

import com.visionforgex.ads.VfxFormat
import com.visionforgex.ads.VfxOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Element
import java.net.URI
import java.net.URLDecoder
import javax.xml.parsers.DocumentBuilderFactory

/** TV (SDK 1.9.0): the settings, Ad Manager's VAST addresses, the VMAP of the breaks, and the answers vfx-tv gets. */
@RunWith(RobolectricTestRunner::class)
class TvTest {
    private val tvBlock = """{"vast":"https://pubads.g.doubleclick.net/gampad/ads","msid":"B0TESTFIRE","an":"Example TV","url":"https://www.amazon.com/dp/B0TESTFIRE",
      "placements":{
        "movies":{"type":"instream","on":true,"unit":"/21000000001/vfxa-ftv-b0testfire-tv","size":"640x480","preroll":true,"midEverySec":600,"postroll":true,"ads":3,"adMaxSec":30,"kv":{"genre":"drama"}},
        "single":{"type":"instream","on":true,"unit":"/21000000001/single","preroll":true,"midEverySec":0,"postroll":false,"ads":1},
        "ruled":{"type":"instream","on":true,"rules":true,"unit":"/21000000001/ruled","cmsid":"496","vid":"short_onecue"},
        "levels":{"type":"break","on":true,"unit":"/21000000001/vfxa-ftv-b0testfire-tvbreak","ads":2,"adMaxSec":30,"cap":{"minIntervalSec":300,"maxPerHour":2}},
        "off":{"type":"break","on":false,"unit":"/21000000001/off"},
        "Bad Name":{"type":"break","on":true,"unit":"/1/x"},
        "badtype":{"type":"banner","on":true,"unit":"/1/x"},
        "badunit":{"type":"break","on":true,"unit":"no-slash"}
      }}"""

    private fun settings(tv: String = tvBlock, extra: String = ""): Config = ConfigParser.parse(
        """{"v":1,"ttl":3600,"app":{"enabled":true,"test":false,"reason":""},"global":{"fullGapSec":30},"consent":{"ump":false,"child":false,"underAge":false},
        "events":{"on":true,"url":"https://apps.visionforgex.com/sdk/v1/events.php"},"kv":{"vfx_app":"b0testfire"},"ab":"e3:b","placements":{}$extra,"tv":$tv}""")!!

    private fun query(url: String): Map<String, String> = URI(url).rawQuery.split('&').associate {
        val i = it.indexOf('='); URLDecoder.decode(it.substring(0, i), "UTF-8") to URLDecoder.decode(it.substring(i + 1), "UTF-8")
    }

    private fun xml(s: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(s.byteInputStream())

    // ------------------------------------------------------------------ the settings

    @Test fun theTvBlockIsReadAndKeptWithinBounds() {
        val tv = settings().tv!!
        assertEquals("B0TESTFIRE", tv.msid)
        assertEquals(setOf("movies", "single", "ruled", "levels", "off"), tv.placements.keys)
        val m = tv.placements["movies"]!!
        assertEquals("instream", m.type); assertEquals("tv_instream", m.wire)
        assertEquals(600, m.midEverySec); assertTrue(m.postroll)
        assertEquals("ads × length never passes the 120 s a break may last", 3, m.ads)
        val l = tv.placements["levels"]!!
        assertTrue(l.isBreak); assertEquals("tv_break", l.wire)
        assertFalse("a break on its own has no pre/mid/post", l.preroll || l.postroll || l.midEverySec > 0)
        assertEquals(300, l.cap.minIntervalSec)
        assertTrue(tv.placements["ruled"]!!.rules)
        // out of range: clamped
        val t = settings("""{"vast":"https://x.test/ads","placements":{"p":{"type":"instream","on":true,"unit":"/1/p","midEverySec":5,"ads":50,"adMaxSec":60,"size":"big"}}}""").tv!!.placements["p"]!!
        assertEquals(30, t.midEverySec)
        assertEquals("120 s / 60 s", 2, t.ads)
        assertEquals("640x480", t.size)
    }

    @Test fun googlesDemoSettingsHaveTheTvPlacements() {
        val tv = ConfigParser.parse(VfxOptions.GOOGLE_DEMO_SETTINGS)!!.tv!!
        assertEquals(setOf("tv_movie", "tv_rules", "tv_break"), tv.placements.keys)
        assertEquals(2, tv.placements["tv_movie"]!!.ads)
        assertEquals("/21775744923/external/vmap_ad_samples", tv.placements["tv_movie"]!!.unit)
        assertEquals(mapOf("sample_ar" to "premidpost"), tv.placements["tv_movie"]!!.kv)
        assertTrue(tv.placements["tv_rules"]!!.rules)
        assertEquals("496", tv.placements["tv_rules"]!!.cmsid)
        assertTrue(tv.placements["tv_break"]!!.isBreak)
    }

    @Test fun noUsableTvBlockMeansNoTv() {
        assertNull(settings("""{"vast":"http://insecure.test/ads","placements":{"p":{"type":"break","on":true,"unit":"/1/p"}}}""").tv)
        assertNull(settings("""{"vast":"https://x.test/ads","placements":{}}""").tv)
        assertNull(ConfigParser.parse("""{"v":1,"app":{"enabled":true},"placements":{}}""")!!.tv)
    }

    // ------------------------------------------------------------------ Ad Manager's addresses

    private fun req(child: Boolean = false, underAge: Boolean = false, ifa: String = "6f1c3b0e-2d4a-4c5b-9e7f-0a1b2c3d4e5f", lat: Boolean = false) =
        TvRequest(kv = linkedMapOf("vfx_app" to "b0testfire", "vfx_pl" to "movies"), correlator = 4242, ifa = ifa, ifaType = "afai", lat = lat,
            child = child, underAge = underAge, videoId = "ep-104", pkg = "com.example.tv")

    @Test fun anAdRequestCarriesWhatGoogleAsksOfConnectedTv() {
        val tv = settings().tv!!
        val q = query(TvVast.ad(tv, tv.placements["movies"]!!, req(), TvSlot("midroll", 2, 3, true, 1)))
        assertEquals("/21000000001/vfxa-ftv-b0testfire-tv", q["iu"])
        assertEquals("640x480", q["sz"])
        assertEquals("0", q["ad_rule"]); assertEquals("xml_vast4", q["output"]); assertEquals("1", q["gdfp_req"]); assertEquals("vp", q["env"])
        assertEquals("1", q["plcmt"]); assertEquals("5", q["dth"]); assertEquals("auto", q["vpa"]); assertEquals("0", q["vpmute"])
        assertEquals("midroll", q["vpos"]); assertEquals("2", q["pod"]); assertEquals("3", q["ppos"]); assertEquals("1", q["lip"]); assertEquals("1", q["mridx"])
        assertEquals("30000", q["max_ad_duration"])
        assertEquals("4242", q["correlator"])
        assertEquals("B0TESTFIRE", q["msid"]); assertEquals("Example TV", q["an"])
        assertEquals("https://com.example.tv.adsenseformobileapps.com/", q["url"])
        assertEquals("https://www.amazon.com/dp/B0TESTFIRE", q["description_url"])
        assertEquals("6f1c3b0e-2d4a-4c5b-9e7f-0a1b2c3d4e5f", q["rdid"]); assertEquals("afai", q["idtype"]); assertEquals("0", q["is_lat"])
        assertEquals("vfx_app=b0testfire&vfx_pl=movies&genre=drama", q["cust_params"])
        assertNull("no content source on this placement", q["cmsid"])
    }

    @Test fun childrenAndUnderAgeUsersCarryNoDeviceId() {
        val tv = settings().tv!!
        val p = tv.placements["movies"]!!
        val c = query(TvVast.ad(tv, p, req(child = true), null))
        assertEquals("1", c["tfat"]); assertNull(c["rdid"]); assertNull(c["idtype"]); assertNull(c["is_lat"])
        val u = query(TvVast.ad(tv, p, req(underAge = true), null))
        assertEquals("2", u["tfat"]); assertNull(u["rdid"])
        val lat = query(TvVast.ad(tv, p, req(lat = true), null))
        assertEquals("the limit-ad-tracking choice goes with the ID", "1", lat["is_lat"])
        val none = query(TvVast.ad(tv, p, req(ifa = ""), null))
        assertNull(none["rdid"]); assertNull(none["idtype"])
    }

    @Test fun aSingleAdBreakHasNoPodPositionAndABreakOnItsOwnIsNotInStream() {
        val tv = settings().tv!!
        val s = query(TvVast.ad(tv, tv.placements["single"]!!, req(), TvSlot("preroll", 1, 1, true, 0)))
        assertEquals("preroll", s["vpos"]); assertNull(s["ppos"]); assertNull(s["lip"]); assertNull(s["mridx"])
        val b = query(TvVast.ad(tv, tv.placements["levels"]!!, req(), TvSlot("", 1, 1, false, 0)))
        assertEquals("accompanying content", "2", b["plcmt"]); assertNull(b["vpos"])
    }

    @Test fun adManagersAdRulesAskForTheVmap() {
        val tv = settings().tv!!
        val q = query(TvVast.rules(tv, tv.placements["ruled"]!!, req()))
        assertEquals("1", q["ad_rule"]); assertEquals("xml_vmap1", q["output"])
        assertNull("the ad server adds the position", q["vpos"]); assertNull(q["pod"]); assertNull(q["max_ad_duration"])
        assertEquals("496", q["cmsid"]); assertEquals("the app's video ID wins over the placement's", "ep-104", q["vid"])
    }

    @Test fun theVideosLengthAndTheAppsCuePointsGoToAdManager() {
        val tv = settings().tv!!
        val p = tv.placements["movies"]!!
        // the length, in whole seconds, on every request of the video; none when it is unknown
        assertEquals("2640", query(TvVast.ad(tv, p, req().copy(contentMs = 2_640_400), TvSlot("preroll", 1, 1, false, 0)))["vid_d"])
        assertNull(query(TvVast.ad(tv, p, req(), null))["vid_d"])
        // Ad Manager's ad rules: the length (its mid-rolls need it) and the app's cue points, inside the video, in order, once
        val env = FakeTvEnv(settings())
        val sdk = SdkTv(env)
        val r = query(sdk.instream("ruled", 1_800_000L, longArrayOf(900_000, 300_000, 300_000, 2_000_000, -5), "", false).url!!)
        assertEquals("1800", r["vid_d"]); assertEquals("300000,900000", r["allcues"])
        // a live stream has neither; the breaks we plan carry the length, never the cue points (we place those ourselves)
        val live = query(sdk.instream("ruled", 1_800_000L, longArrayOf(900_000), "", true).url!!)
        assertNull(live["vid_d"]); assertNull(live["allcues"])
        val ours = sdk.instream("movies", 1_300_000L, longArrayOf(610_000), "", false).vmap!!
        assertTrue(ours.contains("vid_d=1300")); assertFalse(ours.contains("allcues"))
        assertFalse("unknown length", sdk.instream("movies", 0L, LongArray(0), "", false).vmap!!.contains("vid_d"))
    }

    // ------------------------------------------------------------------ the breaks

    @Test fun midrollsKeepThePlatformsSpacingAndTheVideosEdges() {
        val p = settings().tv!!.placements["movies"]!!   // every 600 s
        assertEquals(listOf(600_000L, 1_200_000L, 1_800_000L), TvVmap.midrolls(p, 2_400_000L, LongArray(0), false))   // 40 min: none in the last 30 s
        assertEquals(emptyList<Long>(), TvVmap.midrolls(p, 2_400_000L, LongArray(0), true))
        // the app's cue points: the first one after each spacing, none in the last 30 s
        val cues = longArrayOf(200_000, 610_000, 700_000, 1_250_000, 2_390_000)
        assertEquals(listOf(610_000L, 1_250_000L), TvVmap.midrolls(p, 2_400_000L, cues, false))
        // unknown length: planned for six hours, at most 50
        assertEquals(36, TvVmap.midrolls(p, 0L, LongArray(0), false).size)
        assertEquals("00:10:00.000", TvVmap.offset(600_000)); assertEquals("01:02:03.004", TvVmap.offset(3_723_004))
    }

    @Test fun theVmapHoldsAPreMidAndPostRollWithAPodOfWrappers() {
        val tv = settings().tv!!
        val doc = xml(TvVmap.forVideo(tv, tv.placements["movies"]!!, req(), 1_300_000L, LongArray(0), false)!!)
        val vmapNs = "http://www.iab.net/videosuite/vmap"
        val breaks = doc.getElementsByTagNameNS(vmapNs, "AdBreak")
        assertEquals(4, breaks.length)   // pre, 10:00, 20:00, post
        assertEquals(listOf("start", "00:10:00.000", "00:20:00.000", "end"), (0 until breaks.length).map { (breaks.item(it) as Element).getAttribute("timeOffset") })
        // each break: a VAST 3 pod of three wrappers, positions 1..3, the last marked
        val pre = breaks.item(0) as Element
        val ads = pre.getElementsByTagName("Ad")
        assertEquals(3, ads.length)
        assertEquals("3", (ads.item(2) as Element).getAttribute("sequence"))
        val third = query((ads.item(2) as Element).getElementsByTagName("VASTAdTagURI").item(0).textContent.trim())
        assertEquals("3", third["ppos"]); assertEquals("1", third["lip"]); assertEquals("preroll", third["vpos"]); assertEquals("1", third["pod"])
        val mid = query(((breaks.item(2) as Element).getElementsByTagName("VASTAdTagURI").item(0)).textContent.trim())
        assertEquals("midroll", mid["vpos"]); assertEquals("3", mid["pod"]); assertEquals("2", mid["mridx"])
    }

    @Test fun aSingleAdBreakIsAnAdTagAndABreakOnItsOwnIsOneBreak() {
        val tv = settings().tv!!
        val doc = xml(TvVmap.forVideo(tv, tv.placements["single"]!!, req(), 0L, LongArray(0), false)!!)
        val vmapNs = "http://www.iab.net/videosuite/vmap"
        assertEquals(1, doc.getElementsByTagNameNS(vmapNs, "AdBreak").length)
        val tag = doc.getElementsByTagNameNS(vmapNs, "AdTagURI")
        assertEquals(1, tag.length)
        assertEquals("/21000000001/single", query(tag.item(0).textContent.trim())["iu"])
        val b = xml(TvVmap.forBreak(tv, tv.placements["levels"]!!, req()))
        assertEquals("start", (b.getElementsByTagNameNS(vmapNs, "AdBreak").item(0) as Element).getAttribute("timeOffset"))
        assertEquals(2, b.getElementsByTagName("Ad").length)
        // no breaks at all: nothing to play
        val none = settings("""{"vast":"https://x.test/ads","placements":{"p":{"type":"instream","on":true,"unit":"/1/p","preroll":false,"midEverySec":0,"postroll":false}}}""").tv!!
        assertNull(TvVmap.forVideo(none, none.placements["p"]!!, req(), 0L, LongArray(0), false))
    }

    // ------------------------------------------------------------------ what vfx-tv is told

    private class FakeTvEnv(var c: Config?) : TvEnv {
        var can = true
        var front = true
        val sent = ArrayList<String>()
        val store = MapStore()
        var t = 1_000_000_000L
        override val pacer = Pacer(store, { t })
        override fun config(): Config? = c
        override fun canRequest(): Boolean = can
        override fun inForeground(): Boolean = front
        override fun baseKeyValues(): Map<String, String> = linkedMapOf("vfx_app" to "b0testfire", "vfx_ab" to "e3_b")
        override fun tvEvent(type: String, placement: String, format: String, fields: Map<String, Any?>) { sent.add("$type $placement $format $fields") }
        override fun deviceId(): TvDeviceId? = TvDeviceId("6f1c3b0e-2d4a-4c5b-9e7f-0a1b2c3d4e5f", "afai", false)
        override fun muted(): Boolean = false
        override fun packageName(): String = "com.example.tv"
        override fun random(): Long = 77
    }

    @Test fun theAnswersSayWhyThereAreNoAds() {
        val env = FakeTvEnv(null)
        val tv = SdkTv(env)
        assertEquals("no settings", tv.instream("movies", 0, LongArray(0), "", false).reason)
        env.c = settings()
        assertEquals("unknown placement", tv.instream("nope", 0, LongArray(0), "", false).reason)
        assertEquals("a break placement", tv.instream("levels", 0, LongArray(0), "", false).reason)
        assertEquals("off", tv.standalone("off").reason)
        env.can = false
        assertEquals("consent", tv.instream("movies", 0, LongArray(0), "", false).reason)
        env.can = true; env.front = false
        assertEquals("background", tv.instream("movies", 0, LongArray(0), "", false).reason)
        env.front = true
        val a = tv.instream("movies", 1_300_000L, LongArray(0), "ep-1", false)
        assertTrue(a.hasAds); assertNotNull(a.vmap); assertNull(a.url); assertEquals(3, a.ads); assertEquals("tv_instream", a.format)
        assertTrue("the key-values of every request and the placement", a.vmap!!.contains("vfx_ab%3De3_b") && a.vmap!!.contains("vfx_pl%3Dmovies"))
        val r = tv.instream("ruled", 0, LongArray(0), "", false)
        assertNull(r.vmap); assertTrue(r.url!!.contains("ad_rule=1"))
        env.c = settings().copy(enabled = false)
        assertEquals("disabled", tv.instream("movies", 0, LongArray(0), "", false).reason)
    }

    @Test fun aBreakOnItsOwnKeepsItsPacingAndTheAppsGap() {
        val env = FakeTvEnv(settings())
        val tv = SdkTv(env)
        val first = tv.standalone("levels")
        assertTrue(first.hasAds); assertEquals("tv_break", first.format)
        tv.breakShown("levels")
        val again = tv.standalone("levels")
        assertFalse(again.hasAds)
        assertTrue(again.reason, again.reason.startsWith("capped: "))
        assertTrue(env.sent.any { it.startsWith("capped levels tv_break") })
        // it counts as the app's last full-screen ad: a phone interstitial waits the gap too
        val phone = Placement("level_complete", VfxFormat.INTERSTITIAL, true, "/1/i", true, 55, 0, Cap(), Retry(), Floors(), "", "medium", false)
        assertEquals("gap", env.pacer.check(phone, 30))
        // events go out with the placement's TV format
        tv.event("movies", "show", mapOf("pos" to "pre"))
        assertTrue(env.sent.last().startsWith("show movies tv_instream"))
    }
}

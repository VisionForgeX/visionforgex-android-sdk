package com.visionforgex.ads.internal

import android.app.Activity
import android.net.Uri
import android.os.Looper
import android.view.ViewGroup
import com.visionforgex.ads.engine.EngineCustomNativeAd
import com.visionforgex.ads.engine.EngineNativeAd
import com.visionforgex.ads.engine.NativeListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** 1.8.0: Prebid native: the settings, the bid, the request to Google, the custom ad, the drawn ad and what it reports. */
@RunWith(RobolectricTestRunner::class)
class PrebidNativeTest {
    private val placements = """{"v":1,"ttl":3600,"app":{"enabled":true},"placements":{
        "nat":{"format":"native","on":true,"unit":"/1/n","template":"medium","prebid":{"imp":"vfx-a1-native"}},
        "plain_nat":{"format":"native","on":true,"unit":"/1/pn"}}"""
    private val block = """"prebid":{"url":"https://pbs.example.com/openrtb2/auction","request":"vfx-a1","nativeFormat":"12583815"}"""
    private fun cfg(prebid: String? = block) = ConfigParser.parse(placements + (if (prebid != null) ",$prebid}" else "}"))!!

    private val adm = """{"ver":"1.2","assets":[
        {"id":1,"title":{"text":"A game worth playing"}},
        {"id":2,"img":{"url":"https://cdn.example.com/main.jpg","w":1200,"h":627}},
        {"id":3,"img":{"url":"https://cdn.example.com/icon.png","w":100,"h":100}},
        {"id":4,"data":{"value":"Build, trade and win with friends."}},
        {"id":5,"data":{"value":"Example Games"}},
        {"id":6,"data":{"value":"Install"}}],
        "link":{"url":"https://click.example.com/c?x=1","clicktrackers":["https://t.example.com/click"]},
        "imptrackers":["https://t.example.com/imp"],
        "eventtrackers":[{"event":1,"method":1,"url":"https://t.example.com/ev-img"},{"event":1,"method":2,"url":"https://t.example.com/ev.js"}],
        "privacy":"https://privacy.example.com/"}"""

    private fun win(markup: String = adm, exp: Long = 0) = Prebid.Result("bid", mapOf("hb_pb" to "2.50", "hb_bidder" to "appnexus", "hb_format" to "native"), 2_500_000, 120, markup, exp)

    class FakeCustom(override val formatId: String, private val flag: String?) : EngineCustomNativeAd {
        var impressions = 0
        val clicks = ArrayList<String>()
        var destroyed = false
        override fun text(asset: String): String? = if (asset == "isPrebid") flag else null
        override fun recordImpression() { impressions++ }
        override fun performClick(asset: String) { clicks.add(asset) }
        override fun destroy() { destroyed = true }
    }

    // ------------------------------------------------------------ the settings

    @Test fun theFormatIsReadAndOnlyDigitsAreKept() {
        assertEquals("12583815", cfg().prebid!!.nativeFormat)
        assertEquals("", cfg(""""prebid":{"url":"https://x/y","request":"r","nativeFormat":"12 OR 1"}""").prebid!!.nativeFormat)
        assertEquals("", cfg(""""prebid":{"url":"https://x/y","request":"r"}""").prebid!!.nativeFormat)
    }

    // ------------------------------------------------------------ the answer and the bid

    @Test fun theWinningMarkupAndItsLifeComeWithTheAnswer() {
        val body = """{"id":"x","seatbid":[{"seat":"appnexus","bid":[{"id":"b","impid":"1","price":2.5,"exp":900,"adm":${org.json.JSONObject.quote(adm)},"ext":{"prebid":{"targeting":{"hb_pb":"2.50","hb_bidder":"appnexus"}}}}]}]}"""
        val r = Prebid.response(200, body, 80)
        assertEquals("bid", r.result); assertEquals(adm, r.adm); assertEquals(900L, r.expSec)
    }

    @Test fun aNativeBidIsReadByTheAssetIdsTheRequestAskedFor() {
        val b = NativeBid.parse(adm)!!
        assertEquals("A game worth playing", b.title); assertEquals("https://cdn.example.com/main.jpg", b.image); assertEquals("https://cdn.example.com/icon.png", b.icon)
        assertEquals("Build, trade and win with friends.", b.body); assertEquals("Example Games", b.sponsor); assertEquals("Install", b.cta)
        assertEquals("https://click.example.com/c?x=1", b.click); assertEquals(listOf("https://t.example.com/click"), b.clickTrackers)
        assertEquals("image pixels only: the impression trackers and the image event tracker, never a script", listOf("https://t.example.com/imp", "https://t.example.com/ev-img"), b.impTrackers)
        assertEquals("https://privacy.example.com/", b.privacy)
    }

    @Test fun theOlderWrappedFormIsReadToo() {
        assertEquals("A game worth playing", NativeBid.parse("""{"native":$adm}""")!!.title)
    }

    @Test fun aBidWithoutTitleOrMainImageOverHttpsIsNotDrawn() {
        assertNull(NativeBid.parse(adm.replace("A game worth playing", " ")))
        assertNull(NativeBid.parse(adm.replace("https://cdn.example.com/main.jpg", "http://cdn.example.com/main.jpg")))
        assertNull(NativeBid.parse("""{"assets":[{"id":1,"title":{"text":"T"}}]}"""))
        assertNull(NativeBid.parse("<html>")); assertNull(NativeBid.parse(""))
    }

    @Test fun aClickGoesOnlyToTheWebOrAStore() {
        assertEquals("", NativeBid.parse(adm.replace("https://click.example.com/c?x=1", "intent://evil#Intent;end"))!!.click)
        assertEquals("", NativeBid.parse(adm.replace("https://click.example.com/c?x=1", "javascript:alert(1)"))!!.click)
        assertEquals("market://details?id=com.example", NativeBid.parse(adm.replace("https://click.example.com/c?x=1", "market://details?id=com.example"))!!.click)
        assertEquals("an icon over http is left out, the ad still drawn", "", NativeBid.parse(adm.replace("https://cdn.example.com/icon.png", "http://cdn.example.com/icon.png"))!!.icon)
    }

    @Test fun aCustomAdIsPrebidsOnlyWithTheFormatTheFlagAndABid() {
        assertNotNull(PrebidNativeAd.from(FakeCustom("12583815", "1"), "12583815", win(), 0))
        assertNull("another format", PrebidNativeAd.from(FakeCustom("999", "1"), "12583815", win(), 0))
        assertNull("no flag", PrebidNativeAd.from(FakeCustom("12583815", null), "12583815", win(), 0))
        assertNull("no bid", PrebidNativeAd.from(FakeCustom("12583815", "1"), "12583815", null, 0))
        assertNull("a bid that cannot be drawn", PrebidNativeAd.from(FakeCustom("12583815", "1"), "12583815", win("{}"), 0))
        assertEquals("30 minutes when the bidder says nothing", 1_800_000L, PrebidNativeAd.from(FakeCustom("12583815", "1"), "12583815", win(), 0)!!.expiresAt)
        assertEquals("never past an hour", 3_600_000L, PrebidNativeAd.from(FakeCustom("12583815", "1"), "12583815", win(exp = 86_400), 0)!!.expiresAt)
        assertEquals("Prebid (appnexus)", PrebidNativeAd.from(FakeCustom("12583815", "1"), "12583815", win(), 0)!!.source)
    }

    // ------------------------------------------------------------ the request to Google, and what comes back

    private fun rig(c: Config = cfg()): Pair<FakeEnv, NativeCache> { val env = FakeEnv(FakeEngine(), c); return env to NativeCache(env) }

    @Test fun withoutTheBlockNothingChanges() {
        val (env, cache) = rig(cfg(null))
        cache.load(env.cfg!!.placements["nat"]!!) {}
        assertTrue("no auction", env.prebidFullAsked.isEmpty())
        val r = env.engine.nativeRequests.single().request
        assertEquals("", r.customFormatId); assertEquals(mapOf("vfx_pl" to "nat"), r.keyValues)
    }

    @Test fun aPlacementWithoutAnImpIsNotBidFor() {
        val (env, cache) = rig()
        cache.load(env.cfg!!.placements["plain_nat"]!!) {}
        assertTrue(env.prebidFullAsked.isEmpty())
        assertEquals("", env.engine.nativeRequests.single().request.customFormatId)
    }

    @Test fun aBidGoesOnTheRequestWhichThenAcceptsThePrebidFormat() {
        val (env, cache) = rig()
        env.prebidFullAsk = { _, done -> done(win()) }
        var got: EngineNativeAd? = null
        cache.load(env.cfg!!.placements["nat"]!!) { got = it }
        val r = env.engine.nativeRequests.single()
        assertEquals("12583815", r.request.customFormatId)
        assertEquals("2.50", r.request.keyValues["hb_pb"]); assertEquals("native", r.request.keyValues["hb_format"]); assertEquals("nat", r.request.keyValues["vfx_pl"])
        val custom = FakeCustom("12583815", "1")
        r.cb.onCustomLoaded(custom)
        assertTrue("the SDK draws the bid", got is PrebidNativeAd)
        assertEquals("Prebid (appnexus)", env.events.last { it.first == "fill" }.second["src"])
        assertFalse(custom.destroyed)
    }

    @Test fun noBidMeansGoogleAloneAsBefore() {
        val (env, cache) = rig()
        env.prebidFullAsk = { _, done -> done(null) }
        cache.load(env.cfg!!.placements["nat"]!!) {}
        val r = env.engine.nativeRequests.single().request
        assertEquals("", r.customFormatId); assertNull(r.keyValues["hb_pb"])
    }

    @Test fun aCustomAdThatIsNotPrebidsIsDroppedAsNoFill() {
        val (env, cache) = rig()
        env.prebidFullAsk = { _, done -> done(win()) }
        var calls = 0; var got: EngineNativeAd? = null
        cache.load(env.cfg!!.placements["nat"]!!) { calls++; got = it }
        val custom = FakeCustom("12583815", null)
        env.engine.nativeRequests.single().cb.onCustomLoaded(custom)
        assertEquals(1, calls); assertNull(got); assertTrue(custom.destroyed)
        assertEquals("prebid-native", env.events.last { it.first == "nofill" }.second["err"])
    }

    @Test fun googleWinningOverTheBidIsDrawnAsAlways() {
        val (env, cache) = rig()
        env.prebidFullAsk = { _, done -> done(win()) }
        var got: EngineNativeAd? = null
        cache.load(env.cfg!!.placements["nat"]!!) { got = it }
        val google = object : EngineNativeAd { override val source = "Google AdMob"; override fun render(context: android.content.Context, template: String, listener: NativeListener) = android.view.View(context); override fun destroy() {} }
        env.engine.nativeRequests.single().cb.onLoaded(google)
        assertTrue(got === google)
    }

    @Test fun aWaitingPrebidAdIsThrownAwayWhenItsBidRunsOut() {
        val (env, cache) = rig()
        env.prebidFullAsk = { _, done -> done(win(exp = 600)) }
        val p = env.cfg!!.placements["nat"]!!.copy(preload = true, expiryMin = 59)
        cache.prefetch(p)
        val custom = FakeCustom("12583815", "1")
        env.engine.nativeRequests.single().cb.onCustomLoaded(custom)
        assertNotNull("ready at first", cache.take(p, peek = true))
        env.t += 601_000
        assertNull("its bid held for 10 minutes only", cache.take(p, peek = true))
        assertTrue(custom.destroyed)
    }

    // ------------------------------------------------------------ the drawn ad

    private class Counts : NativeListener {
        var impressions = 0; var clicks = 0; val paid = ArrayList<Triple<Long, String, String>>()
        override fun onImpression() { impressions++ }
        override fun onClicked() { clicks++ }
        override fun onPaid(valueMicros: Long, currency: String, precision: String) { paid.add(Triple(valueMicros, currency, precision)) }
    }

    @Test fun theImpressionIsCountedAfterOneSecondOnScreenOnceAndAdManagerIsTold() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val fired = ArrayList<String>()
        val custom = FakeCustom("12583815", "1")
        val ad = PrebidNativeAd(NativeBid.parse(adm)!!, custom, 2_500_000, "appnexus", Long.MAX_VALUE, fire = { fired.add(it) }, image = { _, _, done -> done(null) }, seen = { true })
        val l = Counts()
        val v = ad.render(activity, "medium", l)
        activity.setContentView(v)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900))
        assertEquals("not yet: under a second on screen", 0, l.impressions)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        assertEquals(1, l.impressions); assertEquals(1, custom.impressions)
        assertEquals(listOf("https://t.example.com/imp", "https://t.example.com/ev-img"), fired)
        assertEquals("the price per impression (the bid is a CPM)", listOf(Triple(2_500L, "USD", "ESTIMATED")), l.paid)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertEquals("once", 1, l.impressions); assertEquals(1, custom.impressions); assertEquals(2, fired.size)
    }

    @Test fun anAdThatIsNotSeenIsNotCounted() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val custom = FakeCustom("12583815", "1")
        val ad = PrebidNativeAd(NativeBid.parse(adm)!!, custom, 2_500_000, "appnexus", Long.MAX_VALUE, fire = {}, image = { _, _, done -> done(null) }, seen = { false })
        val l = Counts()
        activity.setContentView(ad.render(activity, "small", l))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertEquals(0, l.impressions); assertEquals(0, custom.impressions)
    }

    @Test fun aTapOpensTheLinkCallsTheClickTrackersAndTellsAdManager() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val fired = ArrayList<String>()
        val custom = FakeCustom("12583815", "1")
        val ad = PrebidNativeAd(NativeBid.parse(adm)!!, custom, 2_500_000, "appnexus", Long.MAX_VALUE, fire = { fired.add(it) }, image = { _, _, done -> done(null) }, seen = { false })
        val l = Counts()
        val v = ad.render(activity, "medium", l)
        activity.setContentView(v)
        assertTrue((v as ViewGroup).getChildAt(0).performClick())
        assertEquals(1, l.clicks); assertEquals(listOf("isPrebid"), custom.clicks); assertEquals(listOf("https://t.example.com/click"), fired)
        assertEquals(Uri.parse("https://click.example.com/c?x=1"), shadowOf(activity).nextStartedActivity.data)
    }

    @Test fun aDestroyedAdReportsNothing() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val custom = FakeCustom("12583815", "1")
        val ad = PrebidNativeAd(NativeBid.parse(adm)!!, custom, 2_500_000, "appnexus", Long.MAX_VALUE, fire = {}, image = { _, _, done -> done(null) }, seen = { true })
        val l = Counts()
        activity.setContentView(ad.render(activity, "medium", l))
        ad.destroy()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(0, l.impressions); assertTrue(custom.destroyed)
    }
}

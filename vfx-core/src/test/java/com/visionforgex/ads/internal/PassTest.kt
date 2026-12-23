package com.visionforgex.ads.internal

import android.app.Activity
import com.visionforgex.ads.VfxFormat
import com.visionforgex.ads.VfxShowListener
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.TimeZone

/** The ad-free pass (PROTOCOL.md, "pass"): the settings' block, the pass on the device, when to offer, and the slots it stops. */
@RunWith(RobolectricTestRunner::class)
class PassTest {
    private val block = """{"id":"p3","removes":["interstitial","app_open","banner","rewarded","video"],
        "watch":{"placement":"pass_reward","ads":2,"hours":24},"buy":{"product":"remove_ads_week","hours":168},
        "prompt":{"afterFull":3,"graceSessions":1,"everyHours":24,"maxPerDay":1,"title":"Play without ads","body":"Watch two short videos.","watchLabel":"Watch","buyLabel":"Remove ads","laterLabel":"Not now"}}"""
    private fun settings(json: String = block) = PassParser.parse(JSONObject(json))

    @Test fun readsTheBlock() {
        val s = settings()!!
        assertEquals("p3", s.id)
        assertEquals("rewarded and unknown formats are never removed", setOf(VfxFormat.INTERSTITIAL, VfxFormat.APP_OPEN, VfxFormat.BANNER), s.removes)
        assertEquals(PassWatch("pass_reward", 2, 24), s.watch)
        assertEquals(PassBuy("remove_ads_week", 168), s.buy)
        assertEquals(3, s.prompt.afterFull); assertEquals("Play without ads", s.prompt.title)
    }

    @Test fun anUnusableBlockIsNone() {
        assertNull("absent", PassParser.parse(null))
        assertNull("no id", settings("""{"removes":["banner"],"watch":{"placement":"r"}}"""))
        assertNull("nothing removed", settings("""{"id":"p1","removes":["rewarded"],"watch":{"placement":"r"}}"""))
        assertNull("no way to get it", settings("""{"id":"p1","removes":["banner"],"watch":{"placement":"Bad Name"},"buy":{"product":"has space"}}"""))
        val s = settings("""{"id":"p1","removes":["banner"],"watch":{"placement":"r","ads":99,"hours":0},"prompt":{"afterFull":-4,"title":"   "}}""")!!
        assertEquals("kept within bounds; an empty title gets the default", PassWatch("r", 5, 1), s.watch)
        assertEquals(0, s.prompt.afterFull); assertEquals("Enjoy the app without ads", s.prompt.title)
    }

    @Test fun theConfigCarriesIt() {
        val base = """{"v":1,"app":{"enabled":true},"placements":{}"""
        assertNull(ConfigParser.parse("$base}")!!.pass)
        assertEquals("p3", ConfigParser.parse("$base,\"pass\":$block}")!!.pass!!.id)
    }

    @Test fun aPassLastsItsHoursAndRemovesWhatItSaid() {
        var t = 1_800_000_000_000L
        val st = PassState(MapStore(), { t })
        val s = settings()
        assertFalse(st.active()); assertFalse(st.removes(VfxFormat.INTERSTITIAL, s))
        val end = st.grant(24, s)
        assertEquals(t + 24 * 3_600_000L, end)
        assertTrue(st.removes(VfxFormat.INTERSTITIAL, s)); assertTrue(st.removes(VfxFormat.BANNER, s))
        assertFalse("not a format the settings named", st.removes(VfxFormat.NATIVE, s))
        assertFalse("rewarded never", st.removes(VfxFormat.REWARDED, s))
        assertTrue("the formats it began with, even when the platform switches the offer off", st.removes(VfxFormat.APP_OPEN, null))
        assertEquals("granted again: longer, from its end", end + 2 * 3_600_000L, st.grant(2, s))
        t = end + 2 * 3_600_000L + 1
        assertFalse(st.active())
        assertTrue("over: \"ended\" once", st.takeEnded()); assertFalse(st.takeEnded())
        st.grant(0, s)
        assertEquals("0 hours: for good", PassState.FOREVER, st.until())
        st.clear(); assertFalse(st.active())
    }

    @Test fun offersOnlyWhenTheTimingSays() {
        var t = 1_800_000_000_000L
        val st = PassState(MapStore(), { t }, { TimeZone.getTimeZone("UTC") })
        val s = settings()!!
        st.follow(s)
        assertEquals("count", st.shouldOffer(s, 5, 2, false, true))
        assertEquals("grace", st.shouldOffer(s, 1, 3, false, true))
        assertNull(st.shouldOffer(s, 5, 3, false, true))
        st.recordOffer()
        assertEquals("session", st.shouldOffer(s, 5, 9, true, true))
        t += 3_600_000L
        assertEquals("every", st.shouldOffer(s, 6, 3, false, true))
        t += 24 * 3_600_000L
        assertNull(st.shouldOffer(s, 7, 3, false, true))
        assertEquals("watch only and no video ready: no way", "no_way", st.shouldOffer(s.copy(buy = null), 7, 3, false, false))
        assertNull("buying needs no video", st.shouldOffer(s, 7, 3, false, false))
        st.grant(24, s)
        assertEquals("active", st.shouldOffer(s, 7, 3, false, true))
        assertEquals("afterFull 0: only when the app asks", "app_only", PassState(MapStore(), { t }).shouldOffer(s.copy(prompt = s.prompt.copy(afterFull = 0)), 9, 9, false, true))
        assertEquals("no offer", "none", st.shouldOffer(null, 9, 9, false, true))
    }

    @Test fun aNewOfferStartsTheCountsAgain() {
        val t = 1_800_000_000_000L
        val st = PassState(MapStore(), { t })
        val s = settings()!!
        st.follow(s); st.recordOffer(); st.addWatched()
        assertEquals(1, st.watched())
        st.follow(s.copy(id = "p4"))
        assertEquals(0, st.watched())
        assertNull(st.shouldOffer(s.copy(id = "p4"), 5, 3, false, true))
    }

    @Test fun theSlotShowsNothingButRewardedWhileAPassLasts() {
        val engine = FakeEngine()
        val p = Placement("lv", VfxFormat.INTERSTITIAL, true, "/1/int", true, 55, 0, Cap(), Retry(3, 2, 64), Floors(), "", "", false)
        val env = FakeEnv(engine, Config(3600, true, false, "", 0, 1800, "warn", false, false, false, "", true, "https://x/e", 1.0, 20, 30, emptyMap(), "", mapOf(p.name to p)))
        env.pacer.startSession(5, env.t - 3_600_000)
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val s = FullScreenSlot("lv", env)
        s.load(); engine.requests[0].cb.onLoaded(engine.ad())
        env.blocked = setOf(VfxFormat.INTERSTITIAL)
        var why = ""
        s.show(act, object : VfxShowListener { override fun onNotShown(reason: String) { why = reason } })
        assertEquals("pass", why)
        assertEquals("capped", env.events.last().first); assertEquals("pass", env.events.last().second["why"])
        assertTrue("the ad waits for the pass to end", s.isReady())
        env.blocked = emptySet()
        s.show(act, null)
        engine.lastListener!!.onShown(); engine.lastListener!!.onDismissed()
        assertEquals("closing tells the SDK which format closed (the offer counts full-screen ads)", listOf(VfxFormat.INTERSTITIAL), env.closed)
    }
}

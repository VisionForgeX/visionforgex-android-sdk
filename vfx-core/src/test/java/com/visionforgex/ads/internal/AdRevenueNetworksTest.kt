package com.visionforgex.ads.internal

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.facebook.appevents.AppEventsLogger
import com.google.firebase.analytics.FirebaseAnalytics
import com.tiktok.TikTokBusinessSdk
import com.visionforgex.ads.VfxFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Ad revenue to Google Ads (Firebase), Meta and TikTok through their SDKs in the app, and the advertising ID's rules (1.4.0). */
@RunWith(RobolectricTestRunner::class)
class AdRevenueNetworksTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    @Before fun clear() { FirebaseAnalytics.names.clear(); FirebaseAnalytics.params.clear(); AppEventsLogger.names.clear(); AppEventsLogger.values.clear(); AppEventsLogger.params.clear(); TikTokBusinessSdk.events.clear(); TikTokBusinessSdk.props.clear() }

    @Test fun theSettingsBlocks() {
        val c = ConfigParser.parse("""{"v":1,"mmp":{"appsflyer":false,"adjust":false,"firebase":true,"meta":true,"tiktok":"ImpressionLevelAdRevenue"},"adid":{"send":true}}""")!!
        assertEquals(Mmp(firebase = true, meta = true, tiktok = "ImpressionLevelAdRevenue"), c.mmp)
        assertTrue(c.mmp.any); assertTrue(c.adidSend)
        val off = ConfigParser.parse("""{"v":1,"mmp":{"tiktok":"SomethingElse"}}""")!!
        assertEquals("an unknown TikTok event is off", Mmp(), off.mmp); assertFalse(off.mmp.any); assertFalse(off.adidSend)
    }

    @Test fun firebaseGetsGooglesAdImpression() {
        val sent = RevenueForwarder(context = { app }).forward(Mmp(firebase = true), "level", VfxFormat.INTERSTITIAL, "/1/u-int", 12345, "USD", "AppLovin")
        assertEquals(listOf("Firebase"), sent)
        assertEquals("ad_impression", FirebaseAnalytics.names.single())
        val b = FirebaseAnalytics.params.single()
        assertEquals(0.012345, b.getDouble("value"), 1e-12); assertEquals("USD", b.getString("currency"))
        assertEquals("Google Ad Manager", b.getString("ad_platform")); assertEquals("AppLovin", b.getString("ad_source"))
        assertEquals("interstitial", b.getString("ad_format")); assertEquals("/1/u-int", b.getString("ad_unit_name"))
    }

    @Test fun metaGetsAdImpressionWithItsValue_oneLogger() {
        val f = RevenueForwarder(context = { app })
        AppEventsLogger.made = 0
        assertEquals(listOf("Meta"), f.forward(Mmp(meta = true), "home", VfxFormat.BANNER, "/1/u", 4000, "EUR", null))
        f.forward(Mmp(meta = true), "home", VfxFormat.BANNER, "/1/u", 1000, "EUR", null)
        assertEquals(listOf("AdImpression", "AdImpression"), AppEventsLogger.names)
        assertEquals(0.004, AppEventsLogger.values[0], 1e-12)
        assertEquals("EUR", AppEventsLogger.params[0].getString("fb_currency")); assertEquals("banner", AppEventsLogger.params[0].getString("ad_type"))
        assertEquals(1, AppEventsLogger.made)
    }

    @Test fun tiktokThroughTheNewerEventBuilder() {
        assertEquals(listOf("TikTok"), RevenueForwarder(context = { app }).forward(Mmp(tiktok = "InAppADImpr"), "rw", VfxFormat.REWARDED, "/1/u-rw", 20000, "USD", null))
        assertEquals("InAppADImpr", TikTokBusinessSdk.events.single())
        val p = TikTokBusinessSdk.props.single()
        assertEquals(0.02, p.getDouble("value"), 1e-12); assertEquals("USD", p.getString("currency")); assertEquals("rewarded", p.getString("content_type"))
    }

    @Test fun allThreeAtOnce_noneInTheApp_neverThrown() {
        val all = Mmp(firebase = true, meta = true, tiktok = "InAppADImpr")
        assertEquals(listOf("Firebase", "Meta", "TikTok"), RevenueForwarder(context = { app }).forward(all, "x", VfxFormat.BANNER, "/1/u", 10, "USD", null))
        assertEquals(emptyList<String>(), RevenueForwarder(find = { null }, context = { app }).forward(all, "x", VfxFormat.BANNER, "/1/u", 10, "USD", null))
        assertEquals("no context: Firebase and Meta cannot be reached, TikTok still can", listOf("TikTok"), RevenueForwarder().forward(all, "x", VfxFormat.BANNER, "/1/u", 10, "USD", null))
    }

    @Test fun theAdvertisingIdOnlyWhereTheUserAllowsIt() {
        val id = "38400000-8CF0-11BD-B23E-10B96E40000D"
        assertEquals("38400000-8cf0-11bd-b23e-10b96e40000d", AdIdRules.allowed(true, false, false, null, "", false, id))
        assertEquals("not asked for", "", AdIdRules.allowed(false, false, false, null, "", false, id))
        assertEquals("child-directed", "", AdIdRules.allowed(true, true, false, null, "", false, id))
        assertEquals("under age", "", AdIdRules.allowed(true, false, true, null, "", false, id))
        assertEquals("ad tracking limited", "", AdIdRules.allowed(true, false, false, null, "", true, id))
        assertEquals("the all-zero ID", "", AdIdRules.allowed(true, false, false, null, "", false, "00000000-0000-0000-0000-000000000000"))
        assertEquals("GDPR without purpose 1", "", AdIdRules.allowed(true, false, false, true, "0111", false, id))
        assertEquals("GDPR with purpose 1", "38400000-8cf0-11bd-b23e-10b96e40000d", AdIdRules.allowed(true, false, false, true, "1111", false, id))
        assertEquals("not an ID", "", AdIdRules.allowed(true, false, false, null, "", false, "hello"))
    }
}

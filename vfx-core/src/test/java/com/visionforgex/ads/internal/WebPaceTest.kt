package com.visionforgex.ads.internal

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.visionforgex.ads.VfxOptions
import com.visionforgex.ads.VisionForgeX
import org.junit.After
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

/** Shared pacing with the app's web pages (PROTOCOL.md, "web"): the settings' block, the gap shared both ways, the bridge. */
@RunWith(RobolectricTestRunner::class)
class WebPaceTest {
    private fun settings(web: String) = """{"v":1,"ttl":3600,"app":{"enabled":true,"test":false,"reason":""},"global":{"fullGapSec":60,"sessionTimeoutSec":1800,"log":"warn"},
        "consent":{"ump":false,"child":false,"underAge":false,"rating":""},
        "events":{"on":true,"url":"http://127.0.0.1:1/sdk/v1/events.php","sample":1,"batch":500,"flushSec":3600},
        "placements":{"level":{"format":"interstitial","on":true,"unit":"/1/u-int","preload":false,"cap":{"minIntervalSec":0}}}$web}"""

    @After fun tearDown() { VisionForgeX.resetForTests() }

    @Test fun theBlockIsReadOnlyWhenOn() {
        assertFalse("absent", ConfigParser.parse(settings(""))!!.webPace)
        assertFalse("off", ConfigParser.parse(settings(""","web":{"pace":false}"""))!!.webPace)
        assertFalse("not an object", ConfigParser.parse(settings(""","web":true"""))!!.webPace)
        assertTrue(ConfigParser.parse(settings(""","web":{"pace":true}"""))!!.webPace)
    }

    @Test fun theGapIsSharedBothWays() {
        var now = 1_000_000L
        val store = MapStore()
        val pacer = Pacer(store, { now })
        val p = ConfigParser.parse(settings(""))!!.placements["level"]!!
        assertTrue("nothing shown yet", pacer.webMay(60))
        assertNull(WebPaceRules.why(true, false, false, pacer, 60))
        // the app's interstitial: the page waits the gap
        pacer.recordShow(p)
        assertEquals("gap", WebPaceRules.why(true, false, false, pacer, 60))
        now += 61_000
        assertNull(WebPaceRules.why(true, false, false, pacer, 60))
        // the page's interstitial: the app's waits, and says why ("web")
        pacer.recordWeb()
        assertEquals("web", pacer.check(p, 60))
        now += 61_000
        assertNull(pacer.check(p, 60))
        // after the app's own again it is "gap", not "web"
        pacer.recordShow(p); now += 1_000
        assertEquals("gap", pacer.check(p, 60))
        // never over a full-screen ad, never during a pass; off: always yes
        now += 100_000
        assertEquals("showing", WebPaceRules.why(true, true, false, pacer, 60))
        assertEquals("pass", WebPaceRules.why(true, false, true, pacer, 60))
        assertNull(WebPaceRules.why(false, true, true, pacer, 60))
        assertTrue("no gap set", pacer.webMay(0))
        assertEquals("an unknown kind is an interstitial", "interstitial", WebPaceRules.kind("<script>"))
        assertEquals("rewarded", WebPaceRules.kind("rewarded"))
    }

    private fun start(web: String, attachFirst: WebView? = null): Sdk {
        val app = ApplicationProvider.getApplicationContext<Application>()
        attachFirst?.let { VisionForgeX.attachWebView(it) }
        val sdk = Sdk(app, "vfx_" + "0".repeat(24), VfxOptions.Builder().baseUrl("http://127.0.0.1:1").settingsForTesting(settings(web)).build(), FakeEngine(), MapStore())
        val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        VisionForgeX.startForTests(sdk, activity)
        shadowOf(Looper.getMainLooper()).idle()
        return sdk
    }

    @Test fun theBridgeIsAddedOnlyWhenTheSettingsSaySo() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val off = WebView(ctx)
        start("", off)
        assertNull("pacing off: the page sees nothing", shadowOf(off).getJavascriptInterface(WebBridge.NAME))
        VisionForgeX.resetForTests()
        val on = WebView(ctx)
        val sdk = start(""","web":{"pace":true}""", on)   // attached before the SDK started
        val b = shadowOf(on).getJavascriptInterface(WebBridge.NAME) as WebBridge?
        assertNotNull("pacing on: window.VisionForgeXApp", b)
        assertEquals(ctx.packageName, b!!.store())
        assertTrue(b.mayShowFullScreen("interstitial"))
        b.didShowFullScreen("interstitial")
        assertFalse("within the app's gap after the page's own", b.mayShowFullScreen("interstitial"))
        assertEquals("web", sdk.pacer.check(sdk.configSnapshot()!!.placements["level"]!!, 60))
        shadowOf(Looper.getMainLooper()).idle()
        val ev = sdk.events.recent.toList()
        assertTrue("shown counted", ev.any { it.contains("\"t\":\"web\"") && it.contains("\"r\":\"shown\"") })
        assertTrue("held counted, with why", ev.any { it.contains("\"t\":\"web\"") && it.contains("\"r\":\"held\"") && it.contains("\"why\":\"gap\"") })
        // a WebView attached after the start gets it too, and detaching takes it away
        val later = WebView(ctx)
        VisionForgeX.attachWebView(later); shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(shadowOf(later).getJavascriptInterface(WebBridge.NAME))
        VisionForgeX.detachWebView(later); shadowOf(Looper.getMainLooper()).idle()
        assertNull(shadowOf(later).getJavascriptInterface(WebBridge.NAME))
    }
}

package com.visionforgex.ads.tv

import android.app.Activity
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.google.ads.interactivemedia.v3.api.Ad
import com.google.ads.interactivemedia.v3.api.AdError
import com.google.ads.interactivemedia.v3.api.AdErrorEvent
import com.google.ads.interactivemedia.v3.api.AdEvent
import com.google.ads.interactivemedia.v3.api.AdPodInfo
import com.visionforgex.ads.VfxFormat
import com.visionforgex.ads.VfxShowListener
import com.visionforgex.ads.engine.BannerListener
import com.visionforgex.ads.engine.EngineFullScreenAd
import com.visionforgex.ads.engine.EngineNativeAd
import com.visionforgex.ads.engine.EngineRequest
import com.visionforgex.ads.engine.FullScreenLoadCallback
import com.visionforgex.ads.engine.NativeLoadCallback
import com.visionforgex.ads.engine.TvAnswer
import com.visionforgex.ads.engine.TvHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy

/** The TV module's own parts: Google's events turned into the platform's, the VMAP's address, the engine of a TV-only app. */
@RunWith(RobolectricTestRunner::class)
class TvViewsTest {
    /** A stand-in for any of Google's interfaces: the answers given, a zero of the right type for the rest. */
    private inline fun <reified T> fake(answers: Map<String, Any?>): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
        if (answers.containsKey(m.name)) answers[m.name] else when (m.returnType) {
            java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Double.TYPE -> 0.0; java.lang.Long.TYPE -> 0L; java.lang.Float.TYPE -> 0f; else -> null
        }
    } as T

    private fun pod(offset: Double, position: Int, total: Int): AdPodInfo = fake(mapOf("getTimeOffset" to offset, "getAdPosition" to position, "getTotalAds" to total))
    private fun ad(offset: Double, position: Int): Ad = fake(mapOf("getAdSystem" to "GDFP", "getDuration" to 15.0, "getAdPodInfo" to pod(offset, position, 2)))
    private fun event(type: AdEvent.AdEventType, ad: Ad? = null, data: Map<String, String>? = null): AdEvent = fake(mapOf("getType" to type, "getAd" to ad, "getAdData" to data))

    private class FakeHost : TvHost {
        val sent = ArrayList<String>()
        var answer = TvAnswer(null, null, "off", "tv_break", 0)
        override fun instream(placement: String, contentMs: Long, cuePointsMs: LongArray, videoId: String, live: Boolean) = answer
        override fun standalone(placement: String) = answer
        override fun breakShown(placement: String) { sent.add("shown $placement") }
        override fun event(placement: String, type: String, fields: Map<String, Any?>) { sent.add("$type $placement $fields") }
        override val vastTimeoutMs: Int = 8000
        override val muted: Boolean = false
    }

    @Test fun googlesEventsBecomeThePlatformsAndTheAppsListener() {
        val host = FakeHost()
        val heard = ArrayList<String>()
        var startedOnce = 0
        val l = object : VfxTvListener {
            override fun onBreakStarted(position: String) { heard.add("break $position") }
            override fun onBreakEnded(adsPlayed: Int) { heard.add("end $adsPlayed") }
            override fun onAdStarted() { heard.add("ad") }
            override fun onAdError(code: Int, message: String) { heard.add("error $code") }
        }
        val e = TvAdEvents(placement = { "movies" }, listener = { l }, onStarted = { startedOnce++ }, host = { host })
        // a video with no pre-roll: IMA says "resume" at its start, which ends no break
        e.onAdEvent(event(AdEvent.AdEventType.CONTENT_RESUME_REQUESTED))
        assertEquals(emptyList<String>(), heard); assertEquals(emptyList<String>(), host.sent)
        e.onAdEvent(event(AdEvent.AdEventType.CONTENT_PAUSE_REQUESTED, ad(0.0, 1)))
        e.onAdEvent(event(AdEvent.AdEventType.LOADED, ad(0.0, 1)))
        e.onAdEvent(event(AdEvent.AdEventType.STARTED, ad(0.0, 1)))
        e.onAdEvent(event(AdEvent.AdEventType.COMPLETED, ad(0.0, 1)))
        e.onAdEvent(event(AdEvent.AdEventType.LOG, null, mapOf("errorCode" to "303", "errorMessage" to "No ads VAST response after one or more wrappers")))
        e.onAdEvent(event(AdEvent.AdEventType.LOADED, ad(0.0, 2)))
        e.onAdEvent(event(AdEvent.AdEventType.STARTED, ad(0.0, 2)))
        e.onAdEvent(event(AdEvent.AdEventType.SKIPPED, ad(0.0, 2)))
        e.onAdEvent(event(AdEvent.AdEventType.CONTENT_RESUME_REQUESTED))
        assertEquals(listOf(
            "brk movies {r=start, pos=pre}",
            "req movies {}", "fill movies {src=GDFP, dur=15000}",
            "show movies {pos=pre, ppos=1}",
            "close movies {done=1}",
            "req movies {}", "nofill movies {err=303, msg=No ads VAST response after one or more wrappers}",
            "req movies {}", "fill movies {src=GDFP, dur=15000}",
            "show movies {pos=pre, ppos=2}",
            "close movies {done=0}",
            "brk movies {r=end, n=2}",
        ), host.sent)
        assertEquals(listOf("break pre", "ad", "error 303", "ad", "end 2"), heard)
        assertEquals("the first ad started once", 1, startedOnce)
        assertEquals(2, e.played)
        // a mid-roll and a post-roll by their offsets
        assertEquals("mid", Ima.position(600.0)); assertEquals("post", Ima.position(-1.0)); assertEquals("", Ima.position(null))
        // a fatal error: one request without an ad
        e.onAdError(fake<AdErrorEvent>(mapOf("getError" to AdError(AdError.AdErrorType.LOAD, 1009, "The VAST response document is empty."))))
        assertEquals("nofill movies {err=1009, msg=The VAST response document is empty.}", host.sent.last())
    }

    @Test fun theVmapTravelsAsTheAdsResponseItself() {
        val vmap = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><vmap:VMAP xmlns:vmap=\"http://www.iab.net/videosuite/vmap\" version=\"1.0\"></vmap:VMAP>"
        val uri = Ima.dataUri(vmap).toString()
        assertTrue(uri.startsWith("data:text/xml;charset=utf-8;base64,"))
        assertEquals(vmap, String(Base64.decode(uri.substringAfter("base64,"), Base64.DEFAULT), Charsets.UTF_8))
    }

    @Test fun aTvOnlyAppsEngineServesNoPhoneFormat() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val engine = TvEngine()
        assertNull("no consent engine on TVs", engine.consent)
        var failed = ""
        engine.loadFullScreen(ctx, VfxFormat.INTERSTITIAL, "/1/x", EngineRequest(emptyMap()), object : FullScreenLoadCallback {
            override fun onLoaded(ad: EngineFullScreenAd) { failed = "loaded?" }
            override fun onFailed(code: Int, message: String) { failed = message }
        })
        assertTrue(failed, failed.contains("VfxAdBreak"))
        var banner = ""
        engine.newBanner(ctx, "/1/b", 320, object : BannerListener {
            override fun onLoaded(source: String?) {}
            override fun onFailed(code: Int, message: String) { banner = message }
            override fun onImpression() {}
            override fun onClicked() {}
            override fun onPaid(valueMicros: Long, currency: String, precision: String) {}
        }).load(EngineRequest(emptyMap()))
        assertTrue(banner.isNotEmpty())
        var native = ""
        engine.loadNative(ctx, "/1/n", EngineRequest(emptyMap()), object : NativeLoadCallback {
            override fun onLoaded(ad: EngineNativeAd) {}
            override fun onFailed(code: Int, message: String) { native = message }
        })
        assertTrue(native.isNotEmpty())
    }

    @Test fun aBreakWithoutTheSdkSaysSo() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        var why = ""
        VfxAdBreak.show(act, "levels", object : VfxShowListener { override fun onNotShown(reason: String) { why = reason } })
        assertEquals("not initialized", why)
    }
}

package com.visionforgex.ads.internal

import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lifetime value (PROTOCOL.md, "ltv"): the settings' block, the traffic source, the header's fields. */
@RunWith(RobolectricTestRunner::class)
class TrafficSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun settings(x: String) = """{"v":1,"ttl":3600,"app":{"enabled":true,"test":false,"reason":""},"global":{"fullGapSec":60,"sessionTimeoutSec":1800,"log":"warn"},
        "consent":{"ump":false,"child":false,"underAge":false,"rating":""},"events":{"on":true,"url":"https://x/e","sample":1,"batch":20,"flushSec":30},
        "placements":{"lv":{"format":"interstitial","on":true,"unit":"/1/u","preload":false}}$x}"""

    @Test fun theBlockIsReadOnlyWhenOn() {
        assertFalse("absent", ConfigParser.parse(settings(""))!!.ltvOn)
        assertFalse("off", ConfigParser.parse(settings(""","ltv":{"on":false}"""))!!.ltvOn)
        assertTrue(ConfigParser.parse(settings(""","ltv":{"on":true}"""))!!.ltvOn)
    }

    @Test fun googlePlaysReferrerGivesTheSourceAndCampaign() {
        assertEquals("google-play" to "", TrafficSource.parse("utm_source=google-play&utm_medium=organic"))
        assertEquals("apps.facebook.com" to "summer sale", TrafficSource.parse("utm_source=apps.facebook.com&utm_campaign=summer%20sale&utm_content=x"))
        assertEquals("a Google Ads click: google, never the click ID", "google" to "uac_pk", TrafficSource.parse("gclid=EAIaIQobChMI&utm_campaign=uac_pk"))
        assertEquals("organic" to "", TrafficSource.parse("utm_medium=organic"))
        assertEquals("" to "", TrafficSource.parse("garbage"))
        assertEquals("markup dropped", "script" to "", TrafficSource.parse("utm_source=%3Cscript%3E"))
    }

    @Test fun theAppsOwnSourceWinsAndCanBeRemoved() {
        val store = MapStore()
        assertEquals("" to "", TrafficSource.current(store))
        store.putString(TrafficSource.REFERRER, "utm_source=google-play&utm_medium=organic")
        assertEquals("google-play" to "", TrafficSource.current(store))
        TrafficSource.setApp(store, "  meta ", "Summer Sale")
        assertEquals("meta" to "Summer Sale", TrafficSource.current(store))
        TrafficSource.setApp(store, "x".repeat(80), null)
        assertEquals(40, TrafficSource.current(store).first.length)
        TrafficSource.setApp(store, null, "ignored")
        assertEquals("removed: the referrer again", "google-play" to "", TrafficSource.current(store))
    }

    @Test fun withoutGooglesLibraryNothingIsAskedAndNeverAgain() {
        val store = MapStore()
        TrafficSource.readReferrerOnce(ApplicationProvider.getApplicationContext(), store)
        assertEquals("not in the app: kept as nothing to read", "", store.getString(TrafficSource.REFERRER))
        assertEquals(1L, store.getLong(TrafficSource.TRIES, 0))
        TrafficSource.readReferrerOnce(ApplicationProvider.getApplicationContext(), store)
        assertEquals("never asked again", 1L, store.getLong(TrafficSource.TRIES, 0))
    }

    @Test fun theHeaderCarriesTheInstallTimeAndSourceOnlyWhenGiven() {
        val sent = ArrayList<JSONObject>()
        val log = EventLog(tmp.root, { 1_800_000_000_000L }, { it.run() }) { _, json -> sent.add(JSONObject(json)); HttpResult(200, "{\"ok\":true}", null) }
        log.add("ses", mapOf("n" to 1))
        log.flush("https://x/e", EventLog.Header("k", "i", "s", "1.6.0", "2.0", "14", "Pixel", "PK", "", 1.0, "ngsdk-1.6.0"))
        assertFalse(sent[0].has("it") || sent[0].has("src") || sent[0].has("cmp"))
        log.add("ses", mapOf("n" to 2))
        log.flush("https://x/e", EventLog.Header("k", "i", "s", "1.6.0", "2.0", "14", "Pixel", "PK", "", 1.0, "ngsdk-1.6.0", "", 1_799_990_000_000L, "meta", "summer"))
        assertEquals(1_799_990_000_000L, sent[1].getLong("it")); assertEquals("meta", sent[1].getString("src")); assertEquals("summer", sent[1].getString("cmp"))
        log.add("ses", mapOf("n" to 3))
        log.flush("https://x/e", EventLog.Header("k", "i", "s", "1.6.0", "2.0", "14", "Pixel", "PK", "", 1.0, "ngsdk-1.6.0", "", 0, "", "orphan"))
        assertFalse("no campaign without a source", sent[2].has("cmp"))
    }
}

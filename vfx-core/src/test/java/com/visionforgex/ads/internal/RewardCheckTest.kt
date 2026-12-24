package com.visionforgex.ads.internal

import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RewardCheckTest {
    private fun settings(x: String) = """{"v":1,"ttl":3600,"app":{"enabled":true,"test":false,"reason":""},"global":{"fullGapSec":60,"sessionTimeoutSec":1800,"log":"warn"},
        "consent":{"ump":false,"child":false,"underAge":false,"rating":""},
        "events":{"on":true,"url":"http://127.0.0.1:1/sdk/v1/events.php","sample":1,"batch":500,"flushSec":3600},
        "placements":{"rw":{"format":"rewarded","on":true,"unit":"/1/u-rw","preload":false,"cap":{"minIntervalSec":0}}}$x}"""

    @Test fun theBlockIsReadOnlyWhenOnWithAGoodTag() {
        assertEquals("absent", "", ConfigParser.parse(settings(""))!!.ssvTag)
        assertEquals("off", "", ConfigParser.parse(settings(""","ssv":{"on":false,"tag":"a1"}"""))!!.ssvTag)
        assertEquals("a bad tag", "", ConfigParser.parse(settings(""","ssv":{"on":true,"tag":"x|y"}"""))!!.ssvTag)
        assertEquals("a900000221", ConfigParser.parse(settings(""","ssv":{"on":true,"tag":"a900000221"}"""))!!.ssvTag)
    }

    @Test fun offWithoutATag() = assertNull(RewardCheck.options("", "coins", "p1", "x"))

    @Test fun customDataNamesTheAppAndPlacementWithTheAppsOwnDataInBase64url() {
        val (u, c) = RewardCheck.options("a123", "coins", "player-42", "level=7?&ü")!!
        assertEquals("player-42", u)
        val parts = c.split("|")
        assertEquals(listOf("vfx1", "a123", "coins"), parts.take(3))
        assertEquals("no padding, URL-safe", false, parts[3].contains('=') || parts[3].contains('+') || parts[3].contains('/'))
        assertEquals("level=7?&ü", String(Base64.decode(parts[3], Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8))
    }

    @Test fun noDataLeavesTheLastPartEmpty() = assertEquals("" to "vfx1|a9|rw|", RewardCheck.options("a9", "rw", "", ""))

    @Test fun keptToTheLimits() {
        val (u, c) = RewardCheck.clean("  " + "u".repeat(300) + " ", "d".repeat(400))
        assertEquals(128, u.length); assertEquals(256, c.length)
        assertEquals("" to "", RewardCheck.clean(null, null))
    }
}

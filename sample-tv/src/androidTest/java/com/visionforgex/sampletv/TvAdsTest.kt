package com.visionforgex.sampletv

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On an Android TV emulator (CI): the TV SDK plays Google's real sample ads through Google's IMA SDK. Breaks we plan (a
 * VMAP we write, with a pod of two ads), Ad Manager's ad rules (Google's sample VMAP), and a break on its own.
 */
@RunWith(AndroidJUnit4::class)
class TvAdsTest {
    private fun waitFor(what: String, seconds: Int, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < until) { if (ok()) return; Thread.sleep(250) }
        assertTrue("$what within $seconds s; heard: ${MainActivity.events}", ok())
    }

    private fun count(prefix: String) = MainActivity.events.count { it.startsWith(prefix) }

    @Test fun ourBreaksPlayAPrerollPod() {
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { it.playMovie("tv_movie") }
            waitFor("a pre-roll break", 60) { count("break started: pre") >= 1 }
            waitFor("an ad", 60) { count("ad started") >= 1 }
            waitFor("the break's end", 120) { count("break ended") >= 1 }
            assertTrue("no ads: ${MainActivity.events}", count("no ads") == 0)
            sc.onActivity { it.player.release() }
        }
    }

    @Test fun adManagersAdRulesPlay() {
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { it.playMovie("tv_rules") }
            waitFor("an ad from Ad Manager's rules", 60) { count("ad started") >= 1 }
            sc.onActivity { it.player.release() }
        }
    }

    @Test fun aBreakOnItsOwnShowsAndCloses() {
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            Thread.sleep(1500)
            sc.onActivity { it.showBreak("tv_break") }
            waitFor("the break on screen", 60) { count("break shown") >= 1 }
            waitFor("the break closed", 120) { count("break closed") >= 1 }
        }
    }
}

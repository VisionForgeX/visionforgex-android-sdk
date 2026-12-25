package com.visionforgex.sampletv

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.visionforgex.sampletv.Samples.count
import com.visionforgex.sampletv.Samples.heard
import com.visionforgex.sampletv.Samples.launch
import com.visionforgex.sampletv.Samples.waitFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * On an Android TV emulator (CI): the TV SDK plays every sample ad tag Google publishes, through Google's IMA SDK, and
 * the breaks it plans itself. What each case heard is printed to logcat (tag VfxTvDemo), and CI prints it.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TvGoogleSamplesTest {
    private val instr get() = InstrumentationRegistry.getInstrumentation()

    /** One case on a fresh screen (JUnit's test methods return nothing, whatever the case's last line is). */
    private fun scene(block: (androidx.test.core.app.ActivityScenario<MainActivity>) -> Unit) { launch().use(block) }

    /** The video plays on (after a break, an error, or no ads at all). */
    private fun videoPlaysOn(sc: androidx.test.core.app.ActivityScenario<MainActivity>, seconds: Int = 30) {
        var start = -1L
        sc.onActivity { start = it.contentPosition() }
        waitFor("the video playing on", seconds) { var p = 0L; sc.onActivity { p = it.contentPosition() }; p > start + 1500 }
    }

    private fun endOfVideo(sc: androidx.test.core.app.ActivityScenario<MainActivity>) {
        waitFor("the video's length", 30) { var d = 0L; sc.onActivity { d = it.contentDuration() }; d > 60_000 }
        var d = 0L
        sc.onActivity { d = it.contentDuration() }
        seekInVideo(sc, d - 4000)
    }

    /** Presses the remote's centre once the ad is skippable (Google's sample can be skipped after 5 s of the ad itself). */
    private fun skipWithRemote(sc: androidx.test.core.app.ActivityScenario<MainActivity>) {
        waitFor("5 s into the skippable ad", 40) { var p = -1L; sc.onActivity { p = it.adPosition() }; p >= 5600 }
        Thread.sleep(500)
        sc.onActivity { android.util.Log.i("VfxTvDemo", "the remote's focus before the press: " + it.currentFocus?.javaClass?.name) }
        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    /** Seeks the video once it plays again after a break (the player ignores a seek while an ad plays). */
    private fun seekInVideo(sc: androidx.test.core.app.ActivityScenario<MainActivity>, ms: Long) {
        waitFor("the video playing again", 30) { var a = 0L; sc.onActivity { a = it.adPosition() }; a == -1L }
        Thread.sleep(1000)
        sc.onActivity { it.seekContent(ms) }
        waitFor("the seek to $ms ms", 10) { var p = 0L; var a = 0L; sc.onActivity { p = it.contentPosition(); a = it.adPosition() }; a != -1L || p >= ms - 500 }
    }

    // ------------------------------------------------------------------ single VAST ads, in breaks the SDK plans

    @Test fun a01_singleInlineLinear() = scene { sc ->
        sc.onActivity { it.playMovie("g_linear") }
        waitFor("a pre-roll", 45) { count("break started: pre") == 1 }
        waitFor("the ad played to the end", 60) { count("ad completed") == 1 }
        waitFor("the break's end", 15) { count("break ended: 1 ads") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun a02_podOfThreeInOneBreak() = scene { sc ->
        sc.onActivity { it.playMovie("g_pod3") }
        waitFor("three ads in one pre-roll", 120) { count("break ended") == 1 }
        assertEquals(heard(), 1, count("break ended: 3 ads"))
        assertEquals(heard(), 3, count("ad completed"))
        videoPlaysOn(sc)
    }

    @Test fun a03_redirectLinear() = scene { sc ->
        sc.onActivity { it.playMovie("g_redirect") }
        waitFor("the wrapper followed to its ad", 60) { count("ad completed") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun a04_redirectErrorPlaysTheVideo() = scene { sc ->
        sc.onActivity { it.playMovie("g_redirect_error") }
        videoPlaysOn(sc, 45)
        android.util.Log.i("VfxTvDemo", "Redirect error sample: " + heard())
    }

    @Test fun a05_skippableSkippedWithTheRemote() = scene { sc ->
        sc.onActivity { it.playMovie("g_skippable") }
        waitFor("the skippable ad", 45) { count("ad started") == 1 }
        skipWithRemote(sc)
        waitFor("skipped with the remote's centre button", 20) { count("ad skipped") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun a06_verticalLinear() = scene { sc ->
        sc.onActivity { it.playMovie("g_vertical") }
        waitFor("the vertical ad", 45) { count("ad started") == 1 }
        waitFor("the break's end", 60) { count("break ended") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun a07_omSdkSample() = scene { sc ->
        sc.onActivity { it.playMovie("g_omid") }
        waitFor("the OM SDK sample ad", 45) { count("ad started") == 1 }
        waitFor("the break's end", 60) { count("break ended") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun a08_vpaidIsNotForTvTheVideoPlaysOn() = scene { sc ->
        sc.onActivity { it.playMovie("g_vpaid") }
        videoPlaysOn(sc, 60)
        android.util.Log.i("VfxTvDemo", "VPAID 2.0 sample: " + heard())
    }

    @Test fun a09_nonLinearIsNotForTvTheVideoPlaysOn() = scene { sc ->
        sc.onActivity { it.playMovie("g_nonlinear") }
        videoPlaysOn(sc, 60)
        android.util.Log.i("VfxTvDemo", "Non-linear sample: " + heard())
    }

    // ------------------------------------------------------------------ the breaks the SDK plans

    @Test fun a10_midrollAtThePlatformsSpacing() = scene { sc ->
        sc.onActivity { it.playMovie("g_mid") }
        waitFor("a mid-roll after 30 s of video", 90) { count("break started: mid") == 1 }
        val at = MainActivity.events.first { it.startsWith("break started: mid") }.substringAfter("@").removeSuffix("ms").toLong()
        assertTrue("the mid-roll at about 30 s: $at", at in 29_000..36_000)
        assertEquals("no pre-roll asked for", 0, count("break started: pre"))
        waitFor("the mid-roll's end", 60) { count("break ended: 1 ads") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun a11_midrollAtTheAppsCuePoint() = scene { sc ->
        sc.onActivity { it.playMovie("g_mid", cuePointsMs = longArrayOf(12_000, 41_000, 300_000)) }
        waitFor("a mid-roll at the first cue point after 30 s", 90) { count("break started: mid") == 1 }
        val at = MainActivity.events.first { it.startsWith("break started: mid") }.substringAfter("@").removeSuffix("ms").toLong()
        assertTrue("at the 41 s cue point, not 12 s or 30 s: $at", at in 40_000..46_000)
        videoPlaysOn(sc, 60)
    }

    @Test fun a12_postrollAtTheEnd() = scene { sc ->
        sc.onActivity { it.playMovie("g_post") }
        Thread.sleep(3000)
        assertEquals("no pre-roll", 0, count("break started"))
        endOfVideo(sc)
        waitFor("a post-roll after the video", 60) { count("break started: post") == 1 }
        waitFor("its ad", 30) { count("ad started") == 1 }
    }

    @Test fun a13_podsInThePreAndMidRolls() = scene { sc ->
        sc.onActivity { it.playMovie("g_premid_pods") }
        waitFor("a pre-roll pod of two", 90) { count("break ended: 2 ads") == 1 }
        waitFor("a mid-roll pod of two", 120) { count("break ended: 2 ads") == 2 }
        assertEquals(heard(), 1, count("break started: mid"))
    }

    @Test fun a14_aBreakOnItsOwnAndItsPacing() = scene { sc ->
        Thread.sleep(1500)
        sc.onActivity { it.showBreak("g_break2") }
        waitFor("the break on screen", 45) { count("break shown") == 1 }
        waitFor("the break closed after its two ads", 90) { count("break closed") == 1 }
        sc.onActivity { it.showBreak("g_break2") }
        waitFor("the next one held by the platform's pacing", 10) { count("break not shown: capped: interval") == 1 }
    }

    @Test fun a15_noAdsSaysWhyAndTheVideoPlays() = scene { sc ->
        sc.onActivity { it.playMovie("g_off") }
        waitFor("off", 10) { count("no ads: off") == 1 }
        videoPlaysOn(sc)
        sc.onActivity { it.playMovie("nope") }
        waitFor("unknown", 10) { count("no ads: unknown placement") == 1 }
        sc.onActivity { it.playMovie("tv_break") }
        waitFor("a break placement is not for videos", 10) { count("no ads: a break placement") == 1 }
    }

    @Test fun a16_theVideosLengthIsReadForTheBreaks() = scene { sc ->
        // the app gives no length: the SDK reads it (1:55) before planning, so mid-rolls at 30 s and 60 s only (none in
        // the video's last 30 s, none after its end) and the post-roll after it
        sc.onActivity { it.playMovie("g_midpost") }
        waitFor("the first mid-roll", 90) { count("break started: mid") == 1 }
        waitFor("its end", 60) { count("break ended") == 1 }
        seekInVideo(sc, 66_000)    // past the 60 s break: the player plays it first
        waitFor("the 60 s mid-roll", 60) { count("break started: mid") == 2 }
        waitFor("its end", 60) { count("break ended") == 2 }
        seekInVideo(sc, 100_000)   // past 90 s: no break there, it is in the last 30 s
        waitFor("the post-roll after the video", 60) { count("break started: post") == 1 }
        assertEquals("two mid-rolls: ${heard()}", 2, count("break started: mid"))
        waitFor("its ad", 30) { count("ad started") == 3 }
    }

    // ------------------------------------------------------------------ Ad Manager's ad rules: Google's VMAP samples

    @Test fun b01_rulesPreroll() = scene { sc ->
        sc.onActivity { it.playMovie("r_preonly") }
        waitFor("the pre-roll", 45) { count("ad started") == 1 }
        waitFor("its end", 60) { count("break ended") == 1 }
        videoPlaysOn(sc)
    }

    @Test fun b02_rulesPrerollWithBumper() = scene { sc ->
        sc.onActivity { it.playMovie("r_preonlybumper") }
        waitFor("the pre-roll with its bumper", 60) { count("break ended") == 1 }
        assertTrue("an ad and a bumper: ${heard()}", count("ad started") >= 2)
    }

    @Test fun b03_rulesSessionAdRule() = scene { sc ->
        sc.onActivity { it.playMovie("r_session") }
        waitFor("the session ad rule's pre-roll", 45) { count("ad started") == 1 }
        videoPlaysOn(sc, 60)
    }

    @Test fun b04_rulesPostroll() = scene { sc ->
        sc.onActivity { it.playMovie("r_postonly") }
        Thread.sleep(3000)
        endOfVideo(sc)
        waitFor("the post-roll", 60) { count("break started: post") == 1 }
        waitFor("its ad", 30) { count("ad started") == 1 }
    }

    @Test fun b05_rulesPostrollWithBumper() = scene { sc ->
        sc.onActivity { it.playMovie("r_postonlybumper") }
        Thread.sleep(3000)
        endOfVideo(sc)
        waitFor("the post-roll with its bumper", 90) { count("break ended") == 1 }
        assertTrue(heard(), count("ad started") >= 2)
    }

    @Test fun b06_rulesPreMidPost() = scene { sc ->
        sc.onActivity { it.playMovie("r_premidpost") }
        waitFor("the pre-roll", 45) { count("break ended") == 1 }
        waitFor("the mid-roll at the video's cue point", 120) { count("break started: mid") == 1 }
        waitFor("its end", 60) { count("break ended") == 2 }
        endOfVideo(sc)
        waitFor("the post-roll", 60) { count("break started: post") == 1 }
    }

    @Test fun b07_rulesStandardPod() = scene { sc ->
        sc.onActivity { it.playMovie("r_pod") }
        waitFor("the pre-roll", 45) { count("break ended") == 1 }
        waitFor("the mid-roll pod of three", 180) { count("break ended") == 2 }
        assertTrue(heard(), MainActivity.events.last { it.startsWith("break ended") } == "break ended: 3 ads")
    }

    @Test fun b08_rulesOptimizedPod() = scene { sc ->
        sc.onActivity { it.playMovie("r_optimizedpod") }
        waitFor("the pre-roll", 45) { count("break ended") == 1 }
        waitFor("the optimized mid-roll pod", 180) { count("break ended") == 2 }
        assertTrue(heard(), count("ad started") >= 3)
    }

    @Test fun b09_rulesPodWithBumpers() = scene { sc ->
        sc.onActivity { it.playMovie("r_podbumper") }
        waitFor("the pre-roll", 60) { count("break ended") == 1 }
        waitFor("the mid-roll pod with bumpers", 180) { count("break ended") == 2 }
        assertTrue(heard(), count("ad started") >= 5)
    }

    @Test fun b10_rulesOptimizedPodWithBumpers() = scene { sc ->
        sc.onActivity { it.playMovie("r_optimizedpodbumper") }
        waitFor("the pre-roll", 60) { count("break ended") == 1 }
        waitFor("the optimized mid-roll pod with bumpers", 180) { count("break ended") == 2 }
        assertTrue(heard(), count("ad started") >= 4)
    }

    @Test fun b11_rulesLongPods() = scene { sc ->
        sc.onActivity { it.playMovie("r_longpod") }
        waitFor("the pre-roll", 45) { count("break ended") == 1 }
        waitFor("a long mid-roll pod", 240) { count("break ended") == 2 }
        assertTrue(heard(), MainActivity.events.last { it.startsWith("break ended") } == "break ended: 5 ads")
    }

    @Test fun b12_rulesMidrollPodSkippedWithTheRemote() = scene { sc ->
        sc.onActivity { it.playMovie("r_midskip") }
        waitFor("the mid-roll pod of skippable ads", 120) { count("break started: mid") == 1 }
        waitFor("its first ad", 30) { count("ad started") == 1 }
        skipWithRemote(sc)
        waitFor("skipped with the remote", 20) { count("ad skipped") == 1 }
    }
}

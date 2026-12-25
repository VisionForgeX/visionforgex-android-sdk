package com.visionforgex.sampletv

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.visionforgex.sampletv.Samples.count
import com.visionforgex.sampletv.Samples.waitFor
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The preview recording (CI's tv-showcase job only, instrumentation argument vfxShowcase=1): the demo full screen on an
 * Android TV emulator, recorded with Android's screenrecord while a movie plays with the SDK's breaks: a pre-roll pod of
 * two of Google's sample ads, a mid-roll pod at 30 s, a post-roll pod at the end, then a break on its own. The movie is
 * the instrumentation argument vfxContent (CI serves a 64 s, 720p cut of Big Buck Bunny), else the demo's own video.
 * The timeline (ms from the recording's start) goes to logcat, tag VfxTvShowcase, for the captions.
 */
@RunWith(AndroidJUnit4::class)
class TvShowcaseVideo {
    @Test fun recordThePreview() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("only when CI asks for the recording", args.getString("vfxShowcase") == "1")
        val movie = args.getString("vfxContent") ?: MainActivity.SAMPLE_VIDEO
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.executeShellCommand("rm -f /sdcard/vfx-tv-showcase.mp4").close()
        Thread.sleep(500)
        MainActivity.timeline.clear()
        MainActivity.started = SystemClock.elapsedRealtime()
        val rec = ui.executeShellCommand("screenrecord --size 1280x720 --bit-rate 8000000 --time-limit 175 /sdcard/vfx-tv-showcase.mp4")
        Samples.launch(showcase = true).use { sc ->
            Thread.sleep(2500)
            sc.onActivity { it.playMovie("tv_movie", url = movie) }
            waitFor("the pre-roll pod", 90) { count("break ended") >= 1 }
            waitFor("the mid-roll pod", 120) { count("break ended") >= 2 }
            Thread.sleep(7000)
            sc.onActivity { it.seekContent(it.contentDuration() - 7000) }   // on to the end (the preview cuts the jump)
            waitFor("the post-roll pod", 90) { count("break ended") >= 3 }
            Thread.sleep(2500)
            sc.onActivity { it.showBreak("tv_break") }
            waitFor("the break on its own", 60) { count("break closed") >= 1 }
            Thread.sleep(3000)
        }
        ui.executeShellCommand("pkill -INT screenrecord").close()
        Thread.sleep(4000)
        rec.close()
        MainActivity.timeline.forEach { (t, s) -> android.util.Log.i("VfxTvShowcase", "$t\t$s") }
    }
}

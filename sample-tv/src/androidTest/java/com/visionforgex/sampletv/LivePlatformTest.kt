package com.visionforgex.sampletv

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.visionforgex.ads.VisionForgeX
import com.visionforgex.sampletv.Samples.count
import com.visionforgex.sampletv.Samples.waitFor
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole chain through the live platform (CI's tv-live job only: instrumentation argument vfxLive=1 and a TV test app's
 * key, never in this repository): the demo fetches the app's settings from apps.visionforgex.com, plays the TV block's
 * breaks (the app is in test mode: Google's sample ads) and sends its events back to the platform.
 */
@RunWith(AndroidJUnit4::class)
class LivePlatformTest {
    @Test fun theLivePlatformsTvSettingsPlayAndReport() {
        assumeTrue("only when CI asks", InstrumentationRegistry.getArguments().getString("vfxLive") == "1")
        assumeFalse("needs a TV test app's key", BuildConfig.VFX_APP_KEY.removePrefix("vfx_").all { it == '0' })
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            waitFor("the platform's settings", 45) { VisionForgeX.isReady() }
            assertEquals("the settings came from the platform", "platform", VisionForgeX.settingsSource())
            sc.onActivity { it.playMovie("tv_movie") }
            waitFor("an ad from the platform's TV block", 60) { count("ad started") >= 1 }
            waitFor("the pre-roll's end", 120) { count("break ended") >= 1 }
            Thread.sleep(3000)
            VisionForgeX.flush()
            Thread.sleep(6000)
            android.util.Log.i("VfxTvDemo", "Live platform: " + Samples.heard())
        }
    }
}

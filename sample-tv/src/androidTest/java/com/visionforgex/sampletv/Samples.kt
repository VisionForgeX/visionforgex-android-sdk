package com.visionforgex.sampletv

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue

/**
 * Every sample ad tag Google publishes for its IMA SDK ("Sample ad tags": single VAST ads, redirects, errors, VPAID,
 * non-linear, vertical, OM SDK, and the VMAP ad rules with pods and bumpers), as TV placements of test settings, plus the
 * breaks the SDK plans itself (pods, mid-rolls, cue points, post-roll, a break on its own and its pacing). One settings
 * document for the whole run: the SDK starts once per process.
 */
object Samples {
    private const val S = "/21775744923/external/"
    private fun instream(unit: String, kv: String = "", extra: String = "") =
        """{"type":"instream","on":true,"unit":"$S$unit"${if (kv.isNotEmpty()) ",\"kv\":{$kv}" else ""}$extra}"""
    private fun ours(unit: String, kv: String, pre: Boolean = true, mid: Int = 0, post: Boolean = false, ads: Int = 1, size: String = "640x480") =
        instream(unit, kv, ""","size":"$size","preroll":$pre,"midEverySec":$mid,"postroll":$post,"ads":$ads,"adMaxSec":30""")
    private fun rules(unit: String, kv: String, cms: Boolean = false) =
        instream(unit, kv, ""","rules":true${if (cms) ",\"cmsid\":\"496\",\"vid\":\"short_onecue\"" else ""}""")

    val SETTINGS: String = """{"v":1,"ttl":86400,"app":{"enabled":true,"test":true,"reason":""},
 "global":{"fullGapSec":0,"sessionTimeoutSec":1800,"log":"debug"},
 "consent":{"ump":false,"child":false,"underAge":false,"rating":""},
 "events":{"on":false,"url":"","sample":1.0,"batch":20,"flushSec":30},"kv":{},"ab":"","placements":{},
 "tv":{"vast":"https://pubads.g.doubleclick.net/gampad/ads","msid":"com.visionforgex.sampletv","an":"VisionForgeX TV demo","url":"","placements":{
  "tv_movie":${ours("vmap_ad_samples", "\"sample_ar\":\"premidpost\"", pre = true, mid = 30, post = true, ads = 2)},
  "tv_rules":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpostpod\"", cms = true)},
  "tv_break":{"type":"break","on":true,"unit":"${S}single_ad_samples","size":"640x480","ads":1,"adMaxSec":30,"kv":{"sample_ct":"linear"},"cap":{"minIntervalSec":0}},
  "g_linear":${ours("single_ad_samples", "\"sample_ct\":\"linear\"")},
  "g_pod3":${ours("single_ad_samples", "\"sample_ct\":\"linear\"", ads = 3)},
  "g_redirect":${ours("single_ad_samples", "\"sample_ct\":\"redirectlinear\"")},
  "g_redirect_error":${ours("single_ad_samples", "\"sample_ct\":\"redirecterror\"")},
  "g_skippable":${ours("single_preroll_skippable", "")},
  "g_vertical":${ours("single_vertical_ad_samples", "", size = "360x640")},
  "g_omid":${ours("omid_ad_samples", "")},
  "g_vpaid":${ours("single_ad_samples", "\"sample_ct\":\"linearvpaid2js\"")},
  "g_nonlinear":${ours("nonlinear_ad_samples", "\"sample_ct\":\"nonlinear\"", size = "480x70")},
  "g_mid":${ours("single_ad_samples", "\"sample_ct\":\"linear\"", pre = false, mid = 30)},
  "g_post":${ours("single_ad_samples", "\"sample_ct\":\"linear\"", pre = false, post = true)},
  "g_premid_pods":${ours("single_ad_samples", "\"sample_ct\":\"linear\"", pre = true, mid = 30, ads = 2)},
  "g_midpost":${ours("single_ad_samples", "\"sample_ct\":\"linear\"", pre = false, mid = 30, post = true)},
  "g_break2":{"type":"break","on":true,"unit":"${S}single_ad_samples","size":"640x480","ads":2,"adMaxSec":30,"kv":{"sample_ct":"linear"},"cap":{"minIntervalSec":300}},
  "g_off":{"type":"instream","on":false,"unit":"${S}single_ad_samples"},
  "r_preonly":${rules("vmap_ad_samples", "\"sample_ar\":\"preonly\"")},
  "r_preonlybumper":${rules("vmap_ad_samples", "\"sample_ar\":\"preonlybumper\"")},
  "r_session":${rules("vmap_ad_samples", "\"sar\":\"a0f2\"")},
  "r_postonly":${rules("vmap_ad_samples", "\"sample_ar\":\"postonly\"")},
  "r_postonlybumper":${rules("vmap_ad_samples", "\"sample_ar\":\"postonlybumper\"")},
  "r_premidpost":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpost\"", cms = true)},
  "r_pod":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpostpod\"", cms = true)},
  "r_optimizedpod":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpostoptimizedpod\"", cms = true)},
  "r_podbumper":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpostpodbumper\"", cms = true)},
  "r_optimizedpodbumper":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpostoptimizedpodbumper\"", cms = true)},
  "r_longpod":${rules("vmap_ad_samples", "\"sample_ar\":\"premidpostlongpod\"", cms = true)},
  "r_midskip":${rules("vmap_skip_ad_samples", "\"sample_ar\":\"midskiponly\"", cms = true)}
 }}}"""

    /** The demo with the test settings, used as a TV is: with the remote, never in touch mode. */
    fun launch(showcase: Boolean = false): ActivityScenario<MainActivity> {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        return ActivityScenario.launch(
            Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java).putExtra("vfx_settings", SETTINGS).putExtra("showcase", showcase))
    }

    fun count(prefix: String) = MainActivity.events.count { it.startsWith(prefix) }
    fun heard(): String = MainActivity.events.joinToString(" | ")

    fun waitFor(what: String, seconds: Int, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < until) { if (ok()) return; Thread.sleep(200) }
        assertTrue("$what within $seconds s; heard: ${heard()}", ok())
    }
}

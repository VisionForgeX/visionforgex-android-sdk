package com.visionforgex.ads.tv

import android.content.Context
import android.view.View
import com.google.ads.interactivemedia.v3.api.ImaSdkFactory
import com.visionforgex.ads.VfxFormat
import com.visionforgex.ads.engine.AdEngine
import com.visionforgex.ads.engine.BannerListener
import com.visionforgex.ads.engine.ConsentEngine
import com.visionforgex.ads.engine.EngineBanner
import com.visionforgex.ads.engine.EngineRequest
import com.visionforgex.ads.engine.EngineSettings
import com.visionforgex.ads.engine.FullScreenLoadCallback
import com.visionforgex.ads.engine.NativeLoadCallback

/**
 * The engine of a TV-only app (vfx-tv without vfx-ads): it starts Google's IMA SDK and serves no phone format (TVs have
 * no Google Mobile Ads). Found by name by the SDK; apps never use it. An app for phones and TVs has vfx-ads too, whose
 * engine is used for the phone formats; the TV views work the same either way.
 */
public class TvEngine : AdEngine {
    override val name: String get() = "ima-tv"
    override val consent: ConsentEngine? get() = null

    override fun initialize(context: Context, settings: EngineSettings, done: () -> Unit) {
        try { ImaSdkFactory.getInstance().initialize(context.applicationContext, Ima.settings()) } catch (_: Throwable) {}   // a faster first ad; never in the way
        done()
    }

    override fun apply(settings: EngineSettings) {}

    override fun loadFullScreen(context: Context, format: VfxFormat, unit: String, request: EngineRequest, callback: FullScreenLoadCallback) {
        callback.onFailed(NOT_ON_TV, "${format.wire} is not a TV format: on TVs use VfxAdBreak (vfx-tv); for phones add vfx-ads")
    }

    override fun newBanner(context: Context, unit: String, widthDp: Int, listener: BannerListener): EngineBanner = object : EngineBanner {
        override val view: View = View(context)
        override fun load(request: EngineRequest) { listener.onFailed(NOT_ON_TV, "banners are not a TV format") }
        override fun pause() {}
        override fun resume() {}
        override fun destroy() {}
    }

    override fun loadNative(context: Context, unit: String, request: EngineRequest, callback: NativeLoadCallback) {
        callback.onFailed(NOT_ON_TV, "native ads are not a TV format")
    }

    private companion object { const val NOT_ON_TV = -10 }
}

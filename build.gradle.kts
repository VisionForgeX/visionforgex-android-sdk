// The VisionForgeX SDK for Android. The libraries and two sample apps:
//   vfx-core         the SDK: settings from the platform, pacing, preloading, floors, events, the views
//   vfx-ads          the Google engine (Google Mobile Ads 25.x and Google's consent SDK); the one phone apps add
//   vfx-ads-nextgen  the same on Google's GMA Next-Gen SDK
//   vfx-tv           Android TV and Fire TV (1.9.0): video ad breaks through Google's IMA SDK and Media3
//   sample           an app that runs every phone format
//   sample-tv        a TV app that plays every TV placement
plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
}

// The version comes from the tag JitPack builds (VERSION), else the one below.
allprojects {
    group = "com.github.VisionForgeX.visionforgex-android-sdk"
    version = System.getenv("VERSION")?.removePrefix("v")?.takeIf { it.isNotBlank() } ?: "1.9.0"
}

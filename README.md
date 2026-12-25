# VisionForgeX SDK for Android

The SDK for apps monetized with [VisionForgeX](https://apps.visionforgex.com): Google Ad Manager demand
(Google Ad Exchange) through the app's VisionForgeX account, with every decision made on the platform,
not in the app.

- **One line to start.** The app's settings come from the platform, are cached, and change without an
  app update: what each placement requests, banner refresh, pacing and caps, preloading, price floors,
  consent, experiments.
- **Every format.** Large adaptive and collapsible banners, interstitial, rewarded, rewarded
  interstitial, app open (shown by itself on return, when allowed) and native in ready layouts.
- **More shown, less waiting.** Full-screen ads are loaded in advance and replaced before Google's
  expiry; a failed load is retried after a growing wait; banners refresh only while seen.
- **Floors.** Price tiers asked highest first, each with its own key-value, then without a floor.
- **Users first.** Interstitials and app open ads are paced by the platform (gaps, per session, per
  hour, per day, a grace at the start, every Nth opportunity), never two at once.
- **Consent.** Google's User Messaging Platform where the law needs it, and the privacy options form.
- **Live revenue.** Google's value of every impression (its paid event) goes to the platform with
  requests, fills and shows, so revenue per user is seen as it happens, per placement and country.
- **Experiments.** The platform splits installs and compares revenue per daily user.
- **A debug panel** in the app, and Google's ad inspector.
- **Android TV and Fire TV** (1.9.0, `vfx-tv`): video ad breaks in the app's own videos, or on their own, through Google's
  IMA SDK, planned on the platform.

What stays private is the platform; this repository holds only what runs in the app.
[docs/PROTOCOL.md](docs/PROTOCOL.md) describes everything the SDK and the platform say to each other.

## Add it

`settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

`app/build.gradle.kts` (minSdk 24): **one** of these two lines.

```kotlin
dependencies {
    // Google's GMA Next-Gen SDK (Google's preferred Android SDK since July 2026): recommended for new apps
    implementation("com.github.VisionForgeX.visionforgex-android-sdk:vfx-ads-nextgen:1.8.0")

    // or Google Mobile Ads 25.x (supported until 30 Jun 2027, retired 30 Jun 2028)
    // implementation("com.github.VisionForgeX.visionforgex-android-sdk:vfx-ads:1.8.0")
}
```

Each brings its Google SDK and Google's consent SDK; remove your own `play-services-ads` line. The two Google SDKs
cannot be in one app, so never add both. Your code is the same with either: moving from `vfx-ads` to
`vfx-ads-nextgen` is that one line. Next-Gen needs `compileSdk` 35 or higher. If your app uses mediation adapters
of its own (AppLovin, Meta, …), check that each has a Next-Gen version before you move; the yield groups
VisionForgeX manages for you work with both.

A WebView app on `vfx-ads-nextgen` registers its WebView with Google (the WebView API for Ads,
`com.google.android.libraries.ads.mobile.sdk.MobileAds.registerWebView(webView)`) once the SDK is ready, in the
`VfxInitListener` of `VisionForgeX.initialize`: Google's Next-Gen SDK refuses the registration before it has started
(Google Mobile Ads 25.x took it at any time). Seen on a real phone, 15 Nov 2026.

`AndroidManifest.xml`, inside `<application>`: the App ID shown on your app's page on VisionForgeX.

```xml
<meta-data
    android:name="com.google.android.gms.ads.APPLICATION_ID"
    android:value="ca-app-pub-…~…"/>
```

## Start it

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        VisionForgeX.initialize(this, "vfx_…your app key…")
    }
}
```

The key is on your app's page on VisionForgeX (VisionForgeX SDK panel). Java:
`VisionForgeX.initialize(this, "vfx_…");`

## Show ads, by placement name

The names are your app's placements on VisionForgeX.

```kotlin
// at a natural pause: call at every one; the platform decides whether an ad shows now
VisionForgeX.interstitial("level_complete").show(activity)

// rewarded
VisionForgeX.rewarded("extra_life").show(activity) { type, amount -> giveReward(amount) }
watchButton.isEnabled = VisionForgeX.rewarded("extra_life").isReady()

// to know what happened
VisionForgeX.interstitial("level_complete").show(activity, object : VfxShowListener {
    override fun onDismissed() = goOn()
    override fun onNotShown(reason: String) = goOn()   // "not_ready", "interval", "grace", …
})
```

```xml
<com.visionforgex.ads.VfxBannerView
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:vfxPlacement="home_banner" />

<com.visionforgex.ads.VfxNativeView
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:vfxPlacement="feed_native" />
```

App open ads need no code: they show when the app comes back to the front, whenever the platform allows it.

## Privacy options

```kotlin
privacyButton.isVisible = VisionForgeX.isPrivacyOptionsRequired()
privacyButton.setOnClickListener { VisionForgeX.showPrivacyOptions(activity) }
```

Set up Google's consent messages once in Ad Manager → Privacy & messaging.

## Ad revenue in AppsFlyer or Adjust

When VisionForgeX switches it on for the app, the SDK sends each impression's revenue (Google's paid event) to the
attribution tool the app already runs, with nothing to write:

- **AppsFlyer** 6.15 or newer: `logAdRevenue`, mediation network Google AdMob, the serving network, ad unit, format and
  placement.
- **Adjust**: `trackAdRevenue` with source `admob_sdk`, the ad unit and placement.

The app adds and starts AppsFlyer or Adjust itself, as their guides say; VisionForgeX finds them in the app and never
starts or sets them up. Not in the app: nothing is sent, and Logcat says so once. Demo ads are never sent. Do not also
send Google's paid events to the same tool from your own code, or each impression counts twice.

## The ad-free pass (1.4.0)

When the platform switches it on for the app, users are offered a break from ads: watch a short video, or buy "remove
ads" in the app's store. When the offer appears, how long a pass lasts, what it removes and its words are all set on
apps.visionforgex.com. The SDK shows the offer and keeps the pass. Watching needs nothing from you. Buying needs one
listener, because the SDK does not include a billing library:

```kotlin
VisionForgeX.setPassListener(object : VfxPassListener {
    override fun onPurchaseRequested(productId: String, hours: Int) {
        // Sell productId with Google Play Billing, as the app sells anything else.
        // When the purchase succeeds:
        VisionForgeX.grantAdFree(hours)          // 0 hours: for good
    }
    override fun onPassChanged(active: Boolean, untilMs: Long) {
        removeAdsButton.isVisible = !active
    }
})
```

A "Remove ads" button of your own can open the same offer: `VisionForgeX.showPassOffer(activity)` (false when there is
nothing to offer now). `VisionForgeX.isAdFree()` says whether a pass lasts; `clearAdFree()` ends one (a refund).
Rewarded ads are never removed, so a pass never stops a reward the user asks for.

## Ad revenue to Google Ads, Meta and TikTok (1.4.0)

Nothing to code: switched on per app on apps.visionforgex.com. Each impression's revenue goes to Google Analytics for
Firebase as `ad_impression` (link Firebase to Google Ads), to the Facebook SDK as `AdImpression`, and to the TikTok
Business SDK, when the app has them; or VisionForgeX sends it to Meta and TikTok itself, with the device's advertising
ID where the user allows it (declare "Device or other IDs" in Google Play's data safety form).

## Web pages in the app (1.4.0)

If the app shows a website's pages in a WebView and that website runs the VisionForgeX tag, the two can share
full-screen ad pacing: the page's interstitial waits for the app's gap, never shows over the app's own, and stops
during an ad-free pass, and the app's next full-screen ad waits after the page's. Hand the WebView to the SDK once,
before it loads its first page:

```kotlin
VisionForgeX.attachWebView(webView)   // Java: VisionForgeX.attachWebView(webView);
```

Nothing changes until shared pacing is switched on for the app on apps.visionforgex.com (and for the site, In-app).
The page then sees `window.VisionForgeXApp`, which answers pacing questions only. `detachWebView(webView)` stops it.

## Rewarded ad verification (1.5.0)

For games where a reward is worth something (coins, lives, a level): Google itself confirms each rewarded ad that was
watched to the end, and VisionForgeX passes the reward on to your game's server, signed, so a player cannot fake one.
Name the player once they are known:

```kotlin
VisionForgeX.setRewardUser("player-42")             // Java: VisionForgeX.setRewardUser("player-42");
VisionForgeX.setRewardUser("player-42", "level=7")  // with data of your own, sent back to your server
VisionForgeX.setRewardUser(null)                    // on sign-out
```

Use an ID of your own, never an email address. Keep rewarding the player in `onReward` at once, as before; your server
checks each reward against the one VisionForgeX sends. Nothing changes until rewarded ad verification is switched on for
the app on apps.visionforgex.com, where its page shows the address to give Ad Manager and how your server checks the
signature.

## Lifetime value (1.6.0)

VisionForgeX shows what a new user is worth from ads, day by day after install (D0 to D90), by country, app version and
traffic source. Nothing to code for it to count. To know each install's traffic source, either tell the SDK what your
attribution tool found:

```kotlin
VisionForgeX.setTrafficSource("meta", "summer_sale")   // e.g. from AppsFlyer's or Adjust's attribution callback
```

or let the SDK read Google Play's install referrer, which it does by itself when the app has Google's Install Referrer
library (AppsFlyer, Adjust and Firebase already bring it; otherwise add
`implementation("com.android.installreferrer:installreferrer:2.2")`). Only the source and campaign names are sent. It all
starts once lifetime value is switched on for the app on apps.visionforgex.com.

## Android TV and Fire TV (1.9.0)

TV apps earn from video ads in breaks, through Google's IMA SDK (Google Mobile Ads does not run on TVs). Add the TV module
and core library desugaring (Google's IMA SDK needs it):

```kotlin
android { compileOptions { isCoreLibraryDesugaringEnabled = true } }
dependencies {
    implementation("com.github.VisionForgeX.visionforgex-android-sdk:vfx-tv:1.9.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
```

A TV-only app adds vfx-tv alone; an app for phones and TVs keeps its phone line too. Start the SDK as on phones, then play
the app's videos in the VisionForgeX player: the breaks set on apps.visionforgex.com (pre-roll, mid-rolls, post-roll, or Ad
Manager's ad rules) play inside them.

```xml
<com.visionforgex.ads.tv.VfxTvPlayerView android:id="@+id/player"
    android:layout_width="match_parent" android:layout_height="match_parent" />
```

```kotlin
player.play("tv_movie", VfxTvContent(MediaItem.fromUri(url), videoId = "ep-104", durationMs = 2_640_000))

// a break on its own, between screens (Google counts it as non-in-stream: fewer buyers)
VfxAdBreak.show(this, "between_shows", object : VfxShowListener {
    override fun onDismissed() { goOn() }
    override fun onNotShown(reason: String) { goOn() }
})
```

The player pauses when its screen stops and frees itself when it is destroyed. `cuePointsMs` (where mid-rolls may go),
`durationMs` (the SDK reads the length itself when it is not given, a moment before the pre-roll) and `player.listener`
(`VfxTvListener`: breaks and ads as they happen, a skip, and `onVideoError` when the video itself cannot play) are optional. With `googleDemoAds()` the placements
`tv_movie`, `tv_rules` and `tv_break` play Google's public sample ads; `sample-tv` is a TV app that runs them.

## Checking it

```kotlin
if (BuildConfig.DEBUG) VisionForgeX.openDebugPanel(context)   // settings, placements, pacing, events
VisionForgeX.openAdInspector(context)                          // Google's own
```

Test ads: switch "Test ads" on for the app on VisionForgeX, or add your device:
`VfxOptions.Builder().testDeviceIds(listOf("…")).build()`. Logcat tag: `VisionForgeX`.

## Options

| `VfxOptions.Builder()` | |
|---|---|
| `testDeviceIds(list)` | Google test devices |
| `logLevel(level)` | Logcat output (default: as the platform says) |
| `consentDebugEea(true, hashedIds)` | show the consent form as if in the EEA (testing) |
| `autoPreload(false)` | load only when asked (`VisionForgeX.preloadAll()`) |

Also: `VisionForgeX.setKeyValue("level", "12")` (your own targeting key-values), `setMuted(true)`,
`flush()` (send waiting events now).

## Building this repository

```
./gradlew :vfx-core:testDebugUnitTest :vfx-ads:testDebugUnitTest :vfx-ads-nextgen:testDebugUnitTest   # the tests
./gradlew :sample:assembleNextgenDebug -PvfxAppKey=vfx_…     # the sample app on Next-Gen (assembleGmaDebug: on 25.x)
```

Modules: `vfx-core` (settings, pacing, preloading, floors, events, views, debug panel; no ad SDK),
`vfx-ads` (the engine on Google Mobile Ads 25.x), `vfx-ads-nextgen` (the engine on Google's GMA Next-Gen SDK),
`sample` (flavours `gma` and `nextgen`). An app adds one engine; `vfx-core` finds whichever is there.

Licensed under the Apache License 2.0. Questions: support@visionforgex.com.

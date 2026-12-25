# Changelog

## 1.9.0 (25 Dec 2026)

- **Connected TV: a new module, `vfx-tv`, for Android TV and Fire TV** (PROTOCOL.md, "tv"). TV apps earn from video ads
  in breaks, played through Google's IMA SDK (Google Mobile Ads does not run on TVs) and Media3:
  - `VfxTvPlayerView`: the app plays its videos in it; the breaks the platform planned play inside (pre-roll, mid-rolls at
    the platform's spacing or the app's cue points, post-roll; several ads per break as a pod), or Ad Manager's ad rules
    decide them. `VfxTvContent` (cue points, video ID, length, live), `VfxTvListener`.
  - `VfxAdBreak.show(activity, placement, listener)`: a break on its own between screens, with the platform's pacing.
  - What Google asks of connected TV requests (plcmt, vpos/pod/ppos, `dth=5`, the device ID with its type and
    limit-ad-tracking choice: Fire TV's own from Amazon's settings), never a device ID for children or under-age users;
    no request while the app is not in front.
  - A TV-only app adds vfx-tv alone (its engine serves no phone format); an app for phones and TVs keeps vfx-ads or
    vfx-ads-nextgen and adds vfx-tv. Apps need core library desugaring (Google's IMA SDK).
  - The video's length: when the app does not give it, the SDK reads it from the video before the breaks are planned
    (Media3's `media3-inspector`; at most 2.5 s, else they are planned without it), so no mid-roll lands after the end
    or in its last 30 seconds and the post-roll keeps its place. It goes to Ad Manager as `vid_d` (its ad rules need it
    for mid-rolls of content it has not ingested); under Ad Manager's ad rules the app's cue points go as `allcues`.
  - `VfxTvListener.onAdSkipped()` (the viewer skipped with the remote: IMA's skip button gets the remote's focus once
    the ad can be skipped) and `onVideoError(code, message)` (the video itself cannot play: Media3's error code and name).
  - Google's demo settings (`googleDemoAds()`) gain TV placements on Google's public sample ad tags: `tv_movie` (Google's
    sample network answers each position with its own sample ad, chosen by the `vpos` and `ppos` the SDK sends),
    `tv_rules`, `tv_break`. A TV demo app (`sample-tv`), played on an Android TV emulator in CI against every sample ad
    tag Google publishes for its IMA SDK (single ads, redirects, errors, VPAID and non-linear refused as TVs refuse them,
    vertical, OM SDK, skippable skipped with the remote, and the VMAP ad rules with pods and bumpers).
  - Nothing changes for phone apps: vfx-core reads the new block only when the platform sends it.

## 1.8.0 (25 Dec 2026)

- **Prebid for native** (PROTOCOL.md, "prebid"): a native placement the settings give a stored imp is bid for before Google
  is asked, when the platform's Prebid block names its Prebid native format (`nativeFormat`). The winner's `hb_*` keys go
  on the Google request, which then also accepts that custom native format. If Ad Manager picks the Prebid line item, the
  SDK draws the winning bid itself (OpenRTB Native 1.2: title, main image, icon, description, sponsor, button) in the
  placement's layout, with the "Ad" badge and the bid's privacy link; otherwise Google's native ad is drawn as before.
  The impression counts once half the ad has been on screen for a second (the bid's trackers are called and Ad Manager
  is told); a tap opens the bid's link (web or store only) and calls its click trackers. Both engines (Google Mobile Ads
  25 and the Next-Gen SDK). New in the engine interface: `EngineRequest.customFormatId`, `NativeLoadCallback.onCustomLoaded`
  and `EngineCustomNativeAd` (for engines only; apps use nothing new). Without the platform's Prebid block, or without its
  native format, nothing changes.

## 1.7.0 (24 Dec 2026)

- **Prebid for rewarded, rewarded interstitial and app open** (PROTOCOL.md, "prebid"): a placement of these formats that
  the settings give a stored imp is bid for before Google is asked, exactly as banners and interstitials are; the winner's
  `hb_*` keys go to every floor tier. A **video** win needs nothing from the app: it is a VAST creative that Google's SDK
  plays in the full-screen ad. Native is still not bid for (drawing a Prebid native ad comes in a later version). Without
  the platform's Prebid block, nothing changes.

## 1.6.0 (24 Dec 2026)

- **Lifetime value** (off unless the platform's settings carry an `ltv` block, PROTOCOL.md): each events batch's header
  then carries the app's own install time (`it`, so the platform tells new installs from users updating the app) and
  the install's traffic source and campaign (`src`, `cmp`). New `VisionForgeX.setTrafficSource(source, campaign)` for the
  app's own attribution; otherwise Google Play's install referrer, read once when the app has Google's Install Referrer
  library (found by name: the SDK adds no dependency and no permission). Without the block, nothing changes.

## 1.5.0 (24 Dec 2026)

- **Rewarded ad verification** (off unless the platform's settings carry an `ssv` block, PROTOCOL.md): new
  `VisionForgeX.setRewardUser(userId, customData)` names the player. Before a rewarded or rewarded interstitial ad is
  shown, the SDK sets Google's server-side verification options on it (both engines: `ServerSideVerificationOptions` in
  Google Mobile Ads 25.x and in the Next-Gen SDK), with the user ID and the custom data `vfx1|tag|placement|data`, so
  Google's verified reward reaches the platform, which passes it on to the game's server, signed. Without the block,
  nothing is set, as before.

## 1.4.0 (23 Dec 2026)

- **Ad revenue to Google Ads, Meta and TikTok without an attribution tool** (off unless the platform says so,
  PROTOCOL.md `mmp`, `adid`): each impression's revenue to Google Analytics for Firebase as `ad_impression` (for Google
  Ads), to the Facebook SDK as `AdImpression`, and to the TikTok Business SDK, when the app has them (found by name, as
  AppsFlyer and Adjust are). For the platform's own sending to Meta and TikTok, the events carry the device's
  advertising ID where the user allows it (`AdIdRules`: never for children or under-age users, with limited ad
  tracking, or without TCF purpose 1 consent where the GDPR applies).

- **Shared pacing with the app's web pages** (off unless the platform's settings carry `"web": {"pace": true}`,
  PROTOCOL.md): `VisionForgeX.attachWebView(webView)` (and `detachWebView`) gives the pages a WebView shows a bridge,
  `window.VisionForgeXApp`. A page running the VisionForgeX tag with In-app shared pacing on then asks before its
  interstitial and says when one was seen, so the app's and the page's full-screen ads keep one gap, never overlap,
  and both stop during an ad-free pass. A full-screen ad kept back by a page's recent one answers `web` (was `gap`).
  New event `web` (`held` / `shown`). The bridge answers pacing questions only.

- **The ad-free pass and rewarded offers** (off unless the platform's settings carry a `pass` block, PROTOCOL.md): users
  are offered a break from ads, "watch a video" or "remove ads" bought in the app's own store, with the timing, the
  hours, the formats it removes and the words set on the platform. The offer appears by itself after the platform's
  number of full-screen ads in a session (a plain system dialog in the app's theme), or from the app's own button with
  `VisionForgeX.showPassOffer(activity)`. While a pass lasts, the formats it removes are not shown (`show()` answers
  `pass`; banners and native views empty themselves at once, and fill again when it ends); rewarded ads still show.
  New: `isAdFree()`, `adFreeUntil()`, `grantAdFree(hours)` (after the app's purchase succeeds; 0 = for good),
  `clearAdFree()`, `hasPassOffer()`, `showPassOffer(activity)`, `setPassListener(VfxPassListener)`
  (`onPurchaseRequested(productId, hours)`, `onPassChanged(active, untilMs)`). The SDK links no billing library.
  Events `offer` and `pass` tell the platform what users chose. Kept on the device across restarts; a pass outlives the
  platform switching the offer off. Never in a child-directed app (the platform sends no offer there).

## 1.3.0 (15 Nov 2026)

- **Ad revenue to AppsFlyer and Adjust** (off unless the platform's settings carry an `mmp` block): each impression's
  revenue from Google's paid event goes to AppsFlyer (6.15+, `logAdRevenue`, mediation network Google AdMob, with the
  serving network, ad unit, format and placement) and/or Adjust (`trackAdRevenue`, source `admob_sdk`, with the ad
  unit and placement). Found in the app by name: the SDK depends on neither, an app without them is unchanged, and
  one switched on but missing is said once in Logcat. Never in test mode, never a zero value. R8 rules keep the
  few methods it calls when the app has them.

## 1.2.0 (15 Nov 2026)

Proven on a real phone (15 Nov 2026, the Awlyaa demo app on Next-Gen): the platform's settings, an interstitial and an
app open ad filled from Ad Manager; in Google's demo mode every format filled and showed; the banner ladder asked its three
sizes in order. README: a WebView app on Next-Gen registers its WebView once the SDK is ready.

- **Google's GMA Next-Gen SDK**: a second engine, `vfx-ads-nextgen`, on Google's Next-Gen SDK 1.6.0 (Google's
  preferred Android SDK since July 2026; Google Mobile Ads 25.x is deprecated on 30 Jun 2027 and retired on
  30 Jun 2028). An app adds `vfx-ads-nextgen` instead of `vfx-ads`; its code does not change. Every format
  (banner with the same size ladder, interstitial, rewarded, rewarded interstitial, app open, native in the same
  two layouts), the same key-values, collapsible banners, request agent, age treatment, test devices, content rating,
  consent form, paid events and ad inspector. Google's error numbers are reported as 25.x numbered them. Google
  calls back on its own thread: the banner handles each answer on the main thread and ignores an answer to a load
  that was replaced.
- Events carry `eng`, the Google SDK under the app (`ngsdk-1.6.0` or `gma-25`), so the platform can show which
  apps still run a Google SDK that is being retired.
- The demo app builds on either engine (flavours `gma` and `nextgen`), each with its own banner lab.
- Includes everything below under 1.1.0 and 1.0.3.

## 1.1.0 (not released yet)

- Prebid for apps (off unless the platform's settings carry a `prebid` block): banners and interstitials first ask
  VisionForgeX's own Prebid Server for bids, waiting at most the settings' time, and give the winner's `hb_*` keys to
  Google's request; no bid or a slow server means Google alone, as before. Pauses itself after repeated failures,
  does not ask when GDPR applies without a consent string, sends no advertising ID or location. New event `pb`.
- Includes everything below under 1.0.3.

## 1.0.3 (not released yet)

- A banner's `fill` and `nofill` events say which sizes it asked for and how each answered (`sizes`), and a
  `nofill` carries Google's own message (`msg`), so a banner that never fills says why in the app's logs.
- The demo app has a banner lab: the same banner asked for eight ways straight through Google's SDK
  (Google's own sample, each size, the fixed-size unit, with VisionForgeX's key-value or request agent, all
  three sizes together, AdMob's test banner), each with its answer, to find what a banner needs to fill.

## 1.0.2 (30 Oct 2026)

- Banners now ask for sizes from the largest down: Google's large anchored adaptive banner, the standard
  anchored adaptive one and 320x50 in one request; when that finds no ad (or the unit takes none of those
  sizes), the standard adaptive size alone, then 320x50 alone, all within the same load. The size that
  filled is kept for the banner's refreshes. In 1.0.1 a unit that does not take the large size, such as
  Google's demo adaptive banner unit, never filled.

## 1.0.1 (30 Oct 2026)

- `VfxOptions.Builder().googleDemoAds()`: every format on Google's own demo ad units, which always fill
  with test ads, so an app (or the demo app) can be seen working with no account; nothing is sent.
  `settingsForTesting(json)` for tests with settings of your own. Neither is for a release build.
- `VisionForgeX.setRevenueListener { … }`: each impression's value (Google's paid event) for the app's own
  analytics; `setEventListener { … }`: every ad event; `settingsSource()`.
- The sample app is now the VisionForgeX demo: every format with its state, both native layouts, a
  collapsible banner, a live event log, and the choice between Google's demo ads and an app key.

## 1.0.0 (30 Oct 2026)

The first release, on Google Mobile Ads 25.5 and Google's User Messaging Platform 4.0.

- Settings from the platform (cached, refreshed with ETag), every decision there.
- Banner (large anchored adaptive, collapsible, refresh only while seen), interstitial, rewarded,
  rewarded interstitial, app open (on return and at a cold start), native (small and medium layouts).
- Preloading with expiry, retries with backoff, floor tiers with timeouts, pacing and caps, a gap
  between full-screen ads, never two at once.
- Consent through Google's UMP; child-directed and under-age settings (Google's age-restricted treatment).
- Events: sessions, requests, fills, shows, clicks, paid (per-impression revenue), kept on disk until sent.
- Experiments reported by variant; a debug panel; Google's ad inspector.

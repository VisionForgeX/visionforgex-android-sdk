# VisionForgeX SDK for TV: the engine is found by name at start (vfx-core keeps every AdEngine's constructor too).
-keep class com.visionforgex.ads.tv.TvEngine { <init>(); }
# Google's advertising ID, read by name for TV ad requests on Google TV devices (vfx-core, AdIdReader).
-keep class com.google.android.gms.ads.identifier.AdvertisingIdClient { public static ** getAdvertisingIdInfo(android.content.Context); }
-keep class com.google.android.gms.ads.identifier.AdvertisingIdClient$Info { public ** getId(); public ** isLimitAdTrackingEnabled(); }
-dontwarn com.google.android.gms.ads.identifier.**

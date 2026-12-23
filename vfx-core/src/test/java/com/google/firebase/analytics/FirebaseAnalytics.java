package com.google.firebase.analytics;

import android.content.Context;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;

/** A stand-in with the names and signatures VisionForgeX calls (Google Analytics for Firebase). */
public final class FirebaseAnalytics {
    public static final List<String> names = new ArrayList<>();
    public static final List<Bundle> params = new ArrayList<>();
    private static final FirebaseAnalytics INSTANCE = new FirebaseAnalytics();
    public static FirebaseAnalytics getInstance(Context context) { return INSTANCE; }
    public void logEvent(String name, Bundle p) { names.add(name); params.add(p); }
}

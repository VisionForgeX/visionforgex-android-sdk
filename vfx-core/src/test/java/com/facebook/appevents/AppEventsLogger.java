package com.facebook.appevents;

import android.content.Context;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;

/** A stand-in with the names and signatures VisionForgeX calls (the Facebook SDK's AppEventsLogger). */
public class AppEventsLogger {
    public static final List<String> names = new ArrayList<>();
    public static final List<Double> values = new ArrayList<>();
    public static final List<Bundle> params = new ArrayList<>();
    public static int made = 0;
    public static AppEventsLogger newLogger(Context context) { made++; return new AppEventsLogger(); }
    public void logEvent(String eventName, double valueToSum, Bundle parameters) { names.add(eventName); values.add(valueToSum); params.add(parameters); }
}

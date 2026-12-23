package com.tiktok;

import com.tiktok.appevents.base.TTBaseEvent;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** A stand-in for the TikTok Business SDK: newer builds have only trackTTEvent (set oldApi to false). */
public class TikTokBusinessSdk {
    public static final List<String> events = new ArrayList<>();
    public static final List<JSONObject> props = new ArrayList<>();
    public static void trackTTEvent(TTBaseEvent e) { events.add(e.name); props.add(e.props); }
}
